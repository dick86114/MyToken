package api

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llm"
	"github.com/mytoken/server/internal/llmconfig"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const (
	insightMaxAccounts = 60
	insightWarningPct  = 80.0
	insightCriticalPct = 95.0
)

// insightLLMError is the 502 contract. The nested error object is kept for
// existing clients; code and message are also mirrored at the top level so
// callers can branch on the failure without depending on the envelope.
type insightLLMError struct {
	Error   apiError `json:"error"`
	Code    string   `json:"code"`
	Message string   `json:"message"`
}

func writeInsightLLMError(w http.ResponseWriter, kind llm.ErrorKind, message string) {
	if kind == "" {
		kind = llm.KindUnavailable
	}
	code := string(kind)
	writeJSON(w, http.StatusBadGateway, insightLLMError{
		Error:   apiError{Code: code, Message: message},
		Code:    code,
		Message: message,
	})
}

// normalizeInsightsScope enforces the closed scope vocabulary so arbitrary
// client text never reaches the insights cache key or prompt. The only values
// are "all" (cross-account) and "account" (the target account_id); an omitted
// scope means "account" when account_id is supplied and "all" otherwise.
func normalizeInsightsScope(raw, accountID string) (string, string) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "":
		if accountID != "" {
			return "account", ""
		}
		return "all", ""
	case "all":
		return "all", ""
	case "account":
		if accountID == "" {
			return "", "account_id is required when scope=account"
		}
		return "account", ""
	default:
		return "", "scope must be one of all, account"
	}
}

// writeInsightsRateLimitError maps a model-call admission rejection to
// 429 rate_limited with Retry-After.
func writeInsightsRateLimitError(w http.ResponseWriter, err error) {
	var rateErr *insights.RateLimitError
	if !errors.As(err, &rateErr) {
		return
	}
	retryAfter := int(math.Ceil(rateErr.RetryAfter.Seconds()))
	if retryAfter < 1 {
		retryAfter = 1
	}
	w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
	writeAPIError(w, http.StatusTooManyRequests, "rate_limited", "too many AI analysis requests; try again later")
}

