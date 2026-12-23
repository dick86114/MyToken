// Package alerts implements the Phase 3 notification engine: nine delivery
// channels, six rule types, cycle-aware deduplication, quiet hours and a
// delivery history. The engine never contacts providers; it only sends
// notifications and reads the local cache.
package alerts

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/netguard"
)

// Supported channel types.
const (
	ChannelFeishu   = "feishu"
	ChannelWeCom    = "wecom"
	ChannelDingTalk = "dingtalk"
	ChannelTelegram = "telegram"
	ChannelBark     = "bark"
	ChannelSlack    = "slack"
	ChannelDiscord  = "discord"
	ChannelWebhook  = "webhook"
	ChannelSMTP     = "smtp"
)

// ValidChannelTypes is the closed channel vocabulary accepted by the API.
var ValidChannelTypes = []string{
	ChannelFeishu, ChannelWeCom, ChannelDingTalk, ChannelTelegram, ChannelBark,
	ChannelSlack, ChannelDiscord, ChannelWebhook, ChannelSMTP,
}

// IsValidChannelType reports whether value is one of the nine channels.
func IsValidChannelType(value string) bool {
	for _, candidate := range ValidChannelTypes {
		if candidate == value {
			return true
		}
	}
	return false
}

// Supported rule types.
const (
	RuleQuotaPercent    = "quota_percent"
	RuleBalanceBelow    = "balance_below"
	RuleResetWarning    = "reset_warning"
	RulePlanExpiry      = "plan_expiry"
	RuleAuthFailed      = "auth_failed"
	RuleRateLimitStreak = "rate_limit_streak"
)

// ValidRuleTypes is the closed rule vocabulary accepted by the API.
var ValidRuleTypes = []string{
	RuleQuotaPercent, RuleBalanceBelow, RuleResetWarning,
	RulePlanExpiry, RuleAuthFailed, RuleRateLimitStreak,
}

// IsValidRuleType reports whether value is one of the six rule types.
func IsValidRuleType(value string) bool {
	for _, candidate := range ValidRuleTypes {
		if candidate == value {
			return true
		}
	}
	return false
}

// Severity levels. "info" is used for optional recovery notifications.
type Severity string

const (
	SeverityWarning  Severity = "warning"
	SeverityCritical Severity = "critical"
	SeverityInfo     Severity = "info"
)

// Delivery status values stored in alert_history.
const (
	StatusSent       = "sent"
	StatusSuppressed = "suppressed"
	StatusFailed     = "failed"
)

// Default engine policy constants.
const (
	DefaultWarningPercent  = 80.0
	DefaultCriticalPercent = 95.0
	DefaultCooldownSec     = 3600
	DefaultGlobalCooldown  = 30 * time.Minute
	DefaultQuietStart      = "23:00"
	DefaultQuietEnd        = "08:00"
	RecoveryPercent        = 70.0
)

// MetricThreshold overrides the quota thresholds for one metric ID.
type MetricThreshold struct {
	Warning  *float64 `json:"warning,omitempty"`
	Critical *float64 `json:"critical,omitempty"`
}

// Threshold is the union of every rule-type threshold. Only fields relevant to
// the rule type are serialized by the API.
type Threshold struct {
	Warning         *float64                   `json:"warning,omitempty"`
	Critical        *float64                   `json:"critical,omitempty"`
	MetricOverrides map[string]MetricThreshold `json:"metricOverrides,omitempty"`
	NotifyRecovery  bool                       `json:"notifyRecovery,omitempty"`

	MinBalance *float64 `json:"minBalance,omitempty"`
	Currency   string   `json:"currency,omitempty"`
	ETADays    *int     `json:"etaDays,omitempty"`

	MinutesBefore *int     `json:"minutesBefore,omitempty"`
	MinPercent    *float64 `json:"minPercent,omitempty"`

	WarningDays   *int `json:"warningDays,omitempty"`
	CriticalHours *int `json:"criticalHours,omitempty"`

	Streak *int `json:"streak,omitempty"`
}

