package api

import (
	"context"
	"encoding/json"
	"net/http"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
)

func TestSettingsReadWriteValidationAndPersistence(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	if recorder := env.do(http.MethodGet, "/api/v1/settings", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("settings without session = %d", recorder.Code)
	}

	defaults := decodeResponse[SummarySettings](t, env.do(http.MethodGet, "/api/v1/settings", nil, cookie))
	if defaults != (SummarySettings{Theme: "default", Appearance: "system", Density: "full", BackgroundMaterial: "solid"}) {
		t.Fatalf("default settings = %+v", defaults)
	}

	for _, body := range []string{
		`{"theme":"neon"}`,
		`{"appearance":"sepia"}`,
		`{"density":"wide"}`,
		`{"backgroundMaterial":"wood"}`,
		`{"backgroundMaterial":"glass"}`,
		`{"backgroundMaterial":""}`,
		`{"theme":""}`,
	} {
		recorder := env.do(http.MethodPut, "/api/v1/settings", []byte(body), cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("PUT %s = %d, body = %s", body, recorder.Code, recorder.Body.String())
		}
		var payload errorPayload
		if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
			t.Fatalf("decode error %s: %v", recorder.Body.String(), err)
		}
		if payload.Error.Code != "invalid_settings" {
			t.Fatalf("PUT %s error code = %q", body, payload.Error.Code)
		}
	}

	partial := decodeResponse[SummarySettings](t, env.do(http.MethodPut, "/api/v1/settings",
		[]byte(`{"theme":"sand"}`), cookie))
	if partial != (SummarySettings{Theme: "sand", Appearance: "system", Density: "full", BackgroundMaterial: "solid"}) {
		t.Fatalf("partial update = %+v", partial)
	}

	for _, material := range transfer.ValidBackgroundMaterials {
		updated := decodeResponse[SummarySettings](t, env.do(http.MethodPut, "/api/v1/settings",
			[]byte(`{"backgroundMaterial":"`+material+`"}`), cookie))
		if updated.BackgroundMaterial != material {
			t.Fatalf("material update %q = %+v", material, updated)
		}
	}

	full := decodeResponse[SummarySettings](t, env.do(http.MethodPut, "/api/v1/settings",
		[]byte(`{"appearance":"dark","density":"compact","backgroundMaterial":"liquidGlass"}`), cookie))
	if full != (SummarySettings{Theme: "sand", Appearance: "dark", Density: "compact", BackgroundMaterial: "liquidGlass"}) {
		t.Fatalf("full update = %+v", full)
	}

	var theme, material string
	if exists, err := env.store.GetWorkspaceJSON(ctx, env.ws(), transfer.SettingUITheme, &theme); err != nil || !exists || theme != "sand" {
		t.Fatalf("stored theme = %q exists=%v err=%v", theme, exists, err)
	}
	if exists, err := env.store.GetWorkspaceJSON(ctx, env.ws(), transfer.SettingUIBackgroundMaterial, &material); err != nil || !exists || material != "liquidGlass" {
		t.Fatalf("stored backgroundMaterial = %q exists=%v err=%v", material, exists, err)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if summary.Settings != full {
		t.Fatalf("summary settings = %+v, want %+v", summary.Settings, full)
	}

	// Corrupt or legacy DB values fall back safely to "solid".
	if err := env.store.SetWorkspaceJSON(ctx, env.ws(), transfer.SettingUIBackgroundMaterial, "legacyPaper"); err != nil {
		t.Fatalf("seed legacy material: %v", err)
	}
	fallbackSettings := decodeResponse[SummarySettings](t, env.do(http.MethodGet, "/api/v1/settings", nil, cookie))
	if fallbackSettings.BackgroundMaterial != "solid" {
		t.Fatalf("fallback settings backgroundMaterial = %q, want solid", fallbackSettings.BackgroundMaterial)
	}
	fallbackSummary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if fallbackSummary.Settings.BackgroundMaterial != "solid" {
		t.Fatalf("fallback summary backgroundMaterial = %q, want solid", fallbackSummary.Settings.BackgroundMaterial)
	}
}