// handleInsights serves GET /api/v1/insights. It aggregates local trend data,
// sends only that aggregate to the configured model and returns a validated,
// read-only analysis. Nothing here writes configuration or switches accounts.
func (s *Server) handleInsights(w http.ResponseWriter, r *http.Request) {
	if s.insights == nil {
		writeJSON(w, http.StatusOK, insightsDisabledResponse{Enabled: false, Reason: "not_configured"})
		return
	}

	// Resolve the effective provider for this request. The web settings row (if
	// any) wins; otherwise the env fallback baked into the resolver is used.
	providerName := s.insights.Provider()
	modelName := s.insights.Model()
	cacheTTLMinutes := llmconfig.DefaultCacheTTLMinutes
	var runtimeClient *llm.Client
	configFingerprint := ""
	if s.llmConfig != nil {
		config, _, err := s.llmConfig.Resolve(r.Context())
		if err != nil {
			slog.Error("resolve LLM settings failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read AI configuration")
			return
		}
		if ttl, ttlErr := s.llmConfig.CacheTTLMinutes(r.Context()); ttlErr != nil {
			slog.Warn("read analysis refresh interval failed; using default",
				"error", mtcrypto.Scrub(ttlErr.Error()))
		} else {
			cacheTTLMinutes = ttl
		}
		if !config.Enabled() || strings.TrimSpace(config.Provider) == "" {
			writeJSON(w, http.StatusOK, insightsDisabledResponse{Enabled: false, Reason: "not_configured"})
			return
		}
		client, clientErr := llm.NewClient(config)
		if clientErr != nil {
			slog.Warn("LLM settings are invalid; AI insights disabled", "error", mtcrypto.Scrub(clientErr.Error()))
			writeJSON(w, http.StatusOK, insightsDisabledResponse{Enabled: false, Reason: "not_configured"})
			return
		}
		runtimeClient = client
		providerName = client.Provider()
		modelName = client.Model()
		// Include the provider configuration in the cache key so a provider
		// change can never be served from the previous provider's cache entry.
		configFingerprint = "|" + providerName + "|" + modelName + "|" + config.BaseURL
	}

	now := s.now()
	window, from, to, errMsg, ok := parseTrendWindow(r, now)
	if !ok {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", errMsg)
		return
	}
	accountID := trendQueryValue(r, "account_id", "accountId")
	scope, scopeErr := normalizeInsightsScope(r.URL.Query().Get("scope"), accountID)
	if scopeErr != "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", scopeErr)
		return
	}
	principal := tokenPrincipalFrom(r.Context())
	refresh := trendFlag(r.URL.Query().Get("refresh"))
	workspaceID := workspaceIDFromContext(r.Context())
	if accountID != "" {
		if _, err := s.store.GetCredential(r.Context(), workspaceID, accountID); errors.Is(err, model.ErrCredentialNotFound) {
			writeAPIError(w, http.StatusNotFound, "not_found", "account not found")
			return
		} else if err != nil {
			slog.Error("insights account lookup failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account")
			return
		}
		if !principal.AllowsCredential(accountID) {
			writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
			return
		}
	}

	payload, dataWindow, err := s.buildInsightsPayload(r.Context(), workspaceID, window, from, to, now, principal, accountID, scope)
	if err != nil {
		slog.Error("build insights payload failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build insight data")
		return
	}

	if len(payload.Accounts) == 0 {
		// Do not spend a model call on an empty dataset; state the limitation
		// explicitly instead.
		response := InsightsResponse{
			Enabled:         true,
			Provider:        providerName,
			Model:           modelName,
			GeneratedAt:     now.Unix(),
			DataWindow:      &dataWindow,
			Summary:         "当前筛选条件下没有可分析的凭证数据。请先在「凭证」页添加账户，并等待一次同步完成后再试。",
			Highlights:      []InsightHighlight{},
			Suggestions:     []InsightSuggestion{},
			Caveats:         []string{"AI 分析只基于本地已同步的聚合数据，不会访问供应商接口。"},
			Cached:          false,
			CacheTTLMinutes: cacheTTLMinutes,
		}
		writeJSON(w, http.StatusOK, response)
		return
	}

	restrictionFingerprint := ""
	if principal != nil && principal.Restricted() {
		allowed := append([]string{}, principal.AllowedCredentialIDs...)
		sort.Strings(allowed)
		restrictionFingerprint = "|allow=" + strings.Join(allowed, ",")
	}
	cacheKey := fmt.Sprintf("%s|%s|%d|%s|%s%s%s", workspaceID, window.key, window.windowMinutes, scope, accountID, configFingerprint, restrictionFingerprint)
	cacheTTL := time.Duration(cacheTTLMinutes) * time.Minute
	if cacheTTLMinutes == 0 {
		// Manual refresh: regenerate only on refresh=1 (or once the maximum
		// retention window passes). A negative TTL selects manual mode inside
		// the insights service, which bounds the entry by ManualCacheRetention.
		cacheTTL = -1
	}
	var result insights.Result
	analysisRequest := insights.Request{
		Key:         cacheKey,
		WorkspaceID: workspaceID,
		Payload:     payload,
		Refresh:     refresh,
		CacheTTL:    cacheTTL,
		Provider:    providerName,
		Model:       modelName,
	}
	if runtimeClient != nil {
		analysisRequest.Client = runtimeClient
	}
	result, err = s.insights.AnalyzeRequest(context.WithoutCancel(r.Context()), analysisRequest)
	if err != nil {
		if errors.Is(err, insights.ErrRateLimited) {
			writeInsightsRateLimitError(w, err)
			return
		}
		if errors.Is(err, insights.ErrInvalidOutput) {
			slog.Warn("insights model response invalid", "error", mtcrypto.Scrub(err.Error()))
			writeInsightLLMError(w, llm.KindInvalidResponse, "模型返回内容无法解析，请稍后重试或更换模型")
			return
		}
		slog.Warn("insights model request failed", "error", mtcrypto.Scrub(err.Error()))
		kind, _ := llm.KindOf(err)
		message := llm.UserMessage(err)
		if message == "" {
			message = "AI 分析服务暂时不可用，请稍后重试"
		}
		writeInsightLLMError(w, kind, message)
		return
	}

	highlights := make([]InsightHighlight, 0, len(result.Highlights))
	for _, item := range result.Highlights {
		highlights = append(highlights, InsightHighlight{
			Tone:    item.Tone,
			Title:   item.Title,
			Detail:  item.Detail,
			Account: item.Account,
		})
	}
	suggestions := make([]InsightSuggestion, 0, len(result.Suggestions))
	for _, item := range result.Suggestions {
		suggestions = append(suggestions, InsightSuggestion{
			Priority: item.Priority,
			Text:     item.Text,
			Reason:   item.Reason,
		})
	}
	caveats := result.Caveats
	if caveats == nil {
		caveats = []string{}
	}

	// Align the reported window with the moment the analysis was generated so
	// a cache hit does not show a window that has since drifted.
	generatedAt := result.Stats.GeneratedAt
	responseWindow := dataWindow
	responseWindow.To = generatedAt
	responseWindow.From = generatedAt - window.span

	stats := InsightStats{
		DurationMs:   result.Stats.DurationMs,
		InputTokens:  result.Stats.InputTokens,
		OutputTokens: result.Stats.OutputTokens,
		TotalTokens:  result.Stats.TotalTokens,
		Provider:     result.Stats.Provider,
		Model:        result.Stats.Model,
		Cached:       result.Stats.Cached,
		GeneratedAt:  generatedAt,
	}
	if stats.Provider == "" {
		stats.Provider = providerName
	}
	if stats.Model == "" {
		stats.Model = modelName
	}

	writeJSON(w, http.StatusOK, InsightsResponse{
		Enabled:         true,
		Provider:        providerName,
		Model:           modelName,
		GeneratedAt:     generatedAt,
		DataWindow:      &responseWindow,
		Summary:         result.Summary,
		Highlights:      highlights,
		Suggestions:     suggestions,
		Caveats:         caveats,
		Cached:          result.Stats.Cached,
		CacheTTLMinutes: cacheTTLMinutes,
		Stats:           &stats,
	})
}

