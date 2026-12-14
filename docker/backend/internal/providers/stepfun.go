package providers

import (
	"context"
	"encoding/json"
	"errors"
	"sort"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const (
	stepFunDefaultBaseURL             = "https://api.stepfun.com"
	stepFunInsufficientBalanceMessage = "阶跃星辰：账户余额不足，请充值"
	stepFunUnsubscribedMessage        = "阶跃星辰：当前 API Key 未订阅 Step Plan，请切换为按量计费"
	stepFunNoReadableQuotaMessage     = "阶跃星辰：Step Plan 暂无可读额度"
	stepFunDefaultPlanName            = "Step Plan"
)

// StepFunProvider reads the StepFun Open Platform account balance and Step Plan
// usage with one Step API Key. The credential metadata `usageKind` selects the
// billing mode: `api` (default) or `plan`.
type StepFunProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewStepFun(dependencies Dependencies) *StepFunProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, stepFunDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = stepFunDefaultBaseURL
	}
	return &StepFunProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *StepFunProvider) ID() string { return "stepfun" }

type stepFunAccountResponse struct {
	Type                string     `json:"type"`
	Balance             *flexFloat `json:"balance"`
	TotalCashBalance    *flexFloat `json:"total_cash_balance"`
	TotalVoucherBalance *flexFloat `json:"total_voucher_balance"`
}

type stepFunModelsResponse struct {
	Data []struct {
		ID string `json:"id"`
	} `json:"data"`
}

type stepFunPlanResponse struct {
	Plan  *stepFunPlan  `json:"plan"`
	Quota *stepFunQuota `json:"quota"`
}

type stepFunPlan struct {
	State        string               `json:"state"`
	Name         string               `json:"name"`
	Subscription *stepFunSubscription `json:"subscription"`
}

type stepFunSubscription struct {
	ID          string     `json:"id"`
	ExpiresAtMs *flexFloat `json:"expires_at_ms"`
}

type stepFunQuota struct {
	Allowed       *flexBool             `json:"allowed"`
	Reason        string                `json:"reason"`
	CreditBuckets []stepFunCreditBucket `json:"credit_buckets"`
}

type stepFunCreditBucket struct {
	Type        string     `json:"type"`
	Total       *flexFloat `json:"total"`
	Remaining   *flexFloat `json:"remaining"`
	ExpiresAtMs *flexFloat `json:"expires_at_ms"`
}

func (p *StepFunProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "stepfun", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	key := strings.TrimSpace(secret)
	if key == "" {
		return model.Snapshot{}, model.InvalidCredential("stepfun: API Key is required")
	}
	usageKind := metadata.UsageKind
	if usageKind == "" {
		usageKind = "api"
	}
	switch usageKind {
	case "plan":
		return p.fetchPlanUsage(ctx, key, now)
	case "api":
		return p.fetchAPIUsage(ctx, key, metadata, now)
	default:
		return model.Snapshot{}, model.InvalidCredential("stepfun usageKind must be api|plan")
	}
}

