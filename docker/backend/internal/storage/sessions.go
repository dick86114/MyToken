package storage

import (
	"context"
	"database/sql"
	"errors"
)

// RevokeSession records a logged-out session identifier (callers pass a hash,
// never the raw signed cookie value) until the session would have expired.
// Repeated logouts are idempotent and keep the later expiry.
func (s *Store) RevokeSession(ctx context.Context, sessionHash string, expiresAt int64) error {
	if sessionHash == "" {
		return nil
	}
	_, err := s.db.ExecContext(ctx, `INSERT INTO revoked_sessions (session_id, expires_at)
		VALUES (?, ?)
		ON CONFLICT(session_id) DO UPDATE SET expires_at = MAX(revoked_sessions.expires_at, excluded.expires_at)`,
		sessionHash, expiresAt)
	return err
}

// IsSessionRevoked reports whether a session identifier hash was revoked.
func (s *Store) IsSessionRevoked(ctx context.Context, sessionHash string) (bool, error) {
	if sessionHash == "" {
		return false, nil
	}
	var value int
	err := s.db.QueryRowContext(ctx,
		`SELECT 1 FROM revoked_sessions WHERE session_id = ?`, sessionHash).Scan(&value)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	return true, nil
}

// DeleteExpiredRevokedSessions prunes revocations whose session would already
// have expired at or before now (Unix seconds).
func (s *Store) DeleteExpiredRevokedSessions(ctx context.Context, now int64) (int64, error) {
	result, err := s.db.ExecContext(ctx,
		`DELETE FROM revoked_sessions WHERE expires_at <= ?`, now)
	if err != nil {
		return 0, err
	}
	return result.RowsAffected()
}
