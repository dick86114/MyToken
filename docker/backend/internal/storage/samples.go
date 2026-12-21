package storage

import (
	"context"
	"database/sql"
	"errors"
	"fmt"

	"github.com/mytoken/server/internal/model"
)

// UsageSample is one persisted raw metric reading. Numeric fields are nil when
// the provider did not report them. Semantic decides which field carries the
// value: usedQuota -> UsedPercent, balance -> BalanceValue, value -> RawValue.
type UsageSample struct {
	CredentialID string
	MetricID     string
	Semantic     string
	UsedPercent  *float64
	BalanceValue *float64
	RawValue     *float64
	Currency     string
	ResetAt      *int64
	SampledAt    int64
}

func credentialInWorkspace(ctx context.Context, q dbtx, workspaceID, credentialID string) error {
	var exists int
	err := q.QueryRowContext(ctx,
		`SELECT 1 FROM credentials WHERE id = ? AND workspace_id = ?`, credentialID, workspaceID).Scan(&exists)
	if errors.Is(err, sql.ErrNoRows) {
		return model.ErrCredentialNotFound
	}
	if err != nil {
		return fmt.Errorf("check credential workspace: %w", err)
	}
	return nil
}

// InsertUsageSamples appends one raw sample per metric after a successful
// collection. Failed collections must not call this. The write is atomic so a
// snapshot either has its full sample set or none.
func (s *Store) InsertUsageSamples(ctx context.Context, workspaceID, credentialID string, metrics []model.NormalizedUsageMetric, sampledAt int64) error {
	if len(metrics) == 0 {
		return nil
	}
	return s.WithTx(ctx, func(tx *Tx) error {
		if err := credentialInWorkspace(ctx, tx, workspaceID, credentialID); err != nil {
			return err
		}
		for _, metric := range metrics {
			if _, err := tx.ExecContext(ctx, `INSERT INTO usage_samples_raw (
				credential_id, metric_id, semantic, used_percent, balance_value,
				raw_value, currency, reset_at, sampled_at
			) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
				credentialID,
				metric.ID,
				string(metric.Semantic),
				optionalFloat64(metric.UsedPercent),
				optionalFloat64(metric.BalanceValue),
				optionalFloat64(metric.Value),
				metric.Currency,
				optionalInt64(metric.ResetAt),
				sampledAt,
			); err != nil {
				return fmt.Errorf("insert usage sample for %s/%s: %w", credentialID, metric.ID, err)
			}
		}
		return nil
	})
}

const sampleSelect = `SELECT usage_samples_raw.credential_id, usage_samples_raw.metric_id,
	usage_samples_raw.semantic, usage_samples_raw.used_percent, usage_samples_raw.balance_value,
	usage_samples_raw.raw_value, usage_samples_raw.currency, usage_samples_raw.reset_at,
	usage_samples_raw.sampled_at FROM usage_samples_raw`

func scanUsageSample(row rowScanner) (UsageSample, error) {
	var sample UsageSample
	var usedPercent, balanceValue, rawValue sql.NullFloat64
	var resetAt sql.NullInt64
	var currency sql.NullString
	if err := row.Scan(
		&sample.CredentialID,
		&sample.MetricID,
		&sample.Semantic,
		&usedPercent,
		&balanceValue,
		&rawValue,
		&currency,
		&resetAt,
		&sample.SampledAt,
	); err != nil {
		return UsageSample{}, err
	}
	sample.UsedPercent = floatFromNull(usedPercent)
	sample.BalanceValue = floatFromNull(balanceValue)
	sample.RawValue = floatFromNull(rawValue)
	sample.Currency = currency.String
	sample.ResetAt = int64FromNull(resetAt)
	return sample, nil
}

// ListRawSamples returns one credential/metric series inside [from, to],
// oldest first, scoped to workspaceID.
func (s *Store) ListRawSamples(ctx context.Context, workspaceID, credentialID, metricID string, from, to int64) ([]UsageSample, error) {
	rows, err := s.db.QueryContext(ctx, sampleSelect+`
		WHERE usage_samples_raw.credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND usage_samples_raw.credential_id = ? AND usage_samples_raw.metric_id = ?
		  AND usage_samples_raw.sampled_at >= ? AND usage_samples_raw.sampled_at <= ?
		ORDER BY usage_samples_raw.sampled_at ASC, usage_samples_raw.id ASC`,
		workspaceID, credentialID, metricID, from, to)
	if err != nil {
		return nil, fmt.Errorf("list raw samples: %w", err)
	}
	defer rows.Close()
	return scanUsageSamples(rows)
}

// ListAllRawSamples returns every raw sample in workspaceID before the
// exclusive upper bound, ordered by credential, metric and time. The daily
// rollup job uses it to aggregate all metrics in one pass.
func (s *Store) ListAllRawSamples(ctx context.Context, workspaceID string, before int64) ([]UsageSample, error) {
	rows, err := s.db.QueryContext(ctx, sampleSelect+`
		WHERE usage_samples_raw.credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND usage_samples_raw.sampled_at < ?
		ORDER BY usage_samples_raw.credential_id ASC, usage_samples_raw.metric_id ASC,
			usage_samples_raw.sampled_at ASC, usage_samples_raw.id ASC`,
		workspaceID, before)
	if err != nil {
		return nil, fmt.Errorf("list all raw samples: %w", err)
	}
	defer rows.Close()
	return scanUsageSamples(rows)
}

func scanUsageSamples(rows *sql.Rows) ([]UsageSample, error) {
	samples := make([]UsageSample, 0)
	for rows.Next() {
		sample, err := scanUsageSample(rows)
		if err != nil {
			return nil, fmt.Errorf("scan raw sample: %w", err)
		}
		samples = append(samples, sample)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate raw samples: %w", err)
	}
	return samples, nil
}

// LatestRawSample returns the newest stored sample for one metric in
// workspaceID, used as a fallback when a snapshot no longer carries the metric.
func (s *Store) LatestRawSample(ctx context.Context, workspaceID, credentialID, metricID string) (*UsageSample, error) {
	row := s.db.QueryRowContext(ctx, sampleSelect+`
		WHERE usage_samples_raw.credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND usage_samples_raw.credential_id = ? AND usage_samples_raw.metric_id = ?
		ORDER BY usage_samples_raw.sampled_at DESC, usage_samples_raw.id DESC LIMIT 1`,
		workspaceID, credentialID, metricID)
	sample, err := scanUsageSample(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load latest raw sample: %w", err)
	}
	return &sample, nil
}

// ListSampleMetricIDs returns the distinct metric IDs stored for a credential
// in workspaceID since the given timestamp, ordered for stable fallback selection.
func (s *Store) ListSampleMetricIDs(ctx context.Context, workspaceID, credentialID string, since int64) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT DISTINCT metric_id FROM usage_samples_raw
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND credential_id = ? AND sampled_at >= ?
		ORDER BY metric_id ASC`, workspaceID, credentialID, since)
	if err != nil {
		return nil, fmt.Errorf("list sample metric ids: %w", err)
	}
	defer rows.Close()

	ids := make([]string, 0)
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, fmt.Errorf("scan sample metric id: %w", err)
		}
		ids = append(ids, id)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate sample metric ids: %w", err)
	}
	return ids, nil
}

// OldestRawSampleAt reports the earliest retained raw sample timestamp in
// workspaceID.
func (s *Store) OldestRawSampleAt(ctx context.Context, workspaceID string) (int64, bool, error) {
	var oldest sql.NullInt64
	if err := s.db.QueryRowContext(ctx, `SELECT MIN(sampled_at) FROM usage_samples_raw
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)`, workspaceID).Scan(&oldest); err != nil {
		return 0, false, fmt.Errorf("read oldest raw sample: %w", err)
	}
	if !oldest.Valid {
		return 0, false, nil
	}
	return oldest.Int64, true, nil
}

// OldestDailyRollupDay reports the earliest retained daily rollup day in
// workspaceID. Long ranges keep history in rollups after raw samples are pruned.
func (s *Store) OldestDailyRollupDay(ctx context.Context, workspaceID string) (int64, bool, error) {
	var oldest sql.NullInt64
	if err := s.db.QueryRowContext(ctx, `SELECT MIN(day_start) FROM usage_rollups_daily
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)`, workspaceID).Scan(&oldest); err != nil {
		return 0, false, fmt.Errorf("read oldest daily rollup: %w", err)
	}
	if !oldest.Valid {
		return 0, false, nil
	}
	return oldest.Int64, true, nil
}

// HourlyRollup is one aggregated hour for a credential/metric pair.
type HourlyRollup struct {
	CredentialID string
	MetricID     string
	BucketStart  int64
	MinPercent   *float64
	MaxPercent   *float64
	AvgPercent   *float64
	MinBalance   *float64
	MaxBalance   *float64
	CloseBalance *float64
	HitCount     int
	SampleCount  int
}

// DailyRollup is one aggregated local day for a credential/metric pair.
type DailyRollup struct {
	CredentialID   string
	MetricID       string
	DayStart       int64
	MinPercent     *float64
	MaxPercent     *float64
	AvgPercent     *float64
	OpenBalance    *float64
	CloseBalance   *float64
	RechargeDelta  float64
	ConsumedAmount float64
	HitCount       int
}

func verifyRollupCredentials(ctx context.Context, q dbtx, workspaceID string, credentialIDs []string) error {
	seen := make(map[string]bool, len(credentialIDs))
	for _, id := range credentialIDs {
		if seen[id] {
			continue
		}
		seen[id] = true
		if err := credentialInWorkspace(ctx, q, workspaceID, id); err != nil {
			return err
		}
	}
	return nil
}

// UpsertHourlyRollups writes hour buckets for credentials in workspaceID
// atomically. Re-running the rollup overwrites identical values, so the job is
// idempotent.
func (s *Store) UpsertHourlyRollups(ctx context.Context, workspaceID string, rollups []HourlyRollup) error {
	if len(rollups) == 0 {
		return nil
	}
	ids := make([]string, 0, len(rollups))
	for _, rollup := range rollups {
		ids = append(ids, rollup.CredentialID)
	}
	return s.WithTx(ctx, func(tx *Tx) error {
		if err := verifyRollupCredentials(ctx, tx, workspaceID, ids); err != nil {
			return err
		}
		for _, rollup := range rollups {
			if _, err := tx.ExecContext(ctx, `INSERT INTO usage_rollups_hourly (
				credential_id, metric_id, bucket_start, min_percent, max_percent, avg_percent,
				min_balance, max_balance, close_balance, hit_count, sample_count
			) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT(credential_id, metric_id, bucket_start) DO UPDATE SET
				min_percent = excluded.min_percent,
				max_percent = excluded.max_percent,
				avg_percent = excluded.avg_percent,
				min_balance = excluded.min_balance,
				max_balance = excluded.max_balance,
				close_balance = excluded.close_balance,
				hit_count = excluded.hit_count,
				sample_count = excluded.sample_count`,
				rollup.CredentialID,
				rollup.MetricID,
				rollup.BucketStart,
				optionalFloat64(rollup.MinPercent),
				optionalFloat64(rollup.MaxPercent),
				optionalFloat64(rollup.AvgPercent),
				optionalFloat64(rollup.MinBalance),
				optionalFloat64(rollup.MaxBalance),
				optionalFloat64(rollup.CloseBalance),
				rollup.HitCount,
				rollup.SampleCount,
			); err != nil {
				return fmt.Errorf("upsert hourly rollup for %s/%s: %w", rollup.CredentialID, rollup.MetricID, err)
			}
		}
		return nil
	})
}

// UpsertDailyRollups writes day buckets for credentials in workspaceID
// atomically (idempotent).
func (s *Store) UpsertDailyRollups(ctx context.Context, workspaceID string, rollups []DailyRollup) error {
	if len(rollups) == 0 {
		return nil
	}
	ids := make([]string, 0, len(rollups))
	for _, rollup := range rollups {
		ids = append(ids, rollup.CredentialID)
	}
	return s.WithTx(ctx, func(tx *Tx) error {
		if err := verifyRollupCredentials(ctx, tx, workspaceID, ids); err != nil {
			return err
		}
		for _, rollup := range rollups {
			if _, err := tx.ExecContext(ctx, `INSERT INTO usage_rollups_daily (
				credential_id, metric_id, day_start, min_percent, max_percent, avg_percent,
				open_balance, close_balance, recharge_delta, consumed_amount, hit_count
			) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT(credential_id, metric_id, day_start) DO UPDATE SET
				min_percent = excluded.min_percent,
				max_percent = excluded.max_percent,
				avg_percent = excluded.avg_percent,
				open_balance = excluded.open_balance,
				close_balance = excluded.close_balance,
				recharge_delta = excluded.recharge_delta,
				consumed_amount = excluded.consumed_amount,
				hit_count = excluded.hit_count`,
				rollup.CredentialID,
				rollup.MetricID,
				rollup.DayStart,
				optionalFloat64(rollup.MinPercent),
				optionalFloat64(rollup.MaxPercent),
				optionalFloat64(rollup.AvgPercent),
				optionalFloat64(rollup.OpenBalance),
				optionalFloat64(rollup.CloseBalance),
				rollup.RechargeDelta,
				rollup.ConsumedAmount,
				rollup.HitCount,
			); err != nil {
				return fmt.Errorf("upsert daily rollup for %s/%s: %w", rollup.CredentialID, rollup.MetricID, err)
			}
		}
		return nil
	})
}

const hourlySelect = `SELECT credential_id, metric_id, bucket_start, min_percent, max_percent,
	avg_percent, min_balance, max_balance, close_balance, hit_count, sample_count
	FROM usage_rollups_hourly`

// ListHourlyRollups returns hour buckets inside [from, to] for workspaceID,
// oldest first.
func (s *Store) ListHourlyRollups(ctx context.Context, workspaceID, credentialID, metricID string, from, to int64) ([]HourlyRollup, error) {
	rows, err := s.db.QueryContext(ctx, hourlySelect+`
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND credential_id = ? AND metric_id = ? AND bucket_start >= ? AND bucket_start <= ?
		ORDER BY bucket_start ASC`, workspaceID, credentialID, metricID, from, to)
	if err != nil {
		return nil, fmt.Errorf("list hourly rollups: %w", err)
	}
	defer rows.Close()

	rollups := make([]HourlyRollup, 0)
	for rows.Next() {
		var rollup HourlyRollup
		var minPercent, maxPercent, avgPercent sql.NullFloat64
		var minBalance, maxBalance, closeBalance sql.NullFloat64
		if err := rows.Scan(
			&rollup.CredentialID, &rollup.MetricID, &rollup.BucketStart,
			&minPercent, &maxPercent, &avgPercent,
			&minBalance, &maxBalance, &closeBalance,
			&rollup.HitCount, &rollup.SampleCount,
		); err != nil {
			return nil, fmt.Errorf("scan hourly rollup: %w", err)
		}
		rollup.MinPercent = floatFromNull(minPercent)
		rollup.MaxPercent = floatFromNull(maxPercent)
		rollup.AvgPercent = floatFromNull(avgPercent)
		rollup.MinBalance = floatFromNull(minBalance)
		rollup.MaxBalance = floatFromNull(maxBalance)
		rollup.CloseBalance = floatFromNull(closeBalance)
		rollups = append(rollups, rollup)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate hourly rollups: %w", err)
	}
	return rollups, nil
}

const dailySelect = `SELECT credential_id, metric_id, day_start, min_percent, max_percent,
	avg_percent, open_balance, close_balance, recharge_delta, consumed_amount, hit_count
	FROM usage_rollups_daily`

// ListDailyRollups returns day buckets inside [from, to] for workspaceID,
// oldest first.
func (s *Store) ListDailyRollups(ctx context.Context, workspaceID, credentialID, metricID string, from, to int64) ([]DailyRollup, error) {
	rows, err := s.db.QueryContext(ctx, dailySelect+`
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND credential_id = ? AND metric_id = ? AND day_start >= ? AND day_start <= ?
		ORDER BY day_start ASC`, workspaceID, credentialID, metricID, from, to)
	if err != nil {
		return nil, fmt.Errorf("list daily rollups: %w", err)
	}
	defer rows.Close()

	rollups := make([]DailyRollup, 0)
	for rows.Next() {
		var rollup DailyRollup
		var minPercent, maxPercent, avgPercent sql.NullFloat64
		var openBalance, closeBalance sql.NullFloat64
		if err := rows.Scan(
			&rollup.CredentialID, &rollup.MetricID, &rollup.DayStart,
			&minPercent, &maxPercent, &avgPercent,
			&openBalance, &closeBalance,
			&rollup.RechargeDelta, &rollup.ConsumedAmount, &rollup.HitCount,
		); err != nil {
			return nil, fmt.Errorf("scan daily rollup: %w", err)
		}
		rollup.MinPercent = floatFromNull(minPercent)
		rollup.MaxPercent = floatFromNull(maxPercent)
		rollup.AvgPercent = floatFromNull(avgPercent)
		rollup.OpenBalance = floatFromNull(openBalance)
		rollup.CloseBalance = floatFromNull(closeBalance)
		rollups = append(rollups, rollup)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate daily rollups: %w", err)
	}
	return rollups, nil
}

// DailyRollupWatermarks maps credential+metric to the newest daily bucket in
// workspaceID, so the rollup job can backfill only missing days.
func (s *Store) DailyRollupWatermarks(ctx context.Context, workspaceID string) (map[string]int64, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT credential_id, metric_id, MAX(day_start) FROM usage_rollups_daily
		 WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		 GROUP BY credential_id, metric_id`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("read daily rollup watermarks: %w", err)
	}
	defer rows.Close()

	watermarks := make(map[string]int64)
	for rows.Next() {
		var credentialID, metricID string
		var dayStart sql.NullInt64
		if err := rows.Scan(&credentialID, &metricID, &dayStart); err != nil {
			return nil, fmt.Errorf("scan daily rollup watermark: %w", err)
		}
		if dayStart.Valid {
			watermarks[rollupKey(credentialID, metricID)] = dayStart.Int64
		}
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate daily rollup watermarks: %w", err)
	}
	return watermarks, nil
}

// rollupKey joins a credential and metric with a NUL so arbitrary IDs cannot
// collide.
func rollupKey(credentialID, metricID string) string {
	return credentialID + "\x00" + metricID
}

// RetentionResult reports how many rows each retention rule removed.
type RetentionResult struct {
	RawSamples    int64
	HourlyRollups int64
	DailyRollups  int64
	SyncAuditLogs int64
}

// ApplyRetention deletes history older than the layered retention cutoffs. It
// is instance-wide, time-based maintenance: retention windows are not tenant
// data access, so no workspace scope applies.
func (s *Store) ApplyRetention(ctx context.Context, rawBefore, hourlyBefore, dailyBefore, auditBefore int64) (RetentionResult, error) {
	var result RetentionResult
	deletions := []struct {
		target *int64
		query  string
		arg    int64
	}{
		{&result.RawSamples, `DELETE FROM usage_samples_raw WHERE sampled_at < ?`, rawBefore},
		{&result.HourlyRollups, `DELETE FROM usage_rollups_hourly WHERE bucket_start < ?`, hourlyBefore},
		{&result.DailyRollups, `DELETE FROM usage_rollups_daily WHERE day_start < ?`, dailyBefore},
		{&result.SyncAuditLogs, `DELETE FROM sync_audit_logs WHERE created_at < ?`, auditBefore},
	}
	for _, deletion := range deletions {
		outcome, err := s.db.ExecContext(ctx, deletion.query, deletion.arg)
		if err != nil {
			return result, fmt.Errorf("apply retention: %w", err)
		}
		affected, err := outcome.RowsAffected()
		if err != nil {
			return result, fmt.Errorf("count retention rows: %w", err)
		}
		*deletion.target = affected
	}
	return result, nil
}

// CheckpointWAL truncates the write-ahead log after maintenance. A busy
// checkpoint is not an error: active readers simply defer the truncation.
func (s *Store) CheckpointWAL(ctx context.Context) error {
	var busy, logFrames, checkpointed int64
	if err := s.db.QueryRowContext(ctx, `PRAGMA wal_checkpoint(TRUNCATE)`).Scan(&busy, &logFrames, &checkpointed); err != nil {
		return fmt.Errorf("wal checkpoint: %w", err)
	}
	return nil
}

func optionalFloat64(value *float64) any {
	if value == nil {
		return nil
	}
	return *value
}

func floatFromNull(value sql.NullFloat64) *float64 {
	if !value.Valid {
		return nil
	}
	number := value.Float64
	return &number
}

func int64FromNull(value sql.NullInt64) *int64 {
	if !value.Valid {
		return nil
	}
	number := value.Int64
	return &number
}
