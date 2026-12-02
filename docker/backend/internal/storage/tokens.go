package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
)

// APIToken is one persisted API token. TokenHash is the SHA-256 hex digest of
// the raw `mt_...` value; the plaintext is never stored.
type APIToken struct {
	ID                   string
	Name                 string
	TokenPrefix          string
	TokenHash            string
	Scopes               []string
	AllowedCredentialIDs []string
	LastUsedAt           *int64
	ExpiresAt            *int64
	Revoked              bool
	CreatedAt            int64
}

// CreateAPIToken inserts one token row.
func (s *Store) CreateAPIToken(ctx context.Context, token *APIToken) error {
	scopes, err := canonicalStringList(token.Scopes)
	if err != nil {
		return fmt.Errorf("encode token scopes: %w", err)
	}
	allowed, err := canonicalStringList(token.AllowedCredentialIDs)
	if err != nil {
		return fmt.Errorf("encode token allowed credentials: %w", err)
	}
	_, err = s.db.ExecContext(ctx, `INSERT INTO api_tokens (
		id, name, token_prefix, token_hash, scopes_json, last_used_at, expires_at,
		is_revoked, created_at, allowed_credential_ids_json
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		token.ID,
		token.Name,
		token.TokenPrefix,
		token.TokenHash,
		scopes,
		optionalInt64(token.LastUsedAt),
		optionalInt64(token.ExpiresAt),
		boolInt(token.Revoked),
		token.CreatedAt,
		allowed,
	)
	if err != nil {
		return fmt.Errorf("create api token: %w", err)
	}
	return nil
}

// GetAPITokenByHash returns the token row with the given hash, or nil when it
// does not exist.
func (s *Store) GetAPITokenByHash(ctx context.Context, tokenHash string) (*APIToken, error) {
	row := s.db.QueryRowContext(ctx, `SELECT id, name, token_prefix, token_hash,
		scopes_json, allowed_credential_ids_json, last_used_at, expires_at,
		is_revoked, created_at FROM api_tokens WHERE token_hash = ?`, tokenHash)
	token, err := scanAPIToken(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load api token: %w", err)
	}
	return token, nil
}

// ListAPITokens returns every token, newest first. Raw tokens and hashes are
// omitted by the API layer; scopes and metadata remain.
func (s *Store) ListAPITokens(ctx context.Context) ([]APIToken, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, token_prefix, token_hash,
		scopes_json, allowed_credential_ids_json, last_used_at, expires_at,
		is_revoked, created_at FROM api_tokens ORDER BY created_at DESC, id ASC`)
	if err != nil {
		return nil, fmt.Errorf("list api tokens: %w", err)
	}
	defer rows.Close()

	tokens := make([]APIToken, 0)
	for rows.Next() {
		token, err := scanAPIToken(rows)
		if err != nil {
			return nil, fmt.Errorf("scan api token: %w", err)
		}
		tokens = append(tokens, *token)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate api tokens: %w", err)
	}
	return tokens, nil
}

// TouchAPITokenLastUsed records the newest use time.
func (s *Store) TouchAPITokenLastUsed(ctx context.Context, tokenHash string, at int64) error {
	if _, err := s.db.ExecContext(ctx,
		`UPDATE api_tokens SET last_used_at = ? WHERE token_hash = ?`, at, tokenHash); err != nil {
		return fmt.Errorf("touch api token: %w", err)
	}
	return nil
}

