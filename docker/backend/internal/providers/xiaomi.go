package providers

import (
	"context"
	"errors"
	"net/url"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const (
	xiaomiDefaultOfficialBaseURL  = "https://api.xiaomimimo.com/v1"
	xiaomiDefaultTokenPlanBaseURL = "https://token-plan-cn.xiaomimimo.com/v1"
	xiaomiUsageEarliestDate       = "2026-09-01"
)

var xiaomiDefaultAllowedModels = []string{
	"mimo-v2.5-pro",
	"mimo-v2.5",
	"mimo-v2.5-asr",
	"mimo-v2.5-tts",
	"mimo-v2.5-tts-voicedesign",
	"mimo-v2.5-tts-voiceclone",
}

// XiaomiProvider supports both official key modes: sk- (API usage) and tp-
// (Token Plan). Web cookies are deliberately not supported.
type XiaomiProvider struct {
	dependencies  Dependencies
	officialBase  string
	tokenPlanBase string
}

func NewXiaomi(dependencies Dependencies) *XiaomiProvider {
	officialBase, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, xiaomiDefaultOfficialBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		officialBase = xiaomiDefaultOfficialBaseURL
	}
	tokenPlanBase, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, xiaomiDefaultTokenPlanBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		tokenPlanBase = xiaomiDefaultTokenPlanBaseURL
	}
	return &XiaomiProvider{
		dependencies:  dependencies,
		officialBase:  officialBase,
		tokenPlanBase: tokenPlanBase,
	}
}

func (p *XiaomiProvider) ID() string { return "xiaomi" }

func (p *XiaomiProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "xiaomi", "bearerAPIKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	key := strings.TrimSpace(secret)
	usageKind := metadata.UsageKind
	if usageKind == "" {
		usageKind = "api"
	}

	switch {
	case strings.HasPrefix(strings.ToLower(key), "sk-"):
		if usageKind != "api" {
			return model.Snapshot{}, model.InvalidCredential("小米 MiMo：API 按量请使用 sk- 开头的普通 API Key")
		}
		return p.fetchAPIUsage(ctx, credential, key, metadata, now)
	case strings.HasPrefix(strings.ToLower(key), "tp-"):
		if usageKind != "plan" {
			return model.Snapshot{}, model.InvalidCredential("小米 MiMo：Token Plan 请使用 tp- 开头的专用 API Key")
		}
		return p.fetchPlanUsage(ctx, credential, key, now)
	default:
		return model.Snapshot{}, model.InvalidCredential("小米 MiMo：请使用官方 API Key（API 按量 sk-，Token Plan tp-）")
	}
}

func (p *XiaomiProvider) requestJSON(ctx context.Context, target, secret string) (map[string]any, error) {
	payload, err := doRequest(ctx, p.dependencies, "GET", target, map[string]string{
		"Authorization":   "Bearer " + secret,
		"Accept":          "application/json, text/plain, */*",
		"Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
	}, nil, DefaultRequestTimeout)
	if err != nil {
		return nil, err
	}
	value, err := decodeAny(payload)
	if err != nil {
		return nil, errors.New("xiaomi: invalid JSON response")
	}
	object := asObject(value)
	if object == nil {
		return nil, errors.New("xiaomi: response is not an object")
	}
	return object, nil
}

