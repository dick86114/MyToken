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
	key           string
	span          int64
	bucket        int64
	windowMinutes int
	continuous    bool
}

var trendWindows = map[string]trendWindow{
	// Short windows read raw samples; 3d buckets raw samples hourly.
	"30m": {key: "30m", span: 30 * 60, bucket: 60, windowMinutes: 30},
	"2h":  {key: "2h", span: 2 * 3600, bucket: 60, windowMinutes: 120},
	"24h": {key: "24h", span: 24 * 3600, bucket: 300, windowMinutes: 1440},
	"3d":  {key: "3d", span: 3 * 24 * 3600, bucket: 3600, windowMinutes: 4320},
	"7d":  {key: "7d", span: 7 * 24 * 3600, bucket: 3600, windowMinutes: 10080},
	"30d": {key: "30d", span: 30 * 24 * 3600, bucket: 6 * 3600, windowMinutes: 43200},
	"90d": {key: "90d", span: 90 * 24 * 3600, bucket: 24 * 3600, windowMinutes: 129600},
}

type trendFailure struct {
	status  int
	code    string
	message string
}

func parseTrendWindow(r *http.Request, now time.Time) (trendWindow, int64, int64, string, bool) {
	if raw := trendQueryValue(r, "windowMinutes", "window_minutes"); raw != "" {
		minutes, err := strconv.Atoi(raw)
		if err != nil || minutes <= 0 {
			return trendWindow{}, 0, 0, "windowMinutes must be a positive integer between 30 and 43200", false
		}
		if minutes < analytics.MinWindowMinutes {
			minutes = analytics.MinWindowMinutes
		}
		if minutes > analytics.MaxWindowMinutes {
			minutes = analytics.MaxWindowMinutes
		}
		to := now.Unix()
		span := int64(minutes) * 60
		return trendWindow{
			key:           formatWindowKey(minutes),
			span:          span,
			bucket:        bucketForWindowMinutes(minutes),
			windowMinutes: minutes,
			continuous:    true,
		}, to - span, to, "", true
	}

	key := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("range")))
	if key == "" {
		key = "24h"
	}
	window, ok := trendWindows[key]
	if !ok {
		return trendWindow{}, 0, 0, "range must be one of 30m, 2h, 24h, 3d, 7d, 30d, 90d", false
	}
	to := now.Unix()
	return window, to - window.span, to, "", true
}

func formatWindowKey(minutes int) string {
	switch minutes {
	case 1440:
		return "24h"
	case 10080:
		return "7d"
	case 43200:
		return "30d"
	}
	if minutes >= 1440 && minutes%1440 == 0 {
		return fmt.Sprintf("%dd", minutes/1440)
	}
	if minutes >= 60 && minutes%60 == 0 && minutes < 48*60 {
		return fmt.Sprintf("%dh", minutes/60)
	}
	return fmt.Sprintf("%dm", minutes)
}

func bucketForWindowMinutes(minutes int) int64 {
	switch {
	case minutes <= 120:
		return 60
	case minutes <= 1440:
		return 300
	case minutes <= 4320:
		return 1800
	case minutes <= 10080:
		return 3600
	case minutes <= 20160:
		return 7200
	default:
		return 21600
	}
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
		WindowMinutes:  window.windowMinutes,
		From:           from,
		To:             to,
		BucketSec:      window.bucket,
		Points:         []analytics.SeriesPoint{},
		Accounts:       []TrendAccountSeries{},
		ReferenceLines: []TrendReferenceLine{},
		DailyBurn:      []analytics.DailyBurnPoint{},
		Anomalies:      []TrendAnomaly{},
		CompareRows:    []TrendCompareRow{},
		HitWindowDays:  trendHitWindowDays,
		Uptime:         TrendUptime{WindowHours: 24},
	}
}

func (s *Server) queryTrendSeries(ctx context.Context, workspaceID, accountID, metricID string, window trendWindow, from, to int64) (analytics.SeriesResult, error) {
	if window.continuous {
		return s.analytics.SeriesForWindow(ctx, workspaceID, accountID, metricID, from, to, window.windowMinutes, analytics.DefaultMaxSeriesPoints)
	}
	return s.analytics.Series(ctx, workspaceID, accountID, metricID, from, to, window.bucket)
}

