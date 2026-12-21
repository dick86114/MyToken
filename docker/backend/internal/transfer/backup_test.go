package transfer

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const fixturePath = "testdata/configuration-backup-v1.fixture.json"

const (
	fixtureGLMID    = "a1b2c3d4-1111-4000-8000-000000000001"
	fixtureRoutinID = "a1b2c3d4-2222-4000-8000-000000000002"
	serverOnly1     = "b1b2c3d4-3333-4000-8000-000000000003"
	serverOnly2     = "b1b2c3d4-4444-4000-8000-000000000004"
	serverOnly3     = "b1b2c3d4-5555-4000-8000-000000000005"
	serverOnly4     = "b1b2c3d4-6666-4000-8000-000000000006"
	serverOnly5     = "b1b2c3d4-7777-4000-8000-000000000007"
)

const testWorkspaceID = "ws-transfer-test"

func fixtureBytes(t *testing.T) []byte {
	t.Helper()
	data, err := os.ReadFile(fixturePath)
	if err != nil {
		t.Fatalf("read fixture: %v", err)
	}
	return data
}

func newTestService(t *testing.T) (*Service, *storage.Store) {
	t.Helper()
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "transfer-test.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	cipher, err := mtcrypto.NewCipher(bytes.Repeat([]byte{0x33}, 32))
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	service := NewService(store, cipher)
	service.SetClock(func() time.Time {
		return time.Date(2026, 12, 1, 9, 30, 0, 0, time.UTC)
	})
	return service, store
}

func mutateFixture(t *testing.T, mutate func(document map[string]any)) []byte {
	t.Helper()
	var document map[string]any
	if err := json.Unmarshal(fixtureBytes(t), &document); err != nil {
		t.Fatalf("decode fixture: %v", err)
	}
	mutate(document)
	encoded, err := json.Marshal(document)
	if err != nil {
		t.Fatalf("encode fixture: %v", err)
	}
	return encoded
}

func firstCredential(document map[string]any, index int) map[string]any {
	return document["credentials"].([]any)[index].(map[string]any)
}

func fixtureSettings(document map[string]any) map[string]any {
	return document["settings"].(map[string]any)
}

func expectImportError(t *testing.T, err error, code string) {
	t.Helper()
	var importErr *ImportError
	if !errors.As(err, &importErr) {
		t.Fatalf("expected *ImportError, got %T: %v", err, err)
	}
	if importErr.Code != code {
		t.Fatalf("error code = %q, want %q (%s)", importErr.Code, code, importErr.Message)
	}
}

func TestParseValidation(t *testing.T) {
	service, _ := newTestService(t)

	if _, err := service.Parse([]byte("{not json")); err == nil {
		t.Fatal("invalid JSON accepted")
	} else {
		expectImportError(t, err, "invalid_json")
	}

	cases := []struct {
		name   string
		code   string
		mutate func(map[string]any)
	}{
		{"schema version", "unsupported_schema", func(d map[string]any) {
			d["schemaVersion"] = float64(2)
		}},
		{"empty credentials", "no_credentials", func(d map[string]any) {
			d["credentials"] = []any{}
		}},
		{"duplicate ids", "duplicate_credential_id", func(d map[string]any) {
			firstCredential(d, 1)["id"] = firstCredential(d, 0)["id"]
		}},
		{"invalid uuid", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["id"] = "not-a-uuid"
		}},
		{"unsupported provider", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["providerID"] = "gemini"
		}},
		{"unsupported kind", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["credentialKind"] = "oauth"
		}},
		{"empty secret", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["secret"] = ""
		}},
		{"routin secret", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 1)["secret"] = "sk-not-plan"
		}},
		{"plan name", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["name"] = "plan-secret-name"
		}},
		{"newAPI metadata", "invalid_credential", func(d map[string]any) {
			firstCredential(d, 0)["providerID"] = "newAPI"
			firstCredential(d, 0)["metadata"] = map[string]any{}
		}},
		{"missing settings", "invalid_settings", func(d map[string]any) {
			delete(d, "settings")
		}},
		{"invalid theme", "invalid_settings", func(d map[string]any) {
			fixtureSettings(d)["appTheme"] = "midnight"
		}},
		{"invalid density", "invalid_settings", func(d map[string]any) {
			fixtureSettings(d)["usageCardDensity"] = "huge"
		}},
		{"invalid thresholds", "invalid_settings", func(d map[string]any) {
			fixtureSettings(d)["thresholds"] = map[string]any{"low": float64(95), "high": float64(90)}
		}},
		{"invalid display order", "invalid_settings", func(d map[string]any) {
			fixtureSettings(d)["displayOrder"] = map[string]any{"menuBarCredentialIDs": []any{"nope"}, "popoverCredentialIDs": []any{}}
		}},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			_, err := service.Parse(mutateFixture(t, testCase.mutate))
			if err == nil {
				t.Fatal("expected a validation error")
			}
			expectImportError(t, err, testCase.code)
		})
	}
}

func TestParseNormalizesFixture(t *testing.T) {
	service, _ := newTestService(t)
	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if len(parsed.Credentials) != 2 {
		t.Fatalf("credentials = %d", len(parsed.Credentials))
	}
	if parsed.Credentials[0].ID != "a1b2c3d4-1111-4000-8000-000000000001" {
		t.Fatalf("ID not normalized: %s", parsed.Credentials[0].ID)
	}
	if _, exists := parsed.Credentials[0].Metadata["unknownKey"]; exists {
		t.Fatal("non-whitelisted metadata survived")
	}
	if parsed.Theme() != "fjord" || parsed.Appearance() != "dark" || parsed.Density() != "compact" {
		t.Fatalf("settings mapping: %s/%s/%s", parsed.Theme(), parsed.Appearance(), parsed.Density())
	}
	if len(parsed.Warnings) == 0 || !strings.Contains(strings.Join(parsed.Warnings, "\n"), "unknownKey") {
		t.Fatalf("expected metadata warning, got %v", parsed.Warnings)
	}
	if len(parsed.Settings.CredentialUsagePreferences) != 1 {
		t.Fatalf("preferences = %d", len(parsed.Settings.CredentialUsagePreferences))
	}
}