func TestSettingsDensityMinimalNormalizesToCompact(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	updated := decodeResponse[SummarySettings](t, env.do(http.MethodPut, "/api/v1/settings",
		[]byte(`{"density":"minimal"}`), cookie))
	if updated.Density != "compact" {
		t.Fatalf("PUT minimal density response = %q, want compact", updated.Density)
	}
	var stored string
	if exists, err := env.store.GetWorkspaceJSON(ctx, env.ws(), transfer.SettingUIDensity, &stored); err != nil || !exists || stored != "compact" {
		t.Fatalf("stored density after minimal PUT = %q exists=%v err=%v, want compact", stored, exists, err)
	}
	if got := decodeResponse[SummarySettings](t, env.do(http.MethodGet, "/api/v1/settings", nil, cookie)).Density; got != "compact" {
		t.Fatalf("GET settings density = %q, want compact", got)
	}
	if got := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie)).Settings.Density; got != "compact" {
		t.Fatalf("summary density = %q, want compact", got)
	}

	// Legacy rows already storing "minimal" also read back as compact.
	if err := env.store.SetWorkspaceJSON(ctx, env.ws(), transfer.SettingUIDensity, "minimal"); err != nil {
		t.Fatalf("seed legacy minimal density: %v", err)
	}
	if got := decodeResponse[SummarySettings](t, env.do(http.MethodGet, "/api/v1/settings", nil, cookie)).Density; got != "compact" {
		t.Fatalf("GET legacy minimal density = %q, want compact", got)
	}
	if got := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie)).Settings.Density; got != "compact" {
		t.Fatalf("summary legacy minimal density = %q, want compact", got)
	}

	// compact and full are unchanged.
	for _, density := range []string{"compact", "full"} {
		resp := decodeResponse[SummarySettings](t, env.do(http.MethodPut, "/api/v1/settings",
			[]byte(`{"density":"`+density+`"}`), cookie))
		if resp.Density != density {
			t.Fatalf("PUT %s density response = %q, want %s", density, resp.Density, density)
		}
	}
}

