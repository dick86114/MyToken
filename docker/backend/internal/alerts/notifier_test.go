package alerts

import (
	"bufio"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

type capturedRequest struct {
	path    string
	query   url.Values
	headers http.Header
	body    []byte
}

type captureServer struct {
	server   *httptest.Server
	mu       sync.Mutex
	requests []capturedRequest
}

func newCaptureServer(t *testing.T, status int, response string) *captureServer {
	t.Helper()
	capture := &captureServer{}
	capture.server = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		capture.mu.Lock()
		capture.requests = append(capture.requests, capturedRequest{
			path:    r.URL.Path,
			query:   r.URL.Query(),
			headers: r.Header.Clone(),
			body:    body,
		})
		capture.mu.Unlock()
		if response != "" {
			w.Header().Set("Content-Type", "application/json")
		}
		w.WriteHeader(status)
		_, _ = w.Write([]byte(response))
	}))
	t.Cleanup(capture.server.Close)
	return capture
}

func (c *captureServer) last(t *testing.T) capturedRequest {
	t.Helper()
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.requests) == 0 {
		t.Fatal("no request captured")
	}
	return c.requests[len(c.requests)-1]
}

func (c *captureServer) count() int {
	c.mu.Lock()
	defer c.mu.Unlock()
	return len(c.requests)
}

func fixedMessage() Message {
	at := time.Unix(1796100000, 0).UTC()
	return Message{
		Title:          "MyToken 告警 · GLM 主号",
		Text:           "5 小时 用量 96%（严重）· a.b-c",
		Markdown:       "**MyToken 告警**\n\n- 5 小时 用量 96%",
		Severity:       SeverityCritical,
		CredentialID:   "cred-1",
		CredentialName: "GLM 主号",
		At:             at,
		FiredAt:        at.Unix(),
	}
}

func decodeJSONBody(t *testing.T, body []byte) map[string]any {
	t.Helper()
	decoded := map[string]any{}
	if err := json.Unmarshal(body, &decoded); err != nil {
		t.Fatalf("decode body: %v (%s)", err, body)
	}
	return decoded
}

func TestFeishuPayloadAndSignature(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"code":0,"msg":"success"}`)
	notifier := &feishuNotifier{client: capture.server.Client()}
	err := notifier.Send(context.Background(), map[string]any{
		"webhookUrl": capture.server.URL + "/open-apis/bot/v2/hook/abc",
		"secret":     "test-secret",
	}, fixedMessage())
	if err != nil {
		t.Fatalf("Send: %v", err)
	}
	request := capture.last(t)
	payload := decodeJSONBody(t, request.body)
	if payload["timestamp"] != "1796100000" {
		t.Fatalf("timestamp = %v", payload["timestamp"])
	}
	const expected = "x9JrhqiV2yKOpZfgzKu4bhoMOMxPnENm1Ukr17/fPxQ="
	if payload["sign"] != expected {
		t.Fatalf("sign = %v, want %s", payload["sign"], expected)
	}
	content, _ := payload["content"].(map[string]any)
	if !strings.Contains(fmt.Sprint(content["text"]), "5 小时") {
		t.Fatalf("content = %+v", payload["content"])
	}
}

func TestDingTalkSignaturePayload(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"errcode":0}`)
	notifier := &dingtalkNotifier{client: capture.server.Client()}
	err := notifier.Send(context.Background(), map[string]any{
		"webhookUrl": capture.server.URL + "/robot/send",
		"secret":     "test-secret",
	}, fixedMessage())
	if err != nil {
		t.Fatalf("Send: %v", err)
	}
	request := capture.last(t)
	if request.query.Get("timestamp") != "1796100000000" {
		t.Fatalf("timestamp = %q", request.query.Get("timestamp"))
	}
	const expected = "60GgYHHvQ4aAk4YoM52xAOl3NU1yX8qDRmXRIRL7ZTw="
	if request.query.Get("sign") != expected {
		t.Fatalf("sign = %q, want %s", request.query.Get("sign"), expected)
	}
	payload := decodeJSONBody(t, request.body)
	if payload["msgtype"] != "markdown" {
		t.Fatalf("payload = %+v", payload)
	}
	markdown, _ := payload["markdown"].(map[string]any)
	if markdown["title"] != "MyToken 告警 · GLM 主号" {
		t.Fatalf("title = %v", markdown["title"])
	}
}

