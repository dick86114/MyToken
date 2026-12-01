package alerts

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"net"
	"net/http"
	"net/smtp"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/netguard"
)

// Message is the channel-independent notification payload. Markdown is used by
// channels with native markdown support; Text is the plain fallback.
type Message struct {
	Title          string    `json:"title"`
	Text           string    `json:"text"`
	Markdown       string    `json:"markdown"`
	Severity       Severity  `json:"severity"`
	CredentialID   string    `json:"credentialId,omitempty"`
	CredentialName string    `json:"credentialName,omitempty"`
	At             time.Time `json:"-"`
	FiredAt        int64     `json:"firedAt"`
}

// Notifier delivers one Message to one channel type.
type Notifier interface {
	Type() string
	Send(ctx context.Context, config map[string]any, message Message) error
}

// forgeURL is overridable in tests so no test ever reaches the public internet.
var telegramAPIBase = "https://api.telegram.org"

const maxChannelResponseBytes = 64 << 10

// NotifierOptions configures the notification transports.
type NotifierOptions struct {
	HTTPClient   *http.Client
	AllowPrivate bool
}

// NewNotifiers builds the nine channel implementations around client. A nil
// client uses a safe SSRF-guarded HTTP client with a 15s timeout.
func NewNotifiers(client *http.Client) map[string]Notifier {
	return NewNotifiersWithOptions(NotifierOptions{HTTPClient: client})
}

// NewNotifiersWithOptions builds the nine channel implementations with
// configurable SSRF policy.
func NewNotifiersWithOptions(options NotifierOptions) map[string]Notifier {
	client := options.HTTPClient
	if client == nil {
		client = netguard.NewHTTPClient(options.AllowPrivate, 15*time.Second, true)
	}
	notifiers := map[string]Notifier{
		ChannelFeishu:   &feishuNotifier{client: client},
		ChannelWeCom:    &wecomNotifier{client: client},
		ChannelDingTalk: &dingtalkNotifier{client: client},
		ChannelTelegram: &telegramNotifier{client: client},
		ChannelBark:     &barkNotifier{client: client},
		ChannelSlack:    &slackNotifier{client: client},
		ChannelDiscord:  &discordNotifier{client: client},
		ChannelWebhook:  &webhookNotifier{client: client},
		ChannelSMTP:     &smtpNotifier{allowPrivate: options.AllowPrivate},
	}
	return notifiers
}

// bodyText returns message.Text with any redundant leading Title line removed
// so channels that format Title separately never emit duplicate headers.
func bodyText(message Message) string {
	text := strings.TrimSpace(message.Text)
	title := strings.TrimSpace(message.Title)
	if title == "" {
		return text
	}
	if text == title {
		return ""
	}
	if rest, ok := strings.CutPrefix(text, title+"\n"); ok {
		return strings.TrimLeft(rest, "\r\n")
	}
	if rest, ok := strings.CutPrefix(text, title+"\r\n"); ok {
		return strings.TrimLeft(rest, "\r\n")
	}
	return text
}

type httpNotifier struct{ client *http.Client }

func (n *httpNotifier) postJSON(ctx context.Context, endpoint string, payload any) ([]byte, error) {
	body, err := json.Marshal(payload)
	if err != nil {
		return nil, errors.New("could not encode notification")
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return nil, errors.New("could not build notification request")
	}
	request.Header.Set("Content-Type", "application/json")
	response, err := n.client.Do(request)
	if err != nil {
		return nil, fmt.Errorf("request failed: %s", networkErrorSummary(err))
	}
	defer response.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(response.Body, maxChannelResponseBytes))
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return data, fmt.Errorf("HTTP %d", response.StatusCode)
	}
	return data, nil
}

// networkErrorSummary strips the request URL from transport errors. A webhook
// URL often embeds its bot token, so it must never reach logs, the browser or
// alert_history.
func networkErrorSummary(err error) string {
	if err == nil {
		return ""
	}
	var urlErr *url.Error
	if errors.As(err, &urlErr) && urlErr.Err != nil {
		err = urlErr.Err
	}
	message := err.Error()
	if strings.Contains(message, "://") {
		return "request failed"
	}
	if len(message) > 200 {
		message = message[:200]
	}
	return message
}

func scrubError(err error) string {
	if err == nil {
		return ""
	}
	message := err.Error()
	if len(message) > 200 {
		message = message[:200]
	}
	return message
}

// feishuNotifier posts a text message to a Feishu custom bot. When a secret is
// configured it adds the timestamp + HMAC-SHA256 signature.
type feishuNotifier struct{ client *http.Client }

