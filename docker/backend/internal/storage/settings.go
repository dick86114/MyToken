package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"
)

// System settings are instance-level key/value rows (auth legacy, LLM config).
// Workspace settings are per-tenant rows stored in workspace_settings. The
// method names deliberately carry the System/Workspace prefix so the compiler
// forces every caller to choose a tenant boundary explicitly.

// GetSystemSetting returns the raw JSON value and whether the key exists.
func (s *Store) GetSystemSetting(ctx context.Context, key string) (string, bool, error) {
	return getSetting(ctx, s.db, `system_settings`, key, "")
}

// GetSystemSetting is the transaction-scoped variant.
func (t *Tx) GetSystemSetting(ctx context.Context, key string) (string, bool, error) {
	return getSetting(ctx, t.tx, `system_settings`, key, "")
}

// SetSystemSetting upserts a raw JSON string.
func (s *Store) SetSystemSetting(ctx context.Context, key, valueJSON string) error {
	return setSetting(ctx, s.db, `system_settings`, key, valueJSON, "")
}

// SetSystemSetting is the transaction-scoped variant.
func (t *Tx) SetSystemSetting(ctx context.Context, key, valueJSON string) error {
	return setSetting(ctx, t.tx, `system_settings`, key, valueJSON, "")
}

// GetSystemJSON decodes a system setting into dest. The boolean reports existence.
func (s *Store) GetSystemJSON(ctx context.Context, key string, dest any) (bool, error) {
	return getJSON(ctx, s.db, `system_settings`, key, dest, "")
}

// GetSystemJSON is the transaction-scoped variant.
func (t *Tx) GetSystemJSON(ctx context.Context, key string, dest any) (bool, error) {
	return getJSON(ctx, t.tx, `system_settings`, key, dest, "")
}

// SetSystemJSON marshals value and stores it.
func (s *Store) SetSystemJSON(ctx context.Context, key string, value any) error {
	return setJSON(ctx, s.db, `system_settings`, key, value, "")
}

// SetSystemJSON is the transaction-scoped variant.
func (t *Tx) SetSystemJSON(ctx context.Context, key string, value any) error {
	return setJSON(ctx, t.tx, `system_settings`, key, value, "")
}

// DeleteSystemSetting removes a system setting key.
func (s *Store) DeleteSystemSetting(ctx context.Context, key string) error {
	if _, err := s.db.ExecContext(ctx, `DELETE FROM system_settings WHERE key = ?`, key); err != nil {
		return fmt.Errorf("delete setting %q: %w", key, err)
	}
	return nil
}

// GetWorkspaceSetting returns one workspace-scoped setting value.
func (s *Store) GetWorkspaceSetting(ctx context.Context, workspaceID, key string) (string, bool, error) {
	return getSetting(ctx, s.db, `workspace_settings`, key, workspaceID)
}

// GetWorkspaceSetting is the transaction-scoped variant.
func (t *Tx) GetWorkspaceSetting(ctx context.Context, workspaceID, key string) (string, bool, error) {
	return getSetting(ctx, t.tx, `workspace_settings`, key, workspaceID)
}

// SetWorkspaceSetting upserts one workspace-scoped setting.
func (s *Store) SetWorkspaceSetting(ctx context.Context, workspaceID, key, valueJSON string) error {
	return setSetting(ctx, s.db, `workspace_settings`, key, valueJSON, workspaceID)
}

// SetWorkspaceSetting is the transaction-scoped variant.
func (t *Tx) SetWorkspaceSetting(ctx context.Context, workspaceID, key, valueJSON string) error {
	return setSetting(ctx, t.tx, `workspace_settings`, key, valueJSON, workspaceID)
}

// GetWorkspaceJSON decodes a workspace setting into dest.
func (s *Store) GetWorkspaceJSON(ctx context.Context, workspaceID, key string, dest any) (bool, error) {
	return getJSON(ctx, s.db, `workspace_settings`, key, dest, workspaceID)
}

// GetWorkspaceJSON is the transaction-scoped variant.
func (t *Tx) GetWorkspaceJSON(ctx context.Context, workspaceID, key string, dest any) (bool, error) {
	return getJSON(ctx, t.tx, `workspace_settings`, key, dest, workspaceID)
}

// SetWorkspaceJSON marshals value into a workspace setting.
func (s *Store) SetWorkspaceJSON(ctx context.Context, workspaceID, key string, value any) error {
	return setJSON(ctx, s.db, `workspace_settings`, key, value, workspaceID)
}

// SetWorkspaceJSON is the transaction-scoped variant.
func (t *Tx) SetWorkspaceJSON(ctx context.Context, workspaceID, key string, value any) error {
	return setJSON(ctx, t.tx, `workspace_settings`, key, value, workspaceID)
}

// DeleteWorkspaceSetting removes a workspace setting key.
func (s *Store) DeleteWorkspaceSetting(ctx context.Context, workspaceID, key string) error {
	if _, err := s.db.ExecContext(ctx, `DELETE FROM workspace_settings WHERE workspace_id = ? AND key = ?`, workspaceID, key); err != nil {
		return fmt.Errorf("delete workspace setting %q: %w", key, err)
	}
	return nil
}

func getSetting(ctx context.Context, q dbtx, table, key, workspaceID string) (string, bool, error) {
	var value string
	var err error
	if table == `workspace_settings` {
		err = q.QueryRowContext(ctx, `SELECT value_json FROM workspace_settings WHERE workspace_id = ? AND key = ?`, workspaceID, key).Scan(&value)
	} else {
		err = q.QueryRowContext(ctx, `SELECT value_json FROM system_settings WHERE key = ?`, key).Scan(&value)
	}
	if errors.Is(err, sql.ErrNoRows) {
		return "", false, nil
	}
	if err != nil {
		return "", false, fmt.Errorf("read setting %q: %w", key, err)
	}
	return value, true, nil
}

func setSetting(ctx context.Context, q dbtx, table, key, valueJSON, workspaceID string) error {
	var err error
	if table == `workspace_settings` {
		_, err = q.ExecContext(ctx, `INSERT INTO workspace_settings (workspace_id, key, value_json, updated_at)
			VALUES (?, ?, ?, ?)
			ON CONFLICT(workspace_id, key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at`,
			workspaceID, key, valueJSON, time.Now().Unix())
	} else {
		_, err = q.ExecContext(ctx, `INSERT INTO system_settings (key, value_json, updated_at)
			VALUES (?, ?, ?)
			ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at`,
			key, valueJSON, time.Now().Unix())
	}
	if err != nil {
		return fmt.Errorf("write setting %q: %w", key, err)
	}
	return nil
}

func getJSON(ctx context.Context, q dbtx, table, key string, dest any, workspaceID string) (bool, error) {
	raw, exists, err := getSetting(ctx, q, table, key, workspaceID)
	if err != nil || !exists {
		return exists, err
	}
	if err := json.Unmarshal([]byte(raw), dest); err != nil {
		return true, fmt.Errorf("decode setting %q: %w", key, err)
	}
	return true, nil
}

func setJSON(ctx context.Context, q dbtx, table, key string, value any, workspaceID string) error {
	encoded, err := json.Marshal(value)
	if err != nil {
		return fmt.Errorf("encode setting %q: %w", key, err)
	}
	return setSetting(ctx, q, table, key, string(encoded), workspaceID)
}
