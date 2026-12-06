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

// InsightKPIs is the global snapshot included in the prompt.
type InsightKPIs struct {
	TotalAccounts      int      `json:"totalAccounts"`
	EnabledAccounts    int      `json:"enabledAccounts"`
	DisabledAccounts   int      `json:"disabledAccounts"`
	WarningAccounts    int      `json:"warningAccounts"`
	CriticalAccounts   int      `json:"criticalAccounts"`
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

// InsightsResponse is the GET /api/v1/insights contract for a configured
// provider. generatedAt is Unix seconds.
type InsightsResponse struct {
	Enabled     bool                `json:"enabled"`
	Provider    string              `json:"provider"`
	Model       string              `json:"model"`
	GeneratedAt int64               `json:"generatedAt"`
	DataWindow  *InsightDataWindow  `json:"dataWindow"`
	Summary     string              `json:"summary"`
	Highlights  []InsightHighlight  `json:"highlights"`
	Suggestions []InsightSuggestion `json:"suggestions"`
	Caveats     []string            `json:"caveats"`
	Cached      bool                `json:"cached"`
}

// insightsDisabledResponse matches the documented not-configured body exactly.
type insightsDisabledResponse struct {
	Enabled bool   `json:"enabled"`
	Reason  string `json:"reason"`
}

// insightsPayload is the aggregate sent to the model. It intentionally never
// contains raw series points, secrets or error bodies.
type insightsPayload struct {
	GeneratedAt int64             `json:"generatedAt"`
	Filter      insightsFilter    `json:"filter"`
	DataWindow  InsightDataWindow `json:"dataWindow"`
	KPIs        InsightKPIs       `json:"kpis"`
	Accounts    []insightAccount  `json:"accounts"`
	Notes       []string          `json:"notes"`
}

type insightsFilter struct {
	Scope     string `json:"scope"`
	AccountID string `json:"accountId,omitempty"`
	Account   string `json:"account,omitempty"`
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
