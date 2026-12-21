package providers

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/model"
)

const (
	openDesignDefaultBaseURL       = "https://amr-api.open-design.ai"
	openDesignCurrentWorkspacePath = "/api/v1/workspaces/current"
	openDesignBillingSummaryPath   = "/api/v1/billing/summary"
	openDesignControlKeyPrefix     = "vela_ctrl_"

	openDesignAcceptHeader = "application/json, text/plain, */*"
	// Browser-style UA: avoids Cloudflare 1010 rejections for non-browser UAs.
	openDesignUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

	openDesignManualWorkspaceHint        = "OpenDesign：无法自动识别工作区，请在凭证设置中手动填写 Workspace ID"
	openDesignPaymentRequiredMessage     = "OpenDesign：额度或资金不足，或当前模型不适用（HTTP 402），这不是凭证失效"
	openDesignWorkspaceNotFoundMessage   = "OpenDesign：工作区不存在或无权访问，请检查凭证中的 Workspace ID"
	openDesignUnauthorizedMessage        = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"
	openDesignIneligibleStatusText       = "Coding Plan 未开通或不可用"
	openDesignInvalidBillingSummaryError = "opendesign: invalid billing summary response"
)

// OpenDesignProvider reads the OpenDesign Coding Plan usage (5-hour + weekly
// credits windows) and wallet balance from a single Control Key credential
// (`vela_ctrl_` prefix). The upstream endpoints are community-discovered and
// not officially documented, so every parse is defensive: unknown fields are
// ignored and missing windows are tolerated, except creditsPerUsd which is
// required for converting credits into USD.
type OpenDesignProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewOpenDesign(dependencies Dependencies) *OpenDesignProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, openDesignDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = openDesignDefaultBaseURL
	}
	return &OpenDesignProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *OpenDesignProvider) ID() string { return "opendesign" }

func (p *OpenDesignProvider) Fetch(
	ctx context.Context,
	credential model.Credential,
	secret string,
) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "opendesign", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}

	key := strings.TrimSpace(secret)
	if key == "" || !strings.HasPrefix(strings.ToLower(key), openDesignControlKeyPrefix) {
		return model.Snapshot{}, model.InvalidCredential(
			"opendesign: a Control Key starting with vela_ctrl_ is required",
		)
	}

	workspaceID := metadata.WorkspaceID
	if workspaceID == "" {
		workspaceID, err = p.resolveWorkspaceID(ctx, key)
		if err != nil {
			return model.Snapshot{}, err
		}
	}

	preflight, err := p.fetchPreflight(ctx, workspaceID, key)
	if err != nil {
		return model.Snapshot{}, err
	}
	summary, err := p.fetchSummary(ctx, key)
	if err != nil {
		return model.Snapshot{}, err
	}
	creditsPerUSD, ok := numberField(summary, "creditsPerUsd")
	if !ok || creditsPerUSD <= 0 {
		// Missing conversion ratio is an explicit error; never guess the rate.
		return model.Snapshot{}, errors.New(openDesignInvalidBillingSummaryError)
	}

	return p.buildSnapshot(preflight, summary, creditsPerUSD, metadata, now), nil
}

func (p *OpenDesignProvider) resolveWorkspaceID(ctx context.Context, secret string) (string, error) {
	response, err := p.get(ctx, joinURL(p.baseURL, openDesignCurrentWorkspacePath), secret)
	if err != nil {
		return "", err
	}
	if response.status < 200 || response.status > 299 {
		switch {
		case response.status == http.StatusUnauthorized || response.status == http.StatusForbidden:
			return "", model.Unauthorized(openDesignUnauthorizedMessage)
		case response.status == http.StatusTooManyRequests:
			return "", model.RateLimited(parseRetryAfter(response.header.Get("Retry-After"), time.Now()), "upstream rate limited")
		case response.status >= 500 && response.status <= 599:
			return "", model.Unavailable(response.status, "upstream unavailable")
		default:
			return "", errors.New(openDesignManualWorkspaceHint)
		}
	}
	value, err := decodeAny(response.body)
	if err != nil {
		return "", errors.New(openDesignManualWorkspaceHint)
	}
	root := asObject(value)
	if root == nil {
		return "", errors.New(openDesignManualWorkspaceHint)
	}
	workspaceID, ok := stringField(root, "activeWorkspaceId", "workspaceId", "id")
	if !ok || strings.TrimSpace(workspaceID) == "" {
		return "", errors.New(openDesignManualWorkspaceHint)
	}
	return strings.TrimSpace(workspaceID), nil
}

