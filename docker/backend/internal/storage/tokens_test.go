package storage

import (
	"context"
	"database/sql"
	"errors"
	"path/filepath"
	"reflect"
	"testing"

	_ "modernc.org/sqlite"
)

func TestAPITokenCRUD(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()

	record := APIToken{
		ID:                   "tok-1",
		Name:                 "Grafana",
		TokenPrefix:          "mt_abcd1234",
		TokenHash:            "hash-1",
		Scopes:               []string{"read", "mcp"},
		AllowedCredentialIDs: []string{"cred-a"},
		CreatedAt:            1_700_000_000,
	}
	if err := store.CreateAPIToken(ctx, testWorkspaceID, &record); err != nil {
		t.Fatalf("CreateAPIToken: %v", err)
	}

	got, err := store.GetAPITokenByHash(ctx, "hash-1")
	if err != nil {
		t.Fatalf("GetAPITokenByHash: %v", err)
	}
	if got == nil {
		t.Fatal("GetAPITokenByHash returned nil")
	}
	if got.ID != "tok-1" || got.Name != "Grafana" || got.TokenPrefix != "mt_abcd1234" {
		t.Fatalf("record mismatch: %+v", got)
	}
	if !reflect.DeepEqual(got.Scopes, []string{"mcp", "read"}) {
		t.Fatalf("scopes = %v", got.Scopes)
	}
	if !reflect.DeepEqual(got.AllowedCredentialIDs, []string{"cred-a"}) {
		t.Fatalf("allowed credentials = %v", got.AllowedCredentialIDs)
	}
	if got.Revoked || got.LastUsedAt != nil || got.ExpiresAt != nil {
		t.Fatalf("unexpected optional fields: %+v", got)
	}

	if err := store.TouchAPITokenLastUsed(ctx, "hash-1", 1_700_000_500); err != nil {
		t.Fatalf("TouchAPITokenLastUsed: %v", err)
	}
	got, err = store.GetAPITokenByHash(ctx, "hash-1")
	if err != nil || got.LastUsedAt == nil || *got.LastUsedAt != 1_700_000_500 {
		t.Fatalf("last used = %+v, %v", got, err)
	}

	list, err := store.ListAPITokens(ctx, testWorkspaceID)
	if err != nil {
		t.Fatalf("ListAPITokens: %v", err)
	}
	if len(list) != 1 || list[0].ID != "tok-1" {
		t.Fatalf("list = %+v", list)
	}

	found, err := store.RevokeAPIToken(ctx, testWorkspaceID, "tok-1")
	if err != nil || !found {
		t.Fatalf("RevokeAPIToken found=%v err=%v", found, err)
	}
	got, err = store.GetAPITokenByHash(ctx, "hash-1")
	if err != nil || got == nil || !got.Revoked {
		t.Fatalf("revoked token = %+v, %v", got, err)
	}

	found, err = store.RevokeAPIToken(ctx, testWorkspaceID, "missing")
	if err != nil || found {
		t.Fatalf("missing revoke found=%v err=%v", found, err)
	}

	missing, err := store.GetAPITokenByHash(ctx, "unknown")
	if err != nil || missing != nil {
		t.Fatalf("unknown token = %+v, %v", missing, err)
	}
}

