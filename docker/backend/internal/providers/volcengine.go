package providers

import (
	"context"
	"encoding/json"
	"errors"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const volcengineDefaultEndpoint = "https://ark.cn-beijing.volcengineapi.com/"

// VolcengineProvider signs and calls the Ark personal-plan OpenAPI.
type VolcengineProvider struct {
	dependencies Dependencies
	endpoint     string
	signer       VolcengineRequestSigner
}

func NewVolcengine(dependencies Dependencies) *VolcengineProvider {
	endpoint := firstNonEmpty(dependencies.BaseURL, volcengineDefaultEndpoint)
	if !strings.HasSuffix(endpoint, "/") {
		endpoint += "/"
	}
	return &VolcengineProvider{
		dependencies: dependencies,
		endpoint:     endpoint,
		signer:       VolcengineRequestSigner{Service: "ark", RequestType: "request"},
	}
}

func (p *VolcengineProvider) ID() string { return "volcengine" }

type volcengineUsageWindow struct {
	Quota         flexFloat `json:"Quota"`
	Used          flexFloat `json:"Used"`
	ResetTime     *flexInt  `json:"ResetTime"`
	SubscribeTime *flexInt  `json:"SubscribeTime"`
}

type volcengineQuotaItem struct {
	Level          string    `json:"Level"`
	Percent        flexFloat `json:"Percent"`
	ResetTimestamp *flexInt  `json:"ResetTimestamp"`
}

type volcengineUsageResult struct {
	AFPDaily    *volcengineUsageWindow `json:"AFPDaily"`
	AFPFiveHour *volcengineUsageWindow `json:"AFPFiveHour"`
	AFPMonthly  *volcengineUsageWindow `json:"AFPMonthly"`
	AFPWeekly   *volcengineUsageWindow `json:"AFPWeekly"`
	PlanType    string                 `json:"PlanType"`
	QuotaUsage  []volcengineQuotaItem  `json:"QuotaUsage"`
}

type volcengineUsageResponse struct {
	Result *volcengineUsageResult `json:"Result"`
}

type volcenginePersonalPlanResult struct {
	PlanType  string    `json:"PlanType"`
	Status    string    `json:"Status"`
	AutoRenew *flexBool `json:"AutoRenew"`
	StartTime string    `json:"StartTime"`
	EndTime   string    `json:"EndTime"`
}

type volcenginePersonalPlanResponse struct {
	Result *volcenginePersonalPlanResult `json:"Result"`
}

type volcenginePlanModel struct {
	ModelID string `json:"ModelID"`
}

type volcenginePlanModelResult struct {
	Datas []volcenginePlanModel `json:"Datas"`
}

type volcenginePlanModelResponse struct {
	Result *volcenginePlanModelResult `json:"Result"`
}

func (p *VolcengineProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "volcengine", "accessKeyPair"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	access := VolcengineCredential{
		AccessKeyID:     metadata.AccessKeyID,
		SecretAccessKey: secret,
		Region:          metadata.Region,
	}
	isCoding := metadata.PlanType == "coding"
	requestedPlan := "AgentPlan"
	if isCoding {
		requestedPlan = "CodingPlan"
	}

	planBody, _ := json.Marshal(map[string]string{"Plan": requestedPlan})
	planPayload, err := p.signedRequest(ctx, "GetPersonalPlan", planBody, access, now)
	if err != nil {
		return model.Snapshot{}, err
	}
	var planResponse volcenginePersonalPlanResponse
	if err := json.Unmarshal(planPayload, &planResponse); err != nil {
		return model.Snapshot{}, errors.New("volcengine: invalid personal plan response")
	}
	if planResponse.Result == nil {
		return model.Snapshot{}, errors.New("volcengine: personal plan was not found")
	}
	plan := planResponse.Result

	usageAction := "GetAFPUsage"
	modelAction := "ListArkAgentPlanModel"
	if isCoding {
		usageAction = "GetCodingPlanUsage"
		modelAction = "ListArkCodingPlanModel"
	}
	usagePayload, err := p.signedRequest(ctx, usageAction, []byte("{}"), access, now)
	if err != nil {
		return model.Snapshot{}, err
	}
	var usageResponse volcengineUsageResponse
	if err := json.Unmarshal(usagePayload, &usageResponse); err != nil {
		return model.Snapshot{}, errors.New("volcengine: invalid usage response")
	}
	if usageResponse.Result == nil {
		return model.Snapshot{}, errors.New("volcengine: usage response is empty")
	}
	result := usageResponse.Result

	modelPayload, err := p.signedRequest(ctx, modelAction, planBody, access, now)
	if err != nil {
		return model.Snapshot{}, err
	}
	var modelResponse volcenginePlanModelResponse
	_ = json.Unmarshal(modelPayload, &modelResponse)
	allowedModels := []string{}
	if modelResponse.Result != nil {
		for _, model := range modelResponse.Result.Datas {
			if id := strings.TrimSpace(model.ModelID); id != "" {
				allowedModels = append(allowedModels, id)
			}
		}
	}

	metrics := make([]model.NormalizedUsageMetric, 0, 3)
	for _, window := range []struct {
		id    string
		label string
		data  *volcengineUsageWindow
	}{
		{id: "fiveHour", label: "近 5 小时用量", data: result.AFPFiveHour},
		{id: "weekly", label: "近一周用量", data: result.AFPWeekly},
		{id: "monthly", label: "近一月用量", data: result.AFPMonthly},
	} {
		if window.data == nil || window.data.Quota.Float() <= 0 {
			continue
		}
		metrics = append(metrics, model.NormalizedUsageMetric{
			ID:          window.id,
			Label:       window.label,
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: percentOf(window.data.Used.Float(), window.data.Quota.Float()),
			ResetAt:     volcengineMillis(window.data.ResetTime),
		})
	}
	if len(metrics) == 0 && len(result.QuotaUsage) > 0 {
		for index, item := range result.QuotaUsage {
			id, label := volcengineCodingMetric(item.Level)
			if id == "" {
				id = "coding-" + strconv.Itoa(index)
				label = strings.TrimSpace(item.Level)
				if label == "" {
					label = "Coding Plan"
				}
			}
			metrics = append(metrics, model.NormalizedUsageMetric{
				ID:          id,
				Label:       label,
				Semantic:    model.SemanticUsedQuota,
				UsedPercent: floatPointer(item.Percent.Float()),
				ResetAt:     volcengineSeconds(item.ResetTimestamp),
			})
		}
	}
	if len(metrics) == 0 {
		return model.Snapshot{}, errors.New("volcengine: usage response has no quota windows")
	}

	configuredPlan := "Agent Plan"
	if isCoding {
		configuredPlan = "Coding Plan"
	}
	planName := configuredPlan
	switch {
	case plan.PlanType != "":
		planName = plan.PlanType + " Plan"
	case result.PlanType != "":
		planName = result.PlanType + " Plan"
	}
	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      planName,
		StatusText:    plan.Status,
		AllowedModels: allowedModels,
		Metrics:       metrics,
	}
	if plan.AutoRenew != nil {
		if plan.AutoRenew.Bool() {
			snapshot.BillingMode = "自动续费"
		} else {
			snapshot.BillingMode = "单次订阅"
		}
	}
	if end := parseFlexibleTime(plan.EndTime); end != nil {
		snapshot.SubscriptionEndAt = end
	}
	snapshot.HealthStatus = healthFromMetrics(metrics)
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *VolcengineProvider) signedRequest(
	ctx context.Context,
	action string,
	body []byte,
	credential VolcengineCredential,
	now time.Time,
) ([]byte, error) {
	target, err := url.Parse(p.endpoint)
	if err != nil {
		return nil, errors.New("volcengine: invalid endpoint")
	}
	query := target.Query()
	query.Set("Action", action)
	query.Set("Version", "2024-01-01")
	target.RawQuery = query.Encode()
	headers := p.signer.Sign(
		"POST",
		target,
		map[string]string{
			"Content-Type": "application/json",
			"Host":         target.Host,
		},
		body,
		credential,
		now,
	)
	return doRequest(ctx, p.dependencies, "POST", target.String(), headers, body, DefaultRequestTimeout)
}

func volcengineCodingMetric(level string) (string, string) {
	switch strings.ToLower(strings.TrimSpace(level)) {
	case "session", "5h", "fivehour", "five_hour", "five-hour":
		return "fiveHour", "近 5 小时用量"
	case "weekly", "week", "1w", "7d", "seven_day":
		return "weekly", "近一周用量"
	case "monthly", "month", "1m", "30d":
		return "monthly", "近一月用量"
	default:
		return "", ""
	}
}

func volcengineMillis(value *flexInt) *int64 {
	if value == nil {
		return nil
	}
	return millisToUnix(float64(value.Int()))
}

func volcengineSeconds(value *flexInt) *int64 {
	if value == nil {
		return nil
	}
	return secondsToUnix(float64(value.Int()))
}
