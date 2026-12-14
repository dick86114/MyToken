package providers

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const (
	miniMaxDefaultBaseURL = "https://api.minimax.cn"
	miniMaxPlanPath       = "/backend/account/token_plan/remains_percent"
	miniMaxBalancePath    = "/v1/admin/balance"

	// miniMaxDefaultUsageKind mirrors the released macOS provider: a credential
	// without usageKind is a plan credential, so a credential saved on any
	// platform resolves to the same endpoint.
	miniMaxDefaultUsageKind = "plan"
	miniMaxDefaultPlanName  = "M Plan"

	miniMaxKeyTypeMismatchMessage = "MiniMax：Key 类型不匹配，按量余额需要 Admin Key，M Plan 套餐需要订阅 Key"
	miniMaxPlanPermissionMessage  = "MiniMax：该 Key 没有 M Plan 额度权限，请使用 M Plan / Token Plan 订阅 Key"
	miniMaxOwedStatusText         = "欠费或可用余额为负"
)

// MiniMaxProvider reads the M Plan subscription usage or the pay-as-you-go
// Admin balance. The two modes use different keys and are therefore separate
// credentials; credential metadata `usageKind` selects the mode: `plan`
// (default subscription mode) or `api` (Admin balance mode).
type MiniMaxProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewMiniMax(dependencies Dependencies) *MiniMaxProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, miniMaxDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = miniMaxDefaultBaseURL
	}
	return &MiniMaxProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *MiniMaxProvider) ID() string { return "minimax" }

type miniMaxPlanResponse struct {
	ModelRemains []miniMaxPlanRemain `json:"model_remains"`
	BaseResp     *miniMaxBaseResp    `json:"base_resp"`
}

type miniMaxBaseResp struct {
	StatusCode *flexInt `json:"status_code"`
	StatusMsg  string   `json:"status_msg"`
}

type miniMaxPlanRemain struct {
	ModelName                  string     `json:"model_name"`
	CurrentIntervalUsedPercent *flexFloat `json:"current_interval_used_percent"`
	CurrentIntervalStatus      *flexInt   `json:"current_interval_status"`
	EndTime                    *flexFloat `json:"end_time"`
	CurrentWeeklyUsedPercent   *flexFloat `json:"current_weekly_used_percent"`
	CurrentWeeklyStatus        *flexInt   `json:"current_weekly_status"`
	WeeklyEndTime              *flexFloat `json:"weekly_end_time"`
}

type miniMaxBalanceResponse struct {
	AvailableAmount *flexFloat `json:"available_amount"`
	CashBalance     *flexFloat `json:"cash_balance"`
	VoucherBalance  *flexFloat `json:"voucher_balance"`
	OverdraftLimit  *flexFloat `json:"overdraft_limit"`
	OwedAmount      *flexFloat `json:"owed_amount"`
	Currency        string     `json:"currency"`
	// BalanceAsOf is a second-resolution snapshot timestamp. It is decoded for
	// shape validation only; per the mapping contract it is not a window reset,
	// so it never becomes a metric resetAt.
	BalanceAsOf *flexFloat `json:"balance_as_of"`
}

type miniMaxErrorEnvelope struct {
	Error *miniMaxErrorBody `json:"error"`
}

type miniMaxErrorBody struct {
	Type    string `json:"type"`
	Code    string `json:"code"`
	Message string `json:"message"`
}

func (p *MiniMaxProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "minimax", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	key := strings.TrimSpace(secret)
	if key == "" {
		return model.Snapshot{}, model.InvalidCredential("minimax: API Key is required")
	}
	usageKind := metadata.UsageKind
	if usageKind == "" {
		usageKind = miniMaxDefaultUsageKind
	}
	switch usageKind {
	case "plan":
		return p.fetchPlanUsage(ctx, key, now)
	case "api":
		return p.fetchBalance(ctx, key, metadata, now)
	default:
		return model.Snapshot{}, model.InvalidCredential("minimax usageKind must be api|plan")
	}
}

