package storage

import (
	"context"
	"database/sql"
	"fmt"

	"github.com/mytoken/server/internal/model"
)

// SyncAuditLog is one scheduler/connection-test attempt. Status values:
// ok | rate_limited | unauthorized | error | skipped_cooldown.
type SyncAuditLog struct {
	ID           int64
	CredentialID string
	TriggerType  string
	Status       string
	HTTPStatus   *int
	DurationMS   int64
	CreatedAt    int64
}

// AppendSyncAudit writes one audit row for a credential in workspaceID and
// returns its ID.
func (s *Store) AppendSyncAudit(ctx context.Context, workspaceID string, entry SyncAuditLog) (int64, error) {
	var httpStatus any
	if entry.HTTPStatus != nil {
		httpStatus = *entry.HTTPStatus
	}
	result, err := s.db.ExecContext(ctx, `INSERT INTO sync_audit_logs
		(credential_id, trigger_type, status, http_status, duration_ms, created_at)
		SELECT ?, ?, ?, ?, ?, ?
		WHERE EXISTS (SELECT 1 FROM credentials WHERE id = ? AND workspace_id = ?)`,
		entry.CredentialID, entry.TriggerType, entry.Status, httpStatus, entry.DurationMS, entry.CreatedAt,
		entry.CredentialID, workspaceID)
	if err != nil {
		return 0, fmt.Errorf("append sync audit: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("append sync audit rows: %w", err)
	}
	if affected == 0 {
		return 0, model.ErrCredentialNotFound
	}
	id, err := result.LastInsertId()
	if err != nil {
		return 0, fmt.Errorf("sync audit id: %w", err)
	}
	return id, nil
}

// IncrementCacheHit records one read served from the local cache. The
// cache_hit_daily table is instance-level and feeds the dashboard cache-hit ratio.
func (s *Store) IncrementCacheHit(ctx context.Context, source string, dayStart int64) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO cache_hit_daily (day_start, source, hit_count)
		VALUES (?, ?, 1)
		ON CONFLICT(day_start, source) DO UPDATE SET hit_count = hit_count + 1`,
		dayStart, source)
	if err != nil {
		return fmt.Errorf("increment cache hit: %w", err)
	}
	return nil
}

// CacheHitStats returns the instance-level cache hits recorded for the given
// UTC day and the upstream sync attempts since that day started.
func (s *Store) CacheHitStats(ctx context.Context, dayStart int64) (hits, upstreamCalls int64, err error) {
	if err := s.db.QueryRowContext(ctx,
		`SELECT COALESCE(SUM(hit_count), 0) FROM cache_hit_daily WHERE day_start = ?`,
		dayStart,
	).Scan(&hits); err != nil {
		return 0, 0, fmt.Errorf("sum cache hits: %w", err)
	}
	if err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM sync_audit_logs WHERE created_at >= ? AND status <> 'skipped_cooldown'`,
		dayStart,
	).Scan(&upstreamCalls); err != nil {
		return 0, 0, fmt.Errorf("count upstream calls: %w", err)
	}
	return hits, upstreamCalls, nil
}

// CacheHitTotalsBySource sums one day's read-path cache hits per source.
func (s *Store) CacheHitTotalsBySource(ctx context.Context, dayStart int64) (map[string]int64, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT source, SUM(hit_count) FROM cache_hit_daily WHERE day_start = ? GROUP BY source ORDER BY source`,
		dayStart)
	if err != nil {
		return nil, fmt.Errorf("read cache hit totals: %w", err)
	}
	defer rows.Close()

	totals := make(map[string]int64)
	for rows.Next() {
		var source string
		var count int64
		if err := rows.Scan(&source, &count); err != nil {
			return nil, fmt.Errorf("scan cache hit total: %w", err)
		}
		totals[source] = count
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate cache hit totals: %w", err)
	}
	return totals, nil
}

// UptimeStat counts real upstream attempts and successes inside a window.
// Cooldown-skipped rows are excluded because they never contacted a provider.
type UptimeStat struct {
	Successes int64
	Attempts  int64
}

// Ratio returns successes/attempts in 0..1, or nil when nothing was attempted.
func (u UptimeStat) Ratio() *float64 {
	if u.Attempts <= 0 {
		return nil
	}
	ratio := float64(u.Successes) / float64(u.Attempts)
	return &ratio
}

// UptimeStats returns the 24h availability numerator/denominator for one
// credential in workspaceID.
func (s *Store) UptimeStats(ctx context.Context, workspaceID, credentialID string, since int64) (UptimeStat, error) {
	var stat UptimeStat
	if err := s.db.QueryRowContext(ctx, `SELECT
		COALESCE(SUM(CASE WHEN status = 'ok' THEN 1 ELSE 0 END), 0),
		COUNT(*)
		FROM sync_audit_logs
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND credential_id = ? AND created_at >= ? AND status <> 'skipped_cooldown'`,
		workspaceID, credentialID, since,
	).Scan(&stat.Successes, &stat.Attempts); err != nil {
		return UptimeStat{}, fmt.Errorf("read uptime stats: %w", err)
	}
	return stat, nil
}

// ListUptimeStats returns availability for every credential with attempts in
// workspaceID.
func (s *Store) ListUptimeStats(ctx context.Context, workspaceID string, since int64) (map[string]UptimeStat, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT credential_id,
		COALESCE(SUM(CASE WHEN status = 'ok' THEN 1 ELSE 0 END), 0),
		COUNT(*)
		FROM sync_audit_logs
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND created_at >= ? AND status <> 'skipped_cooldown'
		GROUP BY credential_id`, workspaceID, since)
	if err != nil {
		return nil, fmt.Errorf("list uptime stats: %w", err)
	}
	defer rows.Close()

	stats := make(map[string]UptimeStat)
	for rows.Next() {
		var credentialID string
		var stat UptimeStat
		if err := rows.Scan(&credentialID, &stat.Successes, &stat.Attempts); err != nil {
			return nil, fmt.Errorf("scan uptime stat: %w", err)
		}
		stats[credentialID] = stat
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate uptime stats: %w", err)
	}
	return stats, nil
}