// QuietHours configures the night-time suppression window for one rule.
type QuietHours struct {
	Enabled       bool   `json:"enabled"`
	Start         string `json:"start"`
	End           string `json:"end"`
	AllowCritical *bool  `json:"allowCritical,omitempty"`
}

// DefaultQuietHours is applied when a rule has no quiet_hours_json.
func DefaultQuietHours() QuietHours {
	allow := true
	return QuietHours{Enabled: true, Start: DefaultQuietStart, End: DefaultQuietEnd, AllowCritical: &allow}
}

// AllowsCritical reports whether critical alerts break the quiet window. The
// zero value defaults to true.
func (q QuietHours) AllowsCritical() bool {
	return q.AllowCritical == nil || *q.AllowCritical
}

// Channel is the admin-facing channel view. Config is redacted: webhook URLs
// are shortened to their origin and tokens/passwords are replaced.
type Channel struct {
	ID        string         `json:"id"`
	Type      string         `json:"type"`
	Name      string         `json:"name"`
	Enabled   bool           `json:"enabled"`
	Target    string         `json:"target"`
	Config    map[string]any `json:"config"`
	CreatedAt int64          `json:"createdAt"`
	UpdatedAt int64          `json:"updatedAt"`
}

// Rule is the admin-facing rule view with parsed thresholds.
type Rule struct {
	ID             string     `json:"id"`
	CredentialID   *string    `json:"credentialId"`
	CredentialName string     `json:"credentialName,omitempty"`
	Type           string     `json:"ruleType"`
	Threshold      Threshold  `json:"threshold"`
	CooldownSec    int        `json:"cooldownSec"`
	QuietHours     QuietHours `json:"quietHours"`
	Enabled        bool       `json:"enabled"`
}

// ChannelDelivery is one channel result inside a history row.
type ChannelDelivery struct {
	ID     string `json:"id,omitempty"`
	Name   string `json:"name,omitempty"`
	Type   string `json:"type"`
	Status string `json:"status"`
	Error  string `json:"error,omitempty"`
}

// HistoryEntry is one alert delivery record.
type HistoryEntry struct {
	ID             int64             `json:"id"`
	RuleID         string            `json:"ruleId"`
	CredentialID   string            `json:"credentialId"`
	CredentialName string            `json:"credentialName,omitempty"`
	RuleType       string            `json:"ruleType,omitempty"`
	MetricID       string            `json:"metricId"`
	CycleKey       string            `json:"cycleKey"`
	Severity       Severity          `json:"severity"`
	Message        string            `json:"message"`
	Channels       []ChannelDelivery `json:"channels"`
	Status         string            `json:"status"`
	FiredAt        int64             `json:"firedAt"`
}

// ValidationError marks a user-supplied channel/rule field problem. The API
// maps it to HTTP 400.
type ValidationError struct{ Message string }

func (e *ValidationError) Error() string { return e.Message }

func invalid(format string, args ...any) error {
	return &ValidationError{Message: fmt.Sprintf(format, args...)}
}

// IsValidationError reports whether err is a user input problem.
func IsValidationError(err error) bool {
	var target *ValidationError
	return errors.As(err, &target)
}

// ErrNotFound is returned when a channel or rule ID does not exist.
var ErrNotFound = errors.New("alert resource not found")

// Per-workspace alert resource quotas. Member+ users cannot create unbounded
// channels/rules that would fan out into delivery storms.
const (
	MaxChannelsPerWorkspace = 20
	MaxRulesPerWorkspace    = 50
)

// LimitError reports a per-workspace alert quota violation (mapped to 409).
type LimitError struct {
	Resource string
	Limit    int
}

func (e *LimitError) Error() string {
	return fmt.Sprintf("workspace has reached the limit of %d alert %s", e.Limit, e.Resource)
}

