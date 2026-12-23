package storage

import (
	"context"
	"errors"
	"path/filepath"
	"slices"
	"testing"

	"github.com/mytoken/server/internal/model"
)

const testWorkspaceID = "ws-storage-test"

func newTestStore(t *testing.T) *Store {
	t.Helper()
	store, err := Open(context.Background(), filepath.Join(t.TempDir(), "mytoken-test.db"))
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	return store
}

func TestSchemaPragmasAndMigration(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "mytoken-test.db")
	store, err := Open(ctx, path)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	defer store.Close()

	mode, err := store.JournalMode(ctx)
	if err != nil || mode != "wal" {
		t.Fatalf("journal mode = %q, %v", mode, err)
	}
	var foreignKeys int
	if err := store.DB().QueryRowContext(ctx, "PRAGMA foreign_keys").Scan(&foreignKeys); err != nil || foreignKeys != 1 {
		t.Fatalf("foreign_keys = %d, %v", foreignKeys, err)
	}
	var busyTimeout int
	if err := store.DB().QueryRowContext(ctx, "PRAGMA busy_timeout").Scan(&busyTimeout); err != nil || busyTimeout != 5000 {
		t.Fatalf("busy_timeout = %d, %v", busyTimeout, err)
	}
	var synchronous int
	if err := store.DB().QueryRowContext(ctx, "PRAGMA synchronous").Scan(&synchronous); err != nil || synchronous != 1 {
		t.Fatalf("synchronous = %d, %v", synchronous, err)
	}

	rows, err := store.DB().QueryContext(ctx, `SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'`)
	if err != nil {
		t.Fatalf("list tables: %v", err)
	}
	defer rows.Close()
	tables := []string{}
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			t.Fatalf("scan table: %v", err)
		}
		tables = append(tables, name)
	}
	expected := []string{
		"credentials",
		"latest_snapshots",
		"usage_samples_raw",
		"usage_rollups_hourly",
		"usage_rollups_daily",
		"sync_audit_logs",
		"cache_hit_daily",
		"alert_channels",
		"alert_rules",
		"alert_history",
		"alert_dedup",
		"api_tokens",
		"system_settings",
		"share_links",
		"revoked_sessions",
		"schema_migrations",
	}
	for _, table := range expected {
		if !slices.Contains(tables, table) {
			t.Fatalf("missing table %q (have %v)", table, tables)
		}
	}

	var version int
	if err := store.DB().QueryRowContext(ctx, `SELECT COALESCE(MAX(version), 0) FROM schema_migrations`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("schema version = %d, %v", version, err)
	}
	if err := store.Close(); err != nil {
		t.Fatalf("close: %v", err)
	}

	// Re-opening must be idempotent.
	reopened, err := Open(ctx, path)
	if err != nil {
		t.Fatalf("reopen: %v", err)
	}
	defer reopened.Close()
	if err := reopened.DB().QueryRowContext(ctx, `SELECT COALESCE(MAX(version), 0) FROM schema_migrations`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("reopened schema version = %d, %v", version, err)
	}
}

func sampleCredential(id, name, provider string, sortOrder int) model.Credential {
	return model.Credential{
		ID:                 id,
		Name:               name,
		ProviderID:         provider,
		CredentialKind:     "bearerAPIKey",
		EncryptedSecret:    []byte("ciphertext-" + id),
		SecretMasked:       "sk-****9f2a",
		Metadata:           map[string]string{"baseURL": "https://example.invalid"},
		SortOrder:          sortOrder,
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          1_700_000_000,
		UpdatedAt:          1_700_000_000,
	}
}

