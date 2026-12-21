package api

import (
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// TestUpgradedLegacySingleUserClientCompatibility exercises the data shape
// produced by the v4 migration: default admin "admin", fixed default workspace
// UUID, workspace-scoped preferences, and existing tokens/shares still work
// with legacy password-only clients.
func TestUpgradedLegacySingleUserClientCompatibility(t *testing.T) {
	const legacyPassword = "legacy-password-123"
	const legacyToken = "mt_legacy_token_plaintext_0123456789"
	const legacyShareToken = "ms_legacy_share_plaintext_0123456789"
	nowUnix := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC).Unix()

	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		ctx := context.Background()
		hash, err := deps.Auth.HashPassword(legacyPassword)
		if err != nil {
			t.Fatalf("HashPassword: %v", err)
		}
		admin := storage.User{
			ID:              uuid.NewString(),
			Username:        storage.DefaultAdminUsername,
			DisplayName:     "Legacy Admin",
			PasswordHash:    hash,
			IsInstanceAdmin: true,
			SessionVersion:  1,
			CreatedAt:       nowUnix,
			UpdatedAt:       nowUnix,
		}
		workspace := storage.Workspace{
			ID:          storage.DefaultWorkspaceID,
			Name:        storage.DefaultWorkspaceName,
			OwnerUserID: admin.ID,
			CreatedAt:   nowUnix,
			UpdatedAt:   nowUnix,
		}
		if err := deps.Store.BootstrapFirstAdmin(ctx, &admin, &workspace, nowUnix); err != nil {
			t.Fatalf("BootstrapFirstAdmin: %v", err)
		}
		credential := model.Credential{
			ID:                 "legacy-cred",
			WorkspaceID:        storage.DefaultWorkspaceID,
			Name:               "Legacy Account",
			ProviderID:         "glm",
			CredentialKind:     "apiKey",
			EncryptedSecret:    []byte("legacy-ciphertext"),
			SecretMasked:       "sk-****9f2a",
			Metadata:           map[string]string{},
			Enabled:            true,
			RefreshIntervalSec: 300,
			CreatedAt:          nowUnix,
			UpdatedAt:          nowUnix,
		}
		if err := deps.Store.CreateCredential(ctx, storage.DefaultWorkspaceID, &credential); err != nil {
			t.Fatalf("CreateCredential: %v", err)
		}
		if err := deps.Store.UpsertLatestSnapshot(ctx, storage.DefaultWorkspaceID, model.Snapshot{
			CredentialID: "legacy-cred",
			HealthStatus: model.HealthNormal,
			Kind:         model.KindPeriodic,
			PlanName:     "Legacy Plan",
			Metrics:      []model.NormalizedUsageMetric{publicPercentMetric("fiveHour", "5 小时", 30)},
			FetchedAt:    nowUnix - 60,
		}); err != nil {
			t.Fatalf("UpsertLatestSnapshot: %v", err)
		}
		tokenPrefix := legacyToken[:11]
		if err := deps.Store.CreateAPIToken(ctx, storage.DefaultWorkspaceID, &storage.APIToken{
			ID:                   "legacy-token-id",
			WorkspaceID:          storage.DefaultWorkspaceID,
			Name:                 "Legacy Token",
			TokenPrefix:          tokenPrefix,
			TokenHash:            mtcrypto.TokenHash(legacyToken),
			Scopes:               []string{ScopeRead, ScopeRefresh, ScopeEmbed, ScopeMetrics},
			AllowedCredentialIDs: []string{},
			CreatedAt:            nowUnix - 100,
		}); err != nil {
			t.Fatalf("CreateAPIToken: %v", err)
		}
		if err := deps.Store.CreateShareLink(ctx, storage.DefaultWorkspaceID, &storage.ShareLink{
			ID:          "legacy-share-id",
			WorkspaceID: storage.DefaultWorkspaceID,
			TokenHash:   mtcrypto.TokenHash(legacyShareToken),
			Config: storage.ShareConfig{
				Theme:         "default",
				Mode:          "auto",
				HideBalance:   false,
				CredentialIDs: []string{"legacy-cred"},
			},
			CreatedAt: nowUnix - 50,
		}); err != nil {
			t.Fatalf("CreateShareLink: %v", err)
		}
		if err := deps.Store.SetWorkspaceJSON(ctx, storage.DefaultWorkspaceID, "ui.theme", "sand"); err != nil {
			t.Fatalf("SetWorkspaceJSON: %v", err)
		}
	})

	// No setup is required after migration.
	sessionRecorder := env.do(http.MethodGet, "/api/auth/session", nil, nil)
	if sessionRecorder.Code != http.StatusOK {
		t.Fatalf("session = %d, %s", sessionRecorder.Code, sessionRecorder.Body.String())
	}
	session := decodeResponse[sessionResponse](t, sessionRecorder)
	if session.Authenticated || session.NeedsSetup {
		t.Fatalf("post-migration session state = %+v", session)
	}

	// Legacy client posts only {"password"} and lands in the default workspace.
	loginRecorder := env.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"`+legacyPassword+`"}`), nil)
	if loginRecorder.Code != http.StatusOK {
		t.Fatalf("legacy password-only login = %d, %s", loginRecorder.Code, loginRecorder.Body.String())
	}
	cookie := sessionCookieFrom(t, loginRecorder)
	loginSession := decodeResponse[sessionResponse](t, loginRecorder)
	if loginSession.User == nil || loginSession.User.Username != "admin" || loginSession.Workspace == nil ||
		loginSession.Workspace.ID != storage.DefaultWorkspaceID || loginSession.Workspace.Name != storage.DefaultWorkspaceName || loginSession.Workspace.Role != storage.RoleOwner {
		t.Fatalf("legacy login session = %+v", loginSession)
	}

	// Workspace-scoped legacy preferences/data are readable.
	recorder := env.do(http.MethodGet, "/api/v1/settings", nil, cookie)
	if recorder.Code != http.StatusOK || !strings.Contains(string(recorder.Body.Bytes()), "sand") {
		t.Fatalf("legacy settings = %d, %s", recorder.Code, recorder.Body.String())
	}
	recorder = env.do(http.MethodGet, "/api/v1/summary", nil, cookie)
	if recorder.Code != http.StatusOK || !strings.Contains(string(recorder.Body.Bytes()), "legacy-cred") {
		t.Fatalf("legacy summary = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Existing API token remains valid and bound to the default workspace.
	registerRecorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", legacyToken)
	if registerRecorder.Code != http.StatusOK || !strings.Contains(string(registerRecorder.Body.Bytes()), "legacy-cred") {
		t.Fatalf("legacy token summary = %d, %s", registerRecorder.Code, registerRecorder.Body.String())
	}

	// Existing share link remains usable.
	shareRecorder := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+legacyShareToken+"/summary", "")
	if shareRecorder.Code != http.StatusOK || !strings.Contains(string(shareRecorder.Body.Bytes()), "legacy-cred") {
		t.Fatalf("legacy share summary = %d, %s", shareRecorder.Code, shareRecorder.Body.String())
	}

	// Legacy single-workspace anonymous embed resolves the default workspace
	// once its migrated policy is enabled.
	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true,"requireToken":false,"forceHideBalance":false}`), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("enable legacy embed policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	anonymousEmbed := anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary", "")
	if anonymousEmbed.Code != http.StatusOK || !strings.Contains(string(anonymousEmbed.Body.Bytes()), "legacy-cred") {
		t.Fatalf("legacy anonymous embed summary = %d, %s", anonymousEmbed.Code, anonymousEmbed.Body.String())
	}

	// Admin listing does not expose password material.
	adminRecorder := env.do(http.MethodGet, "/api/v1/admin/users", nil, cookie)
	if adminRecorder.Code != http.StatusOK {
		t.Fatalf("admin users = %d, %s", adminRecorder.Code, adminRecorder.Body.String())
	}
	var ignored map[string]any
	if err := json.Unmarshal(adminRecorder.Body.Bytes(), &ignored); err != nil {
		t.Fatalf("decode admin users: %v", err)
	}
	if strings.Contains(string(adminRecorder.Body.Bytes()), "password") || strings.Contains(string(adminRecorder.Body.Bytes()), "hash") {
		t.Fatalf("admin users leaked passwords: %s", adminRecorder.Body.String())
	}
}
