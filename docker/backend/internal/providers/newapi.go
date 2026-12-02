package providers

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

// NewAPIProvider reads a self-hosted New API instance.
type NewAPIProvider struct {
	dependencies Dependencies
}

func NewNewAPI(dependencies Dependencies) *NewAPIProvider {
	return &NewAPIProvider{dependencies: dependencies}
}

func (p *NewAPIProvider) ID() string { return "newAPI" }

type newAPIEnvelope[T any] struct {
	Success *flexBool `json:"success"`
	Message string    `json:"message"`
	Data    T         `json:"data"`
}

type newAPIStatus struct {
	QuotaPerUnit               *flexFloat `json:"quota_per_unit"`
	QuotaDisplayType           string     `json:"quota_display_type"`
	USDExchangeRate            *flexFloat `json:"usd_exchange_rate"`
	CustomCurrencyExchangeRate *flexFloat `json:"custom_currency_exchange_rate"`
	CustomCurrencySymbol       string     `json:"custom_currency_symbol"`
}

type newAPIUser struct {
	Quota        *flexFloat `json:"quota"`
	UsedQuota    *flexFloat `json:"used_quota"`
	RequestCount *flexInt   `json:"request_count"`
	Group        string     `json:"group"`
}

type newAPITokenSummary struct {
	TokenUsed    *flexFloat `json:"token_used"`
	RequestCount *flexInt   `json:"count"`
	Quota        *flexFloat `json:"quota"`
}

type newAPIStat struct {
	Quota *flexFloat `json:"quota"`
	RPM   *flexInt   `json:"rpm"`
	TPM   *flexInt   `json:"tpm"`
}

type newAPIDisplayUnit struct {
	quotaPerUnit     float64
	exchangeRate     float64
	symbol           string
	displaysRawQuota bool
}

func newDisplayUnit(status *newAPIStatus) newAPIDisplayUnit {
	quotaPerUnit := 500000.0
	exchangeRate := 1.0
	symbol := "$"
	displaysRawQuota := false
	displayType := "USD"
	if status != nil {
		if status.QuotaPerUnit != nil && status.QuotaPerUnit.Float() > 0 {
			quotaPerUnit = status.QuotaPerUnit.Float()
		}
		displayType = strings.ToUpper(strings.TrimSpace(status.QuotaDisplayType))
		if displayType == "" {
			displayType = "USD"
		}
	}
	switch displayType {
	case "CNY":
		exchangeRate = 1
		if status != nil && status.USDExchangeRate != nil && status.USDExchangeRate.Float() > 0 {
			exchangeRate = status.USDExchangeRate.Float()
		}
		symbol = "¥"
	case "CUSTOM":
		exchangeRate = 1
		if status != nil && status.CustomCurrencyExchangeRate != nil && status.CustomCurrencyExchangeRate.Float() > 0 {
			exchangeRate = status.CustomCurrencyExchangeRate.Float()
		}
		symbol = "单位"
		if status != nil {
			if custom := strings.TrimSpace(status.CustomCurrencySymbol); custom != "" {
				symbol = custom
			}
		}
	case "TOKENS":
		exchangeRate = 1
		symbol = "额度"
		displaysRawQuota = true
	}
	return newAPIDisplayUnit{
		quotaPerUnit:     quotaPerUnit,
		exchangeRate:     exchangeRate,
		symbol:           symbol,
		displaysRawQuota: displaysRawQuota,
	}
}

func (u newAPIDisplayUnit) convert(raw float64) float64 {
	if u.displaysRawQuota {
		return raw
	}
	return raw / u.quotaPerUnit * u.exchangeRate
}

