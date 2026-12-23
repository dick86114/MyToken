package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/google/uuid"
)

// schemaStatements is the locked DDL from docs/docker/mytoken-docker-spec.md
// §5.2 (all twelve numbered tables plus share_links).
var schemaStatements = []string{
	`CREATE TABLE credentials (
		id TEXT PRIMARY KEY,
		name TEXT NOT NULL,
		provider_id TEXT NOT NULL,
		credential_kind TEXT NOT NULL,
		encrypted_secret BLOB NOT NULL,
		secret_masked TEXT NOT NULL,
		metadata_json TEXT NOT NULL DEFAULT '{}',
		sort_order INTEGER NOT NULL DEFAULT 0,
		is_enabled INTEGER NOT NULL DEFAULT 1,
		auto_paused INTEGER NOT NULL DEFAULT 0,
		pause_reason TEXT,
		refresh_interval_sec INTEGER NOT NULL DEFAULT 300,
		cooldown_until INTEGER,
		consecutive_rate_limits INTEGER NOT NULL DEFAULT 0,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL
	)`,
	`CREATE TABLE latest_snapshots (
		credential_id TEXT PRIMARY KEY REFERENCES credentials(id) ON DELETE CASCADE,
		health_status TEXT NOT NULL,
		kind TEXT NOT NULL,
		plan_name TEXT,
		status_text TEXT,
		billing_mode TEXT,
		subscription_end_at INTEGER,
		allowed_models_json TEXT NOT NULL DEFAULT '[]',
		metrics_json TEXT NOT NULL,
		fetched_at INTEGER NOT NULL,
		last_error TEXT
	)`,
	`CREATE TABLE usage_samples_raw (
		id INTEGER PRIMARY KEY AUTOINCREMENT,
		credential_id TEXT NOT NULL REFERENCES credentials(id) ON DELETE CASCADE,
		metric_id TEXT NOT NULL,
		semantic TEXT NOT NULL,
		used_percent REAL,
		balance_value REAL,
		raw_value REAL,
		currency TEXT,
		reset_at INTEGER,
		sampled_at INTEGER NOT NULL
	)`,
	`CREATE INDEX idx_raw_cred_metric_time ON usage_samples_raw(credential_id, metric_id, sampled_at DESC)`,
	`CREATE TABLE usage_rollups_hourly (
		credential_id TEXT NOT NULL REFERENCES credentials(id) ON DELETE CASCADE,
		metric_id TEXT NOT NULL,
		bucket_start INTEGER NOT NULL,
		min_percent REAL, max_percent REAL, avg_percent REAL,
		min_balance REAL, max_balance REAL, close_balance REAL,
		hit_count INTEGER NOT NULL DEFAULT 0,
		sample_count INTEGER NOT NULL,
		PRIMARY KEY (credential_id, metric_id, bucket_start)
	)`,
	`CREATE TABLE usage_rollups_daily (
		credential_id TEXT NOT NULL REFERENCES credentials(id) ON DELETE CASCADE,
		metric_id TEXT NOT NULL,
		day_start INTEGER NOT NULL,
		min_percent REAL, max_percent REAL, avg_percent REAL,
		open_balance REAL, close_balance REAL,
		recharge_delta REAL NOT NULL DEFAULT 0,
		consumed_amount REAL NOT NULL DEFAULT 0,
		hit_count INTEGER NOT NULL DEFAULT 0,
		PRIMARY KEY (credential_id, metric_id, day_start)
	)`,
	`CREATE TABLE sync_audit_logs (
		id INTEGER PRIMARY KEY AUTOINCREMENT,
		credential_id TEXT NOT NULL REFERENCES credentials(id) ON DELETE CASCADE,
		trigger_type TEXT NOT NULL,
		status TEXT NOT NULL,
		http_status INTEGER,
		duration_ms INTEGER NOT NULL,
		created_at INTEGER NOT NULL
	)`,
	`CREATE INDEX idx_sync_log_time ON sync_audit_logs(created_at DESC)`,
	`CREATE TABLE cache_hit_daily (
		day_start INTEGER NOT NULL,
		source TEXT NOT NULL,
		hit_count INTEGER NOT NULL DEFAULT 0,
		PRIMARY KEY (day_start, source)
	)`,
	`CREATE TABLE alert_channels (
		id TEXT PRIMARY KEY,
		type TEXT NOT NULL,
		name TEXT NOT NULL,
		encrypted_config BLOB NOT NULL,
		is_enabled INTEGER NOT NULL DEFAULT 1,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL
	)`,
	`CREATE TABLE alert_rules (
		id TEXT PRIMARY KEY,
		credential_id TEXT,
		rule_type TEXT NOT NULL,
		threshold_json TEXT NOT NULL,
		cooldown_sec INTEGER NOT NULL DEFAULT 3600,
		quiet_hours_json TEXT,
		is_enabled INTEGER NOT NULL DEFAULT 1
	)`,
	`CREATE TABLE alert_history (
		id INTEGER PRIMARY KEY AUTOINCREMENT,
		rule_id TEXT NOT NULL,
		credential_id TEXT NOT NULL,
		metric_id TEXT NOT NULL,
		cycle_key TEXT NOT NULL,
		severity TEXT NOT NULL,
		message TEXT NOT NULL,
		delivered_channels_json TEXT NOT NULL,
		status TEXT NOT NULL,
		fired_at INTEGER NOT NULL
	)`,
	`CREATE INDEX idx_alert_dedup ON alert_history(credential_id, metric_id, cycle_key, severity)`,
	`CREATE TABLE api_tokens (
		id TEXT PRIMARY KEY,
		name TEXT NOT NULL,
		token_prefix TEXT NOT NULL,
		token_hash TEXT NOT NULL UNIQUE,
		scopes_json TEXT NOT NULL,
		last_used_at INTEGER,
		expires_at INTEGER,
		is_revoked INTEGER NOT NULL DEFAULT 0,
		created_at INTEGER NOT NULL
	)`,
	`CREATE TABLE system_settings (
		key TEXT PRIMARY KEY,
		value_json TEXT NOT NULL,
		updated_at INTEGER NOT NULL
	)`,
	`CREATE TABLE share_links (
		id TEXT PRIMARY KEY,
		token_hash TEXT NOT NULL UNIQUE,
		config_json TEXT NOT NULL,
		expires_at INTEGER,
		created_at INTEGER NOT NULL
	)`,
}