func TestSummaryExtendedAccountFieldsAndKPIs(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Self hosted","providerId":"newAPI","credentialKind":"bearerAPIKey",
		"secret":"sk-fakefakefakefake9f2a",
		"metadata":{"baseURL":"http://127.0.0.1:18081","userID":"1","region":"cn"}
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create newAPI = %d, body = %s", create.Code, create.Body.String())
	}
	newAPI := decodeResponse[CredentialDTO](t, create)
	if newAPI.Metadata["accessKeyID"] != "" {
		t.Fatalf("unexpected accessKeyID: %+v", newAPI.Metadata)
	}

	create = env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Volc plan","providerId":"volcengine","credentialKind":"accessKeyPair",
		"secret":"fake-secret",
		"metadata":{"accessKeyID":"AKIDTEST","region":"cn-beijing","planType":"coding"},
		"sortOrder":1
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create volcengine = %d, body = %s", create.Code, create.Body.String())
	}

	create = env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Disabled","providerId":"glm","credentialKind":"apiKey",
		"secret":"sk-fakefakefakefake9f2a","enabled":false,"sortOrder":2
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create disabled = %d, body = %s", create.Code, create.Body.String())
	}
	disabled := decodeResponse[CredentialDTO](t, create)

	used := 42.5
	balance := 18.5
	metrics := []model.NormalizedUsageMetric{{
		ID:           "quota-progress",
		Label:        "额度",
		Semantic:     model.SemanticUsedQuota,
		UsedPercent:  &used,
		BalanceValue: &balance,
		Currency:     "CNY",
	}}
	for _, credentialID := range []string{newAPI.ID, disabled.ID} {
		if err := env.store.UpsertLatestSnapshot(ctx, env.ws(), model.Snapshot{
			CredentialID: credentialID,
			HealthStatus: model.HealthNormal,
			Kind:         model.KindPeriodic,
			PlanName:     "Coding Plan",
			Metrics:      metrics,
			FetchedAt:    env.now.Unix(),
		}); err != nil {
			t.Fatalf("seed snapshot: %v", err)
		}
	}

	// One upstream attempt today makes the cache-hit ratio 1/2 for the first
	// summary read (which records its own cache hit).
	if _, err := env.store.AppendSyncAudit(ctx, env.ws(), storage.SyncAuditLog{
		CredentialID: newAPI.ID,
		TriggerType:  "scheduled",
		Status:       "ok",
		DurationMS:   12,
		CreatedAt:    time.Now().Unix(),
	}); err != nil {
		t.Fatalf("append audit: %v", err)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 3 {
		t.Fatalf("accounts = %d", len(summary.Accounts))
	}

	var hosted, volc, disabledAccount *SummaryAccount
	for i := range summary.Accounts {
		switch summary.Accounts[i].ID {
		case newAPI.ID:
			hosted = &summary.Accounts[i]
		case disabled.ID:
			disabledAccount = &summary.Accounts[i]
		default:
			volc = &summary.Accounts[i]
		}
	}
	if hosted == nil || volc == nil || disabledAccount == nil {
		t.Fatalf("missing accounts: %+v", summary.Accounts)
	}
	if hosted.Metadata["baseURL"] != "http://127.0.0.1:18081" || hosted.Metadata["userID"] != "1" {
		t.Fatalf("hosted metadata = %+v", hosted.Metadata)
	}
	if hosted.RefreshIntervalSec != 300 {
		t.Fatalf("hosted refreshIntervalSec = %d", hosted.RefreshIntervalSec)
	}
	if _, exists := volc.Metadata["accessKeyID"]; exists {
		t.Fatalf("accessKeyID leaked into summary metadata: %+v", volc.Metadata)
	}
	if volc.Metadata["region"] != "cn-beijing" || volc.Metadata["planType"] != "coding" {
		t.Fatalf("volc metadata = %+v", volc.Metadata)
	}
	if volc.RefreshIntervalSec != 300 || disabledAccount.RefreshIntervalSec != 300 {
		t.Fatalf("refresh intervals = %d/%d", volc.RefreshIntervalSec, disabledAccount.RefreshIntervalSec)
	}
	if disabledAccount.HealthStatus != model.HealthDisabled {
		t.Fatalf("disabled account healthStatus = %q, want %q", disabledAccount.HealthStatus, model.HealthDisabled)
	}
	if summary.KPIs.Stale != 1 {
		t.Fatalf("KPIs.Stale = %d, want 1 (only snapshotless active volc account; disabled excluded)", summary.KPIs.Stale)
	}

	wantNext := env.now.Unix() + 300
	if summary.KPIs.NextRefreshAt == nil || *summary.KPIs.NextRefreshAt != wantNext {
		t.Fatalf("nextRefreshAt = %v, want %d", summary.KPIs.NextRefreshAt, wantNext)
	}
	if summary.KPIs.CacheHitRate == nil || *summary.KPIs.CacheHitRate != 0.5 {
		t.Fatalf("cacheHitRate = %v, want 0.5", summary.KPIs.CacheHitRate)
	}
}

func TestNextRefreshAtIgnoresPausedAndSnapshotlessAccounts(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Paused","providerId":"glm","credentialKind":"apiKey","secret":"sk-fakefakefakefake9f2a"
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create = %d", create.Code)
	}
	credential := decodeResponse[CredentialDTO](t, create)
	if err := env.store.UpsertLatestSnapshot(ctx, env.ws(), model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
	}); err != nil {
		t.Fatalf("seed snapshot: %v", err)
	}
	if err := env.store.SetCredentialPaused(ctx, env.ws(), credential.ID, true, "auth rejected", env.now.Unix()); err != nil {
		t.Fatalf("pause: %v", err)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if summary.KPIs.NextRefreshAt != nil {
		t.Fatalf("nextRefreshAt = %v, want null", *summary.KPIs.NextRefreshAt)
	}
}