func TestCredentialCRUDAndUpsertConflict(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	first := sampleCredential("cred-a", "First", "glm", 1)
	second := sampleCredential("cred-b", "Second", "deepseek", 0)
	if err := store.CreateCredential(ctx, testWorkspaceID, &first); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	if err := store.CreateCredential(ctx, testWorkspaceID, &second); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil {
		t.Fatalf("ListCredentials: %v", err)
	}
	if len(credentials) != 2 || credentials[0].ID != "cred-b" {
		t.Fatalf("unexpected order: %+v", credentials)
	}
	loaded, err := store.GetCredential(ctx, testWorkspaceID, "cred-a")
	if err != nil || loaded.Name != "First" || !loaded.Enabled || loaded.Metadata["baseURL"] == "" {
		t.Fatalf("GetCredential: %+v, %v", loaded, err)
	}

	first.Name = "Renamed"
	first.Enabled = false
	first.Metadata = map[string]string{"region": "cn-beijing"}
	first.UpdatedAt = 1_700_000_100
	if err := store.UpdateCredential(ctx, testWorkspaceID, &first); err != nil {
		t.Fatalf("UpdateCredential: %v", err)
	}
	loaded, _ = store.GetCredential(ctx, testWorkspaceID, "cred-a")
	if loaded.Name != "Renamed" || loaded.Enabled || loaded.Metadata["region"] != "cn-beijing" {
		t.Fatalf("update did not persist: %+v", loaded)
	}

	created, err := store.UpsertCredential(ctx, testWorkspaceID, &first)
	if err != nil || created {
		t.Fatalf("upsert existing = %v, %v", created, err)
	}
	conflicting := sampleCredential("cred-a", "Other provider", "opencode", 5)
	if _, err := store.UpsertCredential(ctx, testWorkspaceID, &conflicting); !errors.Is(err, ErrProviderConflict) {
		t.Fatalf("upsert conflict error = %v", err)
	}

	if err := store.DeleteCredential(ctx, testWorkspaceID, "cred-b"); err != nil {
		t.Fatalf("DeleteCredential: %v", err)
	}
	if _, err := store.GetCredential(ctx, testWorkspaceID, "cred-b"); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("deleted credential error = %v", err)
	}
	if err := store.DeleteCredential(ctx, testWorkspaceID, "cred-b"); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("double delete error = %v", err)
	}

	// Clean up via the overwrite helper.
	if err := store.DeleteAllCredentials(ctx, testWorkspaceID); err != nil {
		t.Fatalf("DeleteAllCredentials: %v", err)
	}
	if remaining, _ := store.ListCredentials(ctx, testWorkspaceID); len(remaining) != 0 {
		t.Fatalf("credentials remain: %d", len(remaining))
	}
}

func TestReorderCredentialsAtomicValidation(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	c1 := sampleCredential("c1", "First", "glm", 0)
	c2 := sampleCredential("c2", "Second", "deepseek", 1)
	c3 := sampleCredential("c3", "Third", "routin", 2)
	for _, item := range []*model.Credential{&c1, &c2, &c3} {
		if err := store.CreateCredential(ctx, testWorkspaceID, item); err != nil {
			t.Fatalf("CreateCredential(%s): %v", item.ID, err)
		}
	}

	// Invalid permutations must reject without partial updates.
	for _, bad := range [][]string{
		{},
		{"c1", "c2"},
		{"c1", "c1", "c3"},
		{"c1", "c2", "unknown"},
		{"c1", "c2", "c3", "extra"},
	} {
		if _, err := store.ReorderCredentials(ctx, testWorkspaceID, bad, 1_700_000_500); !errors.Is(err, ErrInvalidReorder) {
			t.Fatalf("ReorderCredentials(%v) error = %v, want ErrInvalidReorder", bad, err)
		}
	}
	listed, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil || listed[0].ID != "c1" || listed[1].ID != "c2" || listed[2].ID != "c3" {
		t.Fatalf("order mutated on failed reorder: %+v, err=%v", listed, err)
	}

	reordered, err := store.ReorderCredentials(ctx, testWorkspaceID, []string{"c3", "c1", "c2"}, 1_700_000_600)
	if err != nil {
		t.Fatalf("ReorderCredentials: %v", err)
	}
	if len(reordered) != 3 || reordered[0].ID != "c3" || reordered[1].ID != "c1" || reordered[2].ID != "c2" {
		t.Fatalf("unexpected reorder result: %+v", reordered)
	}
	if reordered[0].SortOrder != 0 || reordered[1].SortOrder != 1 || reordered[2].SortOrder != 2 {
		t.Fatalf("sortOrder mismatch: %+v", reordered)
	}
}

