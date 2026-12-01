package providers

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const (
	// DefaultRequestTimeout is the HTTP timeout from spec §3.1 for every
	// provider request except CommandCode subscriptions.
	DefaultRequestTimeout = 15 * time.Second
	// CommandCodeSubscriptionsTimeout mirrors the macOS /subscriptions timeout.
	CommandCodeSubscriptionsTimeout = 30 * time.Second
	maxResponseBytes                = 8 << 20
)

// Dependencies injects the HTTP client and endpoint overrides used by tests and
// self-hosted deployments. The zero value is production-safe.
type Dependencies struct {
	HTTPClient *http.Client
	// BaseURL overrides the provider default origin. Metadata baseURL still wins
	// for GLM and newAPI because those providers are user-hosted.
	BaseURL string
	// AllowPrivateUpstream permits loopback/private baseURL values. The Docker
	// service enables it with MYTOKEN_ALLOW_PRIVATE_UPSTREAM for LAN New API.
	AllowPrivateUpstream bool
}

var defaultHTTPClient = func() *http.Client {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	return &http.Client{
		Transport: transport,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			// Provider APIs do not need redirects; refusing them also blocks
			// redirect-based SSRF pivots.
			return http.ErrUseLastResponse
		},
	}
}()

func (d Dependencies) client() *http.Client {
	if d.HTTPClient != nil {
		return d.HTTPClient
	}
	return defaultHTTPClient
}

// doRequest performs one upstream request and normalizes every failure. The
// returned body is capped at 8 MiB. Messages never contain the credential.
func doRequest(
	ctx context.Context,
	dependencies Dependencies,
	method, target string,
	headers map[string]string,
	body []byte,
	timeout time.Duration,
) ([]byte, error) {
	if timeout <= 0 {
		timeout = DefaultRequestTimeout
	}
	requestCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	var reader io.Reader
	if body != nil {
		reader = bytes.NewReader(body)
	}
	request, err := http.NewRequestWithContext(requestCtx, method, target, reader)
	if err != nil {
		return nil, model.Unavailable(0, "could not build upstream request")
	}
	for key, value := range headers {
		if strings.EqualFold(key, "Host") {
			request.Host = value
			continue
		}
		request.Header.Set(key, value)
	}

	response, err := dependencies.client().Do(request)
	if err != nil {
		// A stopped scheduler cancels the parent context; propagate that instead
		// of mislabeling shutdown as a provider outage.
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, model.Unavailable(0, "upstream request failed")
	}
	defer response.Body.Close()

	payload, err := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes+1))
	if err != nil {
		return nil, model.Unavailable(response.StatusCode, "could not read upstream response")
	}
	if len(payload) > maxResponseBytes {
		return nil, model.Unavailable(response.StatusCode, "upstream response is too large")
	}
	if response.StatusCode < 200 || response.StatusCode > 299 {
		return nil, mapHTTPStatus(response.StatusCode, response.Header)
	}
	return payload, nil
}

// mapHTTPStatus implements the locked 401/403, 429, 5xx taxonomy.
func mapHTTPStatus(statusCode int, header http.Header) error {
	switch {
	case statusCode == http.StatusUnauthorized || statusCode == http.StatusForbidden:
		return &model.ProviderError{
			Kind:       model.ErrorUnauthorized,
			StatusCode: statusCode,
			Message:    "upstream rejected the credential",
		}
	case statusCode == http.StatusTooManyRequests:
		return model.RateLimited(parseRetryAfter(header.Get("Retry-After"), time.Now()), "upstream rate limited")
	case statusCode >= 500 && statusCode <= 599:
		return model.Unavailable(statusCode, "upstream unavailable")
	default:
		return fmt.Errorf("upstream returned HTTP %d", statusCode)
	}
}

// parseRetryAfter accepts delta-seconds or an HTTP-date. A missing/invalid value
// returns zero so the scheduler can fall back to exponential backoff.
func parseRetryAfter(value string, now time.Time) time.Duration {
	value = strings.TrimSpace(value)
	if value == "" {
		return 0
	}
	if seconds, err := strconv.Atoi(value); err == nil {
		if seconds <= 0 {
			return 0
		}
		return time.Duration(seconds) * time.Second
	}
	if parsed, err := http.ParseTime(value); err == nil {
		remaining := parsed.Sub(now)
		if remaining <= 0 {
			return 0
		}
		return remaining
	}
	return 0
}

// resolveBaseURL validates an optional user-supplied base URL and normalizes it
// for path joining. Private hosts require the explicit opt-in.
func resolveBaseURL(raw, fallback string, allowPrivate bool) (string, error) {
	value := strings.TrimSpace(raw)
	if value == "" {
		value = fallback
	}
	parsed, err := url.Parse(value)
	if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		return "", errors.New("baseURL must be an absolute http(s) URL")
	}
	if parsed.User != nil {
		return "", errors.New("baseURL must not contain credentials")
	}
	if !allowPrivate && isPrivateHostname(parsed.Hostname()) {
		return "", errors.New("baseURL points to a private address; enable MYTOKEN_ALLOW_PRIVATE_UPSTREAM to allow it")
	}
	parsed.RawQuery = ""
	parsed.Fragment = ""
	parsed.Path = strings.TrimRight(parsed.Path, "/")
	if parsed.Path == "/api" {
		parsed.Path = ""
	}
	return strings.TrimRight(parsed.String(), "/"), nil
}