// IsLimitError reports whether err is a per-workspace quota violation.
func IsLimitError(err error) bool {
	var target *LimitError
	return errors.As(err, &target)
}

// ErrDeliveryRateLimited is returned when a workspace exhausts its alert
// delivery budget for the current minute (mapped to 429 with Retry-After).
var ErrDeliveryRateLimited = errors.New("alert delivery rate limit exceeded; try again later")

// normalizeChannelConfig validates one channel's configuration and returns a
// canonical copy. It never includes the config in error messages.
func normalizeChannelConfig(channelType string, raw map[string]any) (map[string]any, error) {
	return normalizeChannelConfigWithPolicy(channelType, raw, false)
}

func normalizeChannelConfigWithPolicy(channelType string, raw map[string]any, allowPrivate bool) (map[string]any, error) {
	if !IsValidChannelType(channelType) {
		return nil, invalid("unknown channel type %q", channelType)
	}
	if raw == nil {
		raw = map[string]any{}
	}
	config := make(map[string]any, len(raw))
	for key, value := range raw {
		config[key] = value
	}

	requireString := func(key string) (string, error) {
		value := configString(config, key)
		if value == "" {
			return "", invalid("%s is required", key)
		}
		config[key] = value
		return value, nil
	}
	optionalString := func(key string) string {
		value := configString(config, key)
		if value == "" {
			delete(config, key)
		} else {
			config[key] = value
		}
		return value
	}
	webhookURL := func(key string) (string, error) {
		value, err := requireString(key)
		if err != nil {
			return "", err
		}
		normalized, err := validateWebhookURL(value, allowPrivate)
		if err != nil {
			return "", invalid("%s %s", key, err.Error())
		}
		config[key] = normalized
		return normalized, nil
	}

	switch channelType {
	case ChannelFeishu, ChannelDingTalk:
		if _, err := webhookURL("webhookUrl"); err != nil {
			return nil, err
		}
		optionalString("secret")
	case ChannelWeCom, ChannelSlack, ChannelDiscord:
		if _, err := webhookURL("webhookUrl"); err != nil {
			return nil, err
		}
	case ChannelTelegram:
		if _, err := requireString("botToken"); err != nil {
			return nil, err
		}
		if _, err := requireString("chatId"); err != nil {
			return nil, err
		}
	case ChannelBark:
		value, err := requireString("url")
		if err != nil {
			return nil, err
		}
		if !strings.Contains(value, "://") {
			value = "https://" + value
		}
		normalized, err := validateWebhookURL(value, allowPrivate)
		if err != nil {
			return nil, invalid("url %s", err.Error())
		}
		config["url"] = normalized
		level := strings.ToLower(configString(config, "level"))
		switch level {
		case "", "timesensitive":
			config["level"] = "timeSensitive"
		case "active", "passive", "critical":
			config["level"] = level
		default:
			return nil, invalid("level must be timeSensitive, active, passive or critical")
		}
		optionalString("group")
	case ChannelWebhook:
		if _, err := webhookURL("url"); err != nil {
			return nil, err
		}
		optionalString("secret")
		if headers, ok := config["headers"]; ok && headers != nil {
			normalized, err := normalizeHeaders(headers)
			if err != nil {
				return nil, err
			}
			config["headers"] = normalized
		}
	case ChannelSMTP:
		host, err := requireString("host")
		if err != nil {
			return nil, err
		}
		if err := netguard.ValidateHostLiteral(host, allowPrivate); err != nil {
			return nil, invalid("host %s", err.Error())
		}
		port := configInt(config, "port")
		if port == 0 {
			port = 587
		}
		if port < 1 || port > 65535 {
			return nil, invalid("port must be between 1 and 65535")
		}
		config["port"] = port
		if _, err := requireString("from"); err != nil {
			return nil, err
		}
		if _, ok := config["to"]; !ok {
			return nil, invalid("to is required")
		}
		recipients, err := normalizeRecipients(config["to"])
		if err != nil {
			return nil, err
		}
		config["to"] = recipients
		optionalString("username")
		optionalString("password")
		mode := strings.ToLower(configString(config, "tls"))
		switch mode {
		case "", "starttls":
			config["tls"] = "starttls"
		case "tls", "ssl":
			config["tls"] = "tls"
		case "none":
			config["tls"] = "none"
		default:
			return nil, invalid("tls must be starttls, tls or none")
		}
	}
	return config, nil
}

