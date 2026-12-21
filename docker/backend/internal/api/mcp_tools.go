package api

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"sort"
	"strings"
	"time"

	_ "embed"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
)

// mcpServerVersion is reported to MCP clients. The build overrides version in
// cmd/mytoken-server/main.go; the protocol identity stays stable.
const mcpServerVersion = "0.2.0"

// providerCapabilitiesJSON is the shared/provider-contracts capability matrix
// embedded at build time so the binary never reads the repository at runtime.
//
//go:embed provider_capabilities.json
var providerCapabilitiesJSON []byte

type mcpTool struct {
	Name        string         `json:"name"`
	Title       string         `json:"title,omitempty"`
	Description string         `json:"description"`
	InputSchema map[string]any `json:"inputSchema"`
}

func objectSchema(properties map[string]any) map[string]any {
	return map[string]any{
		"type":                 "object",
		"properties":           properties,
		"additionalProperties": false,
	}
}

func objectSchemaRequired(properties map[string]any, required ...string) map[string]any {
	schema := objectSchema(properties)
	if len(required) > 0 {
		schema["required"] = required
	}
	return schema
}

func stringProperty(description string) map[string]any {
	return map[string]any{"type": "string", "description": description}
}

func mcpTools() []mcpTool {
	return []mcpTool{
		{
			Name:        "get_usage_summary",
			Title:       "Usage summary",
			Description: "Cached quota and balance for every account, health status, recommended routing order (healthiest first) and today's upstream calls saved. Never contacts a provider.",
			InputSchema: objectSchema(map[string]any{
				"provider":   stringProperty("Optional provider ID filter, e.g. glm or deepseek"),
				"account_id": stringProperty("Optional credential/account ID filter"),
			}),
		},
		{
			Name:        "get_account_detail",
			Title:       "Account detail",
			Description: "Full cached metric list, allowed models, reset countdowns and 24h availability for one account. Never includes secrets.",
			InputSchema: objectSchemaRequired(map[string]any{
				"account_id": stringProperty("Credential/account ID"),
			}, "account_id"),
		},
		{
			Name:        "get_usage_trend",
			Title:       "Usage trend",
			Description: "Downsampled history for one account metric over 24h, 7d or 30d, plus cycle limit hits or balance burn/ETA. Reads SQLite only.",
			InputSchema: objectSchemaRequired(map[string]any{
				"account_id": stringProperty("Credential/account ID"),
				"range": map[string]any{
					"type": "string", "enum": []string{"24h", "7d", "30d"}, "default": "24h",
					"description": "Trailing window",
				},
				"metric_id": stringProperty("Optional metric ID; defaults to the account's primary metric"),
			}, "account_id"),
		},
		{
			Name:        "list_alerts",
			Title:       "Active & persisted alerts",
			Description: "Persistent alerts from alert_history/alert_dedup combined with enabled account snapshot health (warning, critical, auth_failed, stale). Reads SQLite only.",
			InputSchema: objectSchema(map[string]any{
				"status": map[string]any{
					"type": "string", "enum": []string{"active", "all"}, "default": "active",
					"description": "Filter alerts: 'active' merges unrecovered alerts with unhealthy enabled snapshot states; 'all' returns persisted delivery history from alert_history.",
				},
				"limit": map[string]any{"type": "integer", "minimum": 1, "maximum": 200, "default": 50},
			}),
		},
		{
			Name:        "get_provider_capabilities",
			Title:       "Provider capabilities",
			Description: "The embedded cross-platform provider capability matrix (credential kinds, quota/balance/reset support).",
			InputSchema: objectSchema(map[string]any{}),
		},
		{
			Name:        "trigger_refresh",
			Title:       "Trigger refresh",
			Description: "Queue a scheduler refresh for one account or all accounts. Requires the refresh scope. The 30s cooldown and 429 backoff are enforced; a cooled-down call returns accepted=false without any upstream request.",
			InputSchema: objectSchema(map[string]any{
				"account_id": stringProperty("Optional credential/account ID; omit for a full refresh"),
			}),
		},
	}
}

type mcpToolContent struct {
	Type string `json:"type"`
	Text string `json:"text"`
}

