package providers

import (
	"context"
	"encoding/json"
	"errors"
	"time"

	"github.com/mytoken/server/internal/model"
)

const routinDefaultBaseURL = "https://api.routin.ai"

// RoutinProvider reads https://api.routin.ai/plan/v1/usage.
type RoutinProvider struct {
	dependencies Dependencies
	endpoint     string
}

func NewRoutin(dependencies Dependencies) *RoutinProvider {
	endpoint, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, routinDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		endpoint = routinDefaultBaseURL
	}
	return &RoutinProvider{dependencies: dependencies, endpoint: endpoint}
}

func (p *RoutinProvider) ID() string { return "routin" }

type routinUsageResponse struct {
	SubscriptionID     string     `json:"subscriptionId"`
	PlanID             string     `json:"planId"`
	PlanName           string     `json:"planName"`
	Type               *flexInt   `json:"type"`
	Status             *flexInt   `json:"status"`
	StartAt            string     `json:"startAt"`
	EndAt              string     `json:"endAt"`
	DailyLimitUSD      *flexFloat `json:"dailyLimitUsd"`
	WeeklyLimitUSD     *flexFloat `json:"weeklyLimitUsd"`
	DailyUsedUSD       *flexFloat `json:"dailyUsedUsd"`
	WeeklyUsedUSD      *flexFloat `json:"weeklyUsedUsd"`
	DailyRemainingUSD  *flexFloat `json:"dailyRemainingUsd"`
	WeeklyRemainingUSD *flexFloat `json:"weeklyRemainingUsd"`
	DayWindowEndAt     string     `json:"dayWindowEndAt"`
	WeekWindowEndAt    string     `json:"weekWindowEndAt"`
	TotalTokens        *flexFloat `json:"totalTokens"`
	ConsumedTokens     *flexFloat `json:"consumedTokens"`
	RemainingTokens    *flexFloat `json:"remainingTokens"`
	AllowedModels      []string   `json:"allowedModels"`
}

func (p *RoutinProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "routin", "bearerAPIKey"); err != nil {
		return model.Snapshot{}, err
	}
	if _, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream); err != nil {
		return model.Snapshot{}, err
	}

	payload, err := doRequest(
		ctx,
		p.dependencies,
		"GET",
		joinURL(p.endpoint, "/plan/v1/usage"),
		map[string]string{
			"Authorization": "Bearer " + secret,
			"Accept":        "application/json",
		},
		nil,
		DefaultRequestTimeout,
	)
	if err != nil {
		return model.Snapshot{}, err
	}
	var response routinUsageResponse
	if err := json.Unmarshal(payload, &response); err != nil {
		return model.Snapshot{}, errors.New("routin: invalid response")
	}

	usageType := 0
	if response.Type != nil {
		usageType = int(response.Type.Int())
	}
	hasPeriodicLimit := positiveLimit(response.DailyLimitUSD) || positiveLimit(response.WeeklyLimitUSD)
	hasTokenLimit := positiveLimit(response.TotalTokens)

	var kind model.SnapshotKind
	switch {
	case hasTokenLimit && !hasPeriodicLimit:
		kind = model.KindTokenPack
	case hasPeriodicLimit && usageType == 1:
		kind = model.KindPeriodic
	case hasTokenLimit && hasPeriodicLimit && usageType != 1:
		kind = model.KindTokenPack
	case hasPeriodicLimit:
		kind = model.KindPeriodic
	default:
		return model.Snapshot{}, errors.New("routin: response has no usable limit")
	}

	metrics := make([]model.NormalizedUsageMetric, 0, 2)
	if kind == model.KindTokenPack {
		if metric := routinWindowMetric(
			"token",
			"Token",
			response.TotalTokens,
			response.ConsumedTokens,
			response.RemainingTokens,
			nil,
		); metric != nil {
			metric.Currency = ""
			metrics = append(metrics, *metric)
		}
	} else {
		if metric := routinWindowMetric(
			"fiveHour",
			"5 小时",
			response.DailyLimitUSD,
			response.DailyUsedUSD,
			response.DailyRemainingUSD,
			parseISOTime(response.DayWindowEndAt),
		); metric != nil {
			metrics = append(metrics, *metric)
		}
		if metric := routinWindowMetric(
			"weekly",
			"周",
			response.WeeklyLimitUSD,
			response.WeeklyUsedUSD,
			response.WeeklyRemainingUSD,
			parseISOTime(response.WeekWindowEndAt),
		); metric != nil {
			metrics = append(metrics, *metric)
		}
	}
	if len(metrics) == 0 {
		return model.Snapshot{}, errors.New("routin: response has no usable metrics")
	}

	snapshot := model.Snapshot{
		Kind:          kind,
		PlanName:      response.PlanName,
		AllowedModels: response.AllowedModels,
		Metrics:       metrics,
	}
	if end := parseISOTime(response.EndAt); end != nil {
		snapshot.SubscriptionEndAt = end
	}
	snapshot.HealthStatus = healthFromMetrics(metrics)
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func routinWindowMetric(
	id, label string,
	limit, used, remaining *flexFloat,
	resetAt *int64,
) *model.NormalizedUsageMetric {
	if !positiveLimit(limit) {
		return nil
	}
	limitValue := limit.Float()
	usedValue, ok := resolveUsed(limitValue, used, remaining)
	if !ok {
		return nil
	}
	metric := model.NormalizedUsageMetric{
		ID:          id,
		Label:       label,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: percentOf(usedValue, limitValue),
		Currency:    "USD",
		ResetAt:     resetAt,
	}
	return &metric
}

func resolveUsed(limit float64, used, remaining *flexFloat) (float64, bool) {
	if used != nil {
		return used.Float(), true
	}
	if remaining != nil {
		return limit - remaining.Float(), true
	}
	return 0, false
}

func positiveLimit(value *flexFloat) bool {
	return value != nil && value.Float() > 0
}

func firstNonEmpty(values ...string) string {
	for _, value := range values {
		if value != "" {
			return value
		}
	}
	return ""
}
