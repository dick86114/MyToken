package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
)

// ShareConfig is the locked configuration of one read-only share link. It is
// stored as config_json; the raw share token is never stored.
type ShareConfig struct {
	Theme         string   `json:"theme"`
	Mode          string   `json:"mode"`
	HideBalance   bool     `json:"hideBalance"`
	CredentialIDs []string `json:"credentialIds"`
}

// ShareLink is one persisted read-only share. TokenHash is the SHA-256 hex
// digest of the `ms_...` token; the plaintext is returned only once at create
// time and is never persisted.
type ShareLink struct {
	ID        string
	TokenHash string
	Config    ShareConfig
	ExpiresAt *int64
	CreatedAt int64
}

// shareConfigJSON is the persisted config_json wire shape. credentialIds is
// embedded as a JSON array produced by canonicalStringList so equal configs
// always serialize identically.
type shareConfigJSON struct {
	Theme         string          `json:"theme"`
	Mode          string          `json:"mode"`
	HideBalance   bool            `json:"hideBalance"`
	CredentialIDs json.RawMessage `json:"credentialIds"`
}

func encodeShareConfig(config ShareConfig) (string, error) {
	credentialIDs, err := canonicalStringList(config.CredentialIDs)
	if err != nil {
		return "", fmt.Errorf("encode share credential ids: %w", err)
	}
	encoded, err := json.Marshal(shareConfigJSON{
		Theme:         config.Theme,
		Mode:          config.Mode,
		HideBalance:   config.HideBalance,
		CredentialIDs: json.RawMessage(credentialIDs),
	})
	if err != nil {
		return "", fmt.Errorf("encode share config: %w", err)
	}
	return string(encoded), nil
}

// CreateShareLink inserts one share link row.
func (s *Store) CreateShareLink(ctx context.Context, link *ShareLink) error {
	configJSON, err := encodeShareConfig(link.Config)
	if err != nil {
		return err
	}
	_, err = s.db.ExecContext(ctx, `INSERT INTO share_links (
		id, token_hash, config_json, expires_at, created_at
	) VALUES (?, ?, ?, ?, ?)`,
		link.ID,
		link.TokenHash,
		configJSON,
		optionalInt64(link.ExpiresAt),
		link.CreatedAt,
	)
	if err != nil {
		return fmt.Errorf("create share link: %w", err)
	}
	return nil
}

// GetShareLinkByHash returns the link with the given token hash, or nil when it
// does not exist. Revoked links are deleted, so a missing row is the only
// revocation signal.
func (s *Store) GetShareLinkByHash(ctx context.Context, tokenHash string) (*ShareLink, error) {
	row := s.db.QueryRowContext(ctx, `SELECT id, token_hash, config_json, expires_at, created_at
		FROM share_links WHERE token_hash = ?`, tokenHash)
	link, err := scanShareLink(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load share link: %w", err)
	}
	return link, nil
}

// ListShareLinks returns every share link, newest first.
func (s *Store) ListShareLinks(ctx context.Context) ([]ShareLink, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, token_hash, config_json, expires_at, created_at
		FROM share_links ORDER BY created_at DESC, id ASC`)
	if err != nil {
		return nil, fmt.Errorf("list share links: %w", err)
	}
	defer rows.Close()

	links := make([]ShareLink, 0)
	for rows.Next() {
		link, err := scanShareLink(rows)
		if err != nil {
			return nil, fmt.Errorf("scan share link: %w", err)
		}
		links = append(links, *link)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate share links: %w", err)
	}
	return links, nil
}

// UpdateShareLink replaces one link's config and expiry. The token stays
// unchanged; the boolean reports whether the link existed.
func (s *Store) UpdateShareLink(ctx context.Context, id string, config ShareConfig, expiresAt *int64) (bool, error) {
	configJSON, err := encodeShareConfig(config)
	if err != nil {
		return false, err
	}
	result, err := s.db.ExecContext(ctx,
		`UPDATE share_links SET config_json = ?, expires_at = ? WHERE id = ?`,
		configJSON, optionalInt64(expiresAt), id)
	if err != nil {
		return false, fmt.Errorf("update share link: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("count updated share links: %w", err)
	}
	return affected > 0, nil
}

// DeleteShareLink revokes a share link. The boolean reports whether the link
// existed.
func (s *Store) DeleteShareLink(ctx context.Context, id string) (bool, error) {
	result, err := s.db.ExecContext(ctx, `DELETE FROM share_links WHERE id = ?`, id)
	if err != nil {
		return false, fmt.Errorf("delete share link: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("count deleted share links: %w", err)
	}
	return affected > 0, nil
}

func scanShareLink(row rowScanner) (*ShareLink, error) {
	var link ShareLink
	var configJSON string
	var expires sql.NullInt64
	if err := row.Scan(&link.ID, &link.TokenHash, &configJSON, &expires, &link.CreatedAt); err != nil {
		return nil, err
	}
	var decoded struct {
		Theme         string          `json:"theme"`
		Mode          string          `json:"mode"`
		HideBalance   bool            `json:"hideBalance"`
		CredentialIDs json.RawMessage `json:"credentialIds"`
	}
	if err := json.Unmarshal([]byte(configJSON), &decoded); err != nil {
		return nil, fmt.Errorf("decode share config: %w", err)
	}
	link.Config = ShareConfig{
		Theme:       decoded.Theme,
		Mode:        decoded.Mode,
		HideBalance: decoded.HideBalance,
	}
	if len(decoded.CredentialIDs) > 0 {
		if err := json.Unmarshal(decoded.CredentialIDs, &link.Config.CredentialIDs); err != nil {
			return nil, fmt.Errorf("decode share credential ids: %w", err)
		}
	}
	if link.Config.CredentialIDs == nil {
		link.Config.CredentialIDs = []string{}
	}
	link.ExpiresAt = int64FromNull(expires)
	return &link, nil
}
