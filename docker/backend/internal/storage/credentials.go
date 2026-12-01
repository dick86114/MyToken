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

const credentialSelect = `SELECT id, name, provider_id, credential_kind, encrypted_secret,
	secret_masked, metadata_json, sort_order, is_enabled, auto_paused, pause_reason,
	refresh_interval_sec, cooldown_until, consecutive_rate_limits, created_at, updated_at
	FROM credentials`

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

// CreateCredential inserts a credential.
func (s *Store) CreateCredential(ctx context.Context, credential *model.Credential) error {
	return createCredential(ctx, s.db, credential)
}

// CreateCredential is the transaction-scoped variant.
func (t *Tx) CreateCredential(ctx context.Context, credential *model.Credential) error {
	return createCredential(ctx, t.tx, credential)
}

func createCredential(ctx context.Context, q dbtx, credential *model.Credential) error {
	metadata, err := marshalMetadata(credential.Metadata)
	if err != nil {
		return err
	}
	var pauseReason any
	if credential.PauseReason != "" {
		pauseReason = credential.PauseReason
	}
	_, err = q.ExecContext(ctx, `INSERT INTO credentials (
		id, name, provider_id, credential_kind, encrypted_secret, secret_masked,
		metadata_json, sort_order, is_enabled, auto_paused, pause_reason,
		refresh_interval_sec, cooldown_until, consecutive_rate_limits, created_at, updated_at
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		credential.ID,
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

// UpdateCredential rewrites all mutable fields of an existing credential.
func (s *Store) UpdateCredential(ctx context.Context, credential *model.Credential) error {
	return updateCredential(ctx, s.db, credential)
}

// UpdateCredential is the transaction-scoped variant.
func (t *Tx) UpdateCredential(ctx context.Context, credential *model.Credential) error {
	return updateCredential(ctx, t.tx, credential)
}

func updateCredential(ctx context.Context, q dbtx, credential *model.Credential) error {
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
		WHERE id = ?`,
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
	return nil
}

// UpsertCredential inserts or updates by ID. It refuses to rewrite an existing
// ID whose provider differs, returning ErrProviderConflict.
func (s *Store) UpsertCredential(ctx context.Context, credential *model.Credential) (created bool, err error) {
	return upsertCredential(ctx, s.db, credential)
}

// UpsertCredential is the transaction-scoped variant.
func (t *Tx) UpsertCredential(ctx context.Context, credential *model.Credential) (created bool, err error) {
	return upsertCredential(ctx, t.tx, credential)
}

func upsertCredential(ctx context.Context, q dbtx, credential *model.Credential) (bool, error) {
	var existingProvider string
	err := q.QueryRowContext(ctx, `SELECT provider_id FROM credentials WHERE id = ?`, credential.ID).Scan(&existingProvider)
	switch {
	case errors.Is(err, sql.ErrNoRows):
		return true, createCredential(ctx, q, credential)
	case err != nil:
		return false, fmt.Errorf("look up credential: %w", err)
	case existingProvider != credential.ProviderID:
		return false, ErrProviderConflict
	default:
		return false, updateCredential(ctx, q, credential)
	}
}

// GetCredential loads one credential.
func (s *Store) GetCredential(ctx context.Context, id string) (*model.Credential, error) {
	row := s.db.QueryRowContext(ctx, credentialSelect+` WHERE id = ?`, id)
	credential, err := scanCredential(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, model.ErrCredentialNotFound
	}
	if err != nil {
		return nil, fmt.Errorf("load credential: %w", err)
	}
	return credential, nil
}

// ListCredentials loads all credentials ordered for display.
func (s *Store) ListCredentials(ctx context.Context) ([]model.Credential, error) {
	rows, err := s.db.QueryContext(ctx, credentialSelect+` ORDER BY sort_order ASC, created_at ASC, id ASC`)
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

// ErrInvalidReorder indicates that a reorder payload did not contain an exact
// permutation of the persisted credentials.
var ErrInvalidReorder = errors.New("invalid credential reorder list")

// ReorderCredentials atomically updates sort_order for every persisted
// credential in a single transaction.
func (s *Store) ReorderCredentials(ctx context.Context, ids []string, now int64) ([]model.Credential, error) {
	if len(ids) == 0 {
		return nil, ErrInvalidReorder
	}
	err := s.WithTx(ctx, func(tx *Tx) error {
		rows, err := tx.QueryContext(ctx, `SELECT id FROM credentials`)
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
				`UPDATE credentials SET sort_order = ?, updated_at = ? WHERE id = ?`,
				index, now, id,
			); err != nil {
				return fmt.Errorf("update sort_order for %s: %w", id, err)
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return s.ListCredentials(ctx)
}

// DeleteCredential removes one credential; snapshots cascade.
func (s *Store) DeleteCredential(ctx context.Context, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM credentials WHERE id = ?`, id)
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

// DeleteAllCredentials removes every credential (overwrite import); dependent
// rows cascade.
func (s *Store) DeleteAllCredentials(ctx context.Context) error {
	return deleteAllCredentials(ctx, s.db)
}

// DeleteAllCredentials is the transaction-scoped variant.
func (t *Tx) DeleteAllCredentials(ctx context.Context) error {
	return deleteAllCredentials(ctx, t.tx)
}

func deleteAllCredentials(ctx context.Context, q dbtx) error {
	if _, err := q.ExecContext(ctx, `DELETE FROM credentials`); err != nil {
		return fmt.Errorf("delete all credentials: %w", err)
	}
	return nil
}

// SetCredentialPaused updates the 401/403 circuit-breaker flags.
func (s *Store) SetCredentialPaused(ctx context.Context, id string, paused bool, reason string, updatedAt int64) error {
	var pauseReason any
	if reason != "" {
		pauseReason = reason
	}
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET auto_paused = ?, pause_reason = ?, updated_at = ? WHERE id = ?`,
		boolInt(paused), pauseReason, updatedAt, id)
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
func (s *Store) SetCredentialCooldown(ctx context.Context, id string, until int64, consecutive int, updatedAt int64) error {
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET cooldown_until = ?, consecutive_rate_limits = ?, updated_at = ? WHERE id = ?`,
		until, consecutive, updatedAt, id)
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
func (s *Store) ClearCredentialCooldown(ctx context.Context, id string, updatedAt int64) error {
	result, err := s.db.ExecContext(ctx,
		`UPDATE credentials SET cooldown_until = NULL, consecutive_rate_limits = 0, updated_at = ? WHERE id = ?`,
		updatedAt, id)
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