type mcpToolResult struct {
	Content           []mcpToolContent `json:"content"`
	StructuredContent any              `json:"structuredContent,omitempty"`
	IsError           bool             `json:"isError,omitempty"`
}

func textToolResult(value any) mcpToolResult {
	encoded, err := json.Marshal(value)
	if err != nil {
		return errorToolResult("could not encode tool output")
	}
	return mcpToolResult{
		Content:           []mcpToolContent{{Type: "text", Text: string(encoded)}},
		StructuredContent: value,
	}
}

func errorToolResult(message string) mcpToolResult {
	return mcpToolResult{
		Content: []mcpToolContent{{Type: "text", Text: message}},
		IsError: true,
	}
}

func (s *Server) handleMCPToolCall(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (any, *mcpError) {
	var params struct {
		Name      string          `json:"name"`
		Arguments json.RawMessage `json:"arguments"`
	}
	if err := json.Unmarshal(raw, &params); err != nil || strings.TrimSpace(params.Name) == "" {
		return nil, &mcpError{Code: rpcInvalidParams, Message: "params.name is required"}
	}
	if params.Name == "trigger_refresh" {
		if !principal.HasScope(ScopeRefresh) {
			return nil, &mcpError{
				Code:    rpcInsufficient,
				Message: "insufficient scope: refresh is required for trigger_refresh",
				Data:    map[string]any{"status": http.StatusForbidden, "requiredScope": ScopeRefresh},
			}
		}
	} else if !isMCPReadTool(params.Name) {
		return nil, &mcpError{Code: rpcInvalidParams, Message: "unknown tool: " + params.Name}
	}

	result, rpcErr := s.runMCPTool(ctx, principal, params.Name, params.Arguments)
	if rpcErr != nil {
		return nil, rpcErr
	}
	if params.Name != "trigger_refresh" {
		// One recorded hit per read tool call: the Prometheus counter and the
		// dashboard cache-hit ratio reflect MCP traffic too.
		s.recordCacheHitSource(ctx, "mcp")
	}
	return result, nil
}

func isMCPReadTool(name string) bool {
	switch name {
	case "get_usage_summary", "get_account_detail", "get_usage_trend",
		"list_alerts", "get_provider_capabilities":
		return true
	}
	return false
}

func (s *Server) runMCPTool(ctx context.Context, principal *TokenPrincipal, name string, raw json.RawMessage) (mcpToolResult, *mcpError) {
	switch name {
	case "get_usage_summary":
		return s.toolUsageSummary(ctx, principal, raw)
	case "get_account_detail":
		return s.toolAccountDetail(ctx, principal, raw)
	case "get_usage_trend":
		return s.toolUsageTrend(ctx, principal, raw)
	case "list_alerts":
		return s.toolListAlerts(ctx, principal, raw)
	case "get_provider_capabilities":
		return s.toolProviderCapabilities()
	case "trigger_refresh":
		return s.toolTriggerRefresh(ctx, principal, raw)
	default:
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "unknown tool: " + name}
	}
}

// ---- shared MCP output shapes (never include keySuffix, maskedSecret, accessKeyID or metadata) ----

type mcpMetric struct {
	ID               string               `json:"id"`
	Label            string               `json:"label"`
	Semantic         model.MetricSemantic `json:"semantic"`
	UsedPercent      *float64             `json:"usedPercent"`
	BalanceValue     *float64             `json:"balanceValue"`
	Value            *float64             `json:"value"`
	Currency         string               `json:"currency"`
	ResetAt          *int64               `json:"resetAt"`
	ResetInSeconds   *int64               `json:"resetInSeconds"`
	RemainingPercent *float64             `json:"remainingPercent"`
}

