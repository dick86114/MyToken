package providers

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const commandCodeDefaultBaseURL = "https://api.commandcode.ai"

// CommandCodeProvider reads the whoami/billing/usage endpoints.
type CommandCodeProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewCommandCode(dependencies Dependencies) *CommandCodeProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, commandCodeDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = commandCodeDefaultBaseURL
	}
	return &CommandCodeProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *CommandCodeProvider) ID() string { return "commandCode" }

type commandCodeWhoami struct {
	User *struct {
		ID       string `json:"id"`
		UserName string `json:"userName"`
	} `json:"user"`
	Org *struct {
		ID    string `json:"id"`
		Login string `json:"login"`
	} `json:"org"`
}

type commandCodeCreditsResponse struct {
	Credits      *commandCodeCredits      `json:"credits"`
	WindowLimits *commandCodeWindowLimits `json:"windowLimits"`
}

type commandCodeCredits struct {
	PlanID           string     `json:"planId"`
	MonthlyCredits   *flexFloat `json:"monthlyCredits"`
	PurchasedCredits *flexFloat `json:"purchasedCredits"`
	FreeCredits      *flexFloat `json:"freeCredits"`
}

type commandCodeWindowLimits struct {
	// Limited 表示账号受窗口约束而非「正在限流」，仅保留解码，不参与窗口指标过滤。
	Limited  *flexBool               `json:"limited"`
	FiveHour *commandCodeUsageWindow `json:"fiveHour"`
	Weekly   *commandCodeUsageWindow `json:"weekly"`
}

type commandCodeUsageWindow struct {
	Used    *flexFloat `json:"used"`
	Cap     *flexFloat `json:"cap"`
	ResetAt *flexFloat `json:"resetAt"`
}

type commandCodeSubscriptionResponse struct {
	Data *commandCodeSubscription `json:"data"`
}

type commandCodeSubscription struct {
	PlanID             string `json:"planId"`
	Status             string `json:"status"`
	CurrentPeriodStart string `json:"currentPeriodStart"`
	CurrentPeriodEnd   string `json:"currentPeriodEnd"`
}

type commandCodeUsageSummary struct {
	TotalCost  *flexFloat `json:"totalCost"`
	TotalCount *flexInt   `json:"totalCount"`
}

type commandCodeModelsResponse struct {
	Data []struct {
		ID string `json:"id"`
	} `json:"data"`
}

type commandCodePlanInfo struct {
	name           string
	monthlyCredits *float64
}

func newCommandCodePlanInfo(planID string) commandCodePlanInfo {
	switch planID {
	case "individual-go":
		return commandCodePlanInfo{name: "Go", monthlyCredits: floatPointer(10)}
	case "individual-goat":
		return commandCodePlanInfo{name: "GOAT", monthlyCredits: floatPointer(70)}
	case "individual-pro":
		return commandCodePlanInfo{name: "Pro", monthlyCredits: floatPointer(30)}
	case "individual-pro-v1":
		return commandCodePlanInfo{name: "Pro", monthlyCredits: floatPointer(80)}
	case "individual-provider":
		return commandCodePlanInfo{name: "Provider", monthlyCredits: floatPointer(15)}
	case "individual-max":
		return commandCodePlanInfo{name: "Max", monthlyCredits: floatPointer(150)}
	case "individual-ultra":
		return commandCodePlanInfo{name: "Ultra", monthlyCredits: floatPointer(300)}
	case "teams-pro":
		return commandCodePlanInfo{name: "Teams Pro", monthlyCredits: floatPointer(40)}
	case "":
		return commandCodePlanInfo{}
	default:
		return commandCodePlanInfo{name: planID}
	}
}

