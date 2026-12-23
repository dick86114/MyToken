package storage

import (
	"context"
	"path/filepath"
	"testing"
)

func TestRevokedSessionStoreLifecycle(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	revoked, err := store.IsSessionRevoked(ctx, "session-hash")
	if err != nil || revoked {
		t.Fatalf("initial IsSessionRevoked = %v, %v", revoked, err)
	}
	if err := store.RevokeSession(ctx, "session-hash", 1000); err != nil {
		t.Fatalf("RevokeSession: %v", err)
	}
	// Repeating the logout is idempotent and never shortens the expiry.
	if err := store.RevokeSession(ctx, "session-hash", 900); err != nil {
		t.Fatalf("repeat RevokeSession: %v", err)
	}
	revoked, err = store.IsSessionRevoked(ctx, "session-hash")
	if err != nil || !revoked {
		t.Fatalf("IsSessionRevoked = %v, %v", revoked, err)
	}

	deleted, err := store.DeleteExpiredRevokedSessions(ctx, 999)
	if err != nil || deleted != 0 {
		t.Fatalf("prune before expiry = %d, %v", deleted, err)
	}
	deleted, err = store.DeleteExpiredRevokedSessions(ctx, 1000)
	if err != nil || deleted != 1 {
		t.Fatalf("prune at expiry = %d, %v", deleted, err)
	}
	revoked, err = store.IsSessionRevoked(ctx, "session-hash")
	if err != nil || revoked {
		t.Fatalf("after prune IsSessionRevoked = %v, %v", revoked, err)
	}
}

func TestMigrationV5UpgradesV4Database(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "v4.db")
	store, err := Open(ctx, path)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	if err := store.SetSystemSetting(ctx, "existing.key", `"kept"`); err != nil {
		t.Fatalf("SetSystemSetting: %v", err)
	}
	// Turn the fresh v5 database into the shape a v4 deployment has: no
	// revoked_sessions table and no version 5 migration row.
	if _, err := store.DB().ExecContext(ctx, `DROP TABLE revoked_sessions`); err != nil {
		t.Fatalf("drop revoked_sessions: %v", err)
	}
	if _, err := store.DB().ExecContext(ctx, `DELETE FROM schema_migrations WHERE version = 5`); err != nil {
		t.Fatalf("remove v5 migration row: %v", err)
	}
	if err := store.Close(); err != nil {
		t.Fatalf("close: %v", err)
	}

	upgraded, err := Open(ctx, path)
	if err != nil {
		t.Fatalf("Open v4: %v", err)
	}
	defer upgraded.Close()
	var version int
	if err := upgraded.DB().QueryRowContext(ctx, `SELECT COALESCE(MAX(version), 0) FROM schema_migrations`).Scan(&version); err != nil || version != SchemaVersion {
		t.Fatalf("schema version = %d, %v; want %d", version, err, SchemaVersion)
	}
	value, exists, err := upgraded.GetSystemSetting(ctx, "existing.key")
	if err != nil || !exists || value != `"kept"` {
		t.Fatalf("existing setting lost: %q exists=%v err=%v", value, exists, err)
	}
	var count int
	if err := upgraded.DB().QueryRowContext(ctx, `SELECT COUNT(*) FROM revoked_sessions`).Scan(&count); err != nil {
		t.Fatalf("revoked_sessions table missing after upgrade: %v", err)
	}
}