// SyncHealthStats aggregates real upstream sync outcomes over a trailing window.
type SyncHealthStats struct {
	Total  int64
	Failed int64
}

// SuccessRate returns (Total - Failed) / Total in 0..1, or nil when Total == 0
// so fresh deployments render "—" instead of a fabricated 0% or 100%.
func (s SyncHealthStats) SuccessRate() *float64 {
	if s.Total <= 0 {
		return nil
	}
	rate := float64(s.Total-s.Failed) / float64(s.Total)
	return &rate
}

// SyncHealthStatsSince counts non-skipped sync attempts and failures in
// workspaceID since the given Unix timestamp (inclusive).
func (s *Store) SyncHealthStatsSince(ctx context.Context, workspaceID string, since int64) (SyncHealthStats, error) {
	var stat SyncHealthStats
	if err := s.db.QueryRowContext(ctx, `SELECT
		COUNT(*),
		COALESCE(SUM(CASE WHEN status <> 'ok' THEN 1 ELSE 0 END), 0)
		FROM sync_audit_logs
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND created_at >= ? AND status <> 'skipped_cooldown'`,
		workspaceID, since,
	).Scan(&stat.Total, &stat.Failed); err != nil {
		return SyncHealthStats{}, fmt.Errorf("read sync health stats: %w", err)
	}
	return stat, nil
}

// RecentAnomalies returns recent non-ok attempts, newest first, for a
// credential inside workspaceID.
func (s *Store) RecentAnomalies(ctx context.Context, workspaceID, credentialID string, since int64, limit int) ([]SyncAuditLog, error) {
	if limit <= 0 || limit > 100 {
		limit = 5
	}
	rows, err := s.db.QueryContext(ctx, `SELECT id, credential_id, trigger_type, status, http_status, duration_ms, created_at
		FROM sync_audit_logs
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)
		  AND credential_id = ? AND created_at >= ?
			AND status <> 'ok' AND status <> 'skipped_cooldown'
		ORDER BY created_at DESC, id DESC LIMIT ?`, workspaceID, credentialID, since, limit)
	if err != nil {
		return nil, fmt.Errorf("list recent anomalies: %w", err)
	}
	defer rows.Close()

	anomalies := make([]SyncAuditLog, 0)
	for rows.Next() {
		var entry SyncAuditLog
		var httpStatus sql.NullInt64
		if err := rows.Scan(
			&entry.ID,
			&entry.CredentialID,
			&entry.TriggerType,
			&entry.Status,
			&httpStatus,
			&entry.DurationMS,
			&entry.CreatedAt,
		); err != nil {
			return nil, fmt.Errorf("scan anomaly: %w", err)
		}
		if httpStatus.Valid {
			value := int(httpStatus.Int64)
			entry.HTTPStatus = &value
		}
		anomalies = append(anomalies, entry)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate anomalies: %w", err)
	}
	return anomalies, nil
}

// ListSyncAuditLogs returns recent audit rows in workspaceID, optionally
// filtered by credential, newest first.
func (s *Store) ListSyncAuditLogs(ctx context.Context, workspaceID, credentialID string, limit int) ([]SyncAuditLog, error) {
	if limit <= 0 || limit > 1000 {
		limit = 200
	}
	query := `SELECT id, credential_id, trigger_type, status, http_status, duration_ms, created_at
		FROM sync_audit_logs
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)`
	args := []any{workspaceID}
	if credentialID != "" {
		query += ` AND credential_id = ?`
		args = append(args, credentialID)
	}
	query += ` ORDER BY created_at DESC, id DESC LIMIT ?`
	args = append(args, limit)

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, fmt.Errorf("list sync audit: %w", err)
	}
	defer rows.Close()

	logs := make([]SyncAuditLog, 0)
	for rows.Next() {
		var entry SyncAuditLog
		var httpStatus sql.NullInt64
		if err := rows.Scan(
			&entry.ID,
			&entry.CredentialID,
			&entry.TriggerType,
			&entry.Status,
			&httpStatus,
			&entry.DurationMS,
			&entry.CreatedAt,
		); err != nil {
			return nil, fmt.Errorf("scan sync audit: %w", err)
		}
		if httpStatus.Valid {
			value := int(httpStatus.Int64)
			entry.HTTPStatus = &value
		}
		logs = append(logs, entry)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate sync audit: %w", err)
	}
	return logs, nil
}