func (p *OpenDesignProvider) fetchPreflight(
	ctx context.Context,
	workspaceID string,
	secret string,
) (map[string]any, error) {
	path := fmt.Sprintf("/api/v1/workspaces/%s/billing/preflight", url.PathEscape(workspaceID))
	response, err := p.get(ctx, joinURL(p.baseURL, path), secret)
	if err != nil {
		return nil, err
	}
	if response.status < 200 || response.status > 299 {
		return nil, openDesignHTTPError(response)
	}
	value, err := decodeAny(response.body)
	if err != nil {
		return nil, errors.New("opendesign: invalid preflight response")
	}
	root := asObject(value)
	if root == nil {
		return nil, errors.New("opendesign: invalid preflight response")
	}
	return root, nil
}

func (p *OpenDesignProvider) fetchSummary(ctx context.Context, secret string) (map[string]any, error) {
	response, err := p.get(ctx, joinURL(p.baseURL, openDesignBillingSummaryPath), secret)
	if err != nil {
		return nil, err
	}
	if response.status < 200 || response.status > 299 {
		return nil, openDesignHTTPError(response)
	}
	value, err := decodeAny(response.body)
	if err != nil {
		return nil, errors.New(openDesignInvalidBillingSummaryError)
	}
	root := asObject(value)
	if root == nil {
		return nil, errors.New(openDesignInvalidBillingSummaryError)
	}
	return root, nil
}