type mcpAccount struct {
	AccountID        string             `json:"accountId"`
	Name             string             `json:"name"`
	ProviderID       string             `json:"providerId"`
	HealthStatus     model.HealthStatus `json:"healthStatus"`
	Kind             model.SnapshotKind `json:"kind"`
	PlanName         string             `json:"planName"`
	StatusText       string             `json:"statusText"`
	BillingMode      string             `json:"billingMode"`
	Enabled          bool               `json:"enabled"`
	CachedAt         int64              `json:"cachedAt"`
	LastError        string             `json:"lastError"`
	Metrics          []mcpMetric        `json:"metrics"`
	AllowedModels    []string           `json:"allowedModels,omitempty"`
	Uptime24h        *float64           `json:"uptime24h,omitempty"`
	UpstreamAttempts *int64             `json:"upstreamAttempts24h,omitempty"`
	ResetAts         map[string]int64   `json:"resetAt,omitempty"`
	SubscriptionEnd  *int64             `json:"subscriptionEndAt"`
}

type mcpRouteEntry struct {
	AccountID        string             `json:"accountId"`
	Name             string             `json:"name"`
	ProviderID       string             `json:"providerId"`
	HealthStatus     model.HealthStatus `json:"healthStatus"`
	MetricID         string             `json:"metricId,omitempty"`
	RemainingPercent *float64           `json:"remainingPercent"`
	Balance          *float64           `json:"balance,omitempty"`
	Currency         string             `json:"currency,omitempty"`
}

type mcpSummaryOutput struct {
	Accounts                []mcpAccount    `json:"accounts"`
	KPIs                    SummaryKPIs     `json:"kpis"`
	RecommendedRoutingOrder []mcpRouteEntry `json:"recommendedRoutingOrder"`
	CachedAt                int64           `json:"cachedAt"`
	UpstreamCallsSavedToday int64           `json:"upstreamCallsSavedToday"`
}

func mcpMetricFrom(metric model.NormalizedUsageMetric, now int64) mcpMetric {
	output := mcpMetric{
		ID:           metric.ID,
		Label:        metric.Label,
		Semantic:     metric.Semantic,
		UsedPercent:  metric.UsedPercent,
		BalanceValue: metric.BalanceValue,
		Value:        metric.Value,
		Currency:     metric.Currency,
		ResetAt:      metric.ResetAt,
	}
	if metric.Semantic == model.SemanticUsedQuota && metric.UsedPercent != nil {
		remaining := 100 - *metric.UsedPercent
		if remaining < 0 {
			remaining = 0
		}
		if remaining > 100 {
			remaining = 100
		}
		output.RemainingPercent = &remaining
	}
	if metric.ResetAt != nil && *metric.ResetAt > now {
		seconds := *metric.ResetAt - now
		output.ResetInSeconds = &seconds
	}
	return output
}

func mcpAccountFrom(account SummaryAccount, now int64) mcpAccount {
	metrics := make([]mcpMetric, 0, len(account.Metrics))
	for _, metric := range account.Metrics {
		metrics = append(metrics, mcpMetricFrom(metric, now))
	}
	return mcpAccount{
		AccountID:       account.ID,
		Name:            account.Name,
		ProviderID:      account.ProviderID,
		HealthStatus:    account.HealthStatus,
		Kind:            account.Kind,
		PlanName:        account.PlanName,
		StatusText:      account.StatusText,
		BillingMode:     account.BillingMode,
		Enabled:         account.Enabled,
		CachedAt:        account.FetchedAt,
		LastError:       account.LastError,
		Metrics:         metrics,
		SubscriptionEnd: account.SubscriptionEndAt,
	}
}