func TestAllThemesMap(t *testing.T) {
	service, _ := newTestService(t)
	for _, theme := range ValidThemes {
		theme := theme
		t.Run(theme, func(t *testing.T) {
			data := mutateFixture(t, func(d map[string]any) {
				fixtureSettings(d)["appTheme"] = theme
			})
			parsed, err := service.Parse(data)
			if err != nil {
				t.Fatalf("Parse: %v", err)
			}
			preview, err := service.Import(context.Background(), testWorkspaceID, parsed, ImportOptions{DryRun: true})
			if err != nil {
				t.Fatalf("Import: %v", err)
			}
			if preview.Settings.Theme != theme {
				t.Fatalf("preview theme = %q", preview.Settings.Theme)
			}
		})
	}
}

func TestDryRunDoesNotWrite(t *testing.T) {
	service, store := newTestService(t)
	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	preview, err := service.Import(context.Background(), testWorkspaceID, parsed, ImportOptions{DryRun: true, Mode: "merge"})
	if err != nil {
		t.Fatalf("Import: %v", err)
	}
	if !preview.DryRun || preview.Mode != "merge" {
		t.Fatalf("preview flags = %+v", preview)
	}
	if len(preview.Added) != 2 || len(preview.Updated) != 0 || len(preview.Conflicts) != 0 {
		t.Fatalf("preview lists = %d/%d/%d", len(preview.Added), len(preview.Updated), len(preview.Conflicts))
	}
	if preview.Added[0].KeySuffix != "9f2a" || preview.Added[1].KeySuffix != "4c81" {
		t.Fatalf("preview suffixes = %+v", preview.Added)
	}
	if preview.Settings.Theme != "fjord" || preview.Settings.Density != "compact" {
		t.Fatalf("preview settings = %+v", preview.Settings)
	}
	if preview.Settings.Thresholds != (Thresholds{Low: 75, High: 90}) {
		t.Fatalf("preview thresholds = %+v", preview.Settings.Thresholds)
	}
	credentials, err := store.ListCredentials(context.Background(), testWorkspaceID)
	if err != nil || len(credentials) != 0 {
		t.Fatalf("dry run wrote credentials: %d, %v", len(credentials), err)
	}
	if _, exists, _ := store.GetWorkspaceSetting(context.Background(), testWorkspaceID, SettingUITheme); exists {
		t.Fatal("dry run wrote settings")
	}
	encoded, _ := json.Marshal(preview)
	for _, secret := range []string{"sk-fakefakefakefake9f2a", "plan-fakefakefakefake4c81"} {
		if bytes.Contains(encoded, []byte(secret)) {
			t.Fatalf("preview leaked secret %q", secret)
		}
	}
}

func TestMergeImportSettingsAndSecrets(t *testing.T) {
	service, store := newTestService(t)
	ctx := context.Background()

	dockerOnly := model.Credential{
		ID:                 uuid.NewString(),
		Name:               "Docker Only",
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("encrypted-placeholder"),
		SecretMasked:       "sk-****0000",
		Metadata:           map[string]string{},
		SortOrder:          99,
		Enabled:            true,
		RefreshIntervalSec: 900,
		CreatedAt:          1_700_000_000,
		UpdatedAt:          1_700_000_000,
	}
	if err := store.CreateCredential(ctx, testWorkspaceID, &dockerOnly); err != nil {
		t.Fatalf("seed docker-only: %v", err)
	}

	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	preview, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"})
	if err != nil {
		t.Fatalf("Import: %v", err)
	}
	if len(preview.Added) != 2 || len(preview.Updated) != 0 {
		t.Fatalf("preview = %+v", preview)
	}

	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil || len(credentials) != 3 {
		t.Fatalf("credentials = %d, %v", len(credentials), err)
	}
	glm := findCredential(t, credentials, "a1b2c3d4-1111-4000-8000-000000000001")
	secret, err := service.cipher.DecryptString(glm.EncryptedSecret)
	if err != nil || secret != "sk-fakefakefakefake9f2a" {
		t.Fatalf("decrypted secret = %q, %v", secret, err)
	}
	if bytes.Contains(glm.EncryptedSecret, []byte(secret)) {
		t.Fatal("plaintext secret stored")
	}
	if glm.SecretMasked != "sk-****9f2a" {
		t.Fatalf("masked secret = %q", glm.SecretMasked)
	}
	if _, exists := glm.Metadata["unknownKey"]; exists {
		t.Fatal("metadata whitelist not enforced")
	}
	if glm.Metadata["baseURL"] != "https://glm.example.invalid" {
		t.Fatalf("metadata = %+v", glm.Metadata)
	}
	if glm.RefreshIntervalSec != 900 {
		t.Fatalf("glm refresh interval = %d (want 900 from refreshMinutes=15)", glm.RefreshIntervalSec)
	}
	routin := findCredential(t, credentials, "a1b2c3d4-2222-4000-8000-000000000002")
	if routin.RefreshIntervalSec != 900 {
		t.Fatalf("routin refresh interval = %d (want 900 from refreshMinutes=15)", routin.RefreshIntervalSec)
	}
	if findCredential(t, credentials, dockerOnly.ID).Name != "Docker Only" {
		t.Fatal("merge removed a Docker-only credential")
	}

	var theme, appearance, density string
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingUITheme, &theme); err != nil || !exists || theme != "fjord" {
		t.Fatalf("theme = %q, %v, %v", theme, exists, err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingUIAppearance, &appearance); err != nil || !exists || appearance != "dark" {
		t.Fatalf("appearance = %q, %v, %v", appearance, exists, err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingUIDensity, &density); err != nil || !exists || density != "compact" {
		t.Fatalf("density = %q, %v, %v", density, exists, err)
	}
	var thresholds Thresholds
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingAlertThresholds, &thresholds); err != nil || !exists || thresholds != (Thresholds{Low: 75, High: 90}) {
		t.Fatalf("thresholds = %+v, %v, %v", thresholds, exists, err)
	}
	var order DisplayOrder
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingDisplayOrder, &order); err != nil || !exists {
		t.Fatalf("display order: %v, %v", exists, err)
	}
	if len(order.MenuBarCredentialIDs) != 1 || len(order.PopoverCredentialIDs) != 2 {
		t.Fatalf("display order = %+v", order)
	}
	var preferences map[string]json.RawMessage
	if exists, err := store.GetWorkspaceJSON(ctx, testWorkspaceID, SettingCredentialUsagePreferences, &preferences); err != nil || !exists || len(preferences) != 1 {
		t.Fatalf("preferences = %+v, %v, %v", preferences, exists, err)
	}
	if _, err := os.Stat(fixturePath); err != nil {
		t.Fatalf("fixture missing: %v", err)
	}
	if _, exists, _ := store.GetWorkspaceSetting(ctx, testWorkspaceID, SettingMacOSBackupSettings); !exists {
		t.Fatal("raw macOS settings were not preserved")
	}

	// Re-importing the same file is an update, not an insert.
	parsedAgain, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse again: %v", err)
	}
	previewAgain, err := service.Import(ctx, testWorkspaceID, parsedAgain, ImportOptions{DryRun: true})
	if err != nil {
		t.Fatalf("Import dry run again: %v", err)
	}
	if len(previewAgain.Added) != 0 || len(previewAgain.Updated) != 2 {
		t.Fatalf("second preview = %+v", previewAgain)
	}

	// Updating an existing ID rewrites the name and secret.
	updatedData := mutateFixture(t, func(d map[string]any) {
		credential := firstCredential(d, 0)
		credential["name"] = "GLM 改名"
		credential["secret"] = "sk-fakeUPDATED000000abcd"
	})
	parsedUpdated, err := service.Parse(updatedData)
	if err != nil {
		t.Fatalf("Parse updated: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsedUpdated, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import updated: %v", err)
	}
	credentials, _ = store.ListCredentials(ctx, testWorkspaceID)
	glm = findCredential(t, credentials, "a1b2c3d4-1111-4000-8000-000000000001")
	if glm.Name != "GLM 改名" {
		t.Fatalf("name not updated: %q", glm.Name)
	}
	secret, _ = service.cipher.DecryptString(glm.EncryptedSecret)
	if secret != "sk-fakeUPDATED000000abcd" {
		t.Fatalf("secret not updated: %q", secret)
	}
}