func TestWeComMarkdownPayload(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"errcode":0}`)
	notifier := &wecomNotifier{client: capture.server.Client()}
	if err := notifier.Send(context.Background(), map[string]any{
		"webhookUrl": capture.server.URL + "/cgi-bin/webhook/send?key=x",
	}, fixedMessage()); err != nil {
		t.Fatalf("Send: %v", err)
	}
	payload := decodeJSONBody(t, capture.last(t).body)
	if payload["msgtype"] != "markdown" {
		t.Fatalf("payload = %+v", payload)
	}
	markdown, _ := payload["markdown"].(map[string]any)
	if !strings.Contains(fmt.Sprint(markdown["content"]), "**MyToken 告警**") {
		t.Fatalf("markdown = %+v", markdown)
	}
}

func TestTelegramMarkdownV2Escaping(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"ok":true}`)
	previous := telegramAPIBase
	telegramAPIBase = capture.server.URL
	defer func() { telegramAPIBase = previous }()

	notifier := &telegramNotifier{client: capture.server.Client()}
	message := fixedMessage()
	message.Title = "告警 (urgent)"
	if err := notifier.Send(context.Background(), map[string]any{
		"botToken": "123:ABC",
		"chatId":   "42",
	}, message); err != nil {
		t.Fatalf("Send: %v", err)
	}
	request := capture.last(t)
	if request.path != "/bot123:ABC/sendMessage" {
		t.Fatalf("path = %q", request.path)
	}
	payload := decodeJSONBody(t, request.body)
	if payload["parse_mode"] != "MarkdownV2" || payload["chat_id"] != "42" {
		t.Fatalf("payload = %+v", payload)
	}
	text, _ := payload["text"].(string)
	if !strings.Contains(text, `告警 \(urgent\)`) {
		t.Fatalf("reserved characters were not escaped: %q", text)
	}
	if !strings.Contains(text, `a\.b\-c`) {
		t.Fatalf("text was not escaped: %q", text)
	}
	if !strings.HasPrefix(text, "*") {
		t.Fatalf("title is not bold: %q", text)
	}
}