func buildMCPRouting(accounts []mcpAccount) []mcpRouteEntry {
	entries := make([]mcpRouteEntry, 0, len(accounts))
	for _, account := range accounts {
		if !account.Enabled {
			continue
		}
		if account.HealthStatus != model.HealthNormal && account.HealthStatus != model.HealthWarning {
			continue
		}
		entry := mcpRouteEntry{
			AccountID:    account.AccountID,
			Name:         account.Name,
			ProviderID:   account.ProviderID,
			HealthStatus: account.HealthStatus,
		}
		for _, metric := range account.Metrics {
			if metric.Semantic == model.SemanticUsedQuota && metric.RemainingPercent != nil {
				remaining := *metric.RemainingPercent
				entry.MetricID = metric.ID
				entry.RemainingPercent = &remaining
				break
			}
			if entry.Balance == nil {
				for _, candidate := range account.Metrics {
					if candidate.Semantic == model.SemanticBalance && candidate.BalanceValue != nil {
						balance := *candidate.BalanceValue
						entry.Balance = &balance
						entry.Currency = candidate.Currency
						break
					}
				}
			}
		}
		entries = append(entries, entry)
	}
	sort.SliceStable(entries, func(i, j int) bool {
		left, right := entries[i], entries[j]
		if (left.RemainingPercent != nil) != (right.RemainingPercent != nil) {
			return left.RemainingPercent != nil
		}
		if left.RemainingPercent != nil && right.RemainingPercent != nil && *left.RemainingPercent != *right.RemainingPercent {
			return *left.RemainingPercent > *right.RemainingPercent
		}
		if left.Balance != nil && right.Balance != nil && *left.Balance != *right.Balance {
			return *left.Balance > *right.Balance
		}
		if left.ProviderID != right.ProviderID {
			return left.ProviderID < right.ProviderID
		}
		return left.AccountID < right.AccountID
	})
	return entries
}

func (s *Server) mcpSummaryOutput(ctx context.Context, principal *TokenPrincipal, provider, accountID string) (*mcpSummaryOutput, error) {
	summary, err := s.buildSummaryFor(ctx, principal.WorkspaceID, principal)
	if err != nil {
		return nil, err
	}
	now := s.now().Unix()
	output := &mcpSummaryOutput{
		Accounts:                make([]mcpAccount, 0, len(summary.Accounts)),
		KPIs:                    summary.KPIs,
		CachedAt:                summary.RefreshedAt,
		RecommendedRoutingOrder: []mcpRouteEntry{},
	}
	for _, account := range summary.Accounts {
		if provider != "" && !strings.EqualFold(account.ProviderID, provider) {
			continue
		}
		if accountID != "" && account.ID != accountID {
			continue
		}
		output.Accounts = append(output.Accounts, mcpAccountFrom(account, now))
	}
	output.RecommendedRoutingOrder = buildMCPRouting(output.Accounts)
	if hits, _, err := s.store.CacheHitStats(ctx, utcDayStart(s.now())); err == nil {
		output.UpstreamCallsSavedToday = hits
	}
	return output, nil
}