func normalizeHeaders(raw any) (map[string]string, error) {
	headers := map[string]string{}
	switch value := raw.(type) {
	case map[string]string:
		for key, item := range value {
			headers[strings.TrimSpace(key)] = strings.TrimSpace(item)
		}
	case map[string]any:
		for key, item := range value {
			text, ok := item.(string)
			if !ok {
				return nil, invalid("header %q must be a string", key)
			}
			headers[strings.TrimSpace(key)] = strings.TrimSpace(text)
		}
	default:
		return nil, invalid("headers must be an object of strings")
	}
	for key := range headers {
		if key == "" {
			delete(headers, key)
		}
	}
	return headers, nil
}

func normalizeRecipients(raw any) ([]string, error) {
	var values []string
	switch value := raw.(type) {
	case string:
		for _, part := range strings.Split(value, ",") {
			if trimmed := strings.TrimSpace(part); trimmed != "" {
				values = append(values, trimmed)
			}
		}
	case []string:
		for _, part := range value {
			if trimmed := strings.TrimSpace(part); trimmed != "" {
				values = append(values, trimmed)
			}
		}
	case []any:
		for _, part := range value {
			text, ok := part.(string)
			if !ok {
				return nil, invalid("to must contain email addresses")
			}
			if trimmed := strings.TrimSpace(text); trimmed != "" {
				values = append(values, trimmed)
			}
		}
	default:
		return nil, invalid("to must be an email address or an array of addresses")
	}
	if len(values) == 0 {
		return nil, invalid("to is required")
	}
	for _, address := range values {
		if !strings.Contains(address, "@") {
			return nil, invalid("to contains an invalid email address")
		}
	}
	return values, nil
}

func normalizedRecipients(raw any) []string {
	values, _ := normalizeRecipients(raw)
	return values
}

func validateWebhookURL(raw string, allowPrivate bool) (string, error) {
	parsed, err := netguard.ValidateURL(raw, allowPrivate)
	if err != nil {
		return "", err
	}
	if parsed.User != nil {
		return "", errors.New("must not contain credentials")
	}
	return parsed.String(), nil
}

func configString(config map[string]any, key string) string {
	value, ok := config[key]
	if !ok {
		return ""
	}
	switch typed := value.(type) {
	case string:
		return strings.TrimSpace(typed)
	case json.Number:
		return typed.String()
	case float64:
		return strconv.FormatFloat(typed, 'f', -1, 64)
	case int:
		return strconv.Itoa(typed)
	default:
		return ""
	}
}

func configInt(config map[string]any, key string) int {
	switch typed := config[key].(type) {
	case float64:
		return int(typed)
	case int:
		return typed
	case json.Number:
		value, _ := typed.Int64()
		return int(value)
	case string:
		value, _ := strconv.Atoi(strings.TrimSpace(typed))
		return value
	default:
		return 0
	}
}