func TestBarkPayloadUsesTimeSensitive(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"code":200,"message":"success"}`)
	notifier := &barkNotifier{client: capture.server.Client()}
	if err := notifier.Send(context.Background(), map[string]any{
		"url":   capture.server.URL + "/device-key",
		"level": "timeSensitive",
		"group": "MyToken",
	}, fixedMessage()); err != nil {
		t.Fatalf("Send: %v", err)
	}
	payload := decodeJSONBody(t, capture.last(t).body)
	if payload["level"] != "timeSensitive" || payload["group"] != "MyToken" {
		t.Fatalf("payload = %+v", payload)
	}
	if !strings.Contains(fmt.Sprint(payload["body"]), "5 小时") {
		t.Fatalf("body = %v", payload["body"])
	}
}

func TestSlackPayload(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, "ok")
	notifier := &slackNotifier{client: capture.server.Client()}
	if err := notifier.Send(context.Background(), map[string]any{
		"webhookUrl": capture.server.URL,
	}, fixedMessage()); err != nil {
		t.Fatalf("Send: %v", err)
	}
	payload := decodeJSONBody(t, capture.last(t).body)
	if !strings.Contains(fmt.Sprint(payload["text"]), "MyToken 告警") {
		t.Fatalf("payload = %+v", payload)
	}
}

func TestDiscordPayload(t *testing.T) {
	capture := newCaptureServer(t, http.StatusNoContent, "")
	notifier := &discordNotifier{client: capture.server.Client()}
	if err := notifier.Send(context.Background(), map[string]any{
		"webhookUrl": capture.server.URL,
	}, fixedMessage()); err != nil {
		t.Fatalf("Send: %v", err)
	}
	payload := decodeJSONBody(t, capture.last(t).body)
	if !strings.Contains(fmt.Sprint(payload["content"]), "用量 96%") {
		t.Fatalf("payload = %+v", payload)
	}
}

func TestWebhookSignatureAndPayload(t *testing.T) {
	capture := newCaptureServer(t, http.StatusOK, `{"ok":true}`)
	notifier := &webhookNotifier{client: capture.server.Client()}
	if err := notifier.Send(context.Background(), map[string]any{
		"url":     capture.server.URL + "/hooks/mytoken",
		"secret":  "signing-secret",
		"headers": map[string]any{"X-Custom": "yes"},
	}, fixedMessage()); err != nil {
		t.Fatalf("Send: %v", err)
	}
	request := capture.last(t)
	mac := hmac.New(sha256.New, []byte("signing-secret"))
	mac.Write(request.body)
	expected := "sha256=" + hex.EncodeToString(mac.Sum(nil))
	if got := request.headers.Get("X-MyToken-Signature"); got != expected {
		t.Fatalf("signature = %q, want %q", got, expected)
	}
	if got := request.headers.Get("X-Custom"); got != "yes" {
		t.Fatalf("custom header = %q", got)
	}
	payload := decodeJSONBody(t, request.body)
	if payload["event"] != "alert" || payload["severity"] != "critical" {
		t.Fatalf("payload = %+v", payload)
	}
	if payload["credentialId"] != "cred-1" || payload["firedAt"] != float64(1796100000) {
		t.Fatalf("payload = %+v", payload)
	}
}

func TestTransportErrorsNeverLeakWebhookURL(t *testing.T) {
	notifier := &webhookNotifier{client: &http.Client{Timeout: 500 * time.Millisecond}}
	err := notifier.Send(context.Background(), map[string]any{
		"url": "http://127.0.0.1:1/hooks/super-secret-token",
	}, fixedMessage())
	if err == nil {
		t.Fatal("expected a connection error")
	}
	if strings.Contains(err.Error(), "super-secret-token") || strings.Contains(err.Error(), "127.0.0.1:1/hooks") {
		t.Fatalf("transport error leaked the URL: %v", err)
	}
}

func TestNotifierErrorsNeverLeakSecrets(t *testing.T) {
	capture := newCaptureServer(t, http.StatusInternalServerError, `{"error":"top-secret leaked"}`)
	notifier := &webhookNotifier{client: capture.server.Client()}
	err := notifier.Send(context.Background(), map[string]any{
		"url":    capture.server.URL + "/hook/top-secret",
		"secret": "top-secret",
	}, fixedMessage())
	if err == nil {
		t.Fatal("expected an error")
	}
	if strings.Contains(err.Error(), "top-secret") {
		t.Fatalf("error leaked a secret: %v", err)
	}
	if err.Error() != "webhook: HTTP 500" {
		t.Fatalf("error = %q", err.Error())
	}
}

type smtpCapture struct {
	mu       sync.Mutex
	messages []string
}

func (c *smtpCapture) last(t *testing.T) string {
	t.Helper()
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.messages) == 0 {
		t.Fatal("no SMTP message captured")
	}
	return c.messages[len(c.messages)-1]
}

func startSMTPServer(t *testing.T) (string, int, *smtpCapture) {
	t.Helper()
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	t.Cleanup(func() { _ = listener.Close() })
	capture := &smtpCapture{}
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go handleSMTPConnection(conn, capture)
		}
	}()
	host, portText, err := net.SplitHostPort(listener.Addr().String())
	if err != nil {
		t.Fatalf("split host port: %v", err)
	}
	port, _ := strconv.Atoi(portText)
	return host, port, capture
}

func handleSMTPConnection(conn net.Conn, capture *smtpCapture) {
	defer conn.Close()
	reader := bufio.NewReader(conn)
	writer := bufio.NewWriter(conn)
	write := func(line string) {
		_, _ = writer.WriteString(line + "\r\n")
		_ = writer.Flush()
	}
	write("220 localhost ESMTP")
	inData := false
	var data strings.Builder
	for {
		line, err := reader.ReadString('\n')
		if err != nil {
			return
		}
		line = strings.TrimRight(line, "\r\n")
		if inData {
			if line == "." {
				inData = false
				capture.mu.Lock()
				capture.messages = append(capture.messages, data.String())
				capture.mu.Unlock()
				data.Reset()
				write("250 OK")
				continue
			}
			data.WriteString(line + "\r\n")
			continue
		}
		upper := strings.ToUpper(line)
		switch {
		case strings.HasPrefix(upper, "EHLO"), strings.HasPrefix(upper, "HELO"):
			write("250-localhost")
			write("250 OK")
		case strings.HasPrefix(upper, "MAIL FROM"), strings.HasPrefix(upper, "RCPT TO"), upper == "RSET":
			write("250 OK")
		case upper == "DATA":
			inData = true
			write("354 End data with <CR><LF>.<CR><LF>")
		case upper == "QUIT":
			write("221 Bye")
			return
		default:
			write("250 OK")
		}
	}
}

func TestSMTPDelivery(t *testing.T) {
	host, port, capture := startSMTPServer(t)
	notifier := &smtpNotifier{allowPrivate: true}
	err := notifier.Send(context.Background(), map[string]any{
		"host": host,
		"port": float64(port),
		"from": "alerts@example.com",
		"to":   []any{"ops@example.com", "oncall@example.com"},
		"tls":  "none",
	}, fixedMessage())
	if err != nil {
		t.Fatalf("Send: %v", err)
	}
	message := capture.last(t)
	if !strings.Contains(message, "To: ops@example.com, oncall@example.com") {
		t.Fatalf("recipients missing: %s", message)
	}
	if !strings.Contains(message, "Subject: ") || !strings.Contains(message, "Content-Type: text/plain") {
		t.Fatalf("headers missing: %s", message)
	}
	if !strings.Contains(message, "5 小时 用量 96%") {
		t.Fatalf("body missing: %s", message)
	}
}

func TestSMTPRequiresStartTLSWhenConfigured(t *testing.T) {
	host, port, _ := startSMTPServer(t)
	notifier := &smtpNotifier{allowPrivate: true}
	err := notifier.Send(context.Background(), map[string]any{
		"host": host,
		"port": float64(port),
		"from": "alerts@example.com",
		"to":   []string{"ops@example.com"},
		"tls":  "starttls",
	}, fixedMessage())
	if err == nil || !strings.Contains(err.Error(), "STARTTLS") {
		t.Fatalf("error = %v", err)
	}
}

func TestSMTPSSRFPolicyAndContextCancel(t *testing.T) {
	host, port, _ := startSMTPServer(t)
	strict := &smtpNotifier{allowPrivate: false}
	err := strict.Send(context.Background(), map[string]any{
		"host": host,
		"port": float64(port),
		"from": "alerts@example.com",
		"to":   []string{"ops@example.com"},
		"tls":  "none",
	}, fixedMessage())
	if err == nil {
		t.Fatal("expected allowPrivate=false SMTP to block 127.0.0.1")
	}

	permissive := &smtpNotifier{allowPrivate: true}
	err = permissive.Send(context.Background(), map[string]any{
		"host": "169.254.169.254",
		"port": float64(25),
		"from": "alerts@example.com",
		"to":   []string{"ops@example.com"},
		"tls":  "tls",
	}, fixedMessage())
	if err == nil {
		t.Fatal("expected allowPrivate=true SMTP to block 169.254.169.254")
	}

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	err = permissive.Send(ctx, map[string]any{
		"host": host,
		"port": float64(port),
		"from": "alerts@example.com",
		"to":   []string{"ops@example.com"},
		"tls":  "tls",
	}, fixedMessage())
	if err == nil {
		t.Fatal("expected canceled context to fail immediately")
	}
}

func TestAllFiveChannelsNeverDuplicateTitle(t *testing.T) {
	credential := model.Credential{ID: "cred-dup", Name: "主账号"}
	msg := buildMessage(credential, []pendingAlert{{
		metricID: "fiveHour",
		severity: SeverityCritical,
		line:     "5 小时 用量 98%（严重）",
	}}, time.Unix(1796100000, 0).UTC())

	feishuCap := newCaptureServer(t, http.StatusOK, `{"code":0}`)
	if err := (&feishuNotifier{client: feishuCap.server.Client()}).Send(context.Background(), map[string]any{
		"webhookUrl": feishuCap.server.URL,
	}, msg); err != nil {
		t.Fatalf("feishu: %v", err)
	}
	feishuPayload := decodeJSONBody(t, feishuCap.last(t).body)
	feishuText := fmt.Sprint(feishuPayload["content"].(map[string]any)["text"])
	if strings.Count(feishuText, msg.Title) != 1 {
		t.Fatalf("feishu title count = %d in %q", strings.Count(feishuText, msg.Title), feishuText)
	}

	tgCap := newCaptureServer(t, http.StatusOK, `{"ok":true}`)
	prevTG := telegramAPIBase
	telegramAPIBase = tgCap.server.URL
	defer func() { telegramAPIBase = prevTG }()
	if err := (&telegramNotifier{client: tgCap.server.Client()}).Send(context.Background(), map[string]any{
		"botToken": "123:XYZ",
		"chatId":   "1",
	}, msg); err != nil {
		t.Fatalf("telegram: %v", err)
	}
	tgText := fmt.Sprint(decodeJSONBody(t, tgCap.last(t).body)["text"])
	escapedTitle := escapeMarkdownV2(msg.Title)
	if strings.Count(tgText, escapedTitle) != 1 {
		t.Fatalf("telegram title count = %d in %q", strings.Count(tgText, escapedTitle), tgText)
	}

	slackCap := newCaptureServer(t, http.StatusOK, "ok")
	if err := (&slackNotifier{client: slackCap.server.Client()}).Send(context.Background(), map[string]any{
		"webhookUrl": slackCap.server.URL,
	}, msg); err != nil {
		t.Fatalf("slack: %v", err)
	}
	slackText := fmt.Sprint(decodeJSONBody(t, slackCap.last(t).body)["text"])
	if strings.Count(slackText, msg.Title) != 1 {
		t.Fatalf("slack title count = %d in %q", strings.Count(slackText, msg.Title), slackText)
	}

	discordCap := newCaptureServer(t, http.StatusNoContent, "")
	if err := (&discordNotifier{client: discordCap.server.Client()}).Send(context.Background(), map[string]any{
		"webhookUrl": discordCap.server.URL,
	}, msg); err != nil {
		t.Fatalf("discord: %v", err)
	}
	discordText := fmt.Sprint(decodeJSONBody(t, discordCap.last(t).body)["content"])
	if strings.Count(discordText, msg.Title) != 1 {
		t.Fatalf("discord title count = %d in %q", strings.Count(discordText, msg.Title), discordText)
	}

	host, port, smtpCap := startSMTPServer(t)
	if err := (&smtpNotifier{allowPrivate: true}).Send(context.Background(), map[string]any{
		"host": host,
		"port": float64(port),
		"from": "alerts@example.com",
		"to":   []string{"ops@example.com"},
		"tls":  "none",
	}, msg); err != nil {
		t.Fatalf("smtp: %v", err)
	}
	rawEmail := smtpCap.last(t)
	parts := strings.SplitN(rawEmail, "\r\n\r\n", 2)
	if len(parts) != 2 {
		t.Fatalf("malformed SMTP DATA: %q", rawEmail)
	}
	if strings.Count(parts[1], msg.Title) != 1 {
		t.Fatalf("smtp body title count = %d in %q", strings.Count(parts[1], msg.Title), parts[1])
	}
}
