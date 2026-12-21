package storage

import (
	"context"
	"database/sql"
	"encoding/json"
	"path/filepath"
	"testing"

	"golang.org/x/crypto/bcrypt"
)

const legacyAdminPassword = "legacy-password-123"

func legacyPasswordHash(t *testing.T) []byte {
	t.Helper()
	hash, err := bcrypt.GenerateFromPassword([]byte(legacyAdminPassword), bcrypt.MinCost)
	if err != nil {
		t.Fatalf("bcrypt: %v", err)
	}
	return hash
}

// createLegacyDatabase writes a pre-v4 SQLite file at path with the frozen
// v1/v2/v3 DDL and a representative set of legacy rows.
func createLegacyDatabase(t *testing.T, path string, version int, hash []byte) {
	t.Helper()
	db, err := sql.Open("sqlite", sqliteDSN(path))
	if err != nil {
		t.Fatalf("open legacy sqlite: %v", err)
	}
	defer db.Close()
	exec := func(query string, args ...any) {
		t.Helper()
		if _, err := db.Exec(query, args...); err != nil {
			t.Fatalf("legacy exec %q: %v", query, err)
		}
	}
	exec(`CREATE TABLE schema_migrations (
		version INTEGER PRIMARY KEY,
		name TEXT NOT NULL,
		applied_at INTEGER NOT NULL
	)`)
	for _, statement := range schemaStatements {
		exec(statement)
	}
	exec(`INSERT INTO schema_migrations (version, name, applied_at) VALUES (1, 'phase1_initial', 1)`)
	if version >= 2 {
		for _, statement := range migrationV2Statements {
			exec(statement)
		}
		exec(`INSERT INTO schema_migrations (version, name, applied_at) VALUES (2, 'phase2_tokens_scopes', 2)`)
	}

	// Legacy credential and dependent rows.
	exec(`INSERT INTO credentials (
		id, name, provider_id, credential_kind, encrypted_secret, secret_masked,
		metadata_json, sort_order, is_enabled, auto_paused, pause_reason,
		refresh_interval_sec, cooldown_until, consecutive_rate_limits, created_at, updated_at
	) VALUES ('cred-legacy', 'Legacy Account', 'glm', 'apiKey', ?, 'sk-****9f2a',
		'{"baseURL":"https://legacy.example.invalid"}', 0, 1, 0, NULL, 300, NULL, 0, 100, 100)`,
		[]byte("legacy-ciphertext"))
	exec(`INSERT INTO latest_snapshots (
		credential_id, health_status, kind, plan_name, status_text, billing_mode,
		subscription_end_at, allowed_models_json, metrics_json, fetched_at, last_error
	) VALUES ('cred-legacy', 'warning', 'periodic', 'Legacy Plan', 'legacy status', 'subscription',
		NULL, '["model-a"]', '[{"id":"fiveHour","label":"5 小时","semantic":"usedQuota","usedPercent":81}]', 200, NULL)`)
	exec(`INSERT INTO usage_samples_raw (credential_id, metric_id, semantic, used_percent, sampled_at)
		VALUES ('cred-legacy', 'fiveHour', 'usedQuota', 81, 200)`)
	exec(`INSERT INTO usage_rollups_hourly (credential_id, metric_id, bucket_start, avg_percent, hit_count, sample_count)
		VALUES ('cred-legacy', 'fiveHour', 180, 81, 0, 1)`)
	exec(`INSERT INTO usage_rollups_daily (credential_id, metric_id, day_start, avg_percent, consumed_amount, hit_count)
		VALUES ('cred-legacy', 'fiveHour', 0, 81, 0, 0)`)
	exec(`INSERT INTO sync_audit_logs (credential_id, trigger_type, status, duration_ms, created_at)
		VALUES ('cred-legacy', 'scheduled', 'ok', 42, 200)`)
	exec(`INSERT INTO cache_hit_daily (day_start, source, hit_count) VALUES (0, 'rest', 5)`)

	exec(`INSERT INTO alert_channels (id, type, name, encrypted_config, is_enabled, created_at, updated_at)
		VALUES ('chan-legacy', 'webhook', 'Legacy Ops', ?, 1, 100, 100)`, []byte("legacy-channel-config"))
	exec(`INSERT INTO alert_rules (id, credential_id, rule_type, threshold_json, cooldown_sec, quiet_hours_json, is_enabled)
		VALUES ('rule-legacy', 'cred-legacy', 'quota_percent', '{"warning":80,"critical":95}', 3600, NULL, 1)`)
	exec(`INSERT INTO alert_history (rule_id, credential_id, metric_id, cycle_key, severity, message, delivered_channels_json, status, fired_at)
		VALUES ('rule-legacy', 'cred-legacy', 'fiveHour', 'cycle-legacy', 'critical', 'legacy alert', '[]', 'sent', 250)`)

	if version >= 2 {
		exec(`INSERT INTO api_tokens (id, name, token_prefix, token_hash, scopes_json, allowed_credential_ids_json, is_revoked, created_at)
			VALUES ('tok-legacy', 'Legacy Token', 'mt_legacy', 'legacy-token-hash', '["read"]', '["cred-legacy"]', 0, 300)`)
	} else {
		exec(`INSERT INTO api_tokens (id, name, token_prefix, token_hash, scopes_json, is_revoked, created_at)
			VALUES ('tok-legacy', 'Legacy Token', 'mt_legacy', 'legacy-token-hash', '["read"]', 0, 300)`)
	}
	exec(`INSERT INTO share_links (id, token_hash, config_json, expires_at, created_at)
		VALUES ('share-legacy', 'legacy-share-hash', '{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["cred-legacy"]}', NULL, 400)`)

	insertSetting := func(key, valueJSON string) {
		exec(`INSERT INTO system_settings (key, value_json, updated_at) VALUES (?, ?, 500)`, key, valueJSON)
	}
	encodedHash, err := json.Marshal(string(hash))
	if err != nil {
		t.Fatalf("marshal hash: %v", err)
	}
	insertSetting("admin_password_hash", string(encodedHash))
	insertSetting("admin_password_updated_at", `1700000000`)
	insertSetting("macos_backup_settings", `{"refreshMinutes":7,"appTheme":"fjord"}`)
	insertSetting("ui.theme", `"fjord"`)
	insertSetting("ui.appearance", `"dark"`)
	insertSetting("ui.density", `"compact"`)
	insertSetting("ui.backgroundMaterial", `"liquidGlass"`)
	insertSetting("alert_thresholds", `{"low":70,"high":90}`)
	insertSetting("display_order", `{"menuBarCredentialIDs":[],"popoverCredentialIDs":["cred-legacy"]}`)
	insertSetting("credential_usage_preferences", `{"cred-legacy":{"notificationsEnabled":true,"alertRules":[]}}`)
	insertSetting("embed.policy", `{"enabled":true,"requireToken":false,"forceHideBalance":true,"frameAncestors":"'self'"}`)
	insertSetting("llm.config", `{"enabled":true,"provider":"deepseek","model":"deepseek-chat"}`)
	insertSetting("llm.api_key", `"sealed-llm-key"`)

	if version >= 3 {
		for _, statement := range migrationV3Statements {
			exec(statement)
		}
		exec(`INSERT INTO schema_migrations (version, name, applied_at) VALUES (3, 'phase3_alert_dedup', 3)`)
	}
}

