package providers

import (
	"context"
	"errors"
	"net/url"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const glmDefaultBaseURL = "https://api.z.ai"

// GLMProvider ports the five-endpoint Coding Plan reader.
type GLMProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewGLM(dependencies Dependencies) *GLMProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, glmDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = glmDefaultBaseURL
	}
	return &GLMProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *GLMProvider) ID() string { return "glm" }

func (p *GLMProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "glm", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	baseURL, err := resolveBaseURL(metadata.BaseURL, firstNonEmpty(p.dependencies.BaseURL, glmDefaultBaseURL), p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, model.InvalidCredential(err.Error())
	}
	headers := map[string]string{
		"Authorization":   secret,
		"Content-Type":    "application/json",
		"Accept-Language": "en-US,en",
	}

	windowQuery := url.Values{}
	windowQuery.Set("startTime", glmTimestamp(now.Add(-24*time.Hour)))
	windowQuery.Set("endTime", glmTimestamp(glmWindowEnd(now)))
	activityQuery := url.Values{}
	activityQuery.Set("startTime", glmTimestamp(glmActivityStart(now)))
	activityQuery.Set("endTime", glmTimestamp(glmActivityEnd(now)))
	activityQuery.Set("type", "1")

	quotaPayload, err := glmRequest(ctx, p.dependencies, withQuery(joinURL(baseURL, "/api/monitor/usage/quota/limit"), nil), headers)
	if err != nil {
		return model.Snapshot{}, err
	}
	modelPayload, err := glmRequest(ctx, p.dependencies, withQuery(joinURL(baseURL, "/api/monitor/usage/model-usage"), windowQuery), headers)
	if err != nil {
		return model.Snapshot{}, err
	}

	quotaRoot, err := glmObject(quotaPayload)
	if err != nil {
		return model.Snapshot{}, err
	}
	modelRoot, err := glmObject(modelPayload)
	if err != nil {
		return model.Snapshot{}, err
	}

	activityRoot := map[string]any(nil)
	if payload, err := glmRequest(ctx, p.dependencies, withQuery(joinURL(baseURL, "/api/monitor/credit-usage/activity"), activityQuery), headers); err == nil {
		activityRoot, _ = glmObject(payload)
	}
	allowedModels := []string{}
	if payload, err := glmRequest(ctx, p.dependencies, withQuery(joinURL(baseURL, "/api/coding/paas/v4/models"), nil), headers); err == nil {
		allowedModels = glmAllowedModels(payload)
	}
	// Reset cards have no Docker DTO field; the endpoint is still queried so the
	// adapter matches the Swift request set and tolerates its failure.
	_, _ = glmRequest(ctx, p.dependencies, withQuery(joinURL(baseURL, "/api/biz/customer-package-reset/list"), url.Values{"targetType": {"PERSONAL"}}), headers)

	fiveHour, weekly, zcode := glmQuotaMetrics(quotaRoot)
	metrics := make([]model.NormalizedUsageMetric, 0, 9)
	if fiveHour != nil {
		metrics = append(metrics, *fiveHour)
	}
	if weekly != nil {
		metrics = append(metrics, *weekly)
	}
	if modelCall := glmModelCallMetric(modelRoot); modelCall != nil {
		metrics = append(metrics, *modelCall)
	}
	if zcode != nil {
		metrics = append(metrics, *zcode)
	}
	metrics = append(metrics, glmActivityMetrics(activityRoot)...)
	if len(metrics) == 0 {
		return model.Snapshot{}, errors.New("glm: response has no usable metrics")
	}

	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      "Coding Plan",
		AllowedModels: allowedModels,
		Metrics:       metrics,
	}
	snapshot.HealthStatus = healthFromMetrics(metrics)
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func glmRequest(ctx context.Context, dependencies Dependencies, target string, headers map[string]string) ([]byte, error) {
	return doRequest(ctx, dependencies, "GET", target, headers, nil, DefaultRequestTimeout)
}

func glmObject(payload []byte) (map[string]any, error) {
	value, err := decodeAny(payload)
	if err != nil {
		return nil, errors.New("glm: invalid JSON response")
	}
	object := asObject(value)
	if object == nil {
		return nil, errors.New("glm: response is not an object")
	}
	return object, nil
}