// migrationV2Statements upgrades a Phase 1 database in place. The v1 DDL stays
// frozen so an existing /data/mytoken.db keeps its rows.
var migrationV2Statements = []string{
	`ALTER TABLE api_tokens ADD COLUMN allowed_credential_ids_json TEXT NOT NULL DEFAULT '[]'`,
}

// migrationV3Statements decouples alert deduplication & recovery tracking from
// the 200-row alert_history retention trim.
var migrationV3Statements = []string{
	`CREATE TABLE IF NOT EXISTS alert_dedup (
		credential_id TEXT NOT NULL,
		metric_id TEXT NOT NULL,
		cycle_key TEXT NOT NULL,
		severity TEXT NOT NULL,
		rule_id TEXT NOT NULL DEFAULT '',
		message TEXT NOT NULL DEFAULT '',
		fired_at INTEGER NOT NULL,
		recovered_at INTEGER,
		PRIMARY KEY (credential_id, metric_id, cycle_key, severity)
	)`,
	`CREATE INDEX IF NOT EXISTS idx_alert_dedup_active
		ON alert_dedup(credential_id, metric_id, severity, recovered_at, fired_at DESC)`,
	`INSERT OR IGNORE INTO alert_dedup (credential_id, metric_id, cycle_key, severity, rule_id, message, fired_at, recovered_at)
	SELECT credential_id, metric_id, cycle_key, severity, rule_id, message, MAX(fired_at),
		CASE WHEN severity IN ('warning', 'critical') THEN NULL ELSE MAX(fired_at) END
	FROM alert_history
	WHERE status = 'sent'
	GROUP BY credential_id, metric_id, cycle_key, severity`,
}