// fetchAPIUsage maps /v1/accounts into the DeepSeek-style balance card.
func (p *StepFunProvider) fetchAPIUsage(
	ctx context.Context,
	secret string,
	metadata credentialMetadata,
	now time.Time,
) (model.Snapshot, error) {
	payload, err := p.get(ctx, "/v1/accounts", secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	var account stepFunAccountResponse
	if err := json.Unmarshal(payload, &account); err != nil {
		return model.Snapshot{}, errors.New("stepfun: invalid account response")
	}
	if account.Balance == nil {
		return model.Snapshot{}, errors.New("stepfun: invalid account response")
	}

	allowedModels := p.fetchAllowedModels(ctx, secret)
	isPostpaid := strings.EqualFold(strings.TrimSpace(account.Type), "postpaid")
	balance := account.Balance.Float()
	isAvailable := isPostpaid || balance > 0
	health := model.HealthNormal
	if !isPostpaid {
		health = healthForBalance(balance, metadata.BalanceWarningThreshold, isAvailable)
	}
	statusText := ""
	if !isAvailable {
		statusText = "余额不足"
	}
	billingMode := "预付费"
	if isPostpaid {
		billingMode = "后付费"
	}
	availability := 0.0
	if isAvailable {
		availability = 1
	}

	metrics := []model.NormalizedUsageMetric{
		balanceMetric("balance", "余额", balance, "CNY"),
		valueMetric("toppedUpBalance", "充值余额", stepFunFloat(account.TotalCashBalance), "CNY"),
		valueMetric("grantedBalance", "赠金余额", stepFunFloat(account.TotalVoucherBalance), "CNY"),
		statusMetric("availability", "账户状态", availability),
	}
	snapshot := model.Snapshot{
		Kind:          model.KindBalance,
		PlanName:      "API 余额",
		StatusText:    statusText,
		BillingMode:   billingMode,
		AllowedModels: allowedModels,
		Metrics:       metrics,
		HealthStatus:  health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *StepFunProvider) fetchAllowedModels(ctx context.Context, secret string) []string {
	payload, err := p.get(ctx, "/v1/models", secret)
	if err != nil {
		return nil
	}
	var response stepFunModelsResponse
	if err := json.Unmarshal(payload, &response); err != nil {
		return nil
	}
	models := make([]string, 0, len(response.Data))
	for _, model := range response.Data {
		if id := strings.TrimSpace(model.ID); id != "" {
			models = append(models, id)
		}
	}
	return models
}

type stepFunProgressMetric struct {
	metric model.NormalizedUsageMetric
	expiry *int64
}

// fetchPlanUsage maps /step_plan/v1/usage into a periodic quota card.
func (p *StepFunProvider) fetchPlanUsage(
	ctx context.Context,
	secret string,
	now time.Time,
) (model.Snapshot, error) {
	payload, err := p.get(ctx, "/step_plan/v1/usage", secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	var response stepFunPlanResponse
	if err := json.Unmarshal(payload, &response); err != nil {
		return model.Snapshot{}, errors.New("stepfun: invalid plan response")
	}
	plan := response.Plan
	if plan == nil || !strings.EqualFold(strings.TrimSpace(plan.State), "known") || plan.Subscription == nil {
		return model.Snapshot{}, errors.New(stepFunUnsubscribedMessage)
	}

	var buckets []stepFunCreditBucket
	var allowed bool
	var reason string
	if response.Quota != nil {
		buckets = response.Quota.CreditBuckets
		allowed = response.Quota.Allowed != nil && response.Quota.Allowed.Bool()
		reason = strings.TrimSpace(response.Quota.Reason)
	}

	subscriptionEnd := stepFunUnixMillis(plan.Subscription.ExpiresAtMs)
	mainIndex := -1
	for index, bucket := range buckets {
		if strings.EqualFold(bucket.Type, "subscription") {
			mainIndex = index
			break
		}
	}
	if mainIndex < 0 {
		for index, bucket := range buckets {
			if stepFunFloat(bucket.Total) <= 0 && stepFunFloat(bucket.Remaining) <= 0 {
				continue
			}
			if mainIndex < 0 || stepFunBefore(stepFunUnixMillis(bucket.ExpiresAtMs), stepFunUnixMillis(buckets[mainIndex].ExpiresAtMs)) {
				mainIndex = index
			}
		}
	}
	if mainIndex < 0 {
		return model.Snapshot{}, errors.New(stepFunNoReadableQuotaMessage)
	}

	progress := make([]stepFunProgressMetric, 0, len(buckets))
	for index, bucket := range buckets {
		isMain := index == mainIndex
		total := stepFunFloat(bucket.Total)
		remaining := stepFunFloat(bucket.Remaining)
		if !isMain && total <= 0 && remaining <= 0 {
			continue
		}
		expiry := stepFunUnixMillis(bucket.ExpiresAtMs)
		if expiry == nil {
			expiry = subscriptionEnd
		}
		used := total - remaining
		if used < 0 {
			used = 0
		}
		id := "bonus-" + bucket.Type
		label := "加油包额度"
		if isMain {
			id = "plan-total"
			label = "本月额度"
		} else if bucket.Type == "" {
			id = "bonus-unknown"
		}
		progress = append(progress, stepFunProgressMetric{
			metric: usedQuotaMetric(id, label, used, total, "", expiry),
			expiry: expiry,
		})
	}
	sort.SliceStable(progress, func(i, j int) bool {
		return stepFunBefore(progress[i].expiry, progress[j].expiry)
	})

	metrics := make([]model.NormalizedUsageMetric, 0, len(progress)+1)
	for _, item := range progress {
		metrics = append(metrics, item.metric)
	}
	statusValue := 0.0
	if allowed {
		statusValue = 1
	}
	metrics = append(metrics, statusMetric("plan-status", "订阅状态", statusValue))

	statusText := ""
	if !allowed {
		statusText = reason
		if statusText == "" {
			statusText = "不可用"
		}
	}
	planName := strings.TrimSpace(plan.Name)
	if planName == "" {
		planName = stepFunDefaultPlanName
	}
	snapshot := model.Snapshot{
		Kind:              model.KindPeriodic,
		PlanName:          planName,
		StatusText:        statusText,
		BillingMode:       stepFunBillingMode(planName),
		SubscriptionEndAt: subscriptionEnd,
		AllowedModels:     []string{},
		Metrics:           metrics,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func stepFunBillingMode(planName string) string {
	switch {
	case strings.Contains(planName, "季付"):
		return "季付"
	case strings.Contains(planName, "年付"):
		return "年付"
	case strings.Contains(planName, "月付"):
		return "月付"
	default:
		return ""
	}
}

func stepFunUnixMillis(value *flexFloat) *int64 {
	if value == nil {
		return nil
	}
	return millisToUnix(value.Float())
}

func stepFunFloat(value *flexFloat) float64 {
	if value == nil {
		return 0
	}
	return value.Float()
}

func stepFunBefore(left, right *int64) bool {
	switch {
	case left == nil:
		return false
	case right == nil:
		return true
	default:
		return *left < *right
	}
}

// get performs one authenticated GET. doRequest normalizes 401/403, 429 and
// 5xx; StepFun's 402 means "insufficient balance", so translate that one status
// locally instead of changing the shared HTTP taxonomy.
func (p *StepFunProvider) get(ctx context.Context, path, secret string) ([]byte, error) {
	payload, err := doRequest(ctx, p.dependencies, "GET", joinURL(p.baseURL, path), map[string]string{
		"Authorization": "Bearer " + secret,
		"Accept":        "application/json",
	}, nil, DefaultRequestTimeout)
	if err != nil {
		if strings.Contains(err.Error(), "HTTP 402") {
			return nil, errors.New(stepFunInsufficientBalanceMessage)
		}
		return nil, err
	}
	return payload, nil
}
