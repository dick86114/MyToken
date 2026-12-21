package storage

import (
	"context"
	"path/filepath"
	"strings"
	"testing"
)

func TestShareLinkStorageRoundTrip(t *testing.T) {
	ctx := context.Background()
	store, err := Open(ctx, filepath.Join(t.TempDir(), "shares.db"))
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })

	expires := int64(1_800_000_000)
	link := ShareLink{
		ID:        "share-1",
		TokenHash: "hash-only",
		Config: ShareConfig{
			Theme:         "fjord",
			Mode:          "dark",
			HideBalance:   true,
			CredentialIDs: []string{"cred-b", "cred-a", "cred-a"},
		},
		ExpiresAt: &expires,
		CreatedAt: 1_700_000_000,
	}
	if err := store.CreateShareLink(ctx, testWorkspaceID, &link); err != nil {
		t.Fatalf("CreateShareLink: %v", err)
	}

	var configJSON string
	if err := store.DB().QueryRowContext(ctx,
		`SELECT config_json FROM share_links WHERE id = ?`, link.ID).Scan(&configJSON); err != nil {
		t.Fatalf("read config_json: %v", err)
	}
	if !strings.Contains(configJSON, `"hideBalance":true`) || !strings.Contains(configJSON, `"credentialIds":["cred-a","cred-b"]`) {
		t.Fatalf("config_json = %s", configJSON)
	}

	loaded, err := store.GetShareLinkByHash(ctx, "hash-only")
	if err != nil || loaded == nil {
		t.Fatalf("GetShareLinkByHash = %+v, %v", loaded, err)
	}
	if loaded.Config.Theme != "fjord" || loaded.Config.Mode != "dark" || !loaded.Config.HideBalance {
		t.Fatalf("loaded config = %+v", loaded.Config)
	}
	if len(loaded.Config.CredentialIDs) != 2 || loaded.Config.CredentialIDs[0] != "cred-a" || loaded.Config.CredentialIDs[1] != "cred-b" {
		t.Fatalf("loaded credential ids = %+v", loaded.Config.CredentialIDs)
	}
	if loaded.ExpiresAt == nil || *loaded.ExpiresAt != expires {
		t.Fatalf("loaded expiry = %v", loaded.ExpiresAt)
	}

	list, err := store.ListShareLinks(ctx, testWorkspaceID)
	if err != nil || len(list) != 1 || list[0].ID != "share-1" {
		t.Fatalf("ListShareLinks = %+v, %v", list, err)
	}

	updated, err := store.UpdateShareLink(ctx, testWorkspaceID, "share-1", ShareConfig{
		Theme:         "sand",
		Mode:          "light",
		HideBalance:   false,
		CredentialIDs: []string{"cred-c"},
	}, nil)
	if err != nil || !updated {
		t.Fatalf("UpdateShareLink = %v, %v", updated, err)
	}
	loaded, err = store.GetShareLinkByHash(ctx, "hash-only")
	if err != nil || loaded == nil {
		t.Fatalf("reload share = %+v, %v", loaded, err)
	}
	if loaded.Config.Theme != "sand" || loaded.Config.HideBalance || loaded.ExpiresAt != nil {
		t.Fatalf("updated share = %+v", loaded)
	}

	deleted, err := store.DeleteShareLink(ctx, testWorkspaceID, "share-1")
	if err != nil || !deleted {
		t.Fatalf("DeleteShareLink = %v, %v", deleted, err)
	}
	if remaining, err := store.GetShareLinkByHash(ctx, "hash-only"); err != nil || remaining != nil {
		t.Fatalf("share survived delete: %+v, %v", remaining, err)
	}
	deleted, err = store.DeleteShareLink(ctx, testWorkspaceID, "share-1")
	if err != nil || deleted {
		t.Fatalf("second DeleteShareLink = %v, %v", deleted, err)
	}
}