func glmQuotaMetrics(root map[string]any) (*model.NormalizedUsageMetric, *model.NormalizedUsageMetric, *model.NormalizedUsageMetric) {
	data := objectField(root, "data")
	limits := arrayField(data, "limits")
	if limits == nil {
		limits = arrayField(root, "limits")
	}
	var fiveHour, weekly, zcode *model.NormalizedUsageMetric
	for _, item := range limits {
		limit := asObject(item)
		if limit == nil {
			continue
		}
		percentage, ok := numberField(limit, "percentage")
		if !ok {
			continue
		}
		limitType := strings.ToUpper(strings.TrimSpace(stringOr(limit, "type", "quota")))
		unitValue, _ := numberField(limit, "unit")
		unit := int(unitValue)
		resetAt := millisToUnix(numberOrZero(limit, "nextResetTime"))

		switch {
		case (limitType == "TOKENS_LIMIT" || limitType == "CREDIT_LIMIT") && unit == 3:
			if fiveHour == nil {
				metric := percentMetric("five-hour", "5 小时用量", percentage, "", resetAt)
				fiveHour = &metric
			}
		case (limitType == "TOKENS_LIMIT" || limitType == "CREDIT_LIMIT") && unit == 6:
			if weekly == nil {
				metric := percentMetric("weekly", "每周用量", percentage, "", resetAt)
				weekly = &metric
			}
		case limitType == "TIME_LIMIT":
			used, ok := numberField(limit, "currentValue")
			if !ok {
				used = percentage
			}
			limitValue, ok := numberField(limit, "usage")
			if !ok || limitValue <= 0 {
				limitValue = 100
			}
			percent := percentOf(used, limitValue)
			if percent == nil {
				continue
			}
			metric := model.NormalizedUsageMetric{
				ID:          "zcode-mcp",
				Label:       "MCP 调用量",
				Semantic:    model.SemanticUsedQuota,
				UsedPercent: percent,
				ResetAt:     resetAt,
			}
			zcode = &metric
		}
	}
	return fiveHour, weekly, zcode
}

func glmModelCallMetric(root map[string]any) *model.NormalizedUsageMetric {
	data := objectField(root, "data")
	totalUsage := objectField(data, "totalUsage")
	count, ok := numberField(totalUsage, "totalModelCallCount")
	if !ok {
		return nil
	}
	metric := valueMetric("model-calls", "模型调用量", count, "")
	return &metric
}

func glmActivityMetrics(root map[string]any) []model.NormalizedUsageMetric {
	if root == nil {
		return nil
	}
	data := objectField(root, "data")
	summary := objectField(data, "summary")
	if summary == nil {
		return nil
	}
	fields := []struct {
		key   string
		id    string
		label string
	}{
		{key: "totalTokens", id: "activity-total-tokens", label: "累计 Token 数"},
		{key: "peakDailyTokens", id: "activity-peak-tokens", label: "峰值 Token 数"},
		{key: "totalUsageDurationMs", id: "activity-usage-duration", label: "累计使用时长"},
		{key: "currentStreakDays", id: "activity-current-streak", label: "当前连续天数"},
		{key: "longestStreakDays", id: "activity-longest-streak", label: "最长连续天数"},
	}
	metrics := make([]model.NormalizedUsageMetric, 0, len(fields))
	for _, field := range fields {
		value, ok := numberField(summary, field.key)
		if !ok {
			continue
		}
		metrics = append(metrics, valueMetric(field.id, field.label, value, ""))
	}
	return metrics
}

func glmAllowedModels(payload []byte) []string {
	value, err := decodeAny(payload)
	if err != nil {
		return nil
	}
	root := asObject(value)
	items := arrayField(root, "data")
	if items == nil {
		items = asArray(value)
	}
	models := make([]string, 0, len(items))
	for _, item := range items {
		object := asObject(item)
		if object == nil {
			continue
		}
		if id, ok := stringField(object, "id"); ok {
			models = append(models, id)
		}
	}
	return models
}

func glmTimestamp(value time.Time) string {
	return value.Format("2006-01-02 15:04:05")
}

func glmWindowEnd(now time.Time) time.Time {
	return time.Date(now.Year(), now.Month(), now.Day(), now.Hour(), 59, 59, 0, now.Location())
}

func glmActivityStart(now time.Time) time.Time {
	startOfDay := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location())
	return startOfDay.AddDate(-1, 0, 0)
}

func glmActivityEnd(now time.Time) time.Time {
	startOfDay := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, now.Location())
	return startOfDay.AddDate(0, 0, 1).Add(-time.Second)
}

func stringOr(object map[string]any, key, fallback string) string {
	if value, ok := stringField(object, key); ok {
		return value
	}
	return fallback
}

func numberOrZero(object map[string]any, key string) float64 {
	value, _ := numberField(object, key)
	return value
}