func assertLegacyDatabaseUpgraded(t *testing.T, store *Store, hash []byte) {
	t.Helper()
	ctx := context.Background()

	users, err := store.ListUsers(ctx)
	if err != nil {
		t.Fatalf("ListUsers: %v", err)
	}
	if len(users) != 1 {
		t.Fatalf("users = %d, want exactly the legacy admin", len(users))
	}
	user := users[0]
	if user.Username != DefaultAdminUsername || !user.IsInstanceAdmin || user.IsDisabled || user.SessionVersion != 1 {
		t.Fatalf("migrated user = %+v", user)
	}
	if bcrypt.CompareHashAndPassword(user.PasswordHash, []byte(legacyAdminPassword)) != nil {
		t.Fatalf("migrated hash does not match the legacy password")
	}
	if bcrypt.CompareHashAndPassword(hash, []byte(legacyAdminPassword)) != nil {
		t.Fatalf("test hash mismatch")
	}

	workspace, err := store.GetWorkspace(ctx, DefaultWorkspaceID)
	if err != nil || workspace == nil {
		t.Fatalf("GetWorkspace(default) = %+v, %v", workspace, err)
	}
	if workspace.Name != DefaultWorkspaceName || workspace.OwnerUserID != user.ID {
		t.Fatalf("default workspace = %+v", workspace)
	}
	member, err := store.GetWorkspaceMember(ctx, DefaultWorkspaceID, user.ID)
	if err != nil || member == nil || member.Role != RoleOwner {
		t.Fatalf("default membership = %+v, %v", member, err)
	}

	for _, table := range legacyWorkspaceTables {
		var count, wrong int
		if err := store.DB().QueryRowContext(ctx, `SELECT COUNT(*) FROM `+table).Scan(&count); err != nil {
			t.Fatalf("count %s: %v", table, err)
		}
		if err := store.DB().QueryRowContext(ctx, `SELECT COUNT(*) FROM `+table+` WHERE workspace_id <> ?`, DefaultWorkspaceID).Scan(&wrong); err != nil {
			t.Fatalf("count unassigned %s: %v", table, err)
		}
		if count == 0 || wrong != 0 {
			t.Fatalf("%s rows: count=%d wrongWorkspace=%d (want >0, 0)", table, count, wrong)
		}
	}

	// Workspace-level settings were copied verbatim and removed from system_settings.
	var theme string
	if exists, err := store.GetWorkspaceJSON(ctx, DefaultWorkspaceID, "ui.theme", &theme); err != nil || !exists || theme != "fjord" {
		t.Fatalf("workspace theme = %q exists=%v err=%v", theme, exists, err)
	}
	for _, key := range append(append([]string{}, legacyWorkspaceSettingKeys...), "admin_password_hash", "admin_password_updated_at") {
		if raw, exists, err := store.GetSystemSetting(ctx, key); err != nil || exists {
			t.Fatalf("system setting %q still present (%q, %v)", key, raw, exists)
		}
	}
	for _, key := range []string{"llm.config", "llm.api_key"} {
		if _, exists, err := store.GetSystemSetting(ctx, key); err != nil || !exists {
			t.Fatalf("instance-level setting %q lost (exists=%v err=%v)", key, exists, err)
		}
	}

	// Legacy business data is reachable through the default workspace.
	credentials, err := store.ListCredentials(ctx, DefaultWorkspaceID)
	if err != nil || len(credentials) != 1 || credentials[0].ID != "cred-legacy" {
		t.Fatalf("legacy credentials = %+v, %v", credentials, err)
	}
	if snapshot, err := store.GetLatestSnapshot(ctx, DefaultWorkspaceID, "cred-legacy"); err != nil || snapshot == nil || snapshot.PlanName != "Legacy Plan" {
		t.Fatalf("legacy snapshot = %+v, %v", snapshot, err)
	}
	channels, err := store.ListAlertChannels(ctx, DefaultWorkspaceID)
	if err != nil || len(channels) != 1 || channels[0].ID != "chan-legacy" {
		t.Fatalf("legacy channels = %+v, %v", channels, err)
	}
	rules, err := store.ListAlertRules(ctx, DefaultWorkspaceID)
	if err != nil || len(rules) != 1 || rules[0].ID != "rule-legacy" {
		t.Fatalf("legacy rules = %+v, %v", rules, err)
	}
	if applicable, err := store.ListApplicableAlertRules(ctx, DefaultWorkspaceID, "cred-legacy"); err != nil || len(applicable) != 1 {
		t.Fatalf("legacy applicable rules = %+v, %v", applicable, err)
	}
	history, err := store.ListAlertHistory(ctx, DefaultWorkspaceID, 10)
	if err != nil || len(history) != 1 || history[0].CycleKey != "cycle-legacy" {
		t.Fatalf("legacy alert history = %+v, %v", history, err)
	}
	tokens, err := store.ListAPITokens(ctx, DefaultWorkspaceID)
	if err != nil || len(tokens) != 1 || tokens[0].ID != "tok-legacy" || tokens[0].WorkspaceID != DefaultWorkspaceID {
		t.Fatalf("legacy tokens = %+v, %v", tokens, err)
	}
	// v1 tokens had no allowlist column (v2 backfills []); v2/v3 tokens keep theirs.
	if len(tokens[0].AllowedCredentialIDs) > 1 ||
		(len(tokens[0].AllowedCredentialIDs) == 1 && tokens[0].AllowedCredentialIDs[0] != "cred-legacy") {
		t.Fatalf("legacy token allowlist = %+v", tokens[0].AllowedCredentialIDs)
	}
	links, err := store.ListShareLinks(ctx, DefaultWorkspaceID)
	if err != nil || len(links) != 1 || links[0].ID != "share-legacy" {
		t.Fatalf("legacy share links = %+v, %v", links, err)
	}
	link, err := store.GetShareLinkByHash(ctx, "legacy-share-hash")
	if err != nil || link == nil || link.WorkspaceID != DefaultWorkspaceID {
		t.Fatalf("legacy share by hash = %+v, %v", link, err)
	}
}

