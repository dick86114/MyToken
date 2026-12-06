package api

// InsightDataWindow describes the aggregation window sent to the model and
// shown in the panel.
type InsightDataWindow struct {
	Range         string  `json:"range"`
	WindowMinutes int     `json:"windowMinutes"`
	From          int64   `json:"from"`
	To            int64   `json:"to"`
	BucketSec     int64   `json:"bucketSec"`
	HistoryDays   float64 `json:"historyDays"`
}

// InsightKPIs is the global snapshot included in the prompt. Health counters
// (warning/critical/stale) cover only the accounts included in the analysis,
// and therefore always equal the health values in Accounts. Accounts without an
// analyzable metric are counted in SkippedAccounts and listed in Skipped; they
// never contribute to warning/critical.
type InsightKPIs struct {
	TotalAccounts      int      `json:"totalAccounts"`
	EnabledAccounts    int      `json:"enabledAccounts"`
	DisabledAccounts   int      `json:"disabledAccounts"`
	AnalyzedAccounts   int      `json:"analyzedAccounts"`
	SkippedAccounts    int      `json:"skippedAccounts"`
	WarningAccounts    int      `json:"warningAccounts"`
	CriticalAccounts   int      `json:"criticalAccounts"`
	StaleAccounts      int      `json:"staleAccounts"`
	SyncSuccessRate24h *float64 `json:"syncSuccessRate24h"`
	SyncTotal24h       int64    `json:"syncTotal24h"`
	SyncFailed24h      int64    `json:"syncFailed24h"`
	ActiveAlerts       int      `json:"activeAlerts"`
}

// InsightHighlight is one tone-coded observation returned by the model.
type InsightHighlight struct {
	Tone    string  `json:"tone"`
	Title   string  `json:"title"`
	Detail  string  `json:"detail"`
	Account *string `json:"account"`
}

// InsightSuggestion is one prioritized recommendation returned by the model.
type InsightSuggestion struct {
	Priority string `json:"priority"`
	Text     string `json:"text"`
	Reason   string `json:"reason"`
}

// InsightStats describes how the analysis was produced. A cache hit keeps the
// original generation metrics and flips cached to true.
type InsightStats struct {
	DurationMs   int64  `json:"durationMs"`
	InputTokens  int    `json:"inputTokens"`
	OutputTokens int    `json:"outputTokens"`
	TotalTokens  int    `json:"totalTokens"`
	Provider     string `json:"provider"`
	Model        string `json:"model"`
	Cached       bool   `json:"cached"`
	GeneratedAt  int64  `json:"generatedAt"`
}

// InsightsResponse is the GET /api/v1/insights contract for a configured
// provider. generatedAt is Unix seconds. cacheTtlMinutes is the effective
// refresh interval (0 = manual) so the browser can decide when to revalidate
// without a second settings request.
type InsightsResponse struct {
	Enabled         bool                `json:"enabled"`
	Provider        string              `json:"provider"`
	Model           string              `json:"model"`
	GeneratedAt     int64               `json:"generatedAt"`
	DataWindow      *InsightDataWindow  `json:"dataWindow"`
	Summary         string              `json:"summary"`
	Highlights      []InsightHighlight  `json:"highlights"`
	Suggestions     []InsightSuggestion `json:"suggestions"`
	Caveats         []string            `json:"caveats"`
	Cached          bool                `json:"cached"`
	CacheTTLMinutes int                 `json:"cacheTtlMinutes"`
	Stats           *InsightStats       `json:"stats"`
}

// insightsDisabledResponse matches the documented not-configured body exactly.
type insightsDisabledResponse struct {
	Enabled bool   `json:"enabled"`
	Reason  string `json:"reason"`
}

// insightsPayload is the aggregate sent to the model. It intentionally never
// contains raw series points, secrets or error bodies.
type insightsPayload struct {
	GeneratedAt int64                   `json:"generatedAt"`
	Filter      insightsFilter          `json:"filter"`
	DataWindow  InsightDataWindow       `json:"dataWindow"`
	KPIs        InsightKPIs             `json:"kpis"`
	Accounts    []insightAccount        `json:"accounts"`
	Skipped     []insightSkippedAccount `json:"skipped"`
	Notes       []string                `json:"notes"`
}

type insightsFilter struct {
	Scope     string `json:"scope"`
	AccountID string `json:"accountId,omitempty"`
	Account   string `json:"account,omitempty"`
}

// insightSkippedAccount is a visible credential that has no analyzable metric
// in this window. It is reported apart from the health counters so the model
// cannot mistake "no data" for "critical".
type insightSkippedAccount struct {
	Name     string `json:"name"`
	Provider string `json:"provider"`
	Enabled  bool   `json:"enabled"`
	Reason   string `json:"reason"`
}

type insightAccount struct {
	Name             string   `json:"name"`
	Provider         string   `json:"provider"`
	Kind             string   `json:"kind"`
	Health           string   `json:"health"`
	Enabled          bool     `json:"enabled"`
	MetricLabel      string   `json:"metricLabel"`
	Semantic         string   `json:"semantic"`
	Unit             string   `json:"unit"`
	Current          *float64 `json:"current"`
	WindowMin        *float64 `json:"windowMin"`
	WindowMax        *float64 `json:"windowMax"`
	DailyConsumption *float64 `json:"dailyConsumption"`
	ResetAt          *int64   `json:"resetAt"`
	ResetInMinutes   *int64   `json:"resetInMinutes"`
	CrossedWarning   bool     `json:"crossed80"`
	CrossedCritical  bool     `json:"crossed95"`
	BalanceStart     *float64 `json:"balanceStart"`
	BalanceEnd       *float64 `json:"balanceEnd"`
	BalanceChange    *float64 `json:"balanceChange"`
	Uptime24h        *float64 `json:"uptime24h"`
	SamplePoints     int      `json:"samplePoints"`
}