func (s *Server) toolUsageSummary(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (mcpToolResult, *mcpError) {
	var args struct {
		Provider     string `json:"provider"`
		AccountID    string `json:"account_id"`
		AccountIDAlt string `json:"accountId"`
	}
	if len(raw) > 0 && string(raw) != "null" {
		if err := json.Unmarshal(raw, &args); err != nil {
			return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "invalid arguments for get_usage_summary"}
		}
	}
	accountID := args.AccountID
	if accountID == "" {
		accountID = args.AccountIDAlt
	}
	output, err := s.mcpSummaryOutput(ctx, principal, strings.TrimSpace(args.Provider), strings.TrimSpace(accountID))
	if err != nil {
		slog.Error("mcp summary failed", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not read cached summary"}
	}
	return textToolResult(output), nil
}

func (s *Server) toolAccountDetail(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (mcpToolResult, *mcpError) {
	var args struct {
		AccountID    string `json:"account_id"`
		AccountIDAlt string `json:"accountId"`
	}
	if err := json.Unmarshal(raw, &args); err != nil {
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "invalid arguments for get_account_detail"}
	}
	accountID := args.AccountID
	if accountID == "" {
		accountID = args.AccountIDAlt
	}
	accountID = strings.TrimSpace(accountID)
	if accountID == "" {
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "account_id is required"}
	}
	credential, err := s.store.GetCredential(ctx, principal.WorkspaceID, accountID)
	if errors.Is(err, model.ErrCredentialNotFound) {
		return errorToolResult("account not found"), nil
	}
	if err != nil {
		slog.Error("mcp account lookup failed", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not load account"}
	}
	if !principal.AllowsCredential(accountID) {
		return errorToolResult("account is not allowed for this token"), nil
	}
	snapshot, err := s.store.GetLatestSnapshot(ctx, principal.WorkspaceID, accountID)
	if err != nil {
		slog.Error("mcp snapshot lookup failed", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not load account snapshot"}
	}
	account := s.buildAccount(*credential, snapshot)
	now := s.now().Unix()
	output := mcpAccountFrom(account, now)
	if snapshot != nil {
		if snapshot.AllowedModels == nil {
			output.AllowedModels = []string{}
		} else {
			output.AllowedModels = snapshot.AllowedModels
		}
		output.ResetAts = make(map[string]int64)
		for _, metric := range snapshot.Metrics {
			if metric.ResetAt != nil {
				output.ResetAts[metric.ID] = *metric.ResetAt
			}
		}
	}
	if stat, err := s.store.UptimeStats(ctx, principal.WorkspaceID, accountID, s.now().Add(-24*time.Hour).Unix()); err == nil {
		output.Uptime24h = stat.Ratio()
		attempts := stat.Attempts
		output.UpstreamAttempts = &attempts
	}
	return textToolResult(output), nil
}

var mcpTrendWindows = map[string]trendWindow{
	"24h": {key: "24h", span: 24 * 3600, bucket: 300},
	"7d":  {key: "7d", span: 7 * 24 * 3600, bucket: 3600},
	"30d": {key: "30d", span: 30 * 24 * 3600, bucket: 6 * 3600},
}

type mcpTrendOutput struct {
	AccountID  string                     `json:"accountId"`
	Account    string                     `json:"accountName"`
	ProviderID string                     `json:"providerId"`
	MetricID   string                     `json:"metricId"`
	Metric     string                     `json:"metricLabel"`
	Semantic   model.MetricSemantic       `json:"semantic"`
	Range      string                     `json:"range"`
	From       int64                      `json:"from"`
	To         int64                      `json:"to"`
	BucketSec  int64                      `json:"bucketSec"`
	DataSource string                     `json:"dataSource"`
	Points     []analytics.SeriesPoint    `json:"points"`
	HitCount   int                        `json:"hitCount"`
	ETA        *analytics.ETAResult       `json:"eta"`
	DailyBurn  []analytics.DailyBurnPoint `json:"dailyBurn"`
	Uptime     TrendUptime                `json:"uptime"`
	Empty      bool                       `json:"empty"`
}

func (s *Server) toolUsageTrend(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (mcpToolResult, *mcpError) {
	var args struct {
		AccountID    string `json:"account_id"`
		AccountIDAlt string `json:"accountId"`
		Range        string `json:"range"`
		MetricID     string `json:"metric_id"`
		MetricIDAlt  string `json:"metricId"`
	}
	if err := json.Unmarshal(raw, &args); err != nil {
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "invalid arguments for get_usage_trend"}
	}
	accountID := args.AccountID
	if accountID == "" {
		accountID = args.AccountIDAlt
	}
	accountID = strings.TrimSpace(accountID)
	if accountID == "" {
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "account_id is required"}
	}
	rangeKey := strings.ToLower(strings.TrimSpace(args.Range))
	if rangeKey == "" {
		rangeKey = "24h"
	}
	window, ok := mcpTrendWindows[rangeKey]
	if !ok {
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "range must be one of 24h, 7d, 30d"}
	}
	metricID := strings.TrimSpace(args.MetricID)
	if metricID == "" {
		metricID = strings.TrimSpace(args.MetricIDAlt)
	}

	credential, _, metric, failure := s.resolveTrendTarget(ctx, principal.WorkspaceID, accountID, metricID)
	if failure != nil {
		switch failure.status {
		case http.StatusNotFound:
			return errorToolResult("account not found"), nil
		case http.StatusBadRequest:
			return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: failure.message}
		default:
			return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: failure.message}
		}
	}
	if !principal.AllowsCredential(accountID) {
		return errorToolResult("account is not allowed for this token"), nil
	}
	now := s.now()
	from := now.Unix() - window.span
	to := now.Unix()
	output := mcpTrendOutput{
		AccountID:  credential.ID,
		Account:    credential.Name,
		ProviderID: credential.ProviderID,
		Range:      window.key,
		From:       from,
		To:         to,
		BucketSec:  window.bucket,
		DataSource: "raw",
		Points:     []analytics.SeriesPoint{},
		DailyBurn:  []analytics.DailyBurnPoint{},
		Uptime:     TrendUptime{WindowHours: 24},
	}
	if metric == nil {
		output.Empty = true
		return textToolResult(output), nil
	}
	output.MetricID = metric.ID
	output.Metric = metric.Label
	output.Semantic = metric.Semantic

	series, err := s.analytics.Series(ctx, principal.WorkspaceID, accountID, metric.ID, from, to, window.bucket)
	if err != nil {
		slog.Error("mcp trend series failed", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not build trend series"}
	}
	output.Points = series.Points
	output.DataSource = series.Source

	switch metric.Semantic {
	case model.SemanticUsedQuota:
		if hits, err := s.analytics.Last7DayHits(ctx, principal.WorkspaceID, accountID, metric.ID, now); err == nil {
			output.HitCount = hits
		}
	case model.SemanticBalance:
		if eta, err := s.analytics.BalanceETA(ctx, principal.WorkspaceID, accountID, metric.ID, metric.Currency, metric.BalanceValue, now); err == nil {
			output.ETA = eta
		}
		if burn, err := s.analytics.DailyConsumption(ctx, principal.WorkspaceID, accountID, metric.ID, from, to); err == nil {
			output.DailyBurn = burn
		}
	}
	if stat, err := s.store.UptimeStats(ctx, principal.WorkspaceID, accountID, now.Add(-24*time.Hour).Unix()); err == nil {
		output.Uptime = TrendUptime{
			Ratio:       stat.Ratio(),
			Successes:   stat.Successes,
			Attempts:    stat.Attempts,
			WindowHours: 24,
		}
	}
	output.Empty = len(output.Points) == 0
	return textToolResult(output), nil
}

