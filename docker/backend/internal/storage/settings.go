package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"
)

// GetSetting returns the raw JSON value and whether the key exists.
func (s *Store) GetSetting(ctx context.Context, key string) (string, bool, error) {
	return getSetting(ctx, s.db, key)
}

// GetSetting is the transaction-scoped variant.
func (t *Tx) GetSetting(ctx context.Context, key string) (string, bool, error) {
	return getSetting(ctx, t.tx, key)
}

func getSetting(ctx context.Context, q dbtx, key string) (string, bool, error) {
	var value string
	err := q.QueryRowContext(ctx, `SELECT value_json FROM system_settings WHERE key = ?`, key).Scan(&value)
	if errors.Is(err, sql.ErrNoRows) {
		return "", false, nil
	}
	if err != nil {
		return "", false, fmt.Errorf("read setting %q: %w", key, err)
	}
	return value, true, nil
}

// SetSetting upserts a raw JSON string.
func (s *Store) SetSetting(ctx context.Context, key, valueJSON string) error {
	return setSetting(ctx, s.db, key, valueJSON)
}

// SetSetting is the transaction-scoped variant.
func (t *Tx) SetSetting(ctx context.Context, key, valueJSON string) error {
	return setSetting(ctx, t.tx, key, valueJSON)
}

func setSetting(ctx context.Context, q dbtx, key, valueJSON string) error {
	_, err := q.ExecContext(ctx, `INSERT INTO system_settings (key, value_json, updated_at)
		VALUES (?, ?, ?)
		ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at`,
		key, valueJSON, time.Now().Unix())
	if err != nil {
		return fmt.Errorf("write setting %q: %w", key, err)
	}
	return nil
}

// GetJSON decodes a setting into dest. The boolean reports existence.
func (s *Store) GetJSON(ctx context.Context, key string, dest any) (bool, error) {
	return getJSON(ctx, s.db, key, dest)
}

// GetJSON is the transaction-scoped variant.
func (t *Tx) GetJSON(ctx context.Context, key string, dest any) (bool, error) {
	return getJSON(ctx, t.tx, key, dest)
}

func getJSON(ctx context.Context, q dbtx, key string, dest any) (bool, error) {
	raw, exists, err := getSetting(ctx, q, key)
	if err != nil || !exists {
		return exists, err
	}
	if err := json.Unmarshal([]byte(raw), dest); err != nil {
		return true, fmt.Errorf("decode setting %q: %w", key, err)
	}
	return true, nil
}

// SetJSON marshals value and stores it.
func (s *Store) SetJSON(ctx context.Context, key string, value any) error {
	encoded, err := json.Marshal(value)
	if err != nil {
		return fmt.Errorf("encode setting %q: %w", key, err)
	}
	return s.SetSetting(ctx, key, string(encoded))
}

// SetJSON is the transaction-scoped variant.
func (t *Tx) SetJSON(ctx context.Context, key string, value any) error {
	encoded, err := json.Marshal(value)
	if err != nil {
		return fmt.Errorf("encode setting %q: %w", key, err)
	}
	return t.SetSetting(ctx, key, string(encoded))
}

// DeleteSetting removes a key.
func (s *Store) DeleteSetting(ctx context.Context, key string) error {
	if _, err := s.db.ExecContext(ctx, `DELETE FROM system_settings WHERE key = ?`, key); err != nil {
		return fmt.Errorf("delete setting %q: %w", key, err)
	}
	return nil
}
