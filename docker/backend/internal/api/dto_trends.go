package api

import (
	"github.com/mytoken/server/internal/analytics"
	"github.com/mytoken/server/internal/model"
)

// TrendAccount identifies the account a series belongs to.
type TrendAccount struct {
	ID           string             `json:"id"`
	Name         string             `json:"name"`
	ProviderID   string             `json:"providerId"`
	HealthStatus model.HealthStatus `json:"healthStatus"`
	Kind         model.SnapshotKind `json:"kind"`
}

// TrendMetric is the metric rendered by the trend chart.
type TrendMetric struct {
	ID           string               `json:"id"`
	Label        string               `json:"label"`
	Semantic     model.MetricSemantic `json:"semantic"`
	UsedPercent  *float64             `json:"usedPercent"`
	BalanceValue *float64             `json:"balanceValue"`
	Value        *float64             `json:"value"`
	Currency     string               `json:"currency"`
	ResetAt      *int64               `json:"resetAt"`
}

// TrendReferenceLine is a dashed threshold on the utilization chart.
type TrendReferenceLine struct {
	Value float64 `json:"value"`
	Label string  `json:"label"`
}

// TrendUptime is the trailing-24h success ratio (nil when no attempt exists).
type TrendUptime struct {
	Ratio       *float64 `json:"ratio"`
	Successes   int64    `json:"successes"`
	Attempts    int64    `json:"attempts"`
	WindowHours int      `json:"windowHours"`
}

// TrendAnomaly is one recent failed collection attempt.
type TrendAnomaly struct {
	At         int64  `json:"at"`
	Status     string `json:"status"`
	HTTPStatus *int   `json:"httpStatus"`
}

// TrendCompareRow is one account's current water level for the cross-provider
// comparison view.
type TrendCompareRow struct {
	AccountID    string               `json:"accountId"`
	Name         string               `json:"name"`
	ProviderID   string               `json:"providerId"`
	HealthStatus model.HealthStatus   `json:"healthStatus"`
	MetricID     string               `json:"metricId"`
	MetricLabel  string               `json:"metricLabel"`
	Semantic     model.MetricSemantic `json:"semantic"`
	Percent      *float64             `json:"percent"`
	Balance      *float64             `json:"balance"`
	Currency     string               `json:"currency"`
	Uptime24h    *float64             `json:"uptime24h"`
}

// TrendAccountSeries carries one active credential's series for the
// multi-provider overview chart in GET /api/v1/trends.
type TrendAccountSeries struct {
	Account       TrendAccount            `json:"account"`
	Metric        *TrendMetric            `json:"metric"`
	Points        []analytics.SeriesPoint `json:"points"`
	DataSource    string                  `json:"dataSource"`
	Uptime24h     *float64                `json:"uptime24h"`
	LatestPercent *float64                `json:"latestPercent"`
	PeakPercent   *float64                `json:"peakPercent"`
	LatestBalance *float64                `json:"latestBalance"`
	Currency      string                  `json:"currency"`
}

// TrendsResponse is the GET /api/v1/trends contract.
type TrendsResponse struct {
	Account        *TrendAccount              `json:"account"`
	Metric         *TrendMetric               `json:"metric"`
	Range          string                     `json:"range"`
	WindowMinutes  int                        `json:"windowMinutes"`
	From           int64                      `json:"from"`
	To             int64                      `json:"to"`
	BucketSec      int64                      `json:"bucketSec"`
	Points         []analytics.SeriesPoint    `json:"points"`
	Accounts       []TrendAccountSeries       `json:"accounts"`
	DataSource     string                     `json:"dataSource"`
	ReferenceLines []TrendReferenceLine       `json:"referenceLines"`
	HitCount       int                        `json:"hitCount"`
	HitWindowDays  int                        `json:"hitWindowDays"`
	ETA            *analytics.ETAResult       `json:"eta"`
	DailyBurn      []analytics.DailyBurnPoint `json:"dailyBurn"`
	Uptime         TrendUptime                `json:"uptime"`
	Anomalies      []TrendAnomaly             `json:"anomalies"`
	CompareRows    []TrendCompareRow          `json:"compareRows"`
	Empty          bool                       `json:"empty"`
}