// normalizeThreshold applies per-type defaults and validates ranges.
func normalizeThreshold(ruleType string, raw Threshold) (Threshold, error) {
	threshold := raw
	switch ruleType {
	case RuleQuotaPercent:
		if threshold.Warning == nil {
			value := DefaultWarningPercent
			threshold.Warning = &value
		}
		if threshold.Critical == nil {
			value := DefaultCriticalPercent
			threshold.Critical = &value
		}
		if *threshold.Warning < 0 || *threshold.Warning > 100 {
			return threshold, invalid("warning must be between 0 and 100")
		}
		if *threshold.Critical < 0 || *threshold.Critical > 100 {
			return threshold, invalid("critical must be between 0 and 100")
		}
		if *threshold.Warning >= *threshold.Critical {
			return threshold, invalid("warning must be lower than critical")
		}
		for metricID, override := range threshold.MetricOverrides {
			if strings.TrimSpace(metricID) == "" {
				return threshold, invalid("metricOverrides keys must not be empty")
			}
			if override.Warning != nil && (*override.Warning < 0 || *override.Warning > 100) {
				return threshold, invalid("metricOverrides.%s.warning must be between 0 and 100", metricID)
			}
			if override.Critical != nil && (*override.Critical < 0 || *override.Critical > 100) {
				return threshold, invalid("metricOverrides.%s.critical must be between 0 and 100", metricID)
			}
			effectiveWarning := *threshold.Warning
			if override.Warning != nil {
				effectiveWarning = *override.Warning
			}
			effectiveCritical := *threshold.Critical
			if override.Critical != nil {
				effectiveCritical = *override.Critical
			}
			if effectiveWarning >= effectiveCritical {
				return threshold, invalid("metricOverrides.%s warning must be lower than critical", metricID)
			}
		}
	case RuleBalanceBelow:
		if threshold.MinBalance == nil && threshold.ETADays == nil {
			days := 3
			threshold.ETADays = &days
		}
		if threshold.MinBalance != nil && *threshold.MinBalance < 0 {
			return threshold, invalid("minBalance must not be negative")
		}
		if threshold.ETADays != nil && (*threshold.ETADays < 0 || *threshold.ETADays > 365) {
			return threshold, invalid("etaDays must be between 0 and 365")
		}
		currency := strings.ToUpper(strings.TrimSpace(threshold.Currency))
		if currency != "" {
			if len(currency) != 3 {
				return threshold, invalid("currency must be a three-letter code")
			}
			threshold.Currency = currency
		}
	case RuleResetWarning:
		if threshold.MinutesBefore == nil {
			value := 60
			threshold.MinutesBefore = &value
		}
		if *threshold.MinutesBefore < 1 || *threshold.MinutesBefore > 24*60 {
			return threshold, invalid("minutesBefore must be between 1 and 1440")
		}
		if threshold.MinPercent == nil {
			value := DefaultWarningPercent
			threshold.MinPercent = &value
		}
		if *threshold.MinPercent < 0 || *threshold.MinPercent > 100 {
			return threshold, invalid("minPercent must be between 0 and 100")
		}
	case RulePlanExpiry:
		if threshold.WarningDays == nil {
			value := 3
			threshold.WarningDays = &value
		}
		if threshold.CriticalHours == nil {
			value := 24
			threshold.CriticalHours = &value
		}
		if *threshold.WarningDays < 0 || *threshold.WarningDays > 365 {
			return threshold, invalid("warningDays must be between 0 and 365")
		}
		if *threshold.CriticalHours < 0 || *threshold.CriticalHours > 24*365 {
			return threshold, invalid("criticalHours must be between 0 and 8760")
		}
		if *threshold.CriticalHours > *threshold.WarningDays*24 {
			return threshold, invalid("criticalHours must not exceed warningDays")
		}
	case RuleAuthFailed:
		threshold = Threshold{}
	case RuleRateLimitStreak:
		if threshold.Streak == nil {
			value := 3
			threshold.Streak = &value
		}
		if *threshold.Streak < 1 || *threshold.Streak > 20 {
			return threshold, invalid("streak must be between 1 and 20")
		}
	default:
		return threshold, invalid("unknown rule type %q", ruleType)
	}
	return threshold, nil
}

