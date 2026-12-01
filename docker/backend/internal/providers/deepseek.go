package providers

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const deepSeekDefaultBaseURL = "https://api.deepseek.com"

// DeepSeekProvider reads /user/balance and /models.
type DeepSeekProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewDeepSeek(dependencies Dependencies) *DeepSeekProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, deepSeekDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = deepSeekDefaultBaseURL
	}
	return &DeepSeekProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *DeepSeekProvider) ID() string { return "deepseek" }

type deepSeekBalanceResponse struct {
	IsAvailable  flexBool              `json:"is_available"`
	BalanceInfos []deepSeekBalanceInfo `json:"balance_infos"`
}

type deepSeekBalanceInfo struct {
	Currency        string    `json:"currency"`
	TotalBalance    flexFloat `json:"total_balance"`
	GrantedBalance  flexFloat `json:"granted_balance"`
	ToppedUpBalance flexFloat `json:"topped_up_balance"`
}

type deepSeekModelsResponse struct {
	Data []struct {
		ID string `json:"id"`
	} `json:"data"`
}

func (p *DeepSeekProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "deepseek", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}

	headers := map[string]string{
		"Authorization": "Bearer " + secret,
		"Accept":        "application/json",
	}
	payload, err := doRequest(ctx, p.dependencies, "GET", joinURL(p.baseURL, "/user/balance"), headers, nil, DefaultRequestTimeout)
	if err != nil {
		return model.Snapshot{}, err
	}
	var response deepSeekBalanceResponse
	if err := json.Unmarshal(payload, &response); err != nil {
		return model.Snapshot{}, errors.New("deepseek: invalid balance response")
	}
	if len(response.BalanceInfos) == 0 {
		return model.Snapshot{}, errors.New("deepseek: balance response is empty")
	}

	allowedModels := p.fetchAllowedModels(ctx, headers)
	isAvailable := response.IsAvailable.Bool()
	multipleCurrencies := len(response.BalanceInfos) > 1
	metrics := make([]model.NormalizedUsageMetric, 0, len(response.BalanceInfos)*3+1)
	health := model.HealthNormal
	for index, balance := range response.BalanceInfos {
		currency := strings.ToUpper(strings.TrimSpace(balance.Currency))
		if currency == "" {
			currency = "CNY"
		}
		suffix := ""
		currencyLabel := ""
		if multipleCurrencies {
			suffix = "-" + currency
			currencyLabel = "（" + currency + "）"
		}
		total := balance.TotalBalance.Float()
		metricHealth := healthForBalance(total, metadata.BalanceWarningThreshold, isAvailable)
		health = worseHealth(health, metricHealth)

		metrics = append(metrics,
			balanceMetric("balance"+suffix, "余额"+currencyLabel, total, currency),
			valueMetric("grantedBalance"+suffix, "赠金余额"+currencyLabel, balance.GrantedBalance.Float(), currency),
			valueMetric("toppedUpBalance"+suffix, "充值余额"+currencyLabel, balance.ToppedUpBalance.Float(), currency),
		)
		if index == 0 {
			availability := 0.0
			if isAvailable {
				availability = 1
			}
			metrics = append(metrics, statusMetric("availability", "账户状态", availability))
		}
	}

	snapshot := model.Snapshot{
		Kind:          model.KindPeriodic,
		PlanName:      "API 余额",
		AllowedModels: allowedModels,
		Metrics:       metrics,
		HealthStatus:  health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *DeepSeekProvider) fetchAllowedModels(ctx context.Context, headers map[string]string) []string {
	payload, err := doRequest(ctx, p.dependencies, "GET", joinURL(p.baseURL, "/models"), headers, nil, DefaultRequestTimeout)
	if err != nil {
		return nil
	}
	var response deepSeekModelsResponse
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