type mcpAlert struct {
	AccountID    string             `json:"accountId"`
	Name         string             `json:"name"`
	ProviderID   string             `json:"providerId"`
	HealthStatus model.HealthStatus `json:"healthStatus"`
	Severity     model.HealthStatus `json:"severity"`
	Message      string             `json:"message"`
	MetricID     string             `json:"metricId,omitempty"`
	UsedPercent  *float64           `json:"usedPercent,omitempty"`
	DetectedAt   int64              `json:"detectedAt"`
	Source       string             `json:"source"`
	Status       string             `json:"status,omitempty"`
}

type mcpAlertsOutput struct {
	Alerts []mcpAlert `json:"alerts"`
	Note   string     `json:"note"`
}

const mcpAlertsNote = "Backed by persisted alert_history and alert_dedup combined with enabled account snapshot health (warning, critical, auth_failed, stale); no provider is contacted."

func (s *Server) mcpAlerts(ctx context.Context, principal *TokenPrincipal, status string, limit int) (*mcpAlertsOutput, error) {
	normalizedStatus := strings.ToLower(strings.TrimSpace(status))
	if normalizedStatus == "" {
		normalizedStatus = "active"
	}

	workspaceID := principal.WorkspaceID
	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	credByID := make(map[string]model.Credential, len(credentials))
	for _, credential := range credentials {
		credByID[credential.ID] = credential
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		return nil, err
	}

	alerts := make([]mcpAlert, 0)
	if normalizedStatus == "all" {
		history, err := s.store.ListAlertHistory(ctx, workspaceID, storage.AlertHistoryRetention)
		if err != nil {
			return nil, err
		}
		for _, row := range history {
			if !principal.AllowsCredential(row.CredentialID) {
				continue
			}
			name := row.CredentialID
			providerID := ""
			health := model.HealthStatus(row.Severity)
			var usedPercent *float64
			if cred, ok := credByID[row.CredentialID]; ok {
				name = cred.Name
				providerID = cred.ProviderID
				if !cred.Enabled {
					health = model.HealthDisabled
				} else if snap, hasSnap := snapshots[row.CredentialID]; hasSnap {
					health = snap.HealthStatus
					usedPercent = snapshotMetricUsedPercent(snap, row.MetricID)
				}
			}
			alerts = append(alerts, mcpAlert{
				AccountID:    row.CredentialID,
				Name:         name,
				ProviderID:   providerID,
				HealthStatus: health,
				Severity:     model.HealthStatus(row.Severity),
				Message:      mtcrypto.Scrub(row.Message),
				MetricID:     row.MetricID,
				UsedPercent:  usedPercent,
				DetectedAt:   row.FiredAt,
				Source:       "history",
				Status:       row.Status,
			})
			if limit > 0 && len(alerts) >= limit {
				break
			}
		}
		return &mcpAlertsOutput{Alerts: alerts, Note: mcpAlertsNote}, nil
	}

	unrecovered, err := s.store.ListActiveUnrecoveredAlerts(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	seenCred := make(map[string]bool)
	seenCredMetric := make(map[string]bool)
	for _, row := range unrecovered {
		if !principal.AllowsCredential(row.CredentialID) {
			continue
		}
		cred, ok := credByID[row.CredentialID]
		if !ok || !cred.Enabled {
			continue
		}
		health := model.HealthStatus(row.Severity)
		var usedPercent *float64
		if snap, hasSnap := snapshots[row.CredentialID]; hasSnap {
			health = snap.HealthStatus
			usedPercent = snapshotMetricUsedPercent(snap, row.MetricID)
		}
		alerts = append(alerts, mcpAlert{
			AccountID:    row.CredentialID,
			Name:         cred.Name,
			ProviderID:   cred.ProviderID,
			HealthStatus: health,
			Severity:     model.HealthStatus(row.Severity),
			Message:      mtcrypto.Scrub(row.Message),
			MetricID:     row.MetricID,
			UsedPercent:  usedPercent,
			DetectedAt:   row.FiredAt,
			Source:       "history",
			Status:       "active",
		})
		seenCred[row.CredentialID] = true
		seenCredMetric[row.CredentialID+"\x00"+row.MetricID] = true
	}

	for _, credential := range credentials {
		if !credential.Enabled || !principal.AllowsCredential(credential.ID) {
			continue
		}
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			continue
		}
		switch snapshot.HealthStatus {
		case model.HealthWarning, model.HealthCritical, model.HealthAuthFailed, model.HealthStale:
		default:
			continue
		}
		bestMetricID, bestUsedPercent := highestUsedQuotaMetric(snapshot.Metrics)
		if bestMetricID != "" {
			if seenCredMetric[credential.ID+"\x00"+bestMetricID] {
				continue
			}
		} else if seenCred[credential.ID] {
			continue
		}
		msg := "cached health is " + string(snapshot.HealthStatus)
		if strings.TrimSpace(snapshot.LastError) != "" && (snapshot.HealthStatus == model.HealthAuthFailed || snapshot.HealthStatus == model.HealthStale) {
			msg = mtcrypto.Scrub(snapshot.LastError)
		}
		alerts = append(alerts, mcpAlert{
			AccountID:    credential.ID,
			Name:         credential.Name,
			ProviderID:   credential.ProviderID,
			HealthStatus: snapshot.HealthStatus,
			Severity:     snapshot.HealthStatus,
			Message:      msg,
			MetricID:     bestMetricID,
			UsedPercent:  bestUsedPercent,
			DetectedAt:   snapshot.FetchedAt,
			Source:       "snapshot",
			Status:       "active",
		})
	}

	rank := func(status model.HealthStatus) int {
		switch status {
		case model.HealthAuthFailed:
			return 0
		case model.HealthCritical:
			return 1
		case model.HealthWarning:
			return 2
		case model.HealthStale:
			return 3
		default:
			return 4
		}
	}
	sort.SliceStable(alerts, func(i, j int) bool {
		if rank(alerts[i].Severity) != rank(alerts[j].Severity) {
			return rank(alerts[i].Severity) < rank(alerts[j].Severity)
		}
		return alerts[i].DetectedAt > alerts[j].DetectedAt
	})
	if limit > 0 && len(alerts) > limit {
		alerts = alerts[:limit]
	}
	return &mcpAlertsOutput{Alerts: alerts, Note: mcpAlertsNote}, nil
}