func (p *NewAPIProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "newAPI", "bearerAPIKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	if metadata.BaseURL == "" {
		return model.Snapshot{}, model.InvalidCredential("newAPI requires metadata.baseURL")
	}
	baseURL := metadata.BaseURL

	var statusEnvelope newAPIEnvelope[*newAPIStatus]
	if err := p.getJSON(ctx, joinURL(baseURL, "/api/status"), secret, metadata.UserIDRaw, &statusEnvelope); err != nil {
		return model.Snapshot{}, err
	}
	var userEnvelope newAPIEnvelope[*newAPIUser]
	if err := p.getJSON(ctx, joinURL(baseURL, "/api/user/self"), secret, metadata.UserIDRaw, &userEnvelope); err != nil {
		return model.Snapshot{}, err
	}
	if userEnvelope.Success != nil && !userEnvelope.Success.Bool() {
		return model.Snapshot{}, errors.New("newAPI: user endpoint returned failure")
	}
	user := userEnvelope.Data
	if user == nil || user.Quota == nil || user.UsedQuota == nil || user.RequestCount == nil {
		return model.Snapshot{}, errors.New("newAPI: user response is incomplete")
	}

	displayUnit := newDisplayUnit(statusEnvelope.Data)
	todayStart := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location())
	windows := []struct {
		start time.Time
		id    string
		label string
	}{
		{start: todayStart, id: "today", label: "今日"},
		{start: now.Add(-24 * time.Hour), id: "one-day", label: "近 24 小时"},
		{start: now.Add(-7 * 24 * time.Hour), id: "seven-day", label: "近 7 天"},
		{start: now.Add(-30 * 24 * time.Hour), id: "thirty-day", label: "近 30 天"},
	}
	type windowSummary struct {
		id      string
		label   string
		summary newAPITokenSummary
	}
	windowSummaries := make([]windowSummary, 0, len(windows))
	for _, window := range windows {
		start := restrictedStart(window.start, now)
		values := url.Values{}
		values.Set("start_timestamp", strconv.FormatInt(start.Unix(), 10))
		values.Set("end_timestamp", strconv.FormatInt(now.Unix(), 10))
		var envelope newAPIEnvelope[[]newAPITokenSummary]
		if err := p.getJSON(ctx, withQuery(joinURL(baseURL, "/api/data/self"), values), secret, metadata.UserIDRaw, &envelope); err != nil {
			return model.Snapshot{}, err
		}
		if envelope.Success != nil && !envelope.Success.Bool() {
			return model.Snapshot{}, errors.New("newAPI: data endpoint returned failure")
		}
		windowSummaries = append(windowSummaries, windowSummary{
			id:      window.id,
			label:   window.label,
			summary: aggregateTokenSummaries(envelope.Data),
		})
	}

	values := url.Values{}
	values.Set("start_timestamp", strconv.FormatInt(now.Add(-60*time.Second).Unix(), 10))
	values.Set("end_timestamp", strconv.FormatInt(now.Unix(), 10))
	values.Set("type", "2")
	var statEnvelope newAPIEnvelope[*newAPIStat]
	if err := p.getJSON(ctx, withQuery(joinURL(baseURL, "/api/log/self/stat"), values), secret, metadata.UserIDRaw, &statEnvelope); err != nil {
		return model.Snapshot{}, err
	}
	if statEnvelope.Success != nil && !statEnvelope.Success.Bool() {
		return model.Snapshot{}, errors.New("newAPI: stat endpoint returned failure")
	}
	stat := statEnvelope.Data
	if stat == nil {
		return model.Snapshot{}, errors.New("newAPI: stat response is empty")
	}

	used := displayUnit.convert(user.UsedQuota.Float())
	remainingRaw := user.Quota.Float()
	if remainingRaw < 0 {
		remainingRaw = 0
	}
	remaining := displayUnit.convert(remainingRaw)
	total := used + remaining
	threshold := (*float64)(nil)
	if metadata.BalanceWarningThreshold != nil {
		converted := displayUnit.convert(*metadata.BalanceWarningThreshold)
		threshold = &converted
	}
	health := healthForBalance(remaining, threshold, true)
	planName := "New API"
	if group := strings.TrimSpace(user.Group); group != "" {
		planName = "New API · " + group
	}

	metrics := []model.NormalizedUsageMetric{
		{
			ID:          "quota-progress",
			Label:       "账户额度",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: percentOf(used, total),
			Currency:    displayUnit.symbol,
		},
	}
	for _, window := range windowSummaries {
		metrics = append(metrics,
			valueMetric(window.id+"-token", window.label+" Token", floatPointerValue(window.summary.TokenUsed), ""),
		)
	}
	for _, window := range windowSummaries {
		metrics = append(metrics,
			valueMetric(
				window.id+"-token-cost",
				window.label+"消费",
				displayUnit.convert(floatPointerValue(window.summary.Quota)),
				displayUnit.symbol,
			),
		)
	}
	metrics = append(metrics,
		valueMetric("rpm", "近 60 秒 RPM", intPointerValue(stat.RPM), ""),
		valueMetric("tpm", "近 60 秒 TPM", intPointerValue(stat.TPM), ""),
		valueMetric("request-count", "账户累计请求", float64(user.RequestCount.Int()), ""),
	)

	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      planName,
		AllowedModels: []string{},
		Metrics:       metrics,
		HealthStatus:  health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *NewAPIProvider) getJSON(
	ctx context.Context,
	target, secret, userID string,
	output any,
) error {
	payload, err := doRequest(ctx, p.dependencies, "GET", target, map[string]string{
		"Authorization": "Bearer " + secret,
		"New-Api-User":  userID,
		"Accept":        "application/json",
	}, nil, DefaultRequestTimeout)
	if err != nil {
		return fmt.Errorf("newAPI %s: %w", endpointPath(target), err)
	}
	if err := json.Unmarshal(payload, output); err != nil {
		return fmt.Errorf("newAPI %s: invalid JSON response", endpointPath(target))
	}
	return nil
}

// endpointPath keeps upstream error messages actionable without echoing query
// parameters or the credential.
func endpointPath(target string) string {
	parsed, err := url.Parse(target)
	if err != nil || parsed.Path == "" {
		return "request"
	}
	return parsed.Path
}

func restrictedStart(start, now time.Time) time.Time {
	earliest := now.Add(-30 * 24 * time.Hour)
	if start.Before(earliest) {
		return earliest
	}
	return start
}

func aggregateTokenSummaries(items []newAPITokenSummary) newAPITokenSummary {
	var total newAPITokenSummary
	tokenUsed := 0.0
	requestCount := int64(0)
	quota := 0.0
	for _, item := range items {
		if item.TokenUsed != nil {
			tokenUsed += item.TokenUsed.Float()
		}
		if item.RequestCount != nil {
			requestCount += item.RequestCount.Int()
		}
		if item.Quota != nil {
			quota += item.Quota.Float()
		}
	}
	token := flexFloat(tokenUsed)
	count := flexInt(requestCount)
	quotaValue := flexFloat(quota)
	total.TokenUsed = &token
	total.RequestCount = &count
	total.Quota = &quotaValue
	return total
}

func floatPointerValue(value *flexFloat) float64 {
	if value == nil {
		return 0
	}
	return value.Float()
}

func intPointerValue(value *flexInt) float64 {
	if value == nil {
		return 0
	}
	return float64(value.Int())
}
