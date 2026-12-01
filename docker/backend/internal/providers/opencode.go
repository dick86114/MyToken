package providers

import (
	"context"
	"encoding/json"
	"errors"
	"time"

	"github.com/mytoken/server/internal/model"
)

const openCodeDefaultBaseURL = "https://opencode.ai/console"

// OpenCodeProvider reads the Console Go subscription status.
type OpenCodeProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewOpenCode(dependencies Dependencies) *OpenCodeProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, openCodeDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = openCodeDefaultBaseURL
	}
	return &OpenCodeProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *OpenCodeProvider) ID() string { return "opencode" }

type openCodeStatus struct {
	SubscriberUserID             string          `json:"subscriberUserId"`
	Product                      string          `json:"product"`
	RenewalProduct               string          `json:"renewalProduct"`
	CancelAtPeriodEnd            flexBool        `json:"cancelAtPeriodEnd"`
	RenewalPending               *flexBool       `json:"renewalPending"`
	RenewalAuthorizationRequired *flexBool       `json:"renewalAuthorizationRequired"`
	RenewalRetryAt               string          `json:"renewalRetryAt"`
	RenewalStopReason            string          `json:"renewalStopReason"`
	Access                       *openCodeAccess `json:"access"`
}

type openCodeAccess struct {
	StartsAt string          `json:"startsAt"`
	EndsAt   string          `json:"endsAt"`
	Meters   *openCodeMeters `json:"meters"`
}

type openCodeMeters struct {
	FiveHour *openCodeMeter `json:"fiveHour"`
	Week     *openCodeMeter `json:"week"`
	Month    *openCodeMeter `json:"month"`
}

type openCodeMeter struct {
	StartsAt        string    `json:"startsAt"`
	ResetsAt        string    `json:"resetsAt"`
	LimitMicroCents flexFloat `json:"limitMicroCents"`
	UsedMicroCents  flexFloat `json:"usedMicroCents"`
}

func (p *OpenCodeProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "opencode", "bearerAPIKey"); err != nil {
		return model.Snapshot{}, err
	}
	if _, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream); err != nil {
		return model.Snapshot{}, err
	}
	payload, err := doRequest(ctx, p.dependencies, "GET", joinURL(p.baseURL, "/api/go/status"), map[string]string{
		"Authorization": "Bearer " + secret,
		"Accept":        "application/json",
	}, nil, DefaultRequestTimeout)
	if err != nil {
		return model.Snapshot{}, err
	}
	var status openCodeStatus
	if err := json.Unmarshal(payload, &status); err != nil {
		return model.Snapshot{}, errors.New("OpenCode: invalid status response")
	}
	if status.Access == nil || status.Access.Meters == nil ||
		status.Access.Meters.FiveHour == nil || status.Access.Meters.Week == nil || status.Access.Meters.Month == nil ||
		(status.Product != "go" && status.Product != "go-plus") {
		return model.Snapshot{}, errors.New("OpenCode: no valid Go subscription")
	}

	metrics := []model.NormalizedUsageMetric{
		openCodeMetric("fiveHour", "5 小时", status.Access.Meters.FiveHour),
		openCodeMetric("weekly", "周", status.Access.Meters.Week),
		openCodeMetric("monthly", "月", status.Access.Meters.Month),
	}
	planName := "OpenCode Go"
	if status.Product == "go-plus" {
		planName = "OpenCode Go Plus"
	}
	billingMode := "自动续费"
	if status.CancelAtPeriodEnd.Bool() {
		billingMode = "取消续订"
	}
	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      planName,
		StatusText:    openCodeStatusText(status),
		BillingMode:   billingMode,
		AllowedModels: []string{},
		Metrics:       metrics,
	}
	if end := parseISOTime(status.Access.EndsAt); end != nil {
		snapshot.SubscriptionEndAt = end
	}
	snapshot.HealthStatus = healthFromMetrics(metrics)
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func openCodeMetric(id, label string, meter *openCodeMeter) model.NormalizedUsageMetric {
	used := maxFloat(0, meter.UsedMicroCents.Float()/100_000_000)
	limit := maxFloat(0, meter.LimitMicroCents.Float()/100_000_000)
	return model.NormalizedUsageMetric{
		ID:          id,
		Label:       label,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: percentOf(used, limit),
		Currency:    "$",
		ResetAt:     parseISOTime(meter.ResetsAt),
	}
}

func openCodeStatusText(status openCodeStatus) string {
	if status.RenewalPending != nil && status.RenewalPending.Bool() {
		return "续费处理中"
	}
	if status.RenewalAuthorizationRequired != nil && status.RenewalAuthorizationRequired.Bool() {
		return "需要重新授权支付"
	}
	if status.CancelAtPeriodEnd.Bool() {
		return "将在当前周期结束后到期"
	}
	return "正常续费"
}