func TestMergeConflictAndOverwrite(t *testing.T) {
	service, store := newTestService(t)
	ctx := context.Background()
	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import: %v", err)
	}

	conflictData := mutateFixture(t, func(d map[string]any) {
		credential := firstCredential(d, 0)
		credential["providerID"] = "deepseek"
		credential["metadata"] = map[string]any{}
		credential["secret"] = "sk-fakeCONFLICT00000ffff"
	})
	conflictParsed, err := service.Parse(conflictData)
	if err != nil {
		t.Fatalf("Parse conflict: %v", err)
	}
	preview, err := service.Import(ctx, testWorkspaceID, conflictParsed, ImportOptions{DryRun: true, Mode: "merge"})
	if err != nil {
		t.Fatalf("Import dry run: %v", err)
	}
	if len(preview.Conflicts) != 1 || len(preview.Updated) != 1 {
		t.Fatalf("conflict preview = %+v", preview)
	}
	if _, err := service.Import(ctx, testWorkspaceID, conflictParsed, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import merge conflict: %v", err)
	}
	credentials, _ := store.ListCredentials(ctx, testWorkspaceID)
	unchanged := findCredential(t, credentials, "a1b2c3d4-1111-4000-8000-000000000001")
	if unchanged.ProviderID != "glm" {
		t.Fatalf("merge overwrote a conflicting provider: %s", unchanged.ProviderID)
	}
	secret, _ := service.cipher.DecryptString(unchanged.EncryptedSecret)
	if secret != "sk-fakefakefakefake9f2a" {
		t.Fatalf("merge overwrote a conflicting secret: %q", secret)
	}

	dockerOnly := model.Credential{
		ID:                 uuid.NewString(),
		Name:               "Docker Only",
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("encrypted-placeholder"),
		SecretMasked:       "sk-****0000",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 900,
		CreatedAt:          1_700_000_000,
		UpdatedAt:          1_700_000_000,
	}
	if err := store.CreateCredential(ctx, testWorkspaceID, &dockerOnly); err != nil {
		t.Fatalf("seed docker-only: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, conflictParsed, ImportOptions{Mode: "overwrite"}); err != nil {
		t.Fatalf("Import overwrite: %v", err)
	}
	credentials, _ = store.ListCredentials(ctx, testWorkspaceID)
	if len(credentials) != 2 {
		t.Fatalf("overwrite left %d credentials", len(credentials))
	}
	for _, credential := range credentials {
		if credential.ID == dockerOnly.ID {
			t.Fatal("overwrite kept the Docker-only credential")
		}
	}
	replaced := findCredential(t, credentials, "a1b2c3d4-1111-4000-8000-000000000001")
	if replaced.ProviderID != "deepseek" {
		t.Fatalf("overwrite provider = %s", replaced.ProviderID)
	}
	secret, _ = service.cipher.DecryptString(replaced.EncryptedSecret)
	if secret != "sk-fakeCONFLICT00000ffff" {
		t.Fatalf("overwrite secret = %q", secret)
	}
}

func seedCredential(t *testing.T, store *storage.Store, id, providerID string) {
	t.Helper()
	credential := model.Credential{
		ID:                 id,
		Name:               "Server Only " + id[len(id)-4:],
		ProviderID:         providerID,
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("encrypted-placeholder"),
		SecretMasked:       "sk-****0000",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          1_700_000_000,
		UpdatedAt:          1_700_000_000,
	}
	if err := store.CreateCredential(context.Background(), testWorkspaceID, &credential); err != nil {
		t.Fatalf("seed credential %s: %v", id, err)
	}
}