func (p *XiaomiProvider) fetchAPIUsage(
	ctx context.Context,
	credential model.Credential,
	secret string,
	metadata credentialMetadata,
	now time.Time,
) (model.Snapshot, error) {
	usageURL := withQuery(joinURL(p.officialBase, "/platform/usage/daily"), func() url.Values {
		values := url.Values{}
		end := now.UTC().Format("2006-01-02")
		start := now.UTC().AddDate(0, 0, -30).Format("2006-01-02")
		if start < xiaomiUsageEarliestDate {
			start = xiaomiUsageEarliestDate
		}
		if start > end {
			start = end
		}
		values.Set("start_date", start)
		values.Set("end_date", end)
		return values
	}())

	balancePayload, err := p.requestJSON(ctx, joinURL(p.officialBase, "/platform/balance"), secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	usagePayload, err := p.requestJSON(ctx, usageURL, secret)
	if err != nil {
		return model.Snapshot{}, err
	}

	balanceRoot := unwrapData(balancePayload)
	balanceInfo := xiaomiFirstObject(balanceRoot, "balance_infos")
	if balanceInfo == nil {
		return model.Snapshot{}, errors.New("xiaomi: balance response is incomplete")
	}
	currency := strings.ToUpper(xiaomiFirstString(balanceInfo, "currency"))
	if currency == "" {
		currency = "CNY"
	}
	cash := xiaomiFirstNumber(balanceInfo, "cash_balance")
	gift := xiaomiFirstNumber(balanceInfo, "gift_balance")
	available, hasAvailable := xiaomiFirstNumberOK(balanceInfo, "total_available")
	if !hasAvailable {
		available = cash + gift + xiaomiFirstNumber(balanceInfo, "credit_available")
	}
	isAvailable, hasAvailability := boolField(balanceRoot, "is_available")
	if !hasAvailability {
		isAvailable = available > 0
	}
	health := healthForBalance(available, metadata.BalanceWarningThreshold, isAvailable)

	usageRoot := unwrapData(usagePayload)
	records := arrayField(usageRoot, "data")
	if records == nil {
		records = asArray(usagePayload["data"])
	}
	totalCost := 0.0
	totalTokens := 0.0
	inputMissTokens := 0.0
	outputTokens := 0.0
	cacheTokens := 0.0
	for _, value := range records {
		record := asObject(value)
		if record == nil {
			continue
		}
		totalCost += xiaomiFirstNumber(record, "consumed_amount")
		recordCache := xiaomiFirstNumber(record, "input_cache_hit_tokens")
		recordMiss := xiaomiFirstNumber(record, "input_cache_miss_tokens")
		recordOutput := xiaomiFirstNumber(record, "output_tokens")
		cacheTokens += recordCache
		inputMissTokens += recordMiss
		outputTokens += recordOutput
		components := recordCache + recordMiss + recordOutput
		totalTokens += maxFloat(xiaomiFirstNumber(record, "total_tokens"), components)
	}

	metrics := []model.NormalizedUsageMetric{
		balanceMetric("account-balance", "账户余额", available, currency),
		valueMetric("cash-balance", "现金余额", cash, currency),
		valueMetric("gift-balance", "赠送余额", gift, currency),
		valueMetric("total-consumption", "近 31 天消费", totalCost, currency),
		valueMetric("total-tokens", "近 31 天消耗", totalTokens, ""),
		valueMetric("input-tokens", "未命中缓存", inputMissTokens, ""),
		valueMetric("output-tokens", "输出", outputTokens, ""),
		valueMetric("cache-tokens", "命中缓存", cacheTokens, ""),
	}
	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      "API 按量",
		StatusText:    "可用",
		BillingMode:   "按量计费",
		AllowedModels: append([]string(nil), xiaomiDefaultAllowedModels...),
		Metrics:       metrics,
		HealthStatus:  health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *XiaomiProvider) fetchPlanUsage(
	ctx context.Context,
	credential model.Credential,
	secret string,
	now time.Time,
) (model.Snapshot, error) {
	payload, err := p.requestJSON(ctx, joinURL(p.tokenPlanBase, "/platform/token_plan"), secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	root := unwrapData(payload)
	quota := objectField(root, "quota")
	if quota == nil {
		return model.Snapshot{}, errors.New("xiaomi: token plan response is incomplete")
	}
	totalCredits := xiaomiFirstNumber(quota, "total_credits")
	usedCredits := xiaomiFirstNumber(quota, "used_credits")
	remainingCredits, hasRemaining := xiaomiFirstNumberOK(quota, "remaining_credits")
	if !hasRemaining {
		remainingCredits = maxFloat(0, totalCredits-usedCredits)
	}
	period := objectField(root, "period")
	periodEnd := parseFlexibleTime(xiaomiFirstString(period, "end_at", "endAt"))
	expired := periodEnd != nil && *periodEnd <= now.Unix()
	percent := percentOf(usedCredits, totalCredits)
	autoRenew, hasAutoRenew := boolField(root, "auto_renew", "autoRenew")
	billingMode := ""
	if hasAutoRenew {
		if autoRenew {
			billingMode = "自动续费"
		} else {
			billingMode = "手动续费"
		}
	}

	planTotal := model.NormalizedUsageMetric{
		ID:          "plan-total",
		Label:       "套餐总量",
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: percent,
		ResetAt:     periodEnd,
	}
	statusValue := 1.0
	if expired {
		statusValue = 0
	}
	metrics := []model.NormalizedUsageMetric{
		planTotal,
		statusMetric("plan-status", "订阅状态", statusValue),
	}
	health := model.HealthCritical
	if !expired {
		health = healthFromMetrics(metrics)
	}
	if remainingCredits <= 0 && totalCredits > 0 && !expired {
		health = model.HealthCritical
	}
	planCode := xiaomiFirstString(root, "plan_code", "planCode")
	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      xiaomiPlanName(planCode),
		StatusText:    map[bool]string{true: "已失效", false: "有效"}[expired],
		BillingMode:   billingMode,
		AllowedModels: append([]string(nil), xiaomiDefaultAllowedModels...),
		Metrics:       metrics,
		HealthStatus:  health,
	}
	if periodEnd != nil {
		snapshot.SubscriptionEndAt = periodEnd
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func xiaomiFirstObject(object map[string]any, key string) map[string]any {
	items := arrayField(object, key)
	if len(items) == 0 {
		return nil
	}
	return asObject(items[0])
}

func xiaomiFirstString(object map[string]any, keys ...string) string {
	value, _ := stringField(object, keys...)
	return value
}

func xiaomiFirstNumber(object map[string]any, keys ...string) float64 {
	value, _ := numberField(object, keys...)
	return value
}

func xiaomiFirstNumberOK(object map[string]any, keys ...string) (float64, bool) {
	return numberField(object, keys...)
}

func xiaomiPlanName(planCode string) string {
	if strings.TrimSpace(planCode) == "" {
		return "Token Plan"
	}
	normalized := strings.ToLower(planCode)
	for _, candidate := range []struct {
		suffix string
		label  string
	}{
		{suffix: "_year", label: " 年度套餐"},
		{suffix: "_month", label: " 月度套餐"},
		{suffix: "_week", label: " 周套餐"},
	} {
		if strings.HasSuffix(normalized, candidate.suffix) {
			base := strings.TrimSuffix(normalized, candidate.suffix)
			return capitalizeWords(strings.ReplaceAll(base, "_", " ")) + candidate.label
		}
	}
	return capitalizeWords(strings.ReplaceAll(planCode, "_", " "))
}

func capitalizeWords(value string) string {
	words := strings.Fields(value)
	for index, word := range words {
		if word == "" {
			continue
		}
		words[index] = strings.ToUpper(word[:1]) + word[1:]
	}
	return strings.Join(words, " ")
}