func (n *feishuNotifier) Type() string { return ChannelFeishu }

func (n *feishuNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	endpoint := configString(config, "webhookUrl")
	body := bodyText(message)
	text := message.Title
	if body != "" {
		text += "\n" + body
	}
	payload := map[string]any{
		"msg_type": "text",
		"content":  map[string]any{"text": text},
	}
	if secret := configString(config, "secret"); secret != "" {
		timestamp := strconv.FormatInt(messageTime(message).Unix(), 10)
		payload["timestamp"] = timestamp
		payload["sign"] = feishuSign(timestamp, secret)
	}
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, endpoint, payload)
	if err != nil {
		return fmt.Errorf("feishu: %w", err)
	}
	if code, ok := responseCode(data, "code", "StatusCode"); ok && code != 0 {
		return fmt.Errorf("feishu: gateway code %d", code)
	}
	return nil
}

func feishuSign(timestamp, secret string) string {
	mac := hmac.New(sha256.New, []byte(timestamp+"\n"+secret))
	mac.Write(nil)
	return base64.StdEncoding.EncodeToString(mac.Sum(nil))
}

// wecomNotifier posts markdown to a WeCom group bot.
type wecomNotifier struct{ client *http.Client }

func (n *wecomNotifier) Type() string { return ChannelWeCom }

func (n *wecomNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, configString(config, "webhookUrl"), map[string]any{
		"msgtype":  "markdown",
		"markdown": map[string]any{"content": message.Markdown},
	})
	if err != nil {
		return fmt.Errorf("wecom: %w", err)
	}
	if code, ok := responseCode(data, "errcode"); ok && code != 0 {
		return fmt.Errorf("wecom: gateway code %d", code)
	}
	return nil
}

// dingtalkNotifier posts markdown to a DingTalk bot, optionally with the
// timestamp + sign query parameters required by "加签" security mode.
type dingtalkNotifier struct{ client *http.Client }

func (n *dingtalkNotifier) Type() string { return ChannelDingTalk }

func (n *dingtalkNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	endpoint := configString(config, "webhookUrl")
	if secret := configString(config, "secret"); secret != "" {
		timestamp := strconv.FormatInt(messageTime(message).UnixMilli(), 10)
		sign := dingtalkSign(timestamp, secret)
		parsed, err := url.Parse(endpoint)
		if err != nil {
			return errors.New("dingtalk: invalid webhook URL")
		}
		query := parsed.Query()
		query.Set("timestamp", timestamp)
		query.Set("sign", sign)
		parsed.RawQuery = query.Encode()
		endpoint = parsed.String()
	}
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, endpoint, map[string]any{
		"msgtype":  "markdown",
		"markdown": map[string]any{"title": message.Title, "text": message.Markdown},
	})
	if err != nil {
		return fmt.Errorf("dingtalk: %w", err)
	}
	if code, ok := responseCode(data, "errcode"); ok && code != 0 {
		return fmt.Errorf("dingtalk: gateway code %d", code)
	}
	return nil
}

func dingtalkSign(timestamp, secret string) string {
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(timestamp + "\n" + secret))
	return base64.StdEncoding.EncodeToString(mac.Sum(nil))
}

// telegramNotifier sends MarkdownV2 through the Telegram Bot API.
type telegramNotifier struct{ client *http.Client }

func (n *telegramNotifier) Type() string { return ChannelTelegram }

func (n *telegramNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	token := configString(config, "botToken")
	endpoint := strings.TrimRight(telegramAPIBase, "/") + "/bot" + token + "/sendMessage"
	markdown := "*" + escapeMarkdownV2(message.Title) + "*"
	if body := bodyText(message); body != "" {
		markdown += "\n" + escapeMarkdownV2(body)
	}
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, endpoint, map[string]any{
		"chat_id":                  configString(config, "chatId"),
		"text":                     markdown,
		"parse_mode":               "MarkdownV2",
		"disable_web_page_preview": true,
	})
	if err != nil {
		return fmt.Errorf("telegram: %w", err)
	}
	var response struct {
		OK        bool `json:"ok"`
		ErrorCode int  `json:"error_code"`
	}
	if err := json.Unmarshal(data, &response); err != nil {
		return errors.New("telegram: invalid gateway response")
	}
	if !response.OK {
		return fmt.Errorf("telegram: gateway code %d", response.ErrorCode)
	}
	return nil
}