func (s *Server) handleTrends(w http.ResponseWriter, r *http.Request) {
	s.recordCacheHit(r.Context())
	now := s.now()
	window, from, to, errMsg, ok := parseTrendWindow(r, now)
	if !ok {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", errMsg)
		return
	}
	accountID := trendQueryValue(r, "account_id", "accountId")
	metricID := trendQueryValue(r, "metric_id", "metricId")
	scope := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("scope")))
	compare := trendFlag(r.URL.Query().Get("compare"))
	principal := tokenPrincipalFrom(r.Context())
	workspaceID := workspaceIDFromContext(r.Context())
	if accountID != "" {
		if _, err := s.store.GetCredential(r.Context(), workspaceID, accountID); errors.Is(err, model.ErrCredentialNotFound) {
			writeAPIError(w, http.StatusNotFound, "not_found", "account not found")
			return
		} else if err != nil {
			slog.Error("trends account lookup failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account")
			return
		}
		if !principal.AllowsCredential(accountID) {
			writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
			return
		}
	}

	response := newTrendsResponse(window, from, to)

	if accountID == "" || scope == "all" {
		accounts, hasQuotaSeries, err := s.buildActiveTrendAccounts(r.Context(), workspaceID, window, from, to, now, principal)
		if err != nil {
			slog.Error("build active trend series failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build trend series")
			return
		}
		response.Accounts = accounts
		if hasQuotaSeries {
			response.ReferenceLines = []TrendReferenceLine{
				{Value: model.DefaultWarningUsedPercent, Label: "80%"},
				{Value: model.DefaultCriticalUsedPercent, Label: "95%"},
			}
		}
		rows, err := s.buildTrendCompareRows(r.Context(), workspaceID, now, principal)
		if err != nil {
			slog.Error("build trend comparison failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not build trend comparison")
			return
		}
		response.CompareRows = rows
		response.Empty = len(accounts) == 0 && len(rows) == 0
		writeJSON(w, http.StatusOK, response)
		return
	}

	credential, snapshot, metric, failure := s.resolveTrendTarget(r.Context(), workspaceID, accountID, metricID)
	if failure != nil {
		writeAPIError(w, failure.status, failure.code, failure.message)
		return
	}
	response.Account = trendAccountDTO(*credential, snapshot)
	s.fillTrendUptime(r.Context(), workspaceID, &response, accountID, now)

	if metric == nil {
		if compare {
			rows, err := s.buildTrendCompareRows(r.Context(), workspaceID, now, principal)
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

	series, err := s.queryTrendSeries(r.Context(), workspaceID, accountID, metric.ID, window, from, to)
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
		hits, err := s.analytics.Last7DayHits(r.Context(), workspaceID, accountID, metric.ID, now)
		if err != nil {
			slog.Warn("count trend hits failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.HitCount = hits
		}
	case model.SemanticBalance:
		eta, err := s.analytics.BalanceETA(r.Context(), workspaceID, accountID, metric.ID, metric.Currency, metric.BalanceValue, now)
		if err != nil {
			slog.Warn("compute trend eta failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.ETA = eta
		}
		burn, err := s.analytics.DailyConsumption(r.Context(), workspaceID, accountID, metric.ID, from, to)
		if err != nil {
			slog.Warn("compute daily consumption failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.DailyBurn = burn
		}
	}

	if compare {
		rows, err := s.buildTrendCompareRows(r.Context(), workspaceID, now, principal)
		if err != nil {
			slog.Error("build trend comparison failed", "error", mtcrypto.Scrub(err.Error()))
		} else {
			response.CompareRows = rows
		}
	}

	response.Empty = len(response.Points) == 0 && len(response.CompareRows) == 0
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) resolveTrendTarget(ctx context.Context, workspaceID, accountID, metricID string) (*model.Credential, *model.Snapshot, *model.NormalizedUsageMetric, *trendFailure) {
	credential, err := s.store.GetCredential(ctx, workspaceID, accountID)
	if errors.Is(err, model.ErrCredentialNotFound) {
		return nil, nil, nil, &trendFailure{status: http.StatusNotFound, code: "not_found", message: "account not found"}
	}
	if err != nil {
		slog.Error("load trend account failed", "error", mtcrypto.Scrub(err.Error()))
		return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load account"}
	}
	snapshot, err := s.store.GetLatestSnapshot(ctx, workspaceID, accountID)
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
		ids, err := s.store.ListSampleMetricIDs(ctx, workspaceID, accountID, 0)
		if err != nil {
			slog.Error("list trend metrics failed", "error", mtcrypto.Scrub(err.Error()))
			return nil, nil, nil, &trendFailure{status: http.StatusInternalServerError, code: "internal_error", message: "could not load trend metrics"}
		}
		if len(ids) > 0 {
			sample, err := s.store.LatestRawSample(ctx, workspaceID, accountID, ids[0])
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
	sample, err := s.store.LatestRawSample(ctx, workspaceID, accountID, metricID)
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

func (s *Server) fillTrendUptime(ctx context.Context, workspaceID string, response *TrendsResponse, accountID string, now time.Time) {
	since := now.Add(-24 * time.Hour).Unix()
	stat, err := s.store.UptimeStats(ctx, workspaceID, accountID, since)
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
	anomalies, err := s.store.RecentAnomalies(ctx, workspaceID, accountID, since, 5)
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

func (s *Server) buildTrendCompareRows(ctx context.Context, workspaceID string, now time.Time, principal *TokenPrincipal) ([]TrendCompareRow, error) {
	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	uptimes, err := s.store.ListUptimeStats(ctx, workspaceID, now.Add(-24*time.Hour).Unix())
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
		if metric == nil || (metric.Semantic != model.SemanticUsedQuota && metric.Semantic != model.SemanticBalance) {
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

func (s *Server) buildActiveTrendAccounts(
	ctx context.Context,
	workspaceID string,
	window trendWindow,
	from, to int64,
	now time.Time,
	principal *TokenPrincipal,
) ([]TrendAccountSeries, bool, error) {
	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, false, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		return nil, false, err
	}
	uptimes, err := s.store.ListUptimeStats(ctx, workspaceID, now.Add(-24*time.Hour).Unix())
	if err != nil {
		return nil, false, err
	}

	accounts := make([]TrendAccountSeries, 0, len(credentials))
	hasQuota := false
	for _, credential := range credentials {
		if !credential.Enabled || !principal.AllowsCredential(credential.ID) {
			continue
		}
		var snapshotPtr *model.Snapshot
		if snapshot, ok := snapshots[credential.ID]; ok {
			copied := snapshot
			snapshotPtr = &copied
		}

		var metric *model.NormalizedUsageMetric
		if snapshotPtr != nil {
			metric = analytics.PrimaryMetric(snapshotPtr.Metrics)
		}
		if metric == nil {
			ids, err := s.store.ListSampleMetricIDs(ctx, workspaceID, credential.ID, from)
			if err != nil {
				return nil, false, err
			}
			if len(ids) > 0 {
				sample, err := s.store.LatestRawSample(ctx, workspaceID, credential.ID, ids[0])
				if err != nil {
					return nil, false, err
				}
				if sample != nil {
					metric = metricFromSample(*sample)
				}
			}
		}
		if metric == nil || (metric.Semantic != model.SemanticUsedQuota && metric.Semantic != model.SemanticBalance) {
			continue
		}

		series, err := s.queryTrendSeries(ctx, workspaceID, credential.ID, metric.ID, window, from, to)
		if err != nil {
			return nil, false, err
		}
		points := series.Points
		if points == nil {
			points = []analytics.SeriesPoint{}
		}

		var latestPercent, peakPercent, latestBalance *float64
		if metric.UsedPercent != nil {
			v := *metric.UsedPercent
			latestPercent = &v
			peakPercent = &v
		}
		if metric.BalanceValue != nil {
			v := *metric.BalanceValue
			latestBalance = &v
		}
		for _, pt := range points {
			if pt.Percent != nil {
				v := *pt.Percent
				latestPercent = &v
			}
			if pt.Balance != nil {
				v := *pt.Balance
				latestBalance = &v
			}
			for _, candidate := range []*float64{pt.MaxPercent, pt.Percent} {
				if candidate != nil && (peakPercent == nil || *candidate > *peakPercent) {
					v := *candidate
					peakPercent = &v
				}
			}
		}

		if metric.Semantic == model.SemanticUsedQuota {
			hasQuota = true
		}

		var uptime *float64
		if stat, ok := uptimes[credential.ID]; ok {
			uptime = stat.Ratio()
		}

		accounts = append(accounts, TrendAccountSeries{
			Account:       *trendAccountDTO(credential, snapshotPtr),
			Metric:        trendMetricDTO(metric),
			Points:        points,
			DataSource:    series.Source,
			Uptime24h:     uptime,
			LatestPercent: latestPercent,
			PeakPercent:   peakPercent,
			LatestBalance: latestBalance,
			Currency:      metric.Currency,
		})
	}
	return accounts, hasQuota, nil
}

var trendCSVHeader = []string{
	"time", "unix_time", "account_id", "account_name", "provider_id",
	"metric_id", "metric_label", "semantic", "used_percent", "min_percent",
	"max_percent", "balance", "min_balance", "max_balance", "samples",
}

func (s *Server) handleTrendsExportCSV(w http.ResponseWriter, r *http.Request) {
	s.recordCacheHit(r.Context())
	workspaceID := workspaceIDFromContext(r.Context())
	window, from, to, errMsg, ok := parseTrendWindow(r, s.now())
	if !ok {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", errMsg)
		return
	}
	accountID := trendQueryValue(r, "account_id", "accountId")
	if accountID == "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "account_id is required")
		return
	}
	metricID := trendQueryValue(r, "metric_id", "metricId")

	credential, _, metric, failure := s.resolveTrendTarget(r.Context(), workspaceID, accountID, metricID)
	if failure != nil {
		writeAPIError(w, failure.status, failure.code, failure.message)
		return
	}
	if !tokenPrincipalFrom(r.Context()).AllowsCredential(accountID) {
		writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
		return
	}

	points := []analytics.SeriesPoint{}
	if metric != nil {
		series, err := s.queryTrendSeries(r.Context(), workspaceID, accountID, metric.ID, window, from, to)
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