func preferenceMap(metricID string) map[string]any {
	return map[string]any{
		"menuBarMetricID":                 metricID,
		"menuBarStyle":                    "progressBar",
		"menuBarStyleAutoSwitchCompleted": false,
		"notificationsEnabled":            true,
		"alertRules":                      []any{},
	}
}

func rawPreference(t *testing.T, metricID string) json.RawMessage {
	t.Helper()
	encoded, err := json.Marshal(preferenceMap(metricID))
	if err != nil {
		t.Fatalf("encode preference: %v", err)
	}
	return encoded
}

func storedDisplayOrder(t *testing.T, store *storage.Store) DisplayOrder {
	t.Helper()
	var order DisplayOrder
	if exists, err := store.GetWorkspaceJSON(context.Background(), testWorkspaceID, SettingDisplayOrder, &order); err != nil || !exists {
		t.Fatalf("display order: exists=%v err=%v", exists, err)
	}
	return order
}

func storedPreferences(t *testing.T, store *storage.Store) map[string]json.RawMessage {
	t.Helper()
	var preferences map[string]json.RawMessage
	if exists, err := store.GetWorkspaceJSON(context.Background(), testWorkspaceID, SettingCredentialUsagePreferences, &preferences); err != nil || !exists {
		t.Fatalf("preferences: exists=%v err=%v", exists, err)
	}
	return preferences
}

func preferenceMetric(t *testing.T, preferences map[string]json.RawMessage, id string) string {
	t.Helper()
	raw, exists := preferences[id]
	if !exists {
		t.Fatalf("preference for %s missing", id)
	}
	var value struct {
		MenuBarMetricID string `json:"menuBarMetricID"`
	}
	if err := json.Unmarshal(raw, &value); err != nil {
		t.Fatalf("decode preference %s: %v", id, err)
	}
	return value.MenuBarMetricID
}

func TestMergeImportPreservesUntouchedCredentialsSettings(t *testing.T) {
	service, store := newTestService(t)
	ctx := context.Background()

	seedCredential(t, store, fixtureGLMID, "glm")
	for _, id := range []string{serverOnly1, serverOnly2, serverOnly3, serverOnly4, serverOnly5} {
		seedCredential(t, store, id, "deepseek")
	}
	currentOrder := DisplayOrder{
		MenuBarCredentialIDs: []string{serverOnly1, fixtureGLMID, serverOnly2, serverOnly3, serverOnly4},
		PopoverCredentialIDs: []string{serverOnly2, fixtureGLMID, serverOnly1, serverOnly3},
	}
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingDisplayOrder, currentOrder); err != nil {
		t.Fatalf("seed display order: %v", err)
	}
	currentPreferences := map[string]json.RawMessage{
		serverOnly1:  rawPreference(t, "s1-metric"),
		serverOnly2:  rawPreference(t, "s2-metric"),
		serverOnly3:  rawPreference(t, "s3-metric"),
		fixtureGLMID: rawPreference(t, "stale-glm"),
	}
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingCredentialUsagePreferences, currentPreferences); err != nil {
		t.Fatalf("seed preferences: %v", err)
	}

	data := mutateFixture(t, func(d map[string]any) {
		settings := fixtureSettings(d)
		settings["displayOrder"] = map[string]any{
			"menuBarCredentialIDs": []any{strings.ToUpper(fixtureGLMID), strings.ToUpper(fixtureRoutinID)},
			"popoverCredentialIDs": []any{strings.ToUpper(fixtureGLMID), strings.ToUpper(fixtureRoutinID)},
		}
		preferences := settings["credentialUsagePreferences"].(map[string]any)
		preferences[strings.ToUpper(fixtureGLMID)] = preferenceMap("weekly")
		preferences[strings.ToUpper(fixtureRoutinID)] = preferenceMap("fiveHour")
	})
	parsed, err := service.Parse(data)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import: %v", err)
	}

	order := storedDisplayOrder(t, store)
	wantMenuBar := []string{fixtureGLMID, fixtureRoutinID, serverOnly1, serverOnly2, serverOnly3}
	if !slices.Equal(order.MenuBarCredentialIDs, wantMenuBar) {
		t.Fatalf("menuBar = %v, want %v", order.MenuBarCredentialIDs, wantMenuBar)
	}
	wantPopover := []string{fixtureGLMID, fixtureRoutinID, serverOnly2, serverOnly1, serverOnly3}
	if !slices.Equal(order.PopoverCredentialIDs, wantPopover) {
		t.Fatalf("popover = %v, want %v", order.PopoverCredentialIDs, wantPopover)
	}

	preferences := storedPreferences(t, store)
	if len(preferences) != 5 {
		t.Fatalf("preferences = %v", preferences)
	}
	wantMetrics := map[string]string{
		fixtureGLMID:    "weekly",
		fixtureRoutinID: "fiveHour",
		serverOnly1:     "s1-metric",
		serverOnly2:     "s2-metric",
		serverOnly3:     "s3-metric",
	}
	for id, want := range wantMetrics {
		if got := preferenceMetric(t, preferences, id); got != want {
			t.Fatalf("preference[%s] metric = %q, want %q", id, got, want)
		}
	}

	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil || len(credentials) != 7 {
		t.Fatalf("credentials = %d, %v", len(credentials), err)
	}
	for _, id := range []string{serverOnly1, serverOnly2, serverOnly3, serverOnly4, serverOnly5} {
		findCredential(t, credentials, id)
	}
}