// RevokeAPIToken marks a token revoked. The boolean reports whether the token
// existed.
func (s *Store) RevokeAPIToken(ctx context.Context, id string) (bool, error) {
	result, err := s.db.ExecContext(ctx, `UPDATE api_tokens SET is_revoked = 1 WHERE id = ?`, id)
	if err != nil {
		return false, fmt.Errorf("revoke api token: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("count revoked api tokens: %w", err)
	}
	return affected > 0, nil
}

// ErrAPITokenActive is returned when permanently deleting an active (non-revoked) API token.
var ErrAPITokenActive = errors.New("api token is active and must be revoked before deletion")

// DeleteRevokedAPIToken permanently deletes an already-revoked API token. It
// returns (false, nil) when the token does not exist, and ErrAPITokenActive
// when the token is still active.
func (s *Store) DeleteRevokedAPIToken(ctx context.Context, id string) (bool, error) {
	var deleted bool
	err := s.WithTx(ctx, func(tx *Tx) error {
		result, err := tx.ExecContext(ctx, `DELETE FROM api_tokens WHERE id = ? AND is_revoked = 1`, id)
		if err != nil {
			return fmt.Errorf("delete revoked api token: %w", err)
		}
		affected, err := result.RowsAffected()
		if err != nil {
			return fmt.Errorf("count deleted api tokens: %w", err)
		}
		if affected > 0 {
			deleted = true
			return nil
		}
		var exists int
		if err := tx.QueryRowContext(ctx, `SELECT 1 FROM api_tokens WHERE id = ?`, id).Scan(&exists); err != nil {
			if errors.Is(err, sql.ErrNoRows) {
				return nil
			}
			return fmt.Errorf("check api token state: %w", err)
		}
		return ErrAPITokenActive
	})
	return deleted, err
}

// DeleteAPIToken permanently deletes a token in any state (active or revoked).
// The boolean reports whether the row existed.
func (s *Store) DeleteAPIToken(ctx context.Context, id string) (bool, error) {
	result, err := s.db.ExecContext(ctx, `DELETE FROM api_tokens WHERE id = ?`, id)
	if err != nil {
		return false, fmt.Errorf("delete api token: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("count deleted api tokens: %w", err)
	}
	return affected > 0, nil
}

// DeleteAllRevokedAPITokens permanently deletes every revoked API token and
// returns the number of removed rows.
func (s *Store) DeleteAllRevokedAPITokens(ctx context.Context) (int64, error) {
	result, err := s.db.ExecContext(ctx, `DELETE FROM api_tokens WHERE is_revoked = 1`)
	if err != nil {
		return 0, fmt.Errorf("delete all revoked api tokens: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return 0, fmt.Errorf("count deleted revoked api tokens: %w", err)
	}
	return affected, nil
}

func scanAPIToken(row rowScanner) (*APIToken, error) {
	var token APIToken
	var scopesJSON, allowedJSON string
	var lastUsed, expires sql.NullInt64
	var revoked int
	if err := row.Scan(
		&token.ID,
		&token.Name,
		&token.TokenPrefix,
		&token.TokenHash,
		&scopesJSON,
		&allowedJSON,
		&lastUsed,
		&expires,
		&revoked,
		&token.CreatedAt,
	); err != nil {
		return nil, err
	}
	if err := json.Unmarshal([]byte(scopesJSON), &token.Scopes); err != nil {
		return nil, fmt.Errorf("decode token scopes: %w", err)
	}
	if err := json.Unmarshal([]byte(allowedJSON), &token.AllowedCredentialIDs); err != nil {
		return nil, fmt.Errorf("decode token allowed credentials: %w", err)
	}
	if token.Scopes == nil {
		token.Scopes = []string{}
	}
	if token.AllowedCredentialIDs == nil {
		token.AllowedCredentialIDs = []string{}
	}
	token.LastUsedAt = int64FromNull(lastUsed)
	token.ExpiresAt = int64FromNull(expires)
	token.Revoked = revoked != 0
	return &token, nil
}

// canonicalStringList returns a stable deduplicated JSON array so equal scope
// sets always hash the same and tests can compare exact bytes.
func canonicalStringList(values []string) (string, error) {
	unique := make(map[string]bool, len(values))
	canonical := make([]string, 0, len(values))
	for _, value := range values {
		if value == "" || unique[value] {
			continue
		}
		unique[value] = true
		canonical = append(canonical, value)
	}
	sort.Strings(canonical)
	encoded, err := json.Marshal(canonical)
	if err != nil {
		return "", err
	}
	return string(encoded), nil
}