func (p *CommandCodeProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "commandCode", "bearerAPIKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}

	whoamiQuery := url.Values{}
	whoamiQuery.Set("limits", "1")
	var whoami commandCodeWhoami
	if err := p.getJSON(ctx, "/alpha/whoami", whoamiQuery, secret, DefaultRequestTimeout, &whoami); err != nil {
		return model.Snapshot{}, err
	}
	orgID := ""
	if whoami.Org != nil {
		orgID = strings.TrimSpace(whoami.Org.ID)
	}

	orgQuery := url.Values{}
	if orgID != "" {
		orgQuery.Set("orgId", orgID)
	}
	var creditsResponse commandCodeCreditsResponse
	if err := p.getJSON(ctx, "/alpha/billing/credits", orgQuery, secret, DefaultRequestTimeout, &creditsResponse); err != nil {
		return model.Snapshot{}, err
	}
	if creditsResponse.Credits == nil {
		return model.Snapshot{}, errors.New("Command Code: credits response is empty")
	}

	var subscriptionResponse commandCodeSubscriptionResponse
	if err := p.getJSON(ctx, "/alpha/billing/subscriptions", orgQuery, secret, CommandCodeSubscriptionsTimeout, &subscriptionResponse); err != nil {
		return model.Snapshot{}, err
	}
	subscription := subscriptionResponse.Data
	periodStart := ""
	periodEnd := ""
	status := ""
	planID := creditsResponse.Credits.PlanID
	if subscription != nil {
		periodStart = subscription.CurrentPeriodStart
		periodEnd = subscription.CurrentPeriodEnd
		status = subscription.Status
		if subscription.PlanID != "" {
			planID = subscription.PlanID
		}
	}

	summaryQuery := url.Values{}
	if orgID != "" {
		summaryQuery.Set("orgId", orgID)
	}
	if periodStart != "" {
		summaryQuery.Set("since", periodStart)
	}
	var summary commandCodeUsageSummary
	if err := p.getJSON(ctx, "/alpha/usage/summary", summaryQuery, secret, DefaultRequestTimeout, &summary); err != nil {
		return model.Snapshot{}, err
	}

	allowedModels := p.fetchModels(ctx, secret)

	credits := creditsResponse.Credits
	monthlyRemaining := maxFloat(0, floatPointerValue(credits.MonthlyCredits))
	purchasedRemaining := maxFloat(0, floatPointerValue(credits.PurchasedCredits))
	freeRemaining := maxFloat(0, floatPointerValue(credits.FreeCredits))
	totalRemaining := monthlyRemaining + purchasedRemaining + freeRemaining
	totalSpent := maxFloat(0, floatPointerValue(summary.TotalCost))
	plan := newCommandCodePlanInfo(planID)
	isActivePlan := status == "active" || status == "trialing"

	totalPool := totalSpent + totalRemaining
	if isActivePlan && plan.monthlyCredits != nil {
		totalPool = maxFloat(*plan.monthlyCredits, monthlyRemaining) + purchasedRemaining + freeRemaining
	}
	totalUsed := maxFloat(0, totalPool-totalRemaining)

	progress := model.NormalizedUsageMetric{
		ID:          "credit-progress",
		Label:       "月",
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: percentOf(totalUsed, totalPool),
		Currency:    "$",
		ResetAt:     parseISOTime(periodEnd),
	}
	metrics := []model.NormalizedUsageMetric{
		progress,
		valueMetric("credit-balance", "剩余额度", totalRemaining, "$"),
		valueMetric("monthly-remaining", "月度剩余", monthlyRemaining, "$"),
		valueMetric("purchased-remaining", "购买剩余", purchasedRemaining, "$"),
		valueMetric("free-remaining", "赠送剩余", freeRemaining, "$"),
		valueMetric("period-spent", "本周期消费", totalSpent, "$"),
		valueMetric("request-count", "累计请求", intPointerValue(summary.TotalCount), ""),
	}
	metrics = append(metrics, commandCodeWindowMetrics(creditsResponse.WindowLimits)...)

	balanceHealth := healthForBalance(totalRemaining, metadata.BalanceWarningThreshold, true)
	health := worseHealth(balanceHealth, healthFromMetrics(metrics))

	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      plan.name,
		StatusText:    commandCodeStatusText(status),
		BillingMode:   status,
		AllowedModels: allowedModels,
		Metrics:       metrics,
		HealthStatus:  health,
	}
	if end := parseISOTime(periodEnd); end != nil {
		snapshot.SubscriptionEndAt = end
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *CommandCodeProvider) getJSON(
	ctx context.Context,
	path string,
	query url.Values,
	secret string,
	timeout time.Duration,
	output any,
) error {
	payload, err := doRequest(ctx, p.dependencies, "GET", withQuery(joinURL(p.baseURL, path), query), map[string]string{
		"Authorization": "Bearer " + secret,
		"Accept":        "application/json",
	}, nil, timeout)
	if err != nil {
		return err
	}
	var envelope struct {
		Success *flexBool `json:"success"`
	}
	if err := json.Unmarshal(payload, &envelope); err == nil && envelope.Success != nil && !envelope.Success.Bool() {
		return errors.New("Command Code: request returned failure")
	}
	if err := json.Unmarshal(payload, output); err != nil {
		return errors.New("Command Code: invalid JSON response")
	}
	return nil
}

func (p *CommandCodeProvider) fetchModels(ctx context.Context, secret string) []string {
	var response commandCodeModelsResponse
	if err := p.getJSON(ctx, "/provider/v1/models", nil, secret, DefaultRequestTimeout, &response); err != nil {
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

// commandCodeWindowMetrics 只要接口返回有效的滚动窗口就输出 5 小时/周指标。
// windowLimits.limited 表示账号受窗口约束而非「正在限流」：
// 真实响应在用量为 0% 时也返回 limited: true 与两份窗口，
// 且不限流/占位响应也可能携带窗口字段；窗口是否适用由 cap > 0 判定。
func commandCodeWindowMetrics(limits *commandCodeWindowLimits) []model.NormalizedUsageMetric {
	if limits == nil {
		return nil
	}
	metrics := make([]model.NormalizedUsageMetric, 0, 2)
	for _, window := range []struct {
		id    string
		label string
		data  *commandCodeUsageWindow
	}{
		{id: "five-hour", label: "5 小时", data: limits.FiveHour},
		{id: "weekly", label: "周", data: limits.Weekly},
	} {
		if window.data == nil {
			continue
		}
		capValue := floatPointerValue(window.data.Cap)
		if !(capValue > 0) {
			continue
		}
		used := maxFloat(0, floatPointerValue(window.data.Used))
		limit := maxFloat(0, capValue)
		metrics = append(metrics, model.NormalizedUsageMetric{
			ID:          window.id,
			Label:       window.label,
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: percentOf(used, limit),
			Currency:    "$",
			ResetAt:     commandCodeMillis(window.data.ResetAt),
		})
	}
	return metrics
}

func commandCodeMillis(value *flexFloat) *int64 {
	if value == nil {
		return nil
	}
	return millisToUnix(value.Float())
}

func commandCodeStatusText(status string) string {
	switch status {
	case "active":
		return "有效"
	case "trialing":
		return "试用中"
	case "past_due":
		return "逾期"
	case "canceled", "cancelled":
		return "已取消"
	default:
		return status
	}
}

func maxFloat(left, right float64) float64 {
	if left > right {
		return left
	}
	return right
}