// escapeMarkdownV2 escapes every reserved character in Telegram's MarkdownV2
// dialect. Without this a message containing ".", "-" or "_" is rejected.
func escapeMarkdownV2(value string) string {
	var builder strings.Builder
	builder.Grow(len(value) + 8)
	for _, char := range value {
		switch char {
		case '_', '*', '[', ']', '(', ')', '~', '`', '>', '#', '+', '-', '=', '|', '{', '}', '.', '!', '\\':
			builder.WriteByte('\\')
		}
		builder.WriteRune(char)
	}
	return builder.String()
}

// barkNotifier posts to an iOS Bark device URL. level=timeSensitive lets the
// notification break through Focus modes.
type barkNotifier struct{ client *http.Client }

func (n *barkNotifier) Type() string { return ChannelBark }

func (n *barkNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	payload := map[string]any{
		"title": message.Title,
		"body":  message.Text,
		"level": configString(config, "level"),
	}
	if group := configString(config, "group"); group != "" {
		payload["group"] = group
	}
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, configString(config, "url"), payload)
	if err != nil {
		return fmt.Errorf("bark: %w", err)
	}
	if code, ok := responseCode(data, "code"); ok && code != 200 && code != 0 {
		return fmt.Errorf("bark: gateway code %d", code)
	}
	return nil
}

// slackNotifier posts to a Slack incoming webhook.
type slackNotifier struct{ client *http.Client }

func (n *slackNotifier) Type() string { return ChannelSlack }

func (n *slackNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	text := message.Title
	if body := bodyText(message); body != "" {
		text += "\n" + body
	}
	data, err := (&httpNotifier{client: n.client}).postJSON(ctx, configString(config, "webhookUrl"), map[string]any{
		"text": text,
	})
	if err != nil {
		return fmt.Errorf("slack: %w", err)
	}
	if body := strings.TrimSpace(string(data)); body != "" && body != "ok" {
		return errors.New("slack: gateway rejected the message")
	}
	return nil
}

// discordNotifier posts to a Discord webhook.
type discordNotifier struct{ client *http.Client }

func (n *discordNotifier) Type() string { return ChannelDiscord }

func (n *discordNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	content := message.Title
	if body := bodyText(message); body != "" {
		content += "\n" + body
	}
	if _, err := (&httpNotifier{client: n.client}).postJSON(ctx, configString(config, "webhookUrl"), map[string]any{
		"content": content,
	}); err != nil {
		return fmt.Errorf("discord: %w", err)
	}
	return nil
}

// webhookNotifier posts the JSON envelope with an HMAC-SHA256 signature header.
type webhookNotifier struct{ client *http.Client }

func (n *webhookNotifier) Type() string { return ChannelWebhook }

func (n *webhookNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	envelope := map[string]any{
		"event":          "alert",
		"title":          message.Title,
		"message":        message.Text,
		"markdown":       message.Markdown,
		"severity":       message.Severity,
		"credentialId":   message.CredentialID,
		"credentialName": message.CredentialName,
		"firedAt":        message.FiredAt,
	}
	body, err := json.Marshal(envelope)
	if err != nil {
		return errors.New("webhook: could not encode payload")
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodPost, configString(config, "url"), bytes.NewReader(body))
	if err != nil {
		return errors.New("webhook: could not build request")
	}
	request.Header.Set("Content-Type", "application/json")
	if headers, err := normalizeHeaders(config["headers"]); err == nil {
		for key, value := range headers {
			request.Header.Set(key, value)
		}
	}
	mac := hmac.New(sha256.New, []byte(configString(config, "secret")))
	mac.Write(body)
	request.Header.Set("X-MyToken-Signature", "sha256="+hex.EncodeToString(mac.Sum(nil)))
	response, err := n.client.Do(request)
	if err != nil {
		return fmt.Errorf("webhook: request failed: %s", networkErrorSummary(err))
	}
	defer response.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(response.Body, maxChannelResponseBytes))
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return fmt.Errorf("webhook: HTTP %d", response.StatusCode)
	}
	return nil
}

// smtpNotifier sends a plain-text email over implicit TLS, STARTTLS or (for
// local test relays) an unencrypted connection.
type smtpNotifier struct {
	allowPrivate bool
}

func (n *smtpNotifier) Type() string { return ChannelSMTP }