// buildInsightsPayload reuses the same credential, snapshot, uptime and series
// sources as the trends endpoint, but flattens them into a compact aggregate so
// no raw point arrays or secrets ever leave the server.
func (s *Server) buildInsightsPayload(
	ctx context.Context,
	workspaceID string,
	window trendWindow,
	from, to int64,
	now time.Time,
	principal *TokenPrincipal,
	accountID, scope string,
) (insightsPayload, InsightDataWindow, error) {
	since24h := now.Add(-24 * time.Hour).Unix()

	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return insightsPayload{}, InsightDataWindow{}, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		return insightsPayload{}, InsightDataWindow{}, err
	}
	uptimes, err := s.store.ListUptimeStats(ctx, workspaceID, since24h)
	if err != nil {
		slog.Warn("insights uptime stats failed", "error", mtcrypto.Scrub(err.Error()))
		uptimes = map[string]storage.UptimeStat{}
	}
	syncStats, syncErr := s.store.SyncHealthStatsSince(ctx, workspaceID, since24h)
	if syncErr != nil {
		slog.Warn("insights sync stats failed", "error", mtcrypto.Scrub(syncErr.Error()))
	}
	activeAlerts, alertErr := s.store.ListActiveUnrecoveredAlerts(ctx, workspaceID)
	if alertErr != nil {
		slog.Warn("insights alert count failed", "error", mtcrypto.Scrub(alertErr.Error()))
		activeAlerts = nil
	}

	// Daily rates are true per-day values: a 30-minute window is scaled by
	// 1440/30. Balance consumption additionally requires at least one full day
	// of rollup/raw coverage, so it is omitted below that and explained in the
	// notes instead of extrapolating a whole day from a partial one.
	windowDays := float64(window.span) / 86400

	visible := make([]model.Credential, 0, len(credentials))
	kpis := InsightKPIs{ActiveAlerts: 0}
	for _, credential := range credentials {
		if !principal.AllowsCredential(credential.ID) {
			continue
		}
		visible = append(visible, credential)
		kpis.TotalAccounts++
		if credential.Enabled {
			kpis.EnabledAccounts++
		} else {
			kpis.DisabledAccounts++
		}
	}
	for _, alert := range activeAlerts {
		if principal.AllowsCredential(alert.CredentialID) {
			kpis.ActiveAlerts++
		}
	}
	kpis.SyncSuccessRate24h = syncStats.SuccessRate()
	kpis.SyncTotal24h = syncStats.Total
	kpis.SyncFailed24h = syncStats.Failed

	historyDays := 0.0
	oldestHistory := int64(0)
	if oldest, ok, oldestErr := s.store.OldestRawSampleAt(ctx, workspaceID); oldestErr != nil {
		slog.Warn("insights history range failed", "error", mtcrypto.Scrub(oldestErr.Error()))
	} else if ok && oldest > 0 {
		oldestHistory = oldest
	}
	if oldest, ok, rollupErr := s.store.OldestDailyRollupDay(ctx, workspaceID); rollupErr != nil {
		slog.Warn("insights rollup range failed", "error", mtcrypto.Scrub(rollupErr.Error()))
	} else if ok && oldest > 0 && (oldestHistory == 0 || oldest < oldestHistory) {
		oldestHistory = oldest
	}
	if oldestHistory > 0 && now.Unix() > oldestHistory {
		historyDays = math.Round(float64(now.Unix()-oldestHistory)/86400*10) / 10
		if historyDays > 3650 {
			historyDays = 3650
		}
	}

	dataWindow := InsightDataWindow{
		Range:         window.key,
		WindowMinutes: window.windowMinutes,
		From:          from,
		To:            to,
		BucketSec:     window.bucket,
		HistoryDays:   historyDays,
	}

	notes := make([]string, 0, 3)
	if window.windowMinutes < 1440 {
		notes = append(notes, "当前窗口短于 24 小时：百分比日均消耗按窗口内变化线性换算为每日速率，波动可能较大；余额型账户暂不估算日均消耗。")
	}

	filter := insightsFilter{Scope: "all"}
	if scope == "account" {
		filter.Scope = "account"
		filter.AccountID = accountID
	}

	accounts := make([]insightAccount, 0, len(visible))
	skippedAccounts := make([]insightSkippedAccount, 0)
	for _, credential := range visible {
		if scope == "account" && credential.ID != accountID {
			continue
		}
		if len(accounts) >= insightMaxAccounts {
			notes = append(notes, fmt.Sprintf("凭证数量超过 %d 个，本次分析只包含前 %d 个。", insightMaxAccounts, insightMaxAccounts))
			break
		}

		var snapshotPtr *model.Snapshot
		if snapshot, ok := snapshots[credential.ID]; ok {
			copied := snapshot
			snapshotPtr = &copied
		}
		metric := insightPrimaryMetric(ctx, workspaceID, s, credential.ID, snapshotPtr, from)
		if metric == nil || (metric.Semantic != model.SemanticUsedQuota && metric.Semantic != model.SemanticBalance) {
			kpis.SkippedAccounts++
			skippedAccounts = append(skippedAccounts, insightSkippedAccount{
				Name:     credential.Name,
				Provider: credential.ProviderID,
				Enabled:  credential.Enabled,
				Reason:   "当前窗口没有可分析的主指标（配额或余额）",
			})
			continue
		}

		series, seriesErr := s.queryTrendSeries(ctx, workspaceID, credential.ID, metric.ID, window, from, to)
		if seriesErr != nil {
			slog.Warn("insights series failed", "credential", credential.ID, "error", mtcrypto.Scrub(seriesErr.Error()))
			kpis.SkippedAccounts++
			skippedAccounts = append(skippedAccounts, insightSkippedAccount{
				Name:     credential.Name,
				Provider: credential.ProviderID,
				Enabled:  credential.Enabled,
				Reason:   "趋势序列读取失败",
			})
			continue
		}
		points := series.Points
		if points == nil {
			points = []analytics.SeriesPoint{}
		}

		account := insightAccount{
			Name:         credential.Name,
			Provider:     credential.ProviderID,
			Health:       string(model.EffectiveHealth(credential.Enabled, snapshotPtr)),
			Enabled:      credential.Enabled,
			MetricLabel:  metric.Label,
			Semantic:     string(metric.Semantic),
			SamplePoints: len(points),
		}
		if snapshotPtr != nil {
			account.Kind = string(snapshotPtr.Kind)
		}
		// Health counters are derived from exactly the status shown on this
		// account, and only for accounts included in the analysis. Accounts
		// without an analyzable metric are reported separately in Skipped and
		// never inflate warning/critical.
		switch model.HealthStatus(account.Health) {
		case model.HealthWarning:
			kpis.WarningAccounts++
		case model.HealthCritical:
			kpis.CriticalAccounts++
		case model.HealthStale:
			kpis.StaleAccounts++
		}
		kpis.AnalyzedAccounts++

		switch metric.Semantic {
		case model.SemanticUsedQuota:
			account.Unit = "%"
			account.Current = latestPercent(points, metric.UsedPercent)
			minValue, maxValue := percentBounds(points, metric.UsedPercent)
			account.WindowMin = minValue
			account.WindowMax = maxValue
			if maxValue != nil {
				account.CrossedWarning = *maxValue >= insightWarningPct
				account.CrossedCritical = *maxValue >= insightCriticalPct
			}
			account.DailyConsumption = percentDailyConsumption(points, windowDays)
		case model.SemanticBalance:
			account.Unit = metric.Currency
			account.Current = latestBalance(points, metric.BalanceValue)
			minValue, maxValue := balanceBounds(points, metric.BalanceValue)
			account.WindowMin = minValue
			account.WindowMax = maxValue
			account.BalanceStart, account.BalanceEnd = balanceEndpoints(points, metric.BalanceValue)
			if account.BalanceStart != nil && account.BalanceEnd != nil {
				change := *account.BalanceEnd - *account.BalanceStart
				account.BalanceChange = &change
			}
			account.DailyConsumption = balanceDailyConsumption(ctx, workspaceID, s, credential.ID, metric.ID, from, to, windowDays)
		}

		if metric.ResetAt != nil {
			resetAt := *metric.ResetAt
			account.ResetAt = &resetAt
			remaining := (resetAt - now.Unix()) / 60
			if remaining < 0 {
				remaining = 0
			}
			account.ResetInMinutes = &remaining
		}
		if stat, ok := uptimes[credential.ID]; ok {
			account.Uptime24h = stat.Ratio()
		}

		accounts = append(accounts, account)
	}

	if len(skippedAccounts) > 0 {
		notes = append(notes, fmt.Sprintf("%d 个凭证在当前窗口没有可分析的主指标或趋势数据，已单独列在 skipped 中，未计入健康计数。", len(skippedAccounts)))
	}
	if len(accounts) == 0 {
		notes = append(notes, "没有可分析的主指标数据。")
	}

	if filter.Scope == "account" {
		for _, credential := range visible {
			if credential.ID == accountID {
				filter.Account = credential.Name
				break
			}
		}
	}

	payload := insightsPayload{
		GeneratedAt: now.Unix(),
		Filter:      filter,
		DataWindow:  dataWindow,
		KPIs:        kpis,
		Accounts:    accounts,
		Skipped:     skippedAccounts,
		Notes:       notes,
	}
	return payload, dataWindow, nil
}