func TestOverwriteImportReplacesDisplayOrderAndPreferences(t *testing.T) {
	service, store := newTestService(t)
	ctx := context.Background()

	seedCredential(t, store, fixtureGLMID, "glm")
	seedCredential(t, store, serverOnly1, "deepseek")
	seedCredential(t, store, serverOnly2, "deepseek")
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingDisplayOrder, DisplayOrder{
		MenuBarCredentialIDs: []string{serverOnly1, fixtureGLMID, serverOnly2},
		PopoverCredentialIDs: []string{serverOnly2, fixtureGLMID, serverOnly1},
	}); err != nil {
		t.Fatalf("seed display order: %v", err)
	}
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingCredentialUsagePreferences, map[string]json.RawMessage{
		serverOnly1:  rawPreference(t, "s1-metric"),
		serverOnly2:  rawPreference(t, "s2-metric"),
		fixtureGLMID: rawPreference(t, "stale-glm"),
	}); err != nil {
		t.Fatalf("seed preferences: %v", err)
	}

	data := mutateFixture(t, func(d map[string]any) {
		settings := fixtureSettings(d)
		settings["displayOrder"] = map[string]any{
			"menuBarCredentialIDs": []any{strings.ToUpper(fixtureGLMID), strings.ToUpper(fixtureRoutinID)},
			"popoverCredentialIDs": []any{strings.ToUpper(fixtureGLMID), strings.ToUpper(fixtureRoutinID)},
		}
		preferences := settings["credentialUsagePreferences"].(map[string]any)
		preferences[strings.ToUpper(fixtureGLMID)] = preferenceMap("weekly")
		preferences[strings.ToUpper(fixtureRoutinID)] = preferenceMap("fiveHour")
	})
	parsed, err := service.Parse(data)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "overwrite"}); err != nil {
		t.Fatalf("Import overwrite: %v", err)
	}

	order := storedDisplayOrder(t, store)
	wantOrder := []string{fixtureGLMID, fixtureRoutinID}
	if !slices.Equal(order.MenuBarCredentialIDs, wantOrder) || !slices.Equal(order.PopoverCredentialIDs, wantOrder) {
		t.Fatalf("overwrite display order = %+v", order)
	}
	preferences := storedPreferences(t, store)
	if len(preferences) != 2 {
		t.Fatalf("overwrite preferences = %v", preferences)
	}
	if got := preferenceMetric(t, preferences, fixtureGLMID); got != "weekly" {
		t.Fatalf("overwrite glm metric = %q", got)
	}
	if got := preferenceMetric(t, preferences, fixtureRoutinID); got != "fiveHour" {
		t.Fatalf("overwrite routin metric = %q", got)
	}
	for _, id := range []string{serverOnly1, serverOnly2} {
		if _, exists := preferences[id]; exists {
			t.Fatalf("overwrite kept server-only preference %s", id)
		}
	}
	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil || len(credentials) != 2 {
		t.Fatalf("overwrite credentials = %d, %v", len(credentials), err)
	}
}

func TestMergeImportEmptyDisplayOrderFallsBackAndRetainsServerOrder(t *testing.T) {
	cases := []struct {
		name   string
		mutate func(map[string]any)
	}{
		{"omitted", func(d map[string]any) {
			delete(fixtureSettings(d), "displayOrder")
		}},
		{"empty lists", func(d map[string]any) {
			fixtureSettings(d)["displayOrder"] = map[string]any{
				"menuBarCredentialIDs": []any{},
				"popoverCredentialIDs": []any{},
			}
		}},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			service, store := newTestService(t)
			ctx := context.Background()
			seedCredential(t, store, serverOnly1, "deepseek")
			seedCredential(t, store, serverOnly2, "deepseek")
			if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingDisplayOrder, DisplayOrder{
				MenuBarCredentialIDs: []string{serverOnly2, serverOnly1},
				PopoverCredentialIDs: []string{serverOnly2, serverOnly1},
			}); err != nil {
				t.Fatalf("seed display order: %v", err)
			}

			parsed, err := service.Parse(mutateFixture(t, testCase.mutate))
			if err != nil {
				t.Fatalf("Parse: %v", err)
			}
			if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
				t.Fatalf("Import: %v", err)
			}

			order := storedDisplayOrder(t, store)
			wantPopover := []string{fixtureGLMID, fixtureRoutinID, serverOnly2, serverOnly1}
			if !slices.Equal(order.PopoverCredentialIDs, wantPopover) {
				t.Fatalf("popover = %v, want %v", order.PopoverCredentialIDs, wantPopover)
			}
			wantMenuBar := []string{serverOnly2, serverOnly1}
			if !slices.Equal(order.MenuBarCredentialIDs, wantMenuBar) {
				t.Fatalf("menuBar = %v, want %v", order.MenuBarCredentialIDs, wantMenuBar)
			}
			preferences := storedPreferences(t, store)
			if len(preferences) != 1 || preferenceMetric(t, preferences, fixtureGLMID) != "fiveHour" {
				t.Fatalf("preferences = %v", preferences)
			}
		})
	}
}