func TestSnapshotReadWriteAndCascade(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)
	credential := sampleCredential("cred-a", "First", "glm", 0)
	if err := store.CreateCredential(ctx, testWorkspaceID, &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	percent := 61.5
	balance := 12.75
	reset := int64(1_800_000_000)
	subscription := int64(1_900_000_000)
	snapshot := model.Snapshot{
		CredentialID:      "cred-a",
		HealthStatus:      model.HealthWarning,
		Kind:              model.KindPeriodic,
		PlanName:          "Coding Plan",
		StatusText:        "active",
		BillingMode:       "subscription",
		SubscriptionEndAt: &subscription,
		AllowedModels:     []string{"model-a"},
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
			ResetAt:     &reset,
		}, {
			ID:           "balance",
			Label:        "余额",
			Semantic:     model.SemanticBalance,
			BalanceValue: &balance,
			Currency:     "CNY",
		}},
		FetchedAt: 1_700_000_200,
	}
	if err := store.UpsertLatestSnapshot(ctx, testWorkspaceID, snapshot); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}
	loaded, err := store.GetLatestSnapshot(ctx, testWorkspaceID, "cred-a")
	if err != nil || loaded == nil {
		t.Fatalf("GetLatestSnapshot: %v", err)
	}
	if loaded.HealthStatus != model.HealthWarning || len(loaded.Metrics) != 2 || loaded.Metrics[0].UsedPercent == nil || *loaded.Metrics[0].UsedPercent != percent {
		t.Fatalf("unexpected snapshot: %+v", loaded)
	}
	if loaded.SubscriptionEndAt == nil || *loaded.SubscriptionEndAt != subscription || len(loaded.AllowedModels) != 1 {
		t.Fatalf("unexpected subscription/models: %+v", loaded)
	}

	snapshot.HealthStatus = model.HealthCritical
	snapshot.FetchedAt = 1_700_000_300
	snapshot.Metrics = nil
	if err := store.UpsertLatestSnapshot(ctx, testWorkspaceID, snapshot); err != nil {
		t.Fatalf("second UpsertLatestSnapshot: %v", err)
	}
	all, err := store.ListLatestSnapshots(ctx, testWorkspaceID)
	if err != nil || len(all) != 1 || all["cred-a"].HealthStatus != model.HealthCritical || all["cred-a"].Metrics == nil {
		t.Fatalf("ListLatestSnapshots: %+v, %v", all, err)
	}

	if err := store.DeleteCredential(ctx, testWorkspaceID, "cred-a"); err != nil {
		t.Fatalf("DeleteCredential: %v", err)
	}
	if snapshot, err := store.GetLatestSnapshot(ctx, testWorkspaceID, "cred-a"); err != nil || snapshot != nil {
		t.Fatalf("snapshot survived cascade: %+v, %v", snapshot, err)
	}
}

func TestSettingsAndAudit(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	if _, exists, err := store.GetSystemSetting(ctx, "missing"); err != nil || exists {
		t.Fatalf("missing setting = %v, %v", exists, err)
	}
	if err := store.SetSystemJSON(ctx, "ui.theme", "fjord"); err != nil {
		t.Fatalf("SetJSON: %v", err)
	}
	var theme string
	exists, err := store.GetSystemJSON(ctx, "ui.theme", &theme)
	if err != nil || !exists || theme != "fjord" {
		t.Fatalf("GetJSON = %q, %v, %v", theme, exists, err)
	}
	raw, exists, err := store.GetSystemSetting(ctx, "ui.theme")
	if err != nil || !exists || raw != `"fjord"` {
		t.Fatalf("GetSetting = %q, %v, %v", raw, exists, err)
	}
	if err := store.SetSystemSetting(ctx, "raw", `{"ok":true}`); err != nil {
		t.Fatalf("SetSetting: %v", err)
	}
	if err := store.DeleteSystemSetting(ctx, "raw"); err != nil {
		t.Fatalf("DeleteSetting: %v", err)
	}

	credential := sampleCredential("cred-a", "First", "glm", 0)
	if err := store.CreateCredential(ctx, testWorkspaceID, &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	httpStatus := 429
	id, err := store.AppendSyncAudit(ctx, testWorkspaceID, SyncAuditLog{
		CredentialID: "cred-a",
		TriggerType:  "scheduled",
		Status:       "rate_limited",
		HTTPStatus:   &httpStatus,
		DurationMS:   120,
		CreatedAt:    1_700_000_400,
	})
	if err != nil || id == 0 {
		t.Fatalf("AppendSyncAudit: %d, %v", id, err)
	}
	logs, err := store.ListSyncAuditLogs(ctx, testWorkspaceID, "cred-a", 10)
	if err != nil || len(logs) != 1 || logs[0].HTTPStatus == nil || *logs[0].HTTPStatus != 429 {
		t.Fatalf("ListSyncAuditLogs: %+v, %v", logs, err)
	}
}

func TestTransactionCommitAndRollback(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	sentinel := errors.New("rollback")
	err := store.WithTx(ctx, func(tx *Tx) error {
		credential := sampleCredential("cred-rollback", "Rollback", "glm", 0)
		if err := tx.CreateCredential(ctx, testWorkspaceID, &credential); err != nil {
			return err
		}
		return sentinel
	})
	if !errors.Is(err, sentinel) {
		t.Fatalf("WithTx error = %v", err)
	}
	if credentials, _ := store.ListCredentials(ctx, testWorkspaceID); len(credentials) != 0 {
		t.Fatalf("rollback left %d credentials", len(credentials))
	}

	if err := store.WithTx(ctx, func(tx *Tx) error {
		credential := sampleCredential("cred-commit", "Commit", "glm", 0)
		return tx.CreateCredential(ctx, testWorkspaceID, &credential)
	}); err != nil {
		t.Fatalf("commit tx: %v", err)
	}
	if credentials, _ := store.ListCredentials(ctx, testWorkspaceID); len(credentials) != 1 || credentials[0].ID != "cred-commit" {
		t.Fatalf("commit missing credential: %+v", credentials)
	}
}
