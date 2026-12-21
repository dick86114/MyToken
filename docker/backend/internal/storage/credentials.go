package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"

	"github.com/mytoken/server/internal/model"
)

// ErrProviderConflict means an import tried to update an existing UUID with a
// different provider. Merge imports report it as a conflict instead of
// overwriting the record.
var ErrProviderConflict = errors.New("credential ID already exists with a different provider")

const credentialSelect = `SELECT id, workspace_id, name, provider_id, credential_kind, encrypted_secret,
	secret_masked, metadata_json, sort_order, is_enabled, auto_paused, pause_reason,
	refresh_interval_sec, cooldown_until, consecutive_rate_limits, created_at, updated_at
	FROM credentials`

// credentialWhere clamps every credential query to one workspace. Credential
// IDs are global UUIDs, but the workspace predicate is still mandatory so a
// cross-tenant id resolves exactly like a missing one (404).
var credentialWhere = ` WHERE workspace_id = ?`

func marshalMetadata(metadata map[string]string) (string, error) {
	if len(metadata) == 0 {
		return "{}", nil
	}
	encoded, err := json.Marshal(metadata)
	if err != nil {
		return "", fmt.Errorf("encode metadata: %w", err)
	}
	return string(encoded), nil
}

type rowScanner interface {
	Scan(dest ...any) error
}

func scanCredential(row rowScanner) (*model.Credential, error) {
	var credential model.Credential
	var metadataJSON string
	var enabled, autoPaused int
	var cooldown sql.NullInt64
	var pauseReason sql.NullString
	if err := row.Scan(
		&credential.ID,
		&credential.WorkspaceID,
		&credential.Name,
		&credential.ProviderID,
		&credential.CredentialKind,
		&credential.EncryptedSecret,
		&credential.SecretMasked,
		&metadataJSON,
		&credential.SortOrder,
		&enabled,
		&autoPaused,
		&pauseReason,
		&credential.RefreshIntervalSec,
		&cooldown,
		&credential.ConsecutiveRateLimits,
		&credential.CreatedAt,
		&credential.UpdatedAt,
	); err != nil {
		return nil, err
	}
	credential.Enabled = enabled != 0
	credential.AutoPaused = autoPaused != 0
	if pauseReason.Valid {
		credential.PauseReason = pauseReason.String
	}
	if cooldown.Valid {
		value := cooldown.Int64
		credential.CooldownUntil = &value
	}
	credential.Metadata = map[string]string{}
	if metadataJSON != "" {
		if err := json.Unmarshal([]byte(metadataJSON), &credential.Metadata); err != nil {
			return nil, fmt.Errorf("decode metadata for %s: %w", credential.ID, err)
		}
	}
	return &credential, nil
}

// CreateCredential inserts a credential into workspaceID.
func (s *Store) CreateCredential(ctx context.Context, workspaceID string, credential *model.Credential) error {
	return createCredential(ctx, s.db, workspaceID, credential)
}

// CreateCredential is the transaction-scoped variant.
func (t *Tx) CreateCredential(ctx context.Context, workspaceID string, credential *model.Credential) error {
	return createCredential(ctx, t.tx, workspaceID, credential)
}