// fetchPlanUsage maps the remains_percent payload into the shared dual-window
// percentage card. The endpoint reports percentages and window resets only, so
// no absolute quota or subscription end date is fabricated.
func (p *MiniMaxProvider) fetchPlanUsage(
	ctx context.Context,
	secret string,
	now time.Time,
) (model.Snapshot, error) {
	response, err := p.get(ctx, miniMaxPlanPath, secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	if response.status < 200 || response.status > 299 {
		return model.Snapshot{}, mapHTTPStatus(response.status, response.header)
	}

	var payload miniMaxPlanResponse
	if err := json.Unmarshal(response.body, &payload); err != nil {
		return model.Snapshot{}, errors.New("minimax: invalid plan response")
	}

	// Business errors arrive inside HTTP 200, so base_resp must be checked
	// before any window parsing.
	statusCode := int64(0)
	statusMessage := ""
	if payload.BaseResp != nil {
		if payload.BaseResp.StatusCode != nil {
			statusCode = payload.BaseResp.StatusCode.Int()
		}
		statusMessage = strings.TrimSpace(payload.BaseResp.StatusMsg)
	}
	switch statusCode {
	case 0:
	case 1016:
		return model.Snapshot{}, model.Unauthorized("MiniMax: subscription key rejected")
	case 1003:
		return model.Snapshot{}, errors.New(miniMaxPlanPermissionMessage)
	default:
		if statusMessage != "" {
			return model.Snapshot{}, errors.New("MiniMax：" + statusMessage)
		}
		return model.Snapshot{}, errors.New("minimax: invalid plan response")
	}

	if len(payload.ModelRemains) == 0 {
		return model.Snapshot{}, errors.New("minimax: invalid plan response")
	}
	entry := payload.ModelRemains[0]
	for _, candidate := range payload.ModelRemains {
		if candidate.ModelName == "general" {
			entry = candidate
			break
		}
	}

	metrics := make([]model.NormalizedUsageMetric, 0, 2)
	// status 3 means the plan tier has no five-hour window at all (e.g. Scale).
	if entry.CurrentIntervalStatus == nil || entry.CurrentIntervalStatus.Int() != 3 {
		if entry.CurrentIntervalUsedPercent != nil {
			metrics = append(metrics, percentMetric(
				"five-hour",
				"5 小时用量",
				entry.CurrentIntervalUsedPercent.Float(),
				"",
				miniMaxMillisToUnix(entry.EndTime),
			))
		}
	}
	if entry.CurrentWeeklyUsedPercent != nil {
		metrics = append(metrics, percentMetric(
			"weekly",
			"每周用量",
			entry.CurrentWeeklyUsedPercent.Float(),
			"",
			miniMaxMillisToUnix(entry.WeeklyEndTime),
		))
	}
	if len(metrics) == 0 {
		return model.Snapshot{}, errors.New("minimax: invalid plan response")
	}

	snapshot := model.Snapshot{
		Kind:     model.KindPeriodic,
		PlanName: miniMaxDefaultPlanName,
		Metrics:  metrics,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

// fetchBalance maps /v1/admin/balance into the shared balance card.
func (p *MiniMaxProvider) fetchBalance(
	ctx context.Context,
	secret string,
	metadata credentialMetadata,
	now time.Time,
) (model.Snapshot, error) {
	response, err := p.get(ctx, miniMaxBalancePath, secret)
	if err != nil {
		return model.Snapshot{}, err
	}
	if response.status < 200 || response.status > 299 {
		// A regular subscription/inference key is rejected with HTTP 403 and
		// error.code=token_type_mismatch; turn that one into an actionable
		// message instead of a raw unauthorized.
		if response.status == http.StatusForbidden {
			var envelope miniMaxErrorEnvelope
			if json.Unmarshal(response.body, &envelope) == nil &&
				envelope.Error != nil && envelope.Error.Code == "token_type_mismatch" {
				return model.Snapshot{}, errors.New(miniMaxKeyTypeMismatchMessage)
			}
		}
		return model.Snapshot{}, mapHTTPStatus(response.status, response.header)
	}

	var payload miniMaxBalanceResponse
	if err := json.Unmarshal(response.body, &payload); err != nil || payload.AvailableAmount == nil {
		return model.Snapshot{}, errors.New("minimax: invalid balance response")
	}

	currency := strings.ToUpper(strings.TrimSpace(payload.Currency))
	if currency == "" {
		currency = "CNY"
	}
	available := payload.AvailableAmount.Float()
	owed := miniMaxFloat(payload.OwedAmount)
	isOwed := owed > 0 || available < 0

	health := model.HealthCritical
	if !isOwed {
		health = healthForBalance(available, metadata.BalanceWarningThreshold, true)
	}

	// Zero-valued detail rows would only take space; the main balance and the
	// account status are always kept.
	metrics := []model.NormalizedUsageMetric{
		balanceMetric("balance", "可用余额", available, currency),
	}
	if cash := miniMaxFloat(payload.CashBalance); cash != 0 {
		metrics = append(metrics, valueMetric("cashBalance", "现金余额", cash, currency))
	}
	if voucher := miniMaxFloat(payload.VoucherBalance); voucher != 0 {
		metrics = append(metrics, valueMetric("voucherBalance", "代金券", voucher, currency))
	}
	if overdraft := miniMaxFloat(payload.OverdraftLimit); overdraft != 0 {
		metrics = append(metrics, valueMetric("overdraftLimit", "授信额度", overdraft, currency))
	}
	if owed != 0 {
		metrics = append(metrics, valueMetric("owedAmount", "欠费金额", owed, currency))
	}
	availability := 0.0
	if !isOwed {
		availability = 1
	}
	metrics = append(metrics, statusMetric("availability", "账户状态", availability))

	statusText := ""
	if isOwed {
		statusText = miniMaxOwedStatusText
	}
	snapshot := model.Snapshot{
		Kind:         model.KindBalance,
		PlanName:     "按量余额",
		StatusText:   statusText,
		Metrics:      metrics,
		HealthStatus: health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func miniMaxFloat(value *flexFloat) float64 {
	if value == nil {
		return 0
	}
	return value.Float()
}

func miniMaxMillisToUnix(value *flexFloat) *int64 {
	if value == nil {
		return nil
	}
	return millisToUnix(value.Float())
}

type miniMaxHTTPResponse struct {
	body   []byte
	status int
	header http.Header
}

// get performs one authenticated GET and keeps the status line and body so the
// Admin API's 403 token_type_mismatch envelope can be classified. doRequest
// discards that body on non-2xx responses, so it cannot be reused here.
func (p *MiniMaxProvider) get(ctx context.Context, path, secret string) (miniMaxHTTPResponse, error) {
	requestCtx, cancel := context.WithTimeout(ctx, DefaultRequestTimeout)
	defer cancel()

	request, err := http.NewRequestWithContext(requestCtx, http.MethodGet, joinURL(p.baseURL, path), nil)
	if err != nil {
		return miniMaxHTTPResponse{}, model.Unavailable(0, "could not build upstream request")
	}
	request.Header.Set("Authorization", "Bearer "+secret)
	request.Header.Set("Accept", "application/json")

	response, err := p.dependencies.client().Do(request)
	if err != nil {
		if ctx.Err() != nil {
			return miniMaxHTTPResponse{}, ctx.Err()
		}
		return miniMaxHTTPResponse{}, model.Unavailable(0, "upstream request failed")
	}
	defer response.Body.Close()

	body, err := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes+1))
	if err != nil {
		return miniMaxHTTPResponse{}, model.Unavailable(response.StatusCode, "could not read upstream response")
	}
	if len(body) > maxResponseBytes {
		return miniMaxHTTPResponse{}, model.Unavailable(response.StatusCode, "upstream response is too large")
	}
	return miniMaxHTTPResponse{
		body:   body,
		status: response.StatusCode,
		header: response.Header.Clone(),
	}, nil
}