func TestMergeImportKeepsServerOrderWhenDocumentMatchesServer(t *testing.T) {
	service, store := newTestService(t)
	ctx := context.Background()

	seedCredential(t, store, fixtureGLMID, "glm")
	seedCredential(t, store, serverOnly1, "deepseek")
	seedCredential(t, store, serverOnly2, "deepseek")
	currentOrder := DisplayOrder{
		MenuBarCredentialIDs: []string{serverOnly1, fixtureGLMID, serverOnly2},
		PopoverCredentialIDs: []string{serverOnly2, fixtureGLMID, serverOnly1},
	}
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingDisplayOrder, currentOrder); err != nil {
		t.Fatalf("seed display order: %v", err)
	}
	if err := store.SetWorkspaceJSON(ctx, testWorkspaceID, SettingCredentialUsagePreferences, map[string]json.RawMessage{
		fixtureGLMID: rawPreference(t, "fiveHour"),
		serverOnly1:  rawPreference(t, "s1-metric"),
		serverOnly2:  rawPreference(t, "s2-metric"),
	}); err != nil {
		t.Fatalf("seed preferences: %v", err)
	}

	// A push sync uploads only local credentials together with the server's
	// exported settings verbatim, so the document order still lists untouched
	// server credentials in the server's current order.
	data := mutateFixture(t, func(d map[string]any) {
		d["credentials"] = d["credentials"].([]any)[:1]
		settings := fixtureSettings(d)
		settings["displayOrder"] = map[string]any{
			"menuBarCredentialIDs": []any{strings.ToUpper(serverOnly1), strings.ToUpper(fixtureGLMID), strings.ToUpper(serverOnly2)},
			"popoverCredentialIDs": []any{strings.ToUpper(serverOnly2), strings.ToUpper(fixtureGLMID), strings.ToUpper(serverOnly1)},
		}
		settings["credentialUsagePreferences"] = map[string]any{
			strings.ToUpper(fixtureGLMID): preferenceMap("fiveHour"),
			strings.ToUpper(serverOnly1):  preferenceMap("s1-metric"),
			strings.ToUpper(serverOnly2):  preferenceMap("s2-metric"),
		}
	})
	parsed, err := service.Parse(data)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if len(parsed.Credentials) != 1 {
		t.Fatalf("parsed credentials = %d", len(parsed.Credentials))
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import: %v", err)
	}

	order := storedDisplayOrder(t, store)
	if !slices.Equal(order.MenuBarCredentialIDs, currentOrder.MenuBarCredentialIDs) {
		t.Fatalf("menuBar = %v, want %v", order.MenuBarCredentialIDs, currentOrder.MenuBarCredentialIDs)
	}
	if !slices.Equal(order.PopoverCredentialIDs, currentOrder.PopoverCredentialIDs) {
		t.Fatalf("popover = %v, want %v", order.PopoverCredentialIDs, currentOrder.PopoverCredentialIDs)
	}
	preferences := storedPreferences(t, store)
	if len(preferences) != 3 {
		t.Fatalf("preferences = %v", preferences)
	}
	for id, want := range map[string]string{
		fixtureGLMID: "fiveHour",
		serverOnly1:  "s1-metric",
		serverOnly2:  "s2-metric",
	} {
		if got := preferenceMetric(t, preferences, id); got != want {
			t.Fatalf("preference[%s] metric = %q, want %q", id, got, want)
		}
	}
	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil || len(credentials) != 3 {
		t.Fatalf("credentials = %d, %v", len(credentials), err)
	}
}

func TestExportFullSwiftCompatibility(t *testing.T) {
	service, _ := newTestService(t)
	ctx := context.Background()
	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, err := service.Import(ctx, testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
		t.Fatalf("Import: %v", err)
	}

	exported, err := service.Export(ctx, testWorkspaceID, "full")
	if err != nil {
		t.Fatalf("Export: %v", err)
	}
	var document map[string]any
	if err := json.Unmarshal(exported, &document); err != nil {
		t.Fatalf("decode export: %v", err)
	}
	if len(document) != 4 {
		t.Fatalf("top-level keys = %v", keys(document))
	}
	if document["schemaVersion"] != float64(1) {
		t.Fatalf("schemaVersion = %v", document["schemaVersion"])
	}
	exportedAt, ok := document["exportedAt"].(string)
	if !ok {
		t.Fatalf("exportedAt type = %T", document["exportedAt"])
	}
	if _, err := time.Parse(time.RFC3339, exportedAt); err != nil {
		t.Fatalf("exportedAt %q is not ISO-8601: %v", exportedAt, err)
	}

	settings, ok := document["settings"].(map[string]any)
	if !ok {
		t.Fatal("settings is not an object")
	}
	assertSwiftSettings(t, settings)
	if settings["appTheme"] != "fjord" || settings["appearance"] != "dark" || settings["usageCardDensity"] != "compact" {
		t.Fatalf("settings were not mapped: %v", settings)
	}
	thresholds := settings["thresholds"].(map[string]any)
	if thresholds["low"] != float64(75) || thresholds["high"] != float64(90) {
		t.Fatalf("thresholds = %v", thresholds)
	}
	order := settings["displayOrder"].(map[string]any)
	if len(order["menuBarCredentialIDs"].([]any)) != 1 || len(order["popoverCredentialIDs"].([]any)) != 2 {
		t.Fatalf("displayOrder = %v", order)
	}
	for _, listKey := range []string{"menuBarCredentialIDs", "popoverCredentialIDs"} {
		for _, rawID := range order[listKey].([]any) {
			id := rawID.(string)
			if id != strings.ToUpper(id) {
				t.Fatalf("displayOrder.%s entry %q is not uppercase UUID", listKey, id)
			}
		}
	}
	preferences := settings["credentialUsagePreferences"].(map[string]any)
	for prefKey := range preferences {
		if prefKey != strings.ToUpper(prefKey) {
			t.Fatalf("credentialUsagePreferences key %q is not uppercase UUID", prefKey)
		}
	}

	credentials := document["credentials"].([]any)
	if len(credentials) != 2 {
		t.Fatalf("credentials = %d", len(credentials))
	}
	wantSecrets := map[string]string{
		"A1B2C3D4-1111-4000-8000-000000000001": "sk-fakefakefakefake9f2a",
		"A1B2C3D4-2222-4000-8000-000000000002": "plan-fakefakefakefake4c81",
	}
	for index, item := range credentials {
		credential := item.(map[string]any)
		for _, key := range []string{"id", "name", "secret", "sortOrder", "isEnabled", "providerID", "credentialKind", "metadata"} {
			if _, exists := credential[key]; !exists {
				t.Fatalf("credential missing %q: %v", key, credential)
			}
		}
		if credential["sortOrder"] != float64(index) {
			t.Fatalf("sortOrder = %v at %d", credential["sortOrder"], index)
		}
		id := credential["id"].(string)
		if id != strings.ToUpper(id) {
			t.Fatalf("exported credential id %q is not uppercase UUID", id)
		}
		if credential["secret"] != wantSecrets[id] {
			t.Fatalf("secret for %s = %v", id, credential["secret"])
		}
		metadata := credential["metadata"].(map[string]any)
		if _, exists := metadata["unknownKey"]; exists {
			t.Fatal("export leaked a non-whitelisted metadata key")
		}
	}
	if bytes.Contains(exported, []byte("unknownKey")) {
		t.Fatal("export contains filtered metadata")
	}

	// The full export must validate as an import file (Swift-compatible shape).
	roundTripped, err := service.Parse(exported)
	if err != nil {
		t.Fatalf("export is not re-importable: %v", err)
	}
	preview, err := service.Import(ctx, testWorkspaceID, roundTripped, ImportOptions{DryRun: true})
	if err != nil {
		t.Fatalf("round-trip import: %v", err)
	}
	if len(preview.Updated) != 2 || len(preview.Added) != 0 {
		t.Fatalf("round-trip preview = %+v", preview)
	}

	masked, err := service.Export(ctx, testWorkspaceID, "masked")
	if err != nil {
		t.Fatalf("Export masked: %v", err)
	}
	var maskedDocument map[string]any
	if err := json.Unmarshal(masked, &maskedDocument); err != nil {
		t.Fatalf("decode masked export: %v", err)
	}
	for _, item := range maskedDocument["credentials"].([]any) {
		if secret := item.(map[string]any)["secret"]; secret != "" {
			t.Fatalf("masked secret = %v", secret)
		}
	}
	if _, err := service.Parse(masked); err == nil {
		t.Fatal("masked export should not be importable")
	}
}

