package api

import (
	"context"
	"encoding/csv"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const trendHitWindowDays = 7

type trendWindow struct {
	key    string
	span   int64
	bucket int64
}

var trendWindows = map[string]trendWindow{
	"24h": {key: "24h", span: 24 * 3600, bucket: 300},
	"7d":  {key: "7d", span: 7 * 24 * 3600, bucket: 3600},
	"30d": {key: "30d", span: 30 * 24 * 3600, bucket: 6 * 3600},
	"90d": {key: "90d", span: 90 * 24 * 3600, bucket: 24 * 3600},
}

type trendFailure struct {
	status  int
	code    string
	message string
}

func parseTrendWindow(r *http.Request) (trendWindow, int64, int64, bool) {
	key := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("range")))
	if key == "" {
		key = "24h"
	}
	window, ok := trendWindows[key]
	if !ok {
		return trendWindow{}, 0, 0, false
	}
	to := time.Now().Unix()
	return window, to - window.span, to, true
}

func trendQueryValue(r *http.Request, keys ...string) string {
	query := r.URL.Query()
	for _, key := range keys {
		if value := strings.TrimSpace(query.Get(key)); value != "" {
			return value
		}
	}
	return ""
}

func trendFlag(raw string) bool {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "1", "true", "yes", "on":
		return true
	}
	return false
}

func newTrendsResponse(window trendWindow, from, to int64) TrendsResponse {
	return TrendsResponse{
		Range:          window.key,
		From:           from,
		To:             to,
		BucketSec:      window.bucket,
		Points:         []analytics.SeriesPoint{},
		ReferenceLines: []TrendReferenceLine{},
		DailyBurn:      []analytics.DailyBurnPoint{},
		Anomalies:      []TrendAnomaly{},
		CompareRows:    []TrendCompareRow{},
		HitWindowDays:  trendHitWindowDays,
		Uptime:         TrendUptime{WindowHours: 24},
	}
}