func (p *OpenDesignProvider) buildSnapshot(
	preflight map[string]any,
	summary map[string]any,
	creditsPerUSD float64,
	metadata credentialMetadata,
	now time.Time,
) model.Snapshot {
	codingPlan := objectField(preflight, "codingPlan")
	eligible := false
	tier := ""
	if codingPlan != nil {
		if value, ok := boolField(codingPlan, "eligible"); ok {
			eligible = value
		}
		if value, ok := stringField(codingPlan, "tier"); ok {
			tier = value
		}
	}
	if tier == "" {
		tier, _ = stringField(summary, "membershipTier")
	}

	metrics := make([]model.NormalizedUsageMetric, 0, 4)
	if eligible && codingPlan != nil {
		seen := make(map[string]bool)
		for _, rawWindow := range arrayField(codingPlan, "windows") {
			window := asObject(rawWindow)
			if window == nil {
				continue
			}
			metric, ok := openDesignWindowMetric(window)
			if !ok || seen[metric.ID] {
				continue
			}
			seen[metric.ID] = true
			metrics = append(metrics, metric)
		}
	}

	windowMetricCount := len(metrics)

	balanceHealth := model.HealthNormal
	if balance, ok := numberField(preflight, "balanceUsd"); ok {
		// Coding Plan users with active windows are funded through those windows;
		// a zero wallet balance is expected and must not add a Critical balance
		// metric or affect card health. Without any window metric the wallet is
		// the only usage signal, so keep the existing balance rules.
		if windowMetricCount == 0 || balance > 0 {
			metrics = append(metrics, balanceMetric("balance", "可用余额", balance, "USD"))
			balanceHealth = healthForBalance(balance, metadata.BalanceWarningThreshold, true)
		}
	}

	planHealth := healthFromMetrics(metrics)
	statusText := ""
	if !eligible {
		statusText = openDesignIneligibleStatusText
	}

	snapshot := model.Snapshot{
		Kind:         model.KindPeriodic,
		PlanName:     openDesignPlanName(tier),
		StatusText:   statusText,
		Metrics:      metrics,
		HealthStatus: worseHealth(planHealth, balanceHealth),
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot
}

func openDesignWindowMetric(window map[string]any) (model.NormalizedUsageMetric, bool) {
	durationFloat, ok := numberField(window, "durationSeconds")
	if !ok || durationFloat <= 0 {
		return model.NormalizedUsageMetric{}, false
	}
	limit, ok := numberField(window, "limitCredits")
	if !ok || limit <= 0 {
		return model.NormalizedUsageMetric{}, false
	}
	used, hasUsed := numberField(window, "usedCredits")
	if !hasUsed {
		remaining, hasRemaining := numberField(window, "remainingCredits")
		if !hasRemaining {
			return model.NormalizedUsageMetric{}, false
		}
		used = limit - remaining
	}

	duration := int64(durationFloat)
	var id, label string
	switch duration {
	case 18000:
		id = "five-hour"
		label = "5 小时用量"
	case 604800:
		id = "weekly"
		label = "每周用量"
	default:
		id = fmt.Sprintf("period-%d", duration)
		label = openDesignPeriodLabel(duration)
	}
	resetAt := openDesignTimeField(window, "resetsAt")
	return usedQuotaMetric(id, label, used, limit, "USD", resetAt), true
}

func openDesignPeriodLabel(durationSeconds int64) string {
	switch {
	case durationSeconds%86400 == 0:
		return fmt.Sprintf("%d 天用量", durationSeconds/86400)
	case durationSeconds%3600 == 0:
		return fmt.Sprintf("%d 小时用量", durationSeconds/3600)
	default:
		return fmt.Sprintf("%d 秒用量", durationSeconds)
	}
}

func openDesignPlanName(tier string) string {
	raw := strings.TrimSpace(tier)
	if raw == "" {
		return "OpenDesign"
	}
	switch strings.ToLower(raw) {
	case "go":
		return "OpenDesign Go"
	case "plus", "go_plus", "go-plus", "go plus":
		return "OpenDesign Go Plus"
	case "pro", "go_pro", "go-pro", "go pro":
		return "OpenDesign Go Pro"
	case "max", "go_max", "go-max", "go max":
		return "OpenDesign Go Max"
	default:
		return "OpenDesign " + raw
	}
}

func openDesignTimeField(object map[string]any, key string) *int64 {
	value, ok := object[key]
	if !ok || value == nil {
		return nil
	}
	if text, ok := anyString(value); ok {
		return parseFlexibleTime(text)
	}
	if number, ok := anyNumber(value); ok {
		return parseFlexibleTime(strconv.FormatFloat(number, 'f', -1, 64))
	}
	return nil
}

type openDesignHTTPResponse struct {
	body   []byte
	status int
	header http.Header
}

func (p *OpenDesignProvider) get(
	ctx context.Context,
	target string,
	secret string,
) (openDesignHTTPResponse, error) {
	requestCtx, cancel := context.WithTimeout(ctx, DefaultRequestTimeout)
	defer cancel()

	request, err := http.NewRequestWithContext(requestCtx, http.MethodGet, target, nil)
	if err != nil {
		return openDesignHTTPResponse{}, model.Unavailable(0, "could not build upstream request")
	}
	request.Header.Set("Authorization", "Bearer "+secret)
	request.Header.Set("Accept", openDesignAcceptHeader)
	request.Header.Set("User-Agent", openDesignUserAgent)

	response, err := p.dependencies.client().Do(request)
	if err != nil {
		if ctx.Err() != nil {
			return openDesignHTTPResponse{}, ctx.Err()
		}
		return openDesignHTTPResponse{}, model.Unavailable(0, "upstream request failed")
	}
	defer response.Body.Close()

	body, err := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes+1))
	if err != nil {
		return openDesignHTTPResponse{}, model.Unavailable(response.StatusCode, "could not read upstream response")
	}
	if len(body) > maxResponseBytes {
		return openDesignHTTPResponse{}, model.Unavailable(response.StatusCode, "upstream response is too large")
	}
	return openDesignHTTPResponse{
		body:   body,
		status: response.StatusCode,
		header: response.Header.Clone(),
	}, nil
}

func openDesignHTTPError(response openDesignHTTPResponse) error {
	switch {
	case response.status == http.StatusUnauthorized || response.status == http.StatusForbidden:
		return model.Unauthorized(openDesignUnauthorizedMessage)
	case response.status == http.StatusPaymentRequired:
		return errors.New(openDesignPaymentRequiredMessage)
	case response.status == http.StatusNotFound:
		return errors.New(openDesignWorkspaceNotFoundMessage)
	case response.status == http.StatusTooManyRequests:
		return model.RateLimited(parseRetryAfter(response.header.Get("Retry-After"), time.Now()), "upstream rate limited")
	case response.status >= 500 && response.status <= 599:
		return model.Unavailable(response.status, "upstream unavailable")
	default:
		return fmt.Errorf("upstream returned HTTP %d", response.status)
	}
}