// insightPrimaryMetric mirrors the trends fallback order: latest snapshot
// metric first, then the newest raw sample for the primary metric id.
func insightPrimaryMetric(ctx context.Context, workspaceID string, s *Server, credentialID string, snapshot *model.Snapshot, since int64) *model.NormalizedUsageMetric {
	if snapshot != nil {
		if metric := analytics.PrimaryMetric(snapshot.Metrics); metric != nil {
			return metric
		}
	}
	ids, err := s.store.ListSampleMetricIDs(ctx, workspaceID, credentialID, since)
	if err != nil || len(ids) == 0 {
		return nil
	}
	sample, err := s.store.LatestRawSample(ctx, workspaceID, credentialID, ids[0])
	if err != nil || sample == nil {
		return nil
	}
	return metricFromSample(*sample)
}

func latestPercent(points []analytics.SeriesPoint, fallback *float64) *float64 {
	var value *float64
	for _, point := range points {
		if point.Percent != nil {
			copied := *point.Percent
			value = &copied
		}
	}
	if value != nil {
		return value
	}
	if fallback != nil {
		copied := *fallback
		return &copied
	}
	return nil
}

func latestBalance(points []analytics.SeriesPoint, fallback *float64) *float64 {
	var value *float64
	for _, point := range points {
		if point.Balance != nil {
			copied := *point.Balance
			value = &copied
		}
	}
	if value != nil {
		return value
	}
	if fallback != nil {
		copied := *fallback
		return &copied
	}
	return nil
}

