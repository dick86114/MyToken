package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"

	"github.com/mytoken/server/internal/model"
)

// UpsertLatestSnapshot stores the newest snapshot for a credential that must
// belong to workspaceID.
func (s *Store) UpsertLatestSnapshot(ctx context.Context, workspaceID string, snapshot model.Snapshot) error {
	snapshot.Normalize()
	allowedModels, err := json.Marshal(snapshot.AllowedModels)
	if err != nil {
		return fmt.Errorf("encode allowed models: %w", err)
	}
	metrics, err := json.Marshal(snapshot.Metrics)
	if err != nil {
		return fmt.Errorf("encode metrics: %w", err)
	}
	var subscriptionEnd any
	if snapshot.SubscriptionEndAt != nil {
		subscriptionEnd = *snapshot.SubscriptionEndAt
	}
	var lastError any
	if snapshot.LastError != "" {
		lastError = snapshot.LastError
	}
	result, err := s.db.ExecContext(ctx, `INSERT INTO latest_snapshots (
		credential_id, health_status, kind, plan_name, status_text, billing_mode,
		subscription_end_at, allowed_models_json, metrics_json, fetched_at, last_error
	)
	SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
	WHERE EXISTS (SELECT 1 FROM credentials WHERE id = ? AND workspace_id = ?)
	ON CONFLICT(credential_id) DO UPDATE SET
		health_status = excluded.health_status,
		kind = excluded.kind,
		plan_name = excluded.plan_name,
		status_text = excluded.status_text,
		billing_mode = excluded.billing_mode,
		subscription_end_at = excluded.subscription_end_at,
		allowed_models_json = excluded.allowed_models_json,
		metrics_json = excluded.metrics_json,
		fetched_at = excluded.fetched_at,
		last_error = excluded.last_error`,
		snapshot.CredentialID,
		string(snapshot.HealthStatus),
		string(snapshot.Kind),
		snapshot.PlanName,
		snapshot.StatusText,
		snapshot.BillingMode,
		subscriptionEnd,
		string(allowedModels),
		string(metrics),
		snapshot.FetchedAt,
		lastError,
		snapshot.CredentialID,
		workspaceID,
	)
	if err != nil {
		return fmt.Errorf("upsert latest snapshot: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("upsert latest snapshot rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	return nil
}

const snapshotSelect = `SELECT credential_id, health_status, kind, plan_name, status_text,
	billing_mode, subscription_end_at, allowed_models_json, metrics_json, fetched_at, last_error
	FROM latest_snapshots`

func scanSnapshot(row rowScanner) (*model.Snapshot, error) {
	var snapshot model.Snapshot
	var healthStatus, kind string
	var planName, statusText, billingMode, lastError sql.NullString
	var subscriptionEnd sql.NullInt64
	var allowedModelsJSON, metricsJSON string
	if err := row.Scan(
		&snapshot.CredentialID,
		&healthStatus,
		&kind,
		&planName,
		&statusText,
		&billingMode,
		&subscriptionEnd,
		&allowedModelsJSON,
		&metricsJSON,
		&snapshot.FetchedAt,
		&lastError,
	); err != nil {
		return nil, err
	}
	snapshot.HealthStatus = model.HealthStatus(healthStatus)
	snapshot.Kind = model.SnapshotKind(kind)
	snapshot.PlanName = planName.String
	snapshot.StatusText = statusText.String
	snapshot.BillingMode = billingMode.String
	if subscriptionEnd.Valid {
		value := subscriptionEnd.Int64
		snapshot.SubscriptionEndAt = &value
	}
	snapshot.LastError = lastError.String
	if err := json.Unmarshal([]byte(allowedModelsJSON), &snapshot.AllowedModels); err != nil {
		return nil, fmt.Errorf("decode allowed models for %s: %w", snapshot.CredentialID, err)
	}
	if err := json.Unmarshal([]byte(metricsJSON), &snapshot.Metrics); err != nil {
		return nil, fmt.Errorf("decode metrics for %s: %w", snapshot.CredentialID, err)
	}
	snapshot.Normalize()
	return &snapshot, nil
}

// MarkSnapshotHealth changes only the health/last-error columns so a failed
// refresh (429/401/timeout) keeps the last successful metrics and fetchedAt.
// A credential without a snapshot (or outside workspaceID) is a no-op.
func (s *Store) MarkSnapshotHealth(ctx context.Context, workspaceID, credentialID string, health model.HealthStatus, lastError string) error {
	var errorValue any
	if lastError != "" {
		errorValue = lastError
	}
	if _, err := s.db.ExecContext(ctx,
		`UPDATE latest_snapshots SET health_status = ?, last_error = ?
		 WHERE credential_id = ?
		   AND EXISTS (SELECT 1 FROM credentials WHERE id = ? AND workspace_id = ?)`,
		string(health), errorValue, credentialID, credentialID, workspaceID); err != nil {
		return fmt.Errorf("mark snapshot health: %w", err)
	}
	return nil
}

// GetLatestSnapshot returns the cached snapshot for one credential in workspaceID.
func (s *Store) GetLatestSnapshot(ctx context.Context, workspaceID, credentialID string) (*model.Snapshot, error) {
	row := s.db.QueryRowContext(ctx, snapshotSelect+`
		WHERE credential_id = ?
		  AND credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)`,
		credentialID, workspaceID)
	snapshot, err := scanSnapshot(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load latest snapshot: %w", err)
	}
	return snapshot, nil
}

// ListLatestSnapshots returns all cached snapshots in workspaceID keyed by
// credential ID.
func (s *Store) ListLatestSnapshots(ctx context.Context, workspaceID string) (map[string]model.Snapshot, error) {
	rows, err := s.db.QueryContext(ctx, snapshotSelect+`
		WHERE credential_id IN (SELECT id FROM credentials WHERE workspace_id = ?)`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list latest snapshots: %w", err)
	}
	defer rows.Close()

	snapshots := make(map[string]model.Snapshot)
	for rows.Next() {
		snapshot, err := scanSnapshot(rows)
		if err != nil {
			return nil, fmt.Errorf("scan latest snapshot: %w", err)
		}
		snapshots[snapshot.CredentialID] = *snapshot
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate latest snapshots: %w", err)
	}
	return snapshots, nil
}