func createCredential(ctx context.Context, q dbtx, workspaceID string, credential *model.Credential) error {
	metadata, err := marshalMetadata(credential.Metadata)
	if err != nil {
		return err
	}
	var pauseReason any
	if credential.PauseReason != "" {
		pauseReason = credential.PauseReason
	}
	credential.WorkspaceID = workspaceID
	_, err = q.ExecContext(ctx, `INSERT INTO credentials (
		id, workspace_id, name, provider_id, credential_kind, encrypted_secret, secret_masked,
		metadata_json, sort_order, is_enabled, auto_paused, pause_reason,
		refresh_interval_sec, cooldown_until, consecutive_rate_limits, created_at, updated_at
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		credential.ID,
		workspaceID,
		credential.Name,
		credential.ProviderID,
		credential.CredentialKind,
		credential.EncryptedSecret,
		credential.SecretMasked,
		metadata,
		credential.SortOrder,
		boolInt(credential.Enabled),
		boolInt(credential.AutoPaused),
		pauseReason,
		credential.RefreshIntervalSec,
		optionalInt64(credential.CooldownUntil),
		credential.ConsecutiveRateLimits,
		credential.CreatedAt,
		credential.UpdatedAt,
	)
	if err != nil {
		return fmt.Errorf("insert credential: %w", err)
	}
	return nil
}

// UpdateCredential rewrites all mutable fields of an existing credential in
// workspaceID. A credential owned by another workspace is not found.
func (s *Store) UpdateCredential(ctx context.Context, workspaceID string, credential *model.Credential) error {
	return updateCredential(ctx, s.db, workspaceID, credential)
}

// UpdateCredential is the transaction-scoped variant.
func (t *Tx) UpdateCredential(ctx context.Context, workspaceID string, credential *model.Credential) error {
	return updateCredential(ctx, t.tx, workspaceID, credential)
}

func updateCredential(ctx context.Context, q dbtx, workspaceID string, credential *model.Credential) error {
	metadata, err := marshalMetadata(credential.Metadata)
	if err != nil {
		return err
	}
	var pauseReason any
	if credential.PauseReason != "" {
		pauseReason = credential.PauseReason
	}
	result, err := q.ExecContext(ctx, `UPDATE credentials SET
		name = ?, provider_id = ?, credential_kind = ?, encrypted_secret = ?,
		secret_masked = ?, metadata_json = ?, sort_order = ?, is_enabled = ?,
		auto_paused = ?, pause_reason = ?, refresh_interval_sec = ?,
		cooldown_until = ?, consecutive_rate_limits = ?, updated_at = ?
		WHERE id = ? AND workspace_id = ?`,
		credential.Name,
		credential.ProviderID,
		credential.CredentialKind,
		credential.EncryptedSecret,
		credential.SecretMasked,
		metadata,
		credential.SortOrder,
		boolInt(credential.Enabled),
		boolInt(credential.AutoPaused),
		pauseReason,
		credential.RefreshIntervalSec,
		optionalInt64(credential.CooldownUntil),
		credential.ConsecutiveRateLimits,
		credential.UpdatedAt,
		credential.ID,
		workspaceID,
	)
	if err != nil {
		return fmt.Errorf("update credential: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update credential rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	credential.WorkspaceID = workspaceID
	return nil
}

// UpsertCredential inserts or updates by ID inside workspaceID. It refuses to
// rewrite an existing ID whose provider differs (ErrProviderConflict), and an
// ID owned by another workspace is reported as a conflict so imports never
// cross tenants.
func (s *Store) UpsertCredential(ctx context.Context, workspaceID string, credential *model.Credential) (created bool, err error) {
	return upsertCredential(ctx, s.db, workspaceID, credential)
}

// UpsertCredential is the transaction-scoped variant.
func (t *Tx) UpsertCredential(ctx context.Context, workspaceID string, credential *model.Credential) (created bool, err error) {
	return upsertCredential(ctx, t.tx, workspaceID, credential)
}

func upsertCredential(ctx context.Context, q dbtx, workspaceID string, credential *model.Credential) (bool, error) {
	var existingProvider, existingWorkspace string
	err := q.QueryRowContext(ctx, `SELECT provider_id, workspace_id FROM credentials WHERE id = ?`, credential.ID).
		Scan(&existingProvider, &existingWorkspace)
	switch {
	case errors.Is(err, sql.ErrNoRows):
		return true, createCredential(ctx, q, workspaceID, credential)
	case err != nil:
		return false, fmt.Errorf("look up credential: %w", err)
	case existingWorkspace != workspaceID:
		return false, ErrProviderConflict
	case existingProvider != credential.ProviderID:
		return false, ErrProviderConflict
	default:
		return false, updateCredential(ctx, q, workspaceID, credential)
	}
}

// GetCredential loads one credential scoped to workspaceID.
func (s *Store) GetCredential(ctx context.Context, workspaceID, id string) (*model.Credential, error) {
	row := s.db.QueryRowContext(ctx, credentialSelect+credentialWhere+` AND id = ?`, workspaceID, id)
	credential, err := scanCredential(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, model.ErrCredentialNotFound
	}
	if err != nil {
		return nil, fmt.Errorf("load credential: %w", err)
	}
	return credential, nil
}

// ListCredentials loads every credential in workspaceID ordered for display.
func (s *Store) ListCredentials(ctx context.Context, workspaceID string) ([]model.Credential, error) {
	rows, err := s.db.QueryContext(ctx, credentialSelect+credentialWhere+` ORDER BY sort_order ASC, created_at ASC, id ASC`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list credentials: %w", err)
	}
	defer rows.Close()

	credentials := make([]model.Credential, 0)
	for rows.Next() {
		credential, err := scanCredential(rows)
		if err != nil {
			return nil, fmt.Errorf("scan credential: %w", err)
		}
		credentials = append(credentials, *credential)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate credentials: %w", err)
	}
	return credentials, nil
}

// ListCredentialWorkspaceIDs returns the distinct workspace IDs that currently
// own at least one credential. Background maintenance (scheduler scans and
// analytics rollups) uses it to fan out workspace-by-workspace while keeping
// every data method scoped.
func (s *Store) ListCredentialWorkspaceIDs(ctx context.Context) ([]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT DISTINCT workspace_id FROM credentials ORDER BY workspace_id ASC`)
	if err != nil {
		return nil, fmt.Errorf("list credential workspaces: %w", err)
	}
	defer rows.Close()

	ids := make([]string, 0)
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, fmt.Errorf("scan credential workspace: %w", err)
		}
		ids = append(ids, id)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate credential workspaces: %w", err)
	}
	return ids, nil
}

// ErrInvalidReorder indicates that a reorder payload did not contain an exact
// permutation of the persisted credentials.
var ErrInvalidReorder = errors.New("invalid credential reorder list")