func normalizeQuietHours(raw *QuietHours) (QuietHours, error) {
	if raw == nil {
		return DefaultQuietHours(), nil
	}
	quiet := *raw
	if quiet.Start == "" {
		quiet.Start = DefaultQuietStart
	}
	if quiet.End == "" {
		quiet.End = DefaultQuietEnd
	}
	if quiet.AllowCritical == nil {
		allow := true
		quiet.AllowCritical = &allow
	}
	if _, err := parseClock(quiet.Start); err != nil {
		return quiet, invalid("quietHours.start must be HH:MM")
	}
	if _, err := parseClock(quiet.End); err != nil {
		return quiet, invalid("quietHours.end must be HH:MM")
	}
	return quiet, nil
}

func parseClock(value string) (int, error) {
	parts := strings.Split(strings.TrimSpace(value), ":")
	if len(parts) != 2 {
		return 0, errors.New("invalid clock")
	}
	hour, err := strconv.Atoi(parts[0])
	if err != nil {
		return 0, err
	}
	minute, err := strconv.Atoi(parts[1])
	if err != nil {
		return 0, err
	}
	if hour < 0 || hour > 23 || minute < 0 || minute > 59 {
		return 0, errors.New("invalid clock")
	}
	return hour*60 + minute, nil
}

// quietActive reports whether now (evaluated in loc) falls inside the
// configured window. The window may wrap midnight (23:00 → 08:00).
func quietActive(quiet QuietHours, now time.Time, loc *time.Location) bool {
	if !quiet.Enabled {
		return false
	}
	start, err := parseClock(quiet.Start)
	if err != nil {
		return false
	}
	end, err := parseClock(quiet.End)
	if err != nil || start == end {
		return false
	}
	if loc == nil {
		loc = time.Local
	}
	localNow := now.In(loc)
	current := localNow.Hour()*60 + localNow.Minute()
	if start < end {
		return current >= start && current < end
	}
	return current >= start || current < end
}

// channelTarget builds the short display string shown in the channel list.
func channelTarget(channelType string, config map[string]any) string {
	switch channelType {
	case ChannelTelegram:
		return "chat " + configString(config, "chatId")
	case ChannelSMTP:
		recipients := normalizedRecipients(config["to"])
		host := configString(config, "host")
		port := configInt(config, "port")
		target := host
		if port > 0 {
			target = fmt.Sprintf("%s:%d", host, port)
		}
		if len(recipients) > 0 {
			return target + " → " + strings.Join(recipients, ", ")
		}
		return target
	case ChannelBark:
		return maskURL(configString(config, "url"))
	default:
		value := configString(config, "webhookUrl")
		if value == "" {
			value = configString(config, "url")
		}
		return maskURL(value)
	}
}

// maskURL keeps the origin and hides path/query secrets.
func maskURL(raw string) string {
	if strings.TrimSpace(raw) == "" {
		return ""
	}
	parsed, err := url.Parse(raw)
	if err != nil || parsed.Host == "" {
		return "••••••"
	}
	return parsed.Scheme + "://" + parsed.Host + "/…"
}

// redactChannelConfig returns a copy safe to send to the browser. URL values
// are shortened, secret values replaced, and non-secret fields preserved.
func redactChannelConfig(channelType string, config map[string]any) map[string]any {
	redacted := make(map[string]any, len(config))
	for key, value := range config {
		lower := strings.ToLower(key)
		switch {
		case key == "headers":
			if headers, err := normalizeHeaders(value); err == nil {
				masked := make(map[string]string, len(headers))
				for name := range headers {
					masked[name] = "••••••"
				}
				redacted[key] = masked
			}
		case strings.Contains(lower, "url"):
			text, _ := value.(string)
			redacted[key] = maskURL(text)
		case strings.Contains(lower, "token"), strings.Contains(lower, "secret"),
			strings.Contains(lower, "password"), strings.Contains(lower, "key"):
			if text, _ := value.(string); text != "" {
				redacted[key] = "••••••"
			} else {
				redacted[key] = ""
			}
		default:
			redacted[key] = value
		}
	}
	return redacted
}