func TestMigrationV4UpgradesV1Database(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy-v1.db")
	hash := legacyPasswordHash(t)
	createLegacyDatabase(t, path, 1, hash)
	store, err := Open(context.Background(), path)
	if err != nil {
		t.Fatalf("Open v1: %v", err)
	}
	defer store.Close()
	assertLegacyDatabaseUpgraded(t, store, hash)
	var version int
	if err := store.DB().QueryRow(`SELECT COALESCE(MAX(version), 0) FROM schema_migrations`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("schema version = %d, %v", version, err)
	}
}

func TestMigrationV4UpgradesV2Database(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy-v2.db")
	hash := legacyPasswordHash(t)
	createLegacyDatabase(t, path, 2, hash)
	store, err := Open(context.Background(), path)
	if err != nil {
		t.Fatalf("Open v2: %v", err)
	}
	defer store.Close()
	assertLegacyDatabaseUpgraded(t, store, hash)
}

func TestMigrationV4UpgradesV3Database(t *testing.T) {
	path := filepath.Join(t.TempDir(), "legacy-v3.db")
	hash := legacyPasswordHash(t)
	createLegacyDatabase(t, path, 3, hash)
	store, err := Open(context.Background(), path)
	if err != nil {
		t.Fatalf("Open v3: %v", err)
	}
	defer store.Close()
	assertLegacyDatabaseUpgraded(t, store, hash)
	// The v3 dedup row was created before v4 and must be assigned to the default
	// workspace too.
	var dedupWorkspace string
	if err := store.DB().QueryRow(`SELECT workspace_id FROM alert_dedup WHERE credential_id = 'cred-legacy'`).Scan(&dedupWorkspace); err != nil {
		t.Fatalf("read migrated dedup row: %v", err)
	}
	if dedupWorkspace != DefaultWorkspaceID {
		t.Fatalf("dedup workspace = %q, want %q", dedupWorkspace, DefaultWorkspaceID)
	}
}

func TestFreshDatabaseRequiresSetupAndCreatesNoDefaultUser(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	if count, err := store.CountUsers(ctx); err != nil || count != 0 {
		t.Fatalf("fresh users = %d, %v", count, err)
	}
	if count, err := store.CountWorkspaces(ctx); err != nil || count != 0 {
		t.Fatalf("fresh workspaces = %d, %v", count, err)
	}
	if workspace, err := store.GetWorkspace(ctx, DefaultWorkspaceID); err != nil || workspace != nil {
		t.Fatalf("fresh default workspace = %+v, %v", workspace, err)
	}
	for _, table := range []string{"users", "workspaces", "workspace_members", "workspace_settings"} {
		var name string
		if err := store.DB().QueryRow(`SELECT name FROM sqlite_master WHERE type='table' AND name=?`, table).Scan(&name); err != nil {
			t.Fatalf("missing fresh table %s: %v", table, err)
		}
	}
}