func TestExportDefaultsWithoutImport(t *testing.T) {
	service, _ := newTestService(t)
	exported, err := service.Export(context.Background(), testWorkspaceID, "full")
	if err != nil {
		t.Fatalf("Export: %v", err)
	}
	var document map[string]any
	if err := json.Unmarshal(exported, &document); err != nil {
		t.Fatalf("decode: %v", err)
	}
	settings := document["settings"].(map[string]any)
	assertSwiftSettings(t, settings)
	if settings["appTheme"] != "default" || settings["appearance"] != "system" || settings["usageCardDensity"] != "full" {
		t.Fatalf("default settings = %v", settings)
	}
	thresholds := settings["thresholds"].(map[string]any)
	if thresholds["low"] != float64(80) || thresholds["high"] != float64(95) {
		t.Fatalf("default thresholds = %v", thresholds)
	}
	if credentials := document["credentials"].([]any); len(credentials) != 0 {
		t.Fatalf("credentials = %d", len(credentials))
	}
}

func TestExportFailsWhenSecretCannotBeDecrypted(t *testing.T) {
	service, store := newTestService(t)
	credential := model.Credential{
		ID:                 uuid.NewString(),
		Name:               "Broken",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("not-a-valid-envelope"),
		SecretMasked:       "sk-****0000",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          1_700_000_000,
		UpdatedAt:          1_700_000_000,
	}
	if err := store.CreateCredential(context.Background(), testWorkspaceID, &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	if _, err := service.Export(context.Background(), testWorkspaceID, "full"); err == nil {
		t.Fatal("full export succeeded with an undecryptable secret")
	}
	exported, err := service.Export(context.Background(), testWorkspaceID, "masked")
	if err != nil {
		t.Fatalf("masked export: %v", err)
	}
	if bytes.Contains(exported, []byte("not-a-valid-envelope")) {
		t.Fatal("masked export leaked the encrypted envelope")
	}
}

func TestImportRejectsInvalidMode(t *testing.T) {
	service, _ := newTestService(t)
	parsed, err := service.Parse(fixtureBytes(t))
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if _, err := service.Import(context.Background(), testWorkspaceID, parsed, ImportOptions{DryRun: true, Mode: "replace"}); err == nil {
		t.Fatal("invalid mode accepted")
	} else {
		expectImportError(t, err, "invalid_mode")
	}
}

func findCredential(t *testing.T, credentials []model.Credential, id string) model.Credential {
	t.Helper()
	for _, credential := range credentials {
		if credential.ID == id {
			return credential
		}
	}
	t.Fatalf("credential %s not found", id)
	return model.Credential{}
}

func keys(document map[string]any) []string {
	result := make([]string, 0, len(document))
	for key := range document {
		result = append(result, key)
	}
	return result
}

// assertSwiftSettings checks the exact keys and types required by
// ConfigurationBackupSettings' synthesized Decodable conformance.
func assertSwiftSettings(t *testing.T, settings map[string]any) {
	t.Helper()
	required := []string{
		"refreshMinutes",
		"displayDimension",
		"usageCardDensity",
		"appearance",
		"appTheme",
		"ringStyle",
		"headerDecoration",
		"progressStyle",
		"menuBarStyle",
		"notificationsEnabled",
		"thresholds",
		"menuBarColorRules",
		"launchAtLogin",
		"updateChannel",
		"updateCDNBase",
		"displayOrder",
		"credentialUsagePreferences",
	}
	for _, key := range required {
		if _, exists := settings[key]; !exists {
			t.Fatalf("settings missing required key %q", key)
		}
	}
	if _, ok := settings["refreshMinutes"].(float64); !ok {
		t.Fatalf("refreshMinutes type = %T", settings["refreshMinutes"])
	}
	if !oneOf(settings["displayDimension"].(string), "fiveHour", "weekly") {
		t.Fatalf("displayDimension = %v", settings["displayDimension"])
	}
	if !oneOf(settings["usageCardDensity"].(string), ValidDensities...) {
		t.Fatalf("usageCardDensity = %v", settings["usageCardDensity"])
	}
	if !oneOf(settings["appearance"].(string), ValidAppearances...) {
		t.Fatalf("appearance = %v", settings["appearance"])
	}
	if !oneOf(settings["appTheme"].(string), ValidThemes...) {
		t.Fatalf("appTheme = %v", settings["appTheme"])
	}
	if !oneOf(settings["ringStyle"].(string), "focus", "progress") {
		t.Fatalf("ringStyle = %v", settings["ringStyle"])
	}
	if !oneOf(settings["headerDecoration"].(string), "none", "paper", "metal", "glass", "liquidGlass", "crease") {
		t.Fatalf("headerDecoration = %v", settings["headerDecoration"])
	}
	if !oneOf(settings["progressStyle"].(string), "line", "segment") {
		t.Fatalf("progressStyle = %v", settings["progressStyle"])
	}
	if !oneOf(settings["menuBarStyle"].(string), "percent", "aliasLogoProgress", "logoProgress", "aliasVerticalBar", "aliasPercent") {
		t.Fatalf("menuBarStyle = %v", settings["menuBarStyle"])
	}
	if _, ok := settings["notificationsEnabled"].(bool); !ok {
		t.Fatalf("notificationsEnabled type = %T", settings["notificationsEnabled"])
	}
	if _, ok := settings["launchAtLogin"].(bool); !ok {
		t.Fatalf("launchAtLogin type = %T", settings["launchAtLogin"])
	}
	if !oneOf(settings["updateChannel"].(string), "direct", "cdn") {
		t.Fatalf("updateChannel = %v", settings["updateChannel"])
	}
	if _, ok := settings["updateCDNBase"].(string); !ok {
		t.Fatalf("updateCDNBase type = %T", settings["updateCDNBase"])
	}

	thresholds, ok := settings["thresholds"].(map[string]any)
	if !ok {
		t.Fatalf("thresholds type = %T", settings["thresholds"])
	}
	low, lowOK := thresholds["low"].(float64)
	high, highOK := thresholds["high"].(float64)
	if !lowOK || !highOK || low < 1 || low >= high || high > 100 {
		t.Fatalf("thresholds = %v", thresholds)
	}

	rules, ok := settings["menuBarColorRules"].(map[string]any)
	if !ok {
		t.Fatalf("menuBarColorRules type = %T", settings["menuBarColorRules"])
	}
	for _, key := range []string{"normalColor", "warningColor", "criticalColor"} {
		color, ok := rules[key].(map[string]any)
		if !ok {
			t.Fatalf("%s type = %T", key, rules[key])
		}
		for _, component := range []string{"red", "green", "blue", "alpha"} {
			if _, ok := color[component].(float64); !ok {
				t.Fatalf("%s.%s missing or wrong type", key, component)
			}
		}
	}

	order, ok := settings["displayOrder"].(map[string]any)
	if !ok {
		t.Fatalf("displayOrder type = %T", settings["displayOrder"])
	}
	for _, key := range []string{"menuBarCredentialIDs", "popoverCredentialIDs"} {
		list, ok := order[key].([]any)
		if !ok {
			t.Fatalf("%s type = %T", key, order[key])
		}
		for _, value := range list {
			id, ok := value.(string)
			if !ok {
				t.Fatalf("%s item type = %T", key, value)
			}
			if _, err := uuid.Parse(id); err != nil {
				t.Fatalf("%s item is not a UUID: %q", key, id)
			}
		}
	}

	preferences, ok := settings["credentialUsagePreferences"].(map[string]any)
	if !ok {
		t.Fatalf("credentialUsagePreferences type = %T", settings["credentialUsagePreferences"])
	}
	for id, rawValue := range preferences {
		if _, err := uuid.Parse(id); err != nil {
			t.Fatalf("preference key is not a UUID: %q", id)
		}
		value, ok := rawValue.(map[string]any)
		if !ok {
			t.Fatalf("preference value type = %T", rawValue)
		}
		if _, ok := value["notificationsEnabled"].(bool); !ok {
			t.Fatalf("preference notificationsEnabled type = %T", value["notificationsEnabled"])
		}
		if _, ok := value["alertRules"].([]any); !ok {
			t.Fatalf("preference alertRules type = %T", value["alertRules"])
		}
	}
}

func TestLegacyHeaderDecorationAndDefaultRefreshMinutes(t *testing.T) {
	for _, legacy := range []string{"guilloche", "aurora", "facet", "contour"} {
		legacy := legacy
		t.Run("header_"+legacy, func(t *testing.T) {
			service, store := newTestService(t)
			data := mutateFixture(t, func(d map[string]any) {
				settings := fixtureSettings(d)
				settings["headerDecoration"] = legacy
				delete(settings, "refreshMinutes")
				firstCredential(d, 0)["providerID"] = "deepseek"
				firstCredential(d, 0)["credentialKind"] = "apiKey"
				firstCredential(d, 0)["metadata"] = map[string]any{}
			})
			parsed, err := service.Parse(data)
			if err != nil {
				t.Fatalf("Parse(%s): %v", legacy, err)
			}
			if parsed.Settings.HeaderDecoration == nil || *parsed.Settings.HeaderDecoration != "paper" {
				t.Fatalf("headerDecoration = %v, want paper", parsed.Settings.HeaderDecoration)
			}
			if _, err := service.Import(context.Background(), testWorkspaceID, parsed, ImportOptions{Mode: "merge"}); err != nil {
				t.Fatalf("Import(%s): %v", legacy, err)
			}

			// Verify omitted refreshMinutes fell back to provider defaults (deepseek=900, routin=300).
			creds, _ := store.ListCredentials(context.Background(), testWorkspaceID)
			ds := findCredential(t, creds, "a1b2c3d4-1111-4000-8000-000000000001")
			rt := findCredential(t, creds, "a1b2c3d4-2222-4000-8000-000000000002")
			if ds.RefreshIntervalSec != 900 || rt.RefreshIntervalSec != 300 {
				t.Fatalf("default refresh intervals = ds:%d rt:%d, want 900/300", ds.RefreshIntervalSec, rt.RefreshIntervalSec)
			}

			exported, err := service.Export(context.Background(), testWorkspaceID, "full")
			if err != nil {
				t.Fatalf("Export: %v", err)
			}
			var doc map[string]any
			if err := json.Unmarshal(exported, &doc); err != nil {
				t.Fatalf("decode export: %v", err)
			}
			settings := doc["settings"].(map[string]any)
			if settings["headerDecoration"] != "paper" {
				t.Fatalf("re-exported headerDecoration = %v, want paper", settings["headerDecoration"])
			}
		})
	}
}