// migrationV4Statements introduces multi-tenant accounts, workspaces and
// workspace-scoped data. Existing business tables gain a workspace_id column
// (default 'default' until the legacy-data backfill assigns DefaultWorkspaceID).
var migrationV4Statements = []string{
	`CREATE TABLE IF NOT EXISTS users (
		id TEXT PRIMARY KEY,
		username TEXT NOT NULL COLLATE NOCASE UNIQUE,
		display_name TEXT NOT NULL DEFAULT '',
		password_hash BLOB NOT NULL,
		is_instance_admin INTEGER NOT NULL DEFAULT 0,
		is_disabled INTEGER NOT NULL DEFAULT 0,
		session_version INTEGER NOT NULL DEFAULT 1,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL,
		last_login_at INTEGER
	)`,
	`CREATE TABLE IF NOT EXISTS workspaces (
		id TEXT PRIMARY KEY,
		name TEXT NOT NULL,
		owner_user_id TEXT NOT NULL,
		created_at INTEGER NOT NULL,
		updated_at INTEGER NOT NULL
	)`,
	`CREATE TABLE IF NOT EXISTS workspace_members (
		workspace_id TEXT NOT NULL,
		user_id TEXT NOT NULL,
		role TEXT NOT NULL,
		created_at INTEGER NOT NULL,
		PRIMARY KEY (workspace_id, user_id)
	)`,
	`CREATE INDEX IF NOT EXISTS idx_workspace_members_user ON workspace_members(user_id)`,
	`CREATE TABLE IF NOT EXISTS workspace_settings (
		workspace_id TEXT NOT NULL,
		key TEXT NOT NULL,
		value_json TEXT NOT NULL,
		updated_at INTEGER NOT NULL,
		PRIMARY KEY (workspace_id, key)
	)`,
	`ALTER TABLE credentials ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE alert_channels ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE alert_rules ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE alert_history ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE alert_dedup ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE api_tokens ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`ALTER TABLE share_links ADD COLUMN workspace_id TEXT NOT NULL DEFAULT 'default'`,
	`CREATE INDEX IF NOT EXISTS idx_credentials_workspace ON credentials(workspace_id, sort_order, created_at)`,
	`CREATE INDEX IF NOT EXISTS idx_alert_channels_workspace ON alert_channels(workspace_id, created_at)`,
	`CREATE INDEX IF NOT EXISTS idx_alert_rules_workspace ON alert_rules(workspace_id, rule_type)`,
	`CREATE INDEX IF NOT EXISTS idx_alert_history_workspace ON alert_history(workspace_id, id DESC)`,
	`CREATE INDEX IF NOT EXISTS idx_alert_dedup_workspace ON alert_dedup(workspace_id, credential_id, metric_id, severity, recovered_at, fired_at DESC)`,
	`CREATE INDEX IF NOT EXISTS idx_api_tokens_workspace ON api_tokens(workspace_id, created_at DESC)`,
	`CREATE INDEX IF NOT EXISTS idx_share_links_workspace ON share_links(workspace_id, created_at DESC)`,
}

// migrationV5Statements persists per-session logout revocations. Only the
// current session is revoked on logout; other devices keep their sessions.
// Existing v4 databases gain only this table (no existing column changes).
var migrationV5Statements = []string{
	`CREATE TABLE IF NOT EXISTS revoked_sessions (
		session_id TEXT PRIMARY KEY,
		expires_at INTEGER NOT NULL
	)`,
	`CREATE INDEX IF NOT EXISTS idx_revoked_sessions_expires ON revoked_sessions(expires_at)`,
}

// legacyWorkspaceSettingKeys are the system_settings keys that become
// workspace-scoped in v4. llm.config and llm.api_key stay instance-level.
var legacyWorkspaceSettingKeys = []string{
	"macos_backup_settings",
	"ui.theme",
	"ui.appearance",
	"ui.density",
	"ui.backgroundMaterial",
	"alert_thresholds",
	"display_order",
	"credential_usage_preferences",
	"embed.policy",
}

// legacyWorkspaceTables are the business tables backfilled to the default
// workspace during the v4 upgrade.
var legacyWorkspaceTables = []string{
	"credentials",
	"alert_channels",
	"alert_rules",
	"alert_history",
	"alert_dedup",
	"api_tokens",
	"share_links",
}

// migrateV4LegacyData moves a pre-multi-tenant deployment onto the default
// admin account and default workspace. Fresh instances (no admin_password_hash)
// keep zero users so POST /api/auth/setup is required.
func migrateV4LegacyData(ctx context.Context, tx *Tx, now int64) error {
	var rawHash string
	err := tx.QueryRowContext(ctx,
		`SELECT value_json FROM system_settings WHERE key = ?`,
		adminPasswordHashKeyName,
	).Scan(&rawHash)
	if errors.Is(err, sql.ErrNoRows) {
		return nil
	}
	if err != nil {
		return fmt.Errorf("read legacy admin password hash: %w", err)
	}
	var hash string
	if jsonErr := json.Unmarshal([]byte(rawHash), &hash); jsonErr != nil {
		hash = rawHash
	}
	hash = strings.TrimSpace(hash)
	if hash == "" {
		// An empty legacy hash never authenticated anyone; treat it like a
		// fresh instance and drop only the stale keys.
		_, err := tx.ExecContext(ctx,
			`DELETE FROM system_settings WHERE key IN ('admin_password_hash', 'admin_password_updated_at')`)
		if err != nil {
			return fmt.Errorf("drop empty legacy admin password keys: %w", err)
		}
		return nil
	}

	userID := uuid.NewString()
	if _, err := tx.ExecContext(ctx, `INSERT INTO users (
		id, username, display_name, password_hash, is_instance_admin, is_disabled,
		session_version, created_at, updated_at, last_login_at
	) VALUES (?, ?, ?, ?, 1, 0, 1, ?, ?, NULL)`,
		userID,
		DefaultAdminUsername,
		"",
		[]byte(hash),
		now,
		now,
	); err != nil {
		return fmt.Errorf("create legacy default admin user: %w", err)
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO workspaces (id, name, owner_user_id, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?)`,
		DefaultWorkspaceID,
		DefaultWorkspaceName,
		userID,
		now,
		now,
	); err != nil {
		return fmt.Errorf("create legacy default workspace: %w", err)
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO workspace_members (workspace_id, user_id, role, created_at)
		VALUES (?, ?, ?, ?)`,
		DefaultWorkspaceID,
		userID,
		RoleOwner,
		now,
	); err != nil {
		return fmt.Errorf("create legacy default membership: %w", err)
	}

	for _, table := range legacyWorkspaceTables {
		if _, err := tx.ExecContext(ctx,
			`UPDATE `+table+` SET workspace_id = ?`, DefaultWorkspaceID); err != nil {
			return fmt.Errorf("backfill %s workspace: %w", table, err)
		}
	}

	for _, key := range legacyWorkspaceSettingKeys {
		if _, err := tx.ExecContext(ctx, `INSERT OR REPLACE INTO workspace_settings
			(workspace_id, key, value_json, updated_at)
			SELECT ?, key, value_json, updated_at FROM system_settings WHERE key = ?`,
			DefaultWorkspaceID, key,
		); err != nil {
			return fmt.Errorf("copy legacy setting %q to workspace: %w", key, err)
		}
		if _, err := tx.ExecContext(ctx, `DELETE FROM system_settings WHERE key = ?`, key); err != nil {
			return fmt.Errorf("remove migrated legacy setting %q: %w", key, err)
		}
	}

	if _, err := tx.ExecContext(ctx,
		`DELETE FROM system_settings WHERE key IN ('admin_password_hash', 'admin_password_updated_at')`); err != nil {
		return fmt.Errorf("delete legacy admin password settings: %w", err)
	}
	return nil
}

// adminPasswordHashKeyName mirrors the legacy key used before v4.
const adminPasswordHashKeyName = "admin_password_hash"

func (s *Store) migrate(ctx context.Context) error {
	if _, err := s.db.ExecContext(ctx, `CREATE TABLE IF NOT EXISTS schema_migrations (
		version INTEGER PRIMARY KEY,
		name TEXT NOT NULL,
		applied_at INTEGER NOT NULL
	)`); err != nil {
		return fmt.Errorf("create schema_migrations: %w", err)
	}
	var current int
	err := s.db.QueryRowContext(ctx, `SELECT COALESCE(MAX(version), 0) FROM schema_migrations`).Scan(&current)
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return fmt.Errorf("read schema version: %w", err)
	}
	if current >= SchemaVersion {
		return nil
	}
	return s.WithTx(ctx, func(tx *Tx) error {
		if current < 1 {
			for _, statement := range schemaStatements {
				if _, err := tx.ExecContext(ctx, statement); err != nil {
					return fmt.Errorf("apply schema: %w", err)
				}
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO schema_migrations (version, name, applied_at) VALUES (?, ?, ?)`,
				1, "phase1_initial", time.Now().Unix(),
			); err != nil {
				return fmt.Errorf("record schema version 1: %w", err)
			}
		}
		if current < 2 {
			for _, statement := range migrationV2Statements {
				if _, err := tx.ExecContext(ctx, statement); err != nil {
					return fmt.Errorf("apply schema v2: %w", err)
				}
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO schema_migrations (version, name, applied_at) VALUES (?, ?, ?)`,
				2, "phase2_tokens_scopes", time.Now().Unix(),
			); err != nil {
				return fmt.Errorf("record schema version 2: %w", err)
			}
		}
		if current < 3 {
			for _, statement := range migrationV3Statements {
				if _, err := tx.ExecContext(ctx, statement); err != nil {
					return fmt.Errorf("apply schema v3: %w", err)
				}
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO schema_migrations (version, name, applied_at) VALUES (?, ?, ?)`,
				3, "phase3_alert_dedup", time.Now().Unix(),
			); err != nil {
				return fmt.Errorf("record schema version 3: %w", err)
			}
		}
		if current < 4 {
			for _, statement := range migrationV4Statements {
				if _, err := tx.ExecContext(ctx, statement); err != nil {
					return fmt.Errorf("apply schema v4: %w", err)
				}
			}
			if err := migrateV4LegacyData(ctx, tx, time.Now().Unix()); err != nil {
				return fmt.Errorf("apply schema v4 legacy data: %w", err)
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO schema_migrations (version, name, applied_at) VALUES (?, ?, ?)`,
				4, "phase4_multi_tenant", time.Now().Unix(),
			); err != nil {
				return fmt.Errorf("record schema version 4: %w", err)
			}
		}
		if current < 5 {
			for _, statement := range migrationV5Statements {
				if _, err := tx.ExecContext(ctx, statement); err != nil {
					return fmt.Errorf("apply schema v5: %w", err)
				}
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO schema_migrations (version, name, applied_at) VALUES (?, ?, ?)`,
				5, "phase5_session_revocation", time.Now().Unix(),
			); err != nil {
				return fmt.Errorf("record schema version 5: %w", err)
			}
		}
		return nil
	})
}