// ReorderCredentials atomically updates sort_order for every credential in
// workspaceID in a single transaction.
func (s *Store) ReorderCredentials(ctx context.Context, workspaceID string, ids []string, now int64) ([]model.Credential, error) {
	if len(ids) == 0 {
		return nil, ErrInvalidReorder
	}
	err := s.WithTx(ctx, func(tx *Tx) error {
		rows, err := tx.QueryContext(ctx, `SELECT id FROM credentials WHERE workspace_id = ?`, workspaceID)
		if err != nil {
			return fmt.Errorf("list credential ids for reorder: %w", err)
		}
		existing := make(map[string]struct{})
		for rows.Next() {
			var id string
			if scanErr := rows.Scan(&id); scanErr != nil {
				_ = rows.Close()
				return fmt.Errorf("scan credential id: %w", scanErr)
			}
			existing[id] = struct{}{}
		}
		if rowsErr := rows.Err(); rowsErr != nil {
			_ = rows.Close()
			return fmt.Errorf("iterate credential ids: %w", rowsErr)
		}
		_ = rows.Close()

		if len(ids) != len(existing) {
			return ErrInvalidReorder
		}
		seen := make(map[string]struct{}, len(ids))
		for _, id := range ids {
			if _, ok := existing[id]; !ok {
				return ErrInvalidReorder
			}
			if _, dup := seen[id]; dup {
				return ErrInvalidReorder
			}
			seen[id] = struct{}{}
		}
		for index, id := range ids {
			if _, err := tx.ExecContext(ctx,
				`UPDATE credentials SET sort_order = ?, updated_at = ? WHERE id = ? AND workspace_id = ?`,
				index, now, id, workspaceID,
			); err != nil {
				return fmt.Errorf("update sort_order for %s: %w", id, err)
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return s.ListCredentials(ctx, workspaceID)
}

// DeleteCredential removes one credential scoped to workspaceID; snapshots cascade.
func (s *Store) DeleteCredential(ctx context.Context, workspaceID, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM credentials WHERE id = ? AND workspace_id = ?`, id, workspaceID)
	if err != nil {
		return fmt.Errorf("delete credential: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("delete credential rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	return nil
}

// DeleteAllCredentials removes every credential in workspaceID (overwrite
// import); dependent rows cascade and other workspaces are untouched.
func (s *Store) DeleteAllCredentials(ctx context.Context, workspaceID string) error {
	return deleteAllCredentials(ctx, s.db, workspaceID)
}

// DeleteAllCredentials is the transaction-scoped variant.
func (t *Tx) DeleteAllCredentials(ctx context.Context, workspaceID string) error {
	return deleteAllCredentials(ctx, t.tx, workspaceID)
}

func deleteAllCredentials(ctx context.Context, q dbtx, workspaceID string) error {
	if _, err := q.ExecContext(ctx, `DELETE FROM credentials WHERE workspace_id = ?`, workspaceID); err != nil {
		return fmt.Errorf("delete all credentials: %w", err)
	}
	return nil
}

// SetCredentialPaused updates the 401/403 circuit-breaker flags.
func (s *Store) SetCredentialPaused(ctx context.Context, workspaceID, id string, paused bool, reason string, updatedAt int64) error {
	var pauseReason any
	if reason != "" {
		pauseReason = reason
	}
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET auto_paused = ?, pause_reason = ?, updated_at = ? WHERE id = ? AND workspace_id = ?`,
		boolInt(paused), pauseReason, updatedAt, id, workspaceID)
	if err != nil {
		return fmt.Errorf("update pause state: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update pause rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	return nil
}

// SetCredentialCooldown persists a 429 backoff deadline and the consecutive
// rate-limit counter. During the window neither scheduled nor manual refreshes
// may contact the provider.
func (s *Store) SetCredentialCooldown(ctx context.Context, workspaceID, id string, until int64, consecutive int, updatedAt int64) error {
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET cooldown_until = ?, consecutive_rate_limits = ?, updated_at = ? WHERE id = ? AND workspace_id = ?`,
		until, consecutive, updatedAt, id, workspaceID)
	if err != nil {
		return fmt.Errorf("set credential cooldown: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("set credential cooldown rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	return nil
}

// ClearCredentialCooldown resets the 429 backoff after a successful refresh.
func (s *Store) ClearCredentialCooldown(ctx context.Context, workspaceID, id string, updatedAt int64) error {
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET cooldown_until = NULL, consecutive_rate_limits = 0, updated_at = ? WHERE id = ? AND workspace_id = ?`,
		updatedAt, id, workspaceID)
	if err != nil {
		return fmt.Errorf("clear credential cooldown: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("clear credential cooldown rows: %w", err)
	}
	if affected == 0 {
		return model.ErrCredentialNotFound
	}
	return nil
}

func optionalInt64(value *int64) any {
	if value == nil {
		return nil
	}
	return *value
}

func boolInt(value bool) int {
	if value {
		return 1
	}
	return 0
}