func percentBounds(points []analytics.SeriesPoint, fallback *float64) (*float64, *float64) {
	var minValue, maxValue *float64
	consider := func(value *float64) {
		if value == nil {
			return
		}
		if minValue == nil || *value < *minValue {
			copied := *value
			minValue = &copied
		}
		if maxValue == nil || *value > *maxValue {
			copied := *value
			maxValue = &copied
		}
	}
	for _, point := range points {
		consider(point.Percent)
		consider(point.MinPercent)
		consider(point.MaxPercent)
	}
	if minValue == nil {
		consider(fallback)
	}
	return minValue, maxValue
}

func balanceBounds(points []analytics.SeriesPoint, fallback *float64) (*float64, *float64) {
	var minValue, maxValue *float64
	consider := func(value *float64) {
		if value == nil {
			return
		}
		if minValue == nil || *value < *minValue {
			copied := *value
			minValue = &copied
		}
		if maxValue == nil || *value > *maxValue {
			copied := *value
			maxValue = &copied
		}
	}
	for _, point := range points {
		consider(point.Balance)
		consider(point.MinBalance)
		consider(point.MaxBalance)
	}
	if minValue == nil {
		consider(fallback)
	}
	return minValue, maxValue
}

func balanceEndpoints(points []analytics.SeriesPoint, fallback *float64) (*float64, *float64) {
	var start, end *float64
	for _, point := range points {
		if point.Balance == nil {
			continue
		}
		if start == nil {
			copied := *point.Balance
			start = &copied
		}
		copied := *point.Balance
		end = &copied
	}
	if start == nil && fallback != nil {
		copied := *fallback
		start = &copied
		end = &copied
	}
	return start, end
}