func isPrivateHostname(hostname string) bool {
	host := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(hostname), "."))
	if host == "" {
		return true
	}
	if host == "localhost" || strings.HasSuffix(host, ".localhost") || strings.HasSuffix(host, ".local") {
		return true
	}
	if ip := net.ParseIP(host); ip != nil {
		return ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
			ip.IsLinkLocalMulticast() || ip.IsUnspecified() || ip.IsMulticast()
	}
	// Single-label hosts are Docker/LAN service names.
	return !strings.Contains(host, ".")
}

func joinURL(base, path string) string {
	base = strings.TrimRight(base, "/")
	path = strings.TrimLeft(path, "/")
	if path == "" {
		return base
	}
	return base + "/" + path
}

func withQuery(target string, values url.Values) string {
	parsed, err := url.Parse(target)
	if err != nil {
		return target
	}
	parsed.RawQuery = values.Encode()
	return parsed.String()
}

// flexible numbers accept JSON numbers and numeric strings, including values
// like "1,234.5" or "42%" returned by vendor dashboards.
type flexFloat float64

func (f *flexFloat) UnmarshalJSON(data []byte) error {
	value, ok := parseFlexibleNumber(string(data))
	if !ok {
		return fmt.Errorf("invalid number %s", strings.TrimSpace(string(data)))
	}
	*f = flexFloat(value)
	return nil
}

func (f flexFloat) Float() float64 { return float64(f) }

type flexInt int64

func (f *flexInt) UnmarshalJSON(data []byte) error {
	value, ok := parseFlexibleNumber(string(data))
	if !ok {
		return fmt.Errorf("invalid integer %s", strings.TrimSpace(string(data)))
	}
	*f = flexInt(int64(value))
	return nil
}

func (f flexInt) Int() int64 { return int64(f) }

type flexBool bool

func (f *flexBool) UnmarshalJSON(data []byte) error {
	raw := strings.TrimSpace(string(data))
	switch strings.ToLower(strings.Trim(raw, `"`)) {
	case "true", "1", "yes":
		*f = true
	case "false", "0", "no", "null", "":
		*f = false
	default:
		return fmt.Errorf("invalid boolean %s", raw)
	}
	return nil
}

func (f flexBool) Bool() bool { return bool(f) }

func parseFlexibleNumber(raw string) (float64, bool) {
	value := strings.TrimSpace(raw)
	if value == "" || value == "null" {
		return 0, false
	}
	value = strings.Trim(value, `"`)
	value = strings.ReplaceAll(value, ",", "")
	value = strings.TrimSpace(strings.TrimSuffix(strings.TrimSpace(value), "%"))
	if value == "" {
		return 0, false
	}
	parsed, err := strconv.ParseFloat(value, 64)
	if err != nil {
		return 0, false
	}
	return parsed, true
}

func decodeAny(data []byte) (any, error) {
	decoder := json.NewDecoder(bytes.NewReader(data))
	decoder.UseNumber()
	var value any
	if err := decoder.Decode(&value); err != nil {
		return nil, err
	}
	return value, nil
}

func asObject(value any) map[string]any {
	if object, ok := value.(map[string]any); ok {
		return object
	}
	return nil
}

func asArray(value any) []any {
	if array, ok := value.([]any); ok {
		return array
	}
	return nil
}

func anyNumber(value any) (float64, bool) {
	switch typed := value.(type) {
	case json.Number:
		parsed, err := typed.Float64()
		return parsed, err == nil
	case float64:
		return typed, true
	case int:
		return float64(typed), true
	case int64:
		return float64(typed), true
	case string:
		return parseFlexibleNumber(typed)
	default:
		return 0, false
	}
}

func anyString(value any) (string, bool) {
	if text, ok := value.(string); ok {
		return text, true
	}
	return "", false
}

func anyBool(value any) (bool, bool) {
	switch typed := value.(type) {
	case bool:
		return typed, true
	case string:
		switch strings.ToLower(strings.TrimSpace(typed)) {
		case "true":
			return true, true
		case "false":
			return false, true
		}
	case json.Number:
		parsed, err := typed.Float64()
		if err == nil {
			return parsed != 0, true
		}
	}
	return false, false
}

func numberField(object map[string]any, keys ...string) (float64, bool) {
	for _, key := range keys {
		if value, ok := anyNumber(object[key]); ok {
			return value, true
		}
	}
	return 0, false
}

func stringField(object map[string]any, keys ...string) (string, bool) {
	for _, key := range keys {
		if value, ok := anyString(object[key]); ok && value != "" {
			return value, true
		}
	}
	return "", false
}

func boolField(object map[string]any, keys ...string) (bool, bool) {
	for _, key := range keys {
		if value, ok := anyBool(object[key]); ok {
			return value, true
		}
	}
	return false, false
}

