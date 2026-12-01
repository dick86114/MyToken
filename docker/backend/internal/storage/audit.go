package storage

import (
	"context"
	"database/sql"
	"fmt"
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

// AppendSyncAudit writes one audit row and returns its ID.
func (s *Store) AppendSyncAudit(ctx context.Context, entry SyncAuditLog) (int64, error) {
	var httpStatus any
	if entry.HTTPStatus != nil {
		httpStatus = *entry.HTTPStatus
	}
	result, err := s.db.ExecContext(ctx, `INSERT INTO sync_audit_logs
		(credential_id, trigger_type, status, http_status, duration_ms, created_at)
		VALUES (?, ?, ?, ?, ?, ?)`,
		entry.CredentialID, entry.TriggerType, entry.Status, httpStatus, entry.DurationMS, entry.CreatedAt)
	if err != nil {
		return 0, fmt.Errorf("append sync audit: %w", err)
	}
	id, err := result.LastInsertId()
	if err != nil {
		return 0, fmt.Errorf("sync audit id: %w", err)
	}
	return id, nil
}

// ListSyncAuditLogs returns recent audit rows, optionally filtered by
// credential, newest first.
func (s *Store) ListSyncAuditLogs(ctx context.Context, credentialID string, limit int) ([]SyncAuditLog, error) {
	if limit <= 0 || limit > 1000 {
		limit = 200
	}
	query := `SELECT id, credential_id, trigger_type, status, http_status, duration_ms, created_at
		FROM sync_audit_logs`
	args := []any{}
	if credentialID != "" {
		query += ` WHERE credential_id = ?`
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