func snapshotMetricUsedPercent(snapshot model.Snapshot, metricID string) *float64 {
	for _, metric := range snapshot.Metrics {
		if metric.ID == metricID && metric.UsedPercent != nil {
			used := *metric.UsedPercent
			return &used
		}
	}
	return nil
}

func highestUsedQuotaMetric(metrics []model.NormalizedUsageMetric) (string, *float64) {
	var bestID string
	var bestUsed *float64
	for _, metric := range metrics {
		if metric.Semantic != model.SemanticUsedQuota || metric.UsedPercent == nil {
			continue
		}
		if bestUsed == nil || *metric.UsedPercent > *bestUsed {
			bestID = metric.ID
			used := *metric.UsedPercent
			bestUsed = &used
		}
	}
	return bestID, bestUsed
}

func (s *Server) toolListAlerts(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (mcpToolResult, *mcpError) {
	var args struct {
		Status string `json:"status"`
		Limit  int    `json:"limit"`
	}
	if len(raw) > 0 && string(raw) != "null" {
		if err := json.Unmarshal(raw, &args); err != nil {
			return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "invalid arguments for list_alerts"}
		}
	}
	status := strings.ToLower(strings.TrimSpace(args.Status))
	switch status {
	case "", "active", "all":
	default:
		return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "status must be active or all"}
	}
	limit := args.Limit
	if limit <= 0 {
		limit = 50
	}
	if limit > 200 {
		limit = 200
	}
	output, err := s.mcpAlerts(ctx, principal, status, limit)
	if err != nil {
		slog.Error("mcp alerts failed", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not read cached alerts"}
	}
	return textToolResult(output), nil
}