func objectField(object map[string]any, keys ...string) map[string]any {
	for _, key := range keys {
		if value := asObject(object[key]); value != nil {
			return value
		}
	}
	return nil
}

func arrayField(object map[string]any, keys ...string) []any {
	for _, key := range keys {
		if value := asArray(object[key]); value != nil {
			return value
		}
	}
	return nil
}

// unwrapData follows the common {"data": {...}} / {"result": {...}} envelope.
func unwrapData(root map[string]any) map[string]any {
	if data := objectField(root, "data"); data != nil {
		return data
	}
	if result := objectField(root, "result"); result != nil {
		return result
	}
	return root
}

func parseISOTime(value string) *int64 {
	value = strings.TrimSpace(value)
	if value == "" {
		return nil
	}
	for _, layout := range []string{time.RFC3339Nano, time.RFC3339} {
		if parsed, err := time.Parse(layout, value); err == nil {
			seconds := parsed.Unix()
			return &seconds
		}
	}
	// Personal plan dates occasionally use a naive UTC timestamp.
	if parsed, err := time.ParseInLocation("2006-01-02 15:04:05", value, time.UTC); err == nil {
		seconds := parsed.Unix()
		return &seconds
	}
	return nil
}

func parseFlexibleTime(value string) *int64 {
	value = strings.TrimSpace(value)
	if value == "" {
		return nil
	}
	if number, ok := parseFlexibleNumber(value); ok {
		seconds := int64(number)
		if number >= 1_000_000_000_000 || number <= -1_000_000_000_000 {
			seconds = int64(number / 1000)
		}
		return &seconds
	}
	return parseISOTime(value)
}

func millisToUnix(value float64) *int64 {
	if value <= 0 {
		return nil
	}
	seconds := int64(value / 1000)
	return &seconds
}

func secondsToUnix(value float64) *int64 {
	if value <= 0 {
		return nil
	}
	seconds := int64(value)
	return &seconds
}

func floatPointer(value float64) *float64 { return &value }
func int64Pointer(value int64) *int64     { return &value }

func percentOf(used, limit float64) *float64 {
	if limit <= 0 {
		return nil
	}
	value := used / limit * 100
	return &value
}

func usedQuotaMetric(
	id, label string,
	used, limit float64,
	currency string,
	resetAt *int64,
) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:          id,
		Label:       label,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: percentOf(used, limit),
		Currency:    currency,
		ResetAt:     resetAt,
	}
}

func percentMetric(
	id, label string,
	percent float64,
	currency string,
	resetAt *int64,
) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:          id,
		Label:       label,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: floatPointer(percent),
		Currency:    currency,
		ResetAt:     resetAt,
	}
}

func balanceMetric(id, label string, balance float64, currency string) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:           id,
		Label:        label,
		Semantic:     model.SemanticBalance,
		BalanceValue: floatPointer(balance),
		Currency:     currency,
	}
}

func valueMetric(id, label string, value float64, currency string) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:       id,
		Label:    label,
		Semantic: model.SemanticValue,
		Value:    floatPointer(value),
		Currency: currency,
	}
}

func statusMetric(id, label string, value float64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:       id,
		Label:    label,
		Semantic: model.SemanticStatus,
		Value:    floatPointer(value),
	}
}

func healthForBalance(balance float64, threshold *float64, available bool) model.HealthStatus {
	switch {
	case !available:
		return model.HealthCritical
	case balance <= 0:
		return model.HealthCritical
	case threshold != nil && *threshold > 0 && balance < *threshold:
		return model.HealthWarning
	default:
		return model.HealthNormal
	}
}

func healthFromMetrics(metrics []model.NormalizedUsageMetric) model.HealthStatus {
	worst := model.HealthNormal
	for _, metric := range metrics {
		if metric.Semantic != model.SemanticUsedQuota || metric.UsedPercent == nil {
			continue
		}
		health := model.HealthForUsedPercent(*metric.UsedPercent)
		if healthSeverity(health) > healthSeverity(worst) {
			worst = health
		}
	}
	return worst
}

func healthSeverity(status model.HealthStatus) int {
	switch status {
	case model.HealthCritical:
		return 2
	case model.HealthWarning:
		return 1
	default:
		return 0
	}
}

func worseHealth(a, b model.HealthStatus) model.HealthStatus {
	if healthSeverity(b) > healthSeverity(a) {
		return b
	}
	return a
}

func finalizeSnapshot(snapshot *model.Snapshot, now time.Time) {
	snapshot.FetchedAt = now.Unix()
	snapshot.Normalize()
	if snapshot.Kind == "" {
		snapshot.Kind = model.KindPeriodic
	}
	if !snapshot.HealthStatus.Valid() {
		snapshot.HealthStatus = healthFromMetrics(snapshot.Metrics)
	}
}

func requireCredentialKind(credential model.Credential, providerID string, kinds ...string) error {
	if credential.ProviderID != providerID {
		return model.InvalidCredential("credential does not belong to provider " + providerID)
	}
	for _, kind := range kinds {
		if credential.CredentialKind == kind {
			return nil
		}
	}
	return model.InvalidCredential("unsupported credential kind for " + providerID)
}