func (n *smtpNotifier) Send(ctx context.Context, config map[string]any, message Message) error {
	host := configString(config, "host")
	port := configInt(config, "port")
	if port == 0 {
		port = 587
	}
	mode := configString(config, "tls")
	if mode == "" {
		mode = "starttls"
	}
	from := sanitizeHeader(configString(config, "from"))
	recipients := normalizedRecipients(config["to"])
	if len(recipients) == 0 {
		return errors.New("smtp: no recipients")
	}
	address := net.JoinHostPort(host, strconv.Itoa(port))
	dialer := &netguard.Dialer{
		AllowPrivate: n.allowPrivate,
		Timeout:      10 * time.Second,
	}
	tlsConfig := &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12}

	var connection net.Conn
	var err error
	if mode == "tls" {
		connection, err = dialer.DialTLSContext(ctx, "tcp", address, tlsConfig)
	} else {
		connection, err = dialer.DialContext(ctx, "tcp", address)
	}
	if err != nil {
		return fmt.Errorf("smtp: connect failed: %s", scrubError(err))
	}
	if deadline, ok := ctx.Deadline(); ok {
		_ = connection.SetDeadline(deadline)
	}
	client, err := smtp.NewClient(connection, host)
	if err != nil {
		_ = connection.Close()
		return fmt.Errorf("smtp: handshake failed: %s", scrubError(err))
	}
	defer client.Close()

	if mode == "starttls" {
		if ok, _ := client.Extension("STARTTLS"); !ok {
			return errors.New("smtp: server does not support STARTTLS")
		}
		if err := client.StartTLS(tlsConfig); err != nil {
			return fmt.Errorf("smtp: STARTTLS failed: %s", scrubError(err))
		}
	}
	if username := configString(config, "username"); username != "" {
		auth := smtp.PlainAuth("", username, configString(config, "password"), host)
		if err := client.Auth(auth); err != nil {
			return fmt.Errorf("smtp: authentication failed: %s", scrubError(err))
		}
	}
	if err := client.Mail(from); err != nil {
		return fmt.Errorf("smtp: sender rejected: %s", scrubError(err))
	}
	for _, recipient := range recipients {
		if err := client.Rcpt(recipient); err != nil {
			return fmt.Errorf("smtp: recipient rejected: %s", scrubError(err))
		}
	}
	writer, err := client.Data()
	if err != nil {
		return fmt.Errorf("smtp: DATA failed: %s", scrubError(err))
	}
	if _, err := writer.Write([]byte(smtpBody(from, recipients, message))); err != nil {
		_ = writer.Close()
		return fmt.Errorf("smtp: write failed: %s", scrubError(err))
	}
	if err := writer.Close(); err != nil {
		return fmt.Errorf("smtp: delivery failed: %s", scrubError(err))
	}
	_ = client.Quit()
	return nil
}

func smtpBody(from string, recipients []string, message Message) string {
	subject := mime.QEncoding.Encode("UTF-8", sanitizeHeader(message.Title))
	body := message.Title
	if text := bodyText(message); text != "" {
		body += "\n\n" + text
	}
	var builder strings.Builder
	builder.WriteString("From: " + from + "\r\n")
	builder.WriteString("To: " + strings.Join(recipients, ", ") + "\r\n")
	builder.WriteString("Subject: " + subject + "\r\n")
	builder.WriteString("Date: " + messageTime(message).Format(time.RFC1123Z) + "\r\n")
	builder.WriteString("MIME-Version: 1.0\r\n")
	builder.WriteString("Content-Type: text/plain; charset=UTF-8\r\n")
	builder.WriteString("\r\n")
	builder.WriteString(body)
	return builder.String()
}

// sanitizeHeader removes CR/LF so user-supplied names cannot inject headers.
func sanitizeHeader(value string) string {
	value = strings.ReplaceAll(value, "\r", " ")
	value = strings.ReplaceAll(value, "\n", " ")
	return strings.TrimSpace(value)
}

// responseCode extracts a gateway status code from a JSON response.
func responseCode(data []byte, keys ...string) (int, bool) {
	var payload map[string]any
	if err := json.Unmarshal(data, &payload); err != nil {
		return 0, false
	}
	for _, key := range keys {
		value, ok := payload[key]
		if !ok {
			continue
		}
		switch typed := value.(type) {
		case float64:
			return int(typed), true
		case string:
			if parsed, err := strconv.Atoi(strings.TrimSpace(typed)); err == nil {
				return parsed, true
			}
		}
	}
	return 0, false
}

func messageTime(message Message) time.Time {
	if message.At.IsZero() {
		if message.FiredAt > 0 {
			return time.Unix(message.FiredAt, 0)
		}
		return time.Now()
	}
	return message.At
}