func (s *Server) toolProviderCapabilities() (mcpToolResult, *mcpError) {
	// Fail loudly if the embedded matrix was replaced with invalid JSON.
	var decoded any
	if err := json.Unmarshal(providerCapabilitiesJSON, &decoded); err != nil {
		slog.Error("embedded provider capabilities are invalid", "error", mtcrypto.Scrub(err.Error()))
		return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "embedded capability matrix is invalid"}
	}
	return textToolResult(decoded), nil
}

func (s *Server) toolTriggerRefresh(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (mcpToolResult, *mcpError) {
	var args struct {
		AccountID    string `json:"account_id"`
		AccountIDAlt string `json:"accountId"`
	}
	if len(raw) > 0 && string(raw) != "null" {
		if err := json.Unmarshal(raw, &args); err != nil {
			return mcpToolResult{}, &mcpError{Code: rpcInvalidParams, Message: "invalid arguments for trigger_refresh"}
		}
	}
	accountID := strings.TrimSpace(args.AccountID)
	if accountID == "" {
		accountID = strings.TrimSpace(args.AccountIDAlt)
	}
	if accountID != "" {
		if _, err := s.store.GetCredential(ctx, principal.WorkspaceID, accountID); errors.Is(err, model.ErrCredentialNotFound) {
			return errorToolResult("account not found"), nil
		} else if err != nil {
			return mcpToolResult{}, &mcpError{Code: rpcInternalError, Message: "could not load account"}
		}
	}
	if principal.Restricted() {
		if accountID == "" {
			return errorToolResult("this token must refresh a specific allowed account"), nil
		}
		if !principal.AllowsCredential(accountID) {
			return errorToolResult("account is not allowed for this token"), nil
		}
	}
	result := s.scheduler.TriggerRefresh(ctx, scheduler.RefreshRequest{
		WorkspaceID:  principal.WorkspaceID,
		CredentialID: accountID,
		TriggerType:  "mcp",
	})
	return textToolResult(map[string]any{
		"accountId":                accountID,
		"accepted":                 result.Accepted,
		"reason":                   result.Reason,
		"cooldownRemainingSeconds": result.CooldownRemainingSeconds,
	}), nil
}

// recordCacheHitSource records a read served from the local cache.
func (s *Server) recordCacheHitSource(ctx context.Context, source string) {
	if err := s.store.IncrementCacheHit(ctx, source, utcDayStart(s.now())); err != nil {
		slog.Warn("record read cache hit failed", "error", mtcrypto.Scrub(err.Error()))
	}
}