func TestAPITokenPermanentDeletion(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()

	active := APIToken{
		ID: "tok-active", Name: "Active", TokenPrefix: "mt_active11",
		TokenHash: "hash-active", Scopes: []string{"read"}, CreatedAt: 1_700_000_000,
	}
	revokedA := APIToken{
		ID: "tok-rev-a", Name: "Revoked A", TokenPrefix: "mt_revokedA",
		TokenHash: "hash-rev-a", Scopes: []string{"read"}, Revoked: true, CreatedAt: 1_700_000_001,
	}
	revokedB := APIToken{
		ID: "tok-rev-b", Name: "Revoked B", TokenPrefix: "mt_revokedB",
		TokenHash: "hash-rev-b", Scopes: []string{"mcp"}, Revoked: true, CreatedAt: 1_700_000_002,
	}
	for _, token := range []*APIToken{&active, &revokedA, &revokedB} {
		if err := store.CreateAPIToken(ctx, testWorkspaceID, token); err != nil {
			t.Fatalf("CreateAPIToken %s: %v", token.ID, err)
		}
	}

	deleted, err := store.DeleteRevokedAPIToken(ctx, testWorkspaceID, active.ID)
	if !errors.Is(err, ErrAPITokenActive) || deleted {
		t.Fatalf("delete active token = (%v, %v), want (false, ErrAPITokenActive)", deleted, err)
	}

	deleted, err = store.DeleteRevokedAPIToken(ctx, testWorkspaceID, "missing")
	if err != nil || deleted {
		t.Fatalf("delete missing token = (%v, %v), want (false, nil)", deleted, err)
	}

	deleted, err = store.DeleteRevokedAPIToken(ctx, testWorkspaceID, revokedA.ID)
	if err != nil || !deleted {
		t.Fatalf("delete revokedA = (%v, %v), want (true, nil)", deleted, err)
	}
	gone, err := store.GetAPITokenByHash(ctx, revokedA.TokenHash)
	if err != nil || gone != nil {
		t.Fatalf("revokedA still present: %+v, %v", gone, err)
	}

	count, err := store.DeleteAllRevokedAPITokens(ctx, testWorkspaceID)
	if err != nil || count != 1 {
		t.Fatalf("DeleteAllRevokedAPITokens = (%d, %v), want (1, nil)", count, err)
	}
	list, err := store.ListAPITokens(ctx, testWorkspaceID)
	if err != nil {
		t.Fatalf("ListAPITokens: %v", err)
	}
	if len(list) != 1 || list[0].ID != active.ID {
		t.Fatalf("remaining tokens = %+v, want only %s", list, active.ID)
	}

	// DeleteAPIToken removes an active token as well.
	if deleted, err := store.DeleteAPIToken(ctx, testWorkspaceID, "missing"); err != nil || deleted {
		t.Fatalf("DeleteAPIToken missing = (%v, %v), want (false, nil)", deleted, err)
	}
	if deleted, err := store.DeleteAPIToken(ctx, testWorkspaceID, active.ID); err != nil || !deleted {
		t.Fatalf("DeleteAPIToken active = (%v, %v), want (true, nil)", deleted, err)
	}
	if list, err := store.ListAPITokens(ctx, testWorkspaceID); err != nil || len(list) != 0 {
		t.Fatalf("tokens after DeleteAPIToken = %+v, %v", list, err)
	}
}

func TestAPITokenMigrationUpgradesV1Database(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "v1.db")

	// Build a Phase 1 database by hand: v1 DDL plus its migration row.
	raw, err := sql.Open("sqlite", sqliteDSN(path))
	if err != nil {
		t.Fatalf("open raw sqlite: %v", err)
	}
	if _, err := raw.ExecContext(ctx, `CREATE TABLE schema_migrations (
		version INTEGER PRIMARY KEY,
		name TEXT NOT NULL,
		applied_at INTEGER NOT NULL
	)`); err != nil {
		t.Fatalf("create migrations: %v", err)
	}
	for _, statement := range schemaStatements {
		if _, err := raw.ExecContext(ctx, statement); err != nil {
			t.Fatalf("apply v1 schema: %v", err)
		}
	}
	if _, err := raw.ExecContext(ctx,
		`INSERT INTO schema_migrations (version, name, applied_at) VALUES (1, 'phase1_initial', 0)`); err != nil {
		t.Fatalf("record v1: %v", err)
	}
	if err := raw.Close(); err != nil {
		t.Fatalf("close raw sqlite: %v", err)
	}

	store, err := Open(ctx, path)
	if err != nil {
		t.Fatalf("Open upgraded database: %v", err)
	}
	defer store.Close()

	var version int
	if err := store.DB().QueryRowContext(ctx, `SELECT MAX(version) FROM schema_migrations`).Scan(&version); err != nil {
		t.Fatalf("read schema version: %v", err)
	}
	if version != SchemaVersion || version < 2 {
		t.Fatalf("schema version = %d, want %d", version, SchemaVersion)
	}

	record := APIToken{
		ID: "tok-upgrade", Name: "Upgraded", TokenPrefix: "mt_upgrade",
		TokenHash: "hash-upgrade", Scopes: []string{"metrics"}, CreatedAt: 1,
	}
	if err := store.CreateAPIToken(ctx, testWorkspaceID, &record); err != nil {
		t.Fatalf("create token on upgraded database: %v", err)
	}
}