// percentDailyConsumption sums upward movements so quota resets (downward
// jumps) do not subtract from consumption, then converts the total to a daily
// rate. It returns nil when fewer than two readings exist.
func percentDailyConsumption(points []analytics.SeriesPoint, windowDays float64) *float64 {
	var previous *float64
	readings := 0
	consumed := 0.0
	for _, point := range points {
		if point.Percent == nil {
			continue
		}
		readings++
		value := *point.Percent
		if previous != nil && value > *previous {
			consumed += value - *previous
		}
		previous = &value
	}
	if readings < 2 {
		return nil
	}
	if windowDays <= 0 {
		windowDays = 1
	}
	rate := consumed / windowDays
	return &rate
}

func balanceDailyConsumption(ctx context.Context, workspaceID string, s *Server, credentialID, metricID string, from, to int64, windowDays float64) *float64 {
	if windowDays < 1 {
		// DailyConsumption works in whole local days; scaling a partial day to a
		// full day would fabricate a rate, so report "insufficient data".
		return nil
	}
	points, err := s.analytics.DailyConsumption(ctx, workspaceID, credentialID, metricID, from, to)
	if err != nil {
		slog.Warn("insights daily consumption failed", "credential", credentialID, "error", mtcrypto.Scrub(err.Error()))
		return nil
	}
	if len(points) == 0 {
		return nil
	}
	consumed := 0.0
	for _, point := range points {
		consumed += point.Consumed
	}
	if windowDays <= 0 {
		windowDays = 1
	}
	rate := consumed / windowDays
	return &rate
}