func (s *Server) handleTrends(w http.ResponseWriter, r *http.Request) {
	s.recordCacheHit(r.Context())
	window, from, to, ok := parseTrendWindow(r)
	if !ok {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "range must be one of 24h, 7d, 30d, 90d")
		return
	}
	accountID := trendQueryValue(r, "account_id", "accountId")
	metricID := trendQueryValue(r, "metric_id", "metricId")
	compare := trendFlag(r.URL.Query().Get("compare"))
	now := s.now()
	principal := tokenPrincipalFrom(r.Context())
	if accountID != "" && !principal.AllowsCredential(accountID) {
		writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
		return
	}

	response := newTrendsResponse(window, from, to)

	if accountID == "" {
		rows, err := s.buildTrendCompareRows(r.Context(), now, principal)
		if err != nil {
			slog.Error("build trend comparison failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build trend comparison")
			return
		}
		response.CompareRows = rows
		response.Empty = len(rows) == 0
		writeJSON(w, http.StatusOK, response)
		return
	}

	credential, snapshot, metric, failure := s.resolveTrendTarget(r.Context(), accountID, metricID)
	if failure != nil {
		writeAPIError(w, failure.status, failure.code, failure.message)
		return
	}
	response.Account = trendAccountDTO(*credential, snapshot)
	s.fillTrendUptime(r.Context(), &response, accountID, now)

	if metric == nil {
		if compare {
			rows, err := s.buildTrendCompareRows(r.Context(), now, principal)
			if err != nil {
				slog.Error("build trend comparison failed", "error", mtcrypto.Scrub(err.Error()))
			} else {
				response.CompareRows = rows
			}
		}
		response.Empty = len(response.CompareRows) == 0
		writeJSON(w, http.StatusOK, response)
		return
	}

	response.Metric = trendMetricDTO(metric)

	series, err := s.analytics.Series(r.Context(), accountID, metric.ID, from, to, window.bucket)
	if err != nil {
		slog.Error("build trend series failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build trend series")
		return
	}
	response.Points = series.Points
	response.DataSource = series.Source

	switch metric.Semantic {
	case model.SemanticUsedQuota:
		response.ReferenceLines = []TrendReferenceLine{
			{Value: model.DefaultWarningUsedPercent, Label: "80%"},
			{Value: model.DefaultCriticalUsedPercent, Label: "95%"},
		}
		hits, err := s.analytics.Last7DayHits(r.Context(), accountID, metric.ID, now)
		if err != nil {
			slog.Warn("count trend hits failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.HitCount = hits
		}
	case model.SemanticBalance:
		eta, err := s.analytics.BalanceETA(r.Context(), accountID, metric.ID, metric.Currency, metric.BalanceValue, now)
		if err != nil {
			slog.Warn("compute trend eta failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.ETA = eta
		}
		burn, err := s.analytics.DailyConsumption(r.Context(), accountID, metric.ID, from, to)
		if err != nil {
			slog.Warn("compute daily consumption failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.DailyBurn = burn
		}
	}

	if compare {
		rows, err := s.buildTrendCompareRows(r.Context(), now, principal)
		if err != nil {
			slog.Error("build trend comparison failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.CompareRows = rows
		}
	}

	response.Empty = len(response.Points) == 0 && len(response.CompareRows) == 0
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) resolveTrendTarget(ctx context.Context, accountID, metricID string) (*model.Credential, *model.Snapshot, *model.NormalizedUsageMetric, *trendFailure) {
	credential, err := s.store.GetCredential(ctx, accountID)
	if errors.Is(err, model.ErrCredentialNotFound) {
		return nil, nil, nil, &trendFailure{status: http.StatusNotFound, code: "not_found", message: "account not found"}
	}
	if err != nil {
		slog.Error("load trend account failed", "error", mtcrypto.Scrub(err.Error()))
		return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load account"}
	}
	snapshot, err := s.store.GetLatestSnapshot(ctx, accountID)
	if err != nil {
		slog.Error("load trend snapshot failed", "error", mtcrypto.Scrub(err.Error()))
		return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load account snapshot"}
	}

	var metrics []model.NormalizedUsageMetric
	if snapshot != nil {
		metrics = snapshot.Metrics
	}

	if metricID == "" {
		if metric := analytics.PrimaryMetric(metrics); metric != nil {
			return credential, snapshot, metric, nil
		}
		ids, err := s.store.ListSampleMetricIDs(ctx, accountID, 0)
		if err != nil {
			slog.Error("list trend metrics failed", "error", mtcrypto.Scrub(err.Error()))
			return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load trend metrics"}
		}
		if len(ids) > 0 {
			sample, err := s.store.LatestRawSample(ctx, accountID, ids[0])
			if err != nil {
				slog.Error("load trend sample failed", "error", mtcrypto.Scrub(err.Error()))
				return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load trend sample"}
			}
			if sample != nil {
				return credential, snapshot, metricFromSample(*sample), nil
			}
		}
		return credential, snapshot, nil, nil
	}

	for index := range metrics {
		if metrics[index].ID == metricID {
			metric := metrics[index]
			return credential, snapshot, &metric, nil
		}
	}
	sample, err := s.store.LatestRawSample(ctx, accountID, metricID)
	if err != nil {
		slog.Error("load trend metric sample failed", "error", mtcrypto.Scrub(err.Error()))
		return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load trend metric"}
	}
	if sample == nil {
		return nil, nil, nil, &trendFailure{status: http.StatusBadRequest, code: "invalid_metric", message: "metric not found for account"}
	}
	return credential, snapshot, metricFromSample(*sample), nil
}

func metricFromSample(sample storage.UsageSample) *model.NormalizedUsageMetric {
	label := sample.MetricID
	return &model.NormalizedUsageMetric{
		ID:           sample.MetricID,
		Label:        label,
		Semantic:     model.MetricSemantic(sample.Semantic),
		UsedPercent:  sample.UsedPercent,
		BalanceValue: sample.BalanceValue,
		Value:        sample.RawValue,
		Currency:     sample.Currency,
		ResetAt:      sample.ResetAt,
	}
}

func trendAccountDTO(credential model.Credential, snapshot *model.Snapshot) *TrendAccount {
	health := model.HealthStale
	if !credential.Enabled {
		health = model.HealthDisabled
	}
	kind := model.SnapshotKind("")
	if snapshot != nil {
		if credential.Enabled && snapshot.HealthStatus.Valid() {
			health = snapshot.HealthStatus
		}
		kind = snapshot.Kind
	}
	return &TrendAccount{
		ID:           credential.ID,
		Name:         credential.Name,
		ProviderID:   credential.ProviderID,
		HealthStatus: health,
		Kind:         kind,
	}
}

func trendMetricDTO(metric *model.NormalizedUsageMetric) *TrendMetric {
	return &TrendMetric{
		ID:           metric.ID,
		Label:        metric.Label,
		Semantic:     metric.Semantic,
		UsedPercent:  metric.UsedPercent,
		BalanceValue: metric.BalanceValue,
		Value:        metric.Value,
		Currency:     metric.Currency,
		ResetAt:      metric.ResetAt,
	}
}

func (s *Server) fillTrendUptime(ctx context.Context, response *TrendsResponse, accountID string, now time.Time) {
	since := now.Add(-24 * time.Hour).Unix()
	stat, err := s.store.UptimeStats(ctx, accountID, since)
	if err != nil {
		slog.Warn("read trend uptime failed", "error", mtcrypto.Scrub(err.Error()))
	} else {
		response.Uptime = TrendUptime{
			Ratio:       stat.Ratio(),
			Successes:   stat.Successes,
			Attempts:    stat.Attempts,
			WindowHours: 24,
		}
	}
	anomalies, err := s.store.RecentAnomalies(ctx, accountID, since, 5)
	if err != nil {
		slog.Warn("read trend anomalies failed", "error", mtcrypto.Scrub(err.Error()))
		return
	}
	response.Anomalies = make([]TrendAnomaly, 0, len(anomalies))
	for _, anomaly := range anomalies {
		response.Anomalies = append(response.Anomalies, TrendAnomaly{
			At:         anomaly.CreatedAt,
			Status:     anomaly.Status,
			HTTPStatus: anomaly.HTTPStatus,
		})
	}
}

func (s *Server) buildTrendCompareRows(ctx context.Context, now time.Time, principal *TokenPrincipal) ([]TrendCompareRow, error) {
	credentials, err := s.store.ListCredentials(ctx)
	if err != nil {
		return nil, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx)
	if err != nil {
		return nil, err
	}
	uptimes, err := s.store.ListUptimeStats(ctx, now.Add(-24*time.Hour).Unix())
	if err != nil {
		return nil, err
	}

	rows := make([]TrendCompareRow, 0, len(credentials))
	for _, credential := range credentials {
		if !principal.AllowsCredential(credential.ID) {
			continue
		}
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			continue
		}
		metric := analytics.PrimaryMetric(snapshot.Metrics)
		if metric == nil {
			continue
		}
		health := snapshot.HealthStatus
		if !credential.Enabled {
			health = model.HealthDisabled
		}
		row := TrendCompareRow{
			AccountID:    credential.ID,
			Name:         credential.Name,
			ProviderID:   credential.ProviderID,
			HealthStatus: health,
			MetricID:     metric.ID,
			MetricLabel:  metric.Label,
			Semantic:     metric.Semantic,
			Currency:     metric.Currency,
		}
		switch metric.Semantic {
		case model.SemanticUsedQuota:
			row.Percent = metric.UsedPercent
		case model.SemanticBalance:
			row.Balance = metric.BalanceValue
		default:
			continue
		}
		if stat, ok := uptimes[credential.ID]; ok {
			row.Uptime24h = stat.Ratio()
		}
		rows = append(rows, row)
	}
	return rows, nil
}

var trendCSVHeader = []string{
	"time", "unix_time", "account_id", "account_name", "provider_id",
	"metric_id", "metric_label", "semantic", "used_percent", "min_percent",
	"max_percent", "balance", "min_balance", "max_balance", "samples",
}

func (s *Server) handleTrendsExportCSV(w http.ResponseWriter, r *http.Request) {
	s.recordCacheHit(r.Context())
	window, from, to, ok := parseTrendWindow(r)
	if !ok {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "range must be one of 24h, 7d, 30d, 90d")
		return
	}
	accountID := trendQueryValue(r, "account_id", "accountId")
	if accountID == "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "account_id is required")
		return
	}
	if !tokenPrincipalFrom(r.Context()).AllowsCredential(accountID) {
		writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
		return
	}
	metricID := trendQueryValue(r, "metric_id", "metricId")

	credential, _, metric, failure := s.resolveTrendTarget(r.Context(), accountID, metricID)
	if failure != nil {
		writeAPIError(w, failure.status, failure.code, failure.message)
		return
	}

	points := []analytics.SeriesPoint{}
	if metric != nil {
		series, err := s.analytics.Series(r.Context(), accountID, metric.ID, from, to, window.bucket)
		if err != nil {
			slog.Error("build trend csv series failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build trend export")
			return
		}
		points = series.Points
	}

	filename := fmt.Sprintf("mytoken-trends-%s-%s.csv", window.key, time.Now().Format("20060102"))
	w.Header().Set("Content-Type", "text/csv; charset=utf-8")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, filename))
	w.Header().Set("Cache-Control", "no-store")

	writer := csv.NewWriter(w)
	_ = writer.Write(trendCSVHeader)
	if metric != nil {
		for _, point := range points {
			record := []string{
				time.Unix(point.T, 0).In(time.Local).Format(time.RFC3339),
				strconv.FormatInt(point.T, 10),
				csvCell(credential.ID),
				csvCell(credential.Name),
				csvCell(credential.ProviderID),
				csvCell(metric.ID),
				csvCell(metric.Label),
				csvCell(string(metric.Semantic)),
				csvFloat(point.Percent),
				csvFloat(point.MinPercent),
				csvFloat(point.MaxPercent),
				csvFloat(point.Balance),
				csvFloat(point.MinBalance),
				csvFloat(point.MaxBalance),
				strconv.Itoa(point.Count),
			}
			_ = writer.Write(record)
		}
	}
	writer.Flush()
	if err := writer.Error(); err != nil {
		slog.Warn("write trend csv failed", "error", mtcrypto.Scrub(err.Error()))
	}
}

func csvFloat(value *float64) string {
	if value == nil {
		return ""
	}
	return strconv.FormatFloat(*value, 'f', -1, 64)
}

// csvCell guards spreadsheet exports against formula injection.
func csvCell(value string) string {
	if value == "" {
		return value
	}
	switch value[0] {
	case '=', '+', '-', '@', '\t', '\r':
		return "'" + value
	}
	return value
}
