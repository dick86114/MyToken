package api

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
)

// seedPublicAccount stores one credential and its latest cached snapshot with
// metadata that must never appear on an anonymous response.
func seedPublicAccount(
	t *testing.T,
	env *testEnv,
	id, name, provider string,
	health model.HealthStatus,
	statusText string,
	metrics ...model.NormalizedUsageMetric,
) {
	t.Helper()
	credential := model.Credential{
		ID:                 id,
		Name:               name,
		ProviderID:         provider,
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext-" + id),
		SecretMasked:       "sk-****9f2a",
		Metadata:           map[string]string{"baseURL": "https://private.example.invalid", "accessKeyID": "AKIA-SECRET"},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &credential); err != nil {
		t.Fatalf("create credential %s: %v", id, err)
	}
	if err := env.store.UpsertLatestSnapshot(context.Background(), env.ws(), model.Snapshot{
		CredentialID: id,
		HealthStatus: health,
		Kind:         model.KindPeriodic,
		PlanName:     "Coding Plan",
		StatusText:   statusText,
		Metrics:      metrics,
		FetchedAt:    env.now.Add(-time.Minute).Unix(),
	}); err != nil {
		t.Fatalf("upsert snapshot %s: %v", id, err)
	}
}

func publicPercentMetric(id, label string, percent float64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:          id,
		Label:       label,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: floatPtr(percent),
	}
}

func publicBalanceMetric(id, label string, amount float64, currency string) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:           id,
		Label:        label,
		Semantic:     model.SemanticBalance,
		BalanceValue: floatPtr(amount),
		Currency:     currency,
	}
}

func publicValueMetric(id, label string, amount float64, currency string) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:       id,
		Label:    label,
		Semantic: model.SemanticValue,
		Value:    floatPtr(amount),
		Currency: currency,
	}
}

func anonymousRequest(env *testEnv, method, path, remoteAddr string) *httptest.ResponseRecorder {
	request := httptest.NewRequest(method, path, nil)
	if remoteAddr != "" {
		request.RemoteAddr = remoteAddr
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func TestEmbedPageInjectsNormalizedOptionsAndFrameHeaders(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: false,
			FrameAncestors:   "'self' https://dash.example.com",
		}
	})
	seedPublicAccount(t, env, "cred-percent", "GLM 主号", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))

	recorder := env.do(http.MethodGet,
		"/embed?theme=fjord&mode=dark&density=compact&cols=3&transparent=true&hideBalance=true&ids=cred-percent", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed page = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	headers := recorder.Header()
	if got := headers.Get("Content-Security-Policy"); got != "frame-ancestors 'self' https://dash.example.com" {
		t.Fatalf("CSP = %q", got)
	}
	if got := headers.Get("X-Frame-Options"); got != "" {
		t.Fatalf("X-Frame-Options should be removed when using CSP frame-ancestors, got %q", got)
	}
	if got := headers.Get("Content-Type"); !strings.HasPrefix(got, "text/html") {
		t.Fatalf("Content-Type = %q", got)
	}
	if got := headers.Get("Cache-Control"); got != "no-store" {
		t.Fatalf("Cache-Control = %q", got)
	}
	body := recorder.Body.String()
	for _, needle := range []string{
		"window.__MYTOKEN_EMBED__=",
		`"theme":"fjord"`,
		`"mode":"dark"`,
		`"density":"compact"`,
		`"cols":3`,
		`"transparent":true`,
		`"hideBalance":true`,
		`"ids":["cred-percent"]`,
	} {
		if !strings.Contains(body, needle) {
			t.Fatalf("embed page missing %q in %s", needle, body)
		}
	}

	fallback := env.do(http.MethodGet, "/embed?theme=neon&mode=weird&density=huge&cols=9&transparent=maybe", nil, nil)
	if fallback.Code != http.StatusOK {
		t.Fatalf("fallback embed page = %d", fallback.Code)
	}
	for _, needle := range []string{
		`"theme":"default"`,
		`"mode":"auto"`,
		`"density":"full"`,
		`"cols":2`,
		`"transparent":false`,
	} {
		if !strings.Contains(fallback.Body.String(), needle) {
			t.Fatalf("fallback embed page missing %q in %s", needle, fallback.Body.String())
		}
	}
}

func TestEmbedDensityMinimalNormalizesToCompact(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: false,
			FrameAncestors:   "'self'",
		}
	})
	env.setupAdmin()

	for _, testCase := range []struct {
		query string
		want  string
	}{
		{"/embed?density=minimal", "compact"},
		{"/embed?density=compact", "compact"},
		{"/embed?density=full", "full"},
	} {
		recorder := env.do(http.MethodGet, testCase.query, nil, nil)
		if recorder.Code != http.StatusOK {
			t.Fatalf("%s = %d, body = %s", testCase.query, recorder.Code, recorder.Body.String())
		}
		body := recorder.Body.String()
		if !strings.Contains(body, `"density":"`+testCase.want+`"`) {
			t.Fatalf("%s missing density %q in %s", testCase.query, testCase.want, body)
		}
		if strings.Contains(body, `"density":"minimal"`) {
			t.Fatalf("%s leaked minimal density in %s", testCase.query, body)
		}
	}

	// A workspace whose stored preference is legacy minimal also renders as
	// compact when the query omits density.
	if err := env.store.SetWorkspaceJSON(context.Background(), env.ws(), transfer.SettingUIDensity, "minimal"); err != nil {
		t.Fatalf("seed legacy minimal density: %v", err)
	}
	recorder := env.do(http.MethodGet, "/embed", nil, nil)
	if recorder.Code != http.StatusOK || !strings.Contains(recorder.Body.String(), `"density":"compact"`) {
		t.Fatalf("legacy minimal embed = %d, body = %s", recorder.Code, recorder.Body.String())
	}
}

func TestEmbedSummaryFiltersAccountsAndHidesBalances(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: false,
			FrameAncestors:   "'self'",
		}
	})
	seedPublicAccount(t, env, "cred-percent", "GLM 主号", "glm", model.HealthNormal, "调用 1,248",
		publicPercentMetric("fiveHour", "5 小时", 32),
		publicPercentMetric("weekly", "周额度", 61))
	seedPublicAccount(t, env, "cred-balance", "DeepSeek 生产号", "deepseek", model.HealthNormal, "日均 ¥2.62",
		publicBalanceMetric("balance", "余额", 36.83, "CNY"),
		publicValueMetric("grantedBalance", "赠金余额", 6.81, "CNY"),
		publicValueMetric("toppedUpBalance", "充值余额", 30.02, "CNY"))

	recorder := env.do(http.MethodGet, "/api/v1/embed/summary?hideBalance=true", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed summary = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if got := recorder.Header().Get("Cache-Control"); got != "no-store" {
		t.Fatalf("Cache-Control = %q", got)
	}
	raw := recorder.Body.String()
	for _, leaked := range []string{"36.83", "6.81", "30.02", "balanceValue", "baseURL", "accessKeyID", "sk-****9f2a", "日均"} {
		if strings.Contains(raw, leaked) {
			t.Fatalf("hideBalance response leaked %q: %s", leaked, raw)
		}
	}
	var hidden PublicSummary
	if err := json.Unmarshal(recorder.Body.Bytes(), &hidden); err != nil {
		t.Fatalf("decode summary: %v", err)
	}
	if !hidden.HideBalance || len(hidden.Accounts) != 2 {
		t.Fatalf("hidden summary = %+v", hidden)
	}
	var percentAccount, balanceAccount *PublicAccount
	for index := range hidden.Accounts {
		switch hidden.Accounts[index].ID {
		case "cred-percent":
			percentAccount = &hidden.Accounts[index]
		case "cred-balance":
			balanceAccount = &hidden.Accounts[index]
		}
	}
	if percentAccount == nil || len(percentAccount.Metrics) != 2 {
		t.Fatalf("percent account = %+v", percentAccount)
	}
	if balanceAccount == nil || len(balanceAccount.Metrics) != 0 {
		t.Fatalf("balance account metrics = %+v", balanceAccount)
	}

	visible := env.do(http.MethodGet, "/api/v1/embed/summary?ids=cred-balance", nil, nil)
	if visible.Code != http.StatusOK {
		t.Fatalf("visible summary = %d", visible.Code)
	}
	visibleRaw := visible.Body.String()
	if !strings.Contains(visibleRaw, "36.83") || !strings.Contains(visibleRaw, "6.81") {
		t.Fatalf("visible summary lost cached balances: %s", visibleRaw)
	}
	for _, leaked := range []string{"baseURL", "accessKeyID", "sk-****9f2a", "ciphertext"} {
		if strings.Contains(visibleRaw, leaked) {
			t.Fatalf("visible summary leaked %q", leaked)
		}
	}
	var filtered PublicSummary
	if err := json.Unmarshal(visible.Body.Bytes(), &filtered); err != nil {
		t.Fatalf("decode visible summary: %v", err)
	}
	if len(filtered.Accounts) != 1 || filtered.Accounts[0].ID != "cred-balance" {
		t.Fatalf("ids filter = %+v", filtered.Accounts)
	}
}

func TestShareLinksCRUDPublicAccessExpiryAndRevocation(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	seedPublicAccount(t, env, "cred-percent", "GLM 主号", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))
	seedPublicAccount(t, env, "cred-balance", "DeepSeek 生产号", "deepseek", model.HealthNormal, "日均 ¥2.62",
		publicBalanceMetric("balance", "余额", 36.83, "CNY"),
		publicValueMetric("grantedBalance", "赠金余额", 6.81, "CNY"))

	if recorder := env.do(http.MethodPost, "/api/v1/shares", []byte(`{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["cred-balance"],"expiresInDays":7}`), nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous share create = %d", recorder.Code)
	}

	create := env.do(http.MethodPost, "/api/v1/shares", []byte(`{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["cred-balance"],"expiresInDays":7}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create share = %d, body = %s", create.Code, create.Body.String())
	}
	var created createShareResponse
	if err := json.Unmarshal(create.Body.Bytes(), &created); err != nil {
		t.Fatalf("decode create share: %v", err)
	}
	if !strings.HasPrefix(created.Token, "ms_") || created.Path != "/share/"+created.Token {
		t.Fatalf("created share token/path = %q %q", created.Token, created.Path)
	}
	if created.Share.Theme != "fjord" || created.Share.Mode != "dark" || !created.Share.HideBalance || len(created.Share.CredentialIDs) != 1 {
		t.Fatalf("created share config = %+v", created.Share)
	}

	stored, err := env.store.GetShareLinkByHash(context.Background(), mtcrypto.TokenHash(created.Token))
	if err != nil || stored == nil {
		t.Fatalf("stored share = %+v, err = %v", stored, err)
	}
	if stored.TokenHash != mtcrypto.TokenHash(created.Token) || stored.ExpiresAt == nil || *stored.ExpiresAt != env.now.Add(7*24*time.Hour).Unix() {
		t.Fatalf("stored share row = %+v", stored)
	}

	list := env.do(http.MethodGet, "/api/v1/shares", nil, cookie)
	if list.Code != http.StatusOK {
		t.Fatalf("list shares = %d", list.Code)
	}
	if strings.Contains(list.Body.String(), created.Token) || strings.Contains(list.Body.String(), mtcrypto.TokenHash(created.Token)) {
		t.Fatalf("share list leaked the token or hash: %s", list.Body.String())
	}

	page := anonymousRequest(env, http.MethodGet, created.Path, "")
	if page.Code != http.StatusOK {
		t.Fatalf("share page = %d, body = %s", page.Code, page.Body.String())
	}
	if got := page.Header().Get("Content-Security-Policy"); !strings.Contains(got, "frame-ancestors 'none'") {
		t.Fatalf("share CSP = %q", got)
	}
	for _, needle := range []string{"window.__MYTOKEN_SHARE__=", `"theme":"fjord"`, `"mode":"dark"`, `"hideBalance":true`} {
		if !strings.Contains(page.Body.String(), needle) {
			t.Fatalf("share page missing %q", needle)
		}
	}

	data := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", "")
	if data.Code != http.StatusOK {
		t.Fatalf("share summary = %d, body = %s", data.Code, data.Body.String())
	}
	raw := data.Body.String()
	for _, leaked := range []string{"36.83", "6.81", "balanceValue", "cred-percent", "baseURL", "accessKeyID"} {
		if strings.Contains(raw, leaked) {
			t.Fatalf("share summary leaked %q: %s", leaked, raw)
		}
	}
	var shared PublicSummary
	if err := json.Unmarshal(data.Body.Bytes(), &shared); err != nil {
		t.Fatalf("decode share summary: %v", err)
	}
	if len(shared.Accounts) != 1 || shared.Accounts[0].ID != "cred-balance" {
		t.Fatalf("share summary accounts = %+v", shared.Accounts)
	}

	if unknown := anonymousRequest(env, http.MethodGet, "/api/v1/share/ms_missing/summary", ""); unknown.Code != http.StatusNotFound {
		t.Fatalf("unknown share summary = %d", unknown.Code)
	}
	if unknown := anonymousRequest(env, http.MethodGet, "/share/ms_missing", ""); unknown.Code != http.StatusNotFound {
		t.Fatalf("unknown share page = %d", unknown.Code)
	}

	update := env.do(http.MethodPut, "/api/v1/shares/"+created.Share.ID,
		[]byte(`{"theme":"sand","mode":"light","hideBalance":false,"credentialIds":["cred-percent"]}`), cookie)
	if update.Code != http.StatusOK {
		t.Fatalf("update share = %d, body = %s", update.Code, update.Body.String())
	}
	updated := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", "")
	if updated.Code != http.StatusOK {
		t.Fatalf("updated share summary = %d", updated.Code)
	}
	var updatedSummary PublicSummary
	if err := json.Unmarshal(updated.Body.Bytes(), &updatedSummary); err != nil {
		t.Fatalf("decode updated summary: %v", err)
	}
	if len(updatedSummary.Accounts) != 1 || updatedSummary.Accounts[0].ID != "cred-percent" || updatedSummary.HideBalance {
		t.Fatalf("updated share accounts = %+v hideBalance=%v", updatedSummary.Accounts, updatedSummary.HideBalance)
	}

	if revoke := env.do(http.MethodDelete, "/api/v1/shares/"+created.Share.ID, nil, cookie); revoke.Code != http.StatusNoContent {
		t.Fatalf("revoke share = %d", revoke.Code)
	}
	if after := anonymousRequest(env, http.MethodGet, created.Path, ""); after.Code != http.StatusNotFound {
		t.Fatalf("revoked share page = %d", after.Code)
	}
	if after := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", ""); after.Code != http.StatusNotFound {
		t.Fatalf("revoked share summary = %d", after.Code)
	}
	if again := env.do(http.MethodDelete, "/api/v1/shares/"+created.Share.ID, nil, cookie); again.Code != http.StatusNotFound {
		t.Fatalf("second revoke = %d", again.Code)
	}

	past := env.now.Add(-time.Minute).Unix()
	expiredToken := "ms_expired_token"
	if err := env.store.CreateShareLink(context.Background(), env.ws(), &storage.ShareLink{
		ID:        "share-expired",
		TokenHash: mtcrypto.TokenHash(expiredToken),
		Config: storage.ShareConfig{
			Theme:       "default",
			Mode:        "auto",
			HideBalance: true,
		},
		ExpiresAt: &past,
		CreatedAt: env.now.Add(-2 * time.Hour).Unix(),
	}); err != nil {
		t.Fatalf("seed expired share: %v", err)
	}
	if expired := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+expiredToken+"/summary", ""); expired.Code != http.StatusNotFound {
		t.Fatalf("expired share summary = %d", expired.Code)
	}
	if expired := anonymousRequest(env, http.MethodGet, "/share/"+expiredToken, ""); expired.Code != http.StatusNotFound {
		t.Fatalf("expired share page = %d", expired.Code)
	}
}

func TestBadgeSVGContentHeadersHideBalanceAndEscaping(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: false,
			FrameAncestors:   "'self'",
		}
	})
	seedPublicAccount(t, env, "cred-glm", "SuperSecretAccount", "glm", model.HealthWarning, "",
		publicPercentMetric("fiveHour", "5 小时", 86))
	seedPublicAccount(t, env, "cred-balance", "Hidden Name", "deepseek", model.HealthNormal, "日均 ¥2.62",
		publicBalanceMetric("balance", "余额", 36.83, "CNY"))

	recorder := env.do(http.MethodGet, "/badge/cred-glm.svg", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("badge = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if got := recorder.Header().Get("Content-Type"); !strings.HasPrefix(got, "image/svg+xml") {
		t.Fatalf("badge Content-Type = %q", got)
	}
	if got := recorder.Header().Get("Cache-Control"); got != "public, max-age=60" {
		t.Fatalf("badge Cache-Control = %q", got)
	}
	body := recorder.Body.String()
	for _, needle := range []string{"<svg", "GLM", "86%", badgeWarningColor, "<title>"} {
		if !strings.Contains(body, needle) {
			t.Fatalf("badge missing %q: %s", needle, body)
		}
	}
	for _, forbidden := range []string{"SuperSecretAccount", "sk-****", "private.example.invalid"} {
		if strings.Contains(body, forbidden) {
			t.Fatalf("badge leaked %q", forbidden)
		}
	}

	balanceBadge := env.do(http.MethodGet, "/badge/cred-balance.svg", nil, nil)
	if balanceBadge.Code != http.StatusOK || !strings.Contains(balanceBadge.Body.String(), "¥36.83") {
		t.Fatalf("balance badge = %d body = %s", balanceBadge.Code, balanceBadge.Body.String())
	}
	hiddenBadge := env.do(http.MethodGet, "/badge/cred-balance.svg?hideBalance=true", nil, nil)
	if hiddenBadge.Code != http.StatusOK {
		t.Fatalf("hidden badge = %d", hiddenBadge.Code)
	}
	if strings.Contains(hiddenBadge.Body.String(), "36.83") || !strings.Contains(hiddenBadge.Body.String(), "已隐藏") {
		t.Fatalf("hidden badge body = %s", hiddenBadge.Body.String())
	}

	summary := env.do(http.MethodGet, "/badge/summary.svg", nil, nil)
	if summary.Code != http.StatusOK {
		t.Fatalf("summary badge = %d", summary.Code)
	}
	for _, needle := range []string{"MyToken", "1 告警", badgeWarningColor} {
		if !strings.Contains(summary.Body.String(), needle) {
			t.Fatalf("summary badge missing %q: %s", needle, summary.Body.String())
		}
	}

	if missing := env.do(http.MethodGet, "/badge/missing.svg", nil, nil); missing.Code != http.StatusNotFound {
		t.Fatalf("missing badge = %d", missing.Code)
	}
	if noSuffix := env.do(http.MethodGet, "/badge/cred-glm", nil, nil); noSuffix.Code != http.StatusNotFound {
		t.Fatalf("suffixless badge = %d", noSuffix.Code)
	}

	// Provider ids come from imported backups, so the SVG must escape them.
	credential := model.Credential{
		ID:                 "cred-xss",
		Name:               "XSS",
		ProviderID:         `<script>alert(1)</script>`,
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext"),
		SecretMasked:       "sk-****0000",
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &credential); err != nil {
		t.Fatalf("create xss credential: %v", err)
	}
	escaped := env.do(http.MethodGet, "/badge/cred-xss.svg", nil, nil)
	if escaped.Code != http.StatusOK {
		t.Fatalf("escaped badge = %d", escaped.Code)
	}
	if strings.Contains(escaped.Body.String(), "<script>alert(1)</script>") || !strings.Contains(escaped.Body.String(), "&lt;script&gt;") {
		t.Fatalf("badge did not escape provider id: %s", escaped.Body.String())
	}
}

func TestAnonymousRateLimitAppliesPerIPAndShareToken(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.AnonymousRateLimit = 2
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: true,
			FrameAncestors:   "'self'",
		}
	})
	cookie := env.setupAdmin()
	seedPublicAccount(t, env, "cred-percent", "GLM", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))

	for index := 0; index < 2; index++ {
		if recorder := env.do(http.MethodGet, "/api/v1/embed/summary", nil, nil); recorder.Code != http.StatusOK {
			t.Fatalf("embed summary %d = %d", index, recorder.Code)
		}
	}
	limited := env.do(http.MethodGet, "/api/v1/embed/summary", nil, nil)
	if limited.Code != http.StatusTooManyRequests {
		t.Fatalf("limited embed summary = %d", limited.Code)
	}
	if limited.Header().Get("Retry-After") == "" {
		t.Fatal("rate limited response has no Retry-After")
	}
	var payload errorPayload
	if err := json.Unmarshal(limited.Body.Bytes(), &payload); err != nil || payload.Error.Code != "rate_limited" {
		t.Fatalf("rate limit body = %s", limited.Body.String())
	}

	// Another peer gets its own budget.
	other := anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary", "198.51.100.9:4321")
	if other.Code != http.StatusOK {
		t.Fatalf("other IP summary = %d", other.Code)
	}

	// The badge and share buckets are independent from the embed bucket.
	for index := 0; index < 2; index++ {
		if recorder := env.do(http.MethodGet, "/badge/cred-percent.svg", nil, nil); recorder.Code != http.StatusOK {
			t.Fatalf("badge %d = %d", index, recorder.Code)
		}
	}
	if recorder := env.do(http.MethodGet, "/badge/cred-percent.svg", nil, nil); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("limited badge = %d", recorder.Code)
	}

	create := env.do(http.MethodPost, "/api/v1/shares", []byte(`{"theme":"default","mode":"auto","hideBalance":false,"credentialIds":["cred-percent"]}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create share for limit = %d, body = %s", create.Code, create.Body.String())
	}
	var created createShareResponse
	if err := json.Unmarshal(create.Body.Bytes(), &created); err != nil {
		t.Fatalf("decode share: %v", err)
	}
	for index := 0; index < 2; index++ {
		if recorder := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", ""); recorder.Code != http.StatusOK {
			t.Fatalf("share summary %d = %d", index, recorder.Code)
		}
	}
	if recorder := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", ""); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("limited share summary = %d", recorder.Code)
	}
}

func TestEmbedAndBadgeDisabledByDefaultAndShareUnaffected(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	seedPublicAccount(t, env, "cred-percent", "GLM 主号", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))

	for _, path := range []string{"/embed", "/api/v1/embed/summary", "/badge/summary.svg", "/badge/cred-percent.svg"} {
		resp := anonymousRequest(env, http.MethodGet, path, "")
		if resp.Code != http.StatusNotFound {
			t.Fatalf("default-closed GET %s = %d, want 404", path, resp.Code)
		}
	}

	// High-entropy /share/{token} links work even when public embed/badge are closed.
	create := env.do(http.MethodPost, "/api/v1/shares", []byte(`{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["cred-percent"]}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create share = %d, body = %s", create.Code, create.Body.String())
	}
	var created createShareResponse
	if err := json.Unmarshal(create.Body.Bytes(), &created); err != nil {
		t.Fatalf("decode share: %v", err)
	}
	if page := anonymousRequest(env, http.MethodGet, created.Path, ""); page.Code != http.StatusOK {
		t.Fatalf("share page while embed disabled = %d", page.Code)
	}
	if sum := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+created.Token+"/summary", ""); sum.Code != http.StatusOK {
		t.Fatalf("share summary while embed disabled = %d", sum.Code)
	}
}

func TestEmbedPolicyAdminAPIValidationAndPersistence(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	if unauth := env.do(http.MethodGet, "/api/v1/embed/policy", nil, nil); unauth.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated GET embed policy = %d", unauth.Code)
	}
	initial := decodeResponse[EmbedPolicy](t, env.do(http.MethodGet, "/api/v1/embed/policy", nil, cookie))
	if initial.Enabled || initial.RequireToken || !initial.ForceHideBalance || initial.FrameAncestors != "'self'" {
		t.Fatalf("unexpected default embed policy: %+v", initial)
	}

	for _, bad := range []string{
		`{"frameAncestors":"https://evil.test; script-src 'unsafe-inline'"}`,
		`{"frameAncestors":"https://evil.test\r\nX-Inject: 1"}`,
		`{"frameAncestors":"   "}`,
	} {
		resp := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(bad), cookie)
		if resp.Code != http.StatusBadRequest {
			t.Fatalf("PUT invalid policy %s = %d, body = %s", bad, resp.Code, resp.Body.String())
		}
		if payload := decodeResponse[errorPayload](t, resp); payload.Error.Code != "invalid_embed_policy" {
			t.Fatalf("invalid policy error code = %q", payload.Error.Code)
		}
	}

	updated := decodeResponse[EmbedPolicy](t, env.do(http.MethodPut, "/api/v1/embed/policy",
		[]byte(`{"enabled":true,"requireToken":true,"forceHideBalance":true,"frameAncestors":"'self' https://status.example.com"}`), cookie))
	if !updated.Enabled || !updated.RequireToken || !updated.ForceHideBalance || updated.FrameAncestors != "'self' https://status.example.com" {
		t.Fatalf("updated embed policy = %+v", updated)
	}

	reloaded := decodeResponse[EmbedPolicy](t, env.do(http.MethodGet, "/api/v1/embed/policy", nil, cookie))
	if reloaded != updated {
		t.Fatalf("reloaded embed policy = %+v, want %+v", reloaded, updated)
	}
}

func TestEmbedForceHideBalanceAndDisabledIsolation(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			RequireToken:     false,
			ForceHideBalance: true,
			FrameAncestors:   "'self'",
		}
	})
	seedPublicAccount(t, env, "cred-enabled-balance", "DeepSeek Prod", "deepseek", model.HealthNormal, "余额 ¥42.10 · 日均 $1.23",
		publicBalanceMetric("balance", "余额", 42.10, "CNY"))
	disabledCred := model.Credential{
		ID:                 "cred-disabled",
		Name:               "Paused Key",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext"),
		SecretMasked:       "sk-****0000",
		Enabled:            false,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &disabledCred); err != nil {
		t.Fatalf("create disabled cred: %v", err)
	}

	// Attempt to bypass hideBalance=false is ignored by server ForceHideBalance=true.
	page := env.do(http.MethodGet, "/embed?hideBalance=false", nil, nil)
	if page.Code != http.StatusOK {
		t.Fatalf("embed page = %d", page.Code)
	}
	if !strings.Contains(page.Body.String(), `"hideBalance":true`) {
		t.Fatalf("embed page did not force hideBalance=true: %s", page.Body.String())
	}

	summary := env.do(http.MethodGet, "/api/v1/embed/summary?hideBalance=false", nil, nil)
	if summary.Code != http.StatusOK {
		t.Fatalf("embed summary = %d, body = %s", summary.Code, summary.Body.String())
	}
	raw := summary.Body.String()
	for _, forbidden := range []string{"42.10", "1.23", "balanceValue", "CNY", "cred-disabled", "Paused Key"} {
		if strings.Contains(raw, forbidden) {
			t.Fatalf("embed summary leaked balance/disabled data %q: %s", forbidden, raw)
		}
	}
	var decoded PublicSummary
	if err := json.Unmarshal(summary.Body.Bytes(), &decoded); err != nil {
		t.Fatalf("decode embed summary: %v", err)
	}
	if !decoded.HideBalance || len(decoded.Accounts) != 1 || decoded.Accounts[0].ID != "cred-enabled-balance" {
		t.Fatalf("unexpected embed summary: %+v", decoded)
	}

	balBadge := env.do(http.MethodGet, "/badge/cred-enabled-balance.svg?hideBalance=false", nil, nil)
	if balBadge.Code != http.StatusOK || strings.Contains(balBadge.Body.String(), "42.10") || !strings.Contains(balBadge.Body.String(), "已隐藏") {
		t.Fatalf("forced hidden balance badge = %d %s", balBadge.Code, balBadge.Body.String())
	}
	disabledBadge := env.do(http.MethodGet, "/badge/cred-disabled.svg", nil, nil)
	if disabledBadge.Code != http.StatusOK || !strings.Contains(disabledBadge.Body.String(), "已停用") {
		t.Fatalf("disabled badge = %d %s", disabledBadge.Code, disabledBadge.Body.String())
	}
	summaryBadge := env.do(http.MethodGet, "/badge/summary.svg", nil, nil)
	if summaryBadge.Code != http.StatusOK || !strings.Contains(summaryBadge.Body.String(), "正常") {
		t.Fatalf("summary badge with 1 healthy + 1 disabled = %d %s", summaryBadge.Code, summaryBadge.Body.String())
	}
}

func TestEmbedRequireTokenScopeAllowlistAndBadgeFormatting(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			RequireToken:     true,
			ForceHideBalance: false,
			FrameAncestors:   "'self'",
		}
	})
	cookie := env.setupAdmin()
	seedPublicAccount(t, env, "cred-usd", "USD Account", "newAPI", model.HealthNormal, "",
		publicBalanceMetric("balance", "余额", 12.34, "USD"))
	seedPublicAccount(t, env, "cred-other", "Other Account", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 10))

	_, readOnlyToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	_, embedToken := createTokenForTest(t, env, cookie, `{"name":"Embed","scopes":["embed"],"allowedCredentialIds":["cred-usd"]}`)

	// Missing token -> 401; wrong scope -> 403.
	if unauth := env.do(http.MethodGet, "/api/v1/embed/summary", nil, nil); unauth.Code != http.StatusUnauthorized {
		t.Fatalf("anon embed summary with requireToken = %d", unauth.Code)
	}
	if unauthPage := env.do(http.MethodGet, "/embed", nil, nil); unauthPage.Code != http.StatusUnauthorized {
		t.Fatalf("anon embed page with requireToken = %d", unauthPage.Code)
	}
	if wrongScope := bearerRequest(t, env, http.MethodGet, "/api/v1/embed/summary", readOnlyToken); wrongScope.Code != http.StatusForbidden {
		t.Fatalf("read token on embed summary = %d", wrongScope.Code)
	}

	// Restricted embed token only sees allowlisted credential.
	allowedSummary := bearerRequest(t, env, http.MethodGet, "/api/v1/embed/summary", embedToken)
	if allowedSummary.Code != http.StatusOK {
		t.Fatalf("embed token summary = %d, body = %s", allowedSummary.Code, allowedSummary.Body.String())
	}
	var sum PublicSummary
	if err := json.Unmarshal(allowedSummary.Body.Bytes(), &sum); err != nil {
		t.Fatalf("decode summary: %v", err)
	}
	if len(sum.Accounts) != 1 || sum.Accounts[0].ID != "cred-usd" {
		t.Fatalf("allowlist accounts = %+v", sum.Accounts)
	}

	// Browser embed flow: the shell accepts ?token= without echoing the token,
	// then the SPA fetches the summary with Authorization: Bearer (so the token
	// is not placed in a second URL or Referer).
	shell := env.do(http.MethodGet, "/embed?token="+embedToken+"&theme=fjord", nil, nil)
	if shell.Code != http.StatusOK {
		t.Fatalf("embed shell with token = %d, body = %s", shell.Code, shell.Body.String())
	}
	if !strings.Contains(shell.Body.String(), "__MYTOKEN_EMBED__") {
		t.Fatalf("embed shell missing injected config: %s", shell.Body.String())
	}
	if strings.Contains(shell.Body.String(), embedToken) {
		t.Fatalf("embed shell must not echo the raw token: %s", shell.Body.String())
	}
	bearerSummary := bearerRequest(t, env, http.MethodGet, "/api/v1/embed/summary?theme=fjord", embedToken)
	if bearerSummary.Code != http.StatusOK {
		t.Fatalf("embed summary with Authorization Bearer = %d, body = %s", bearerSummary.Code, bearerSummary.Body.String())
	}
	if !strings.Contains(bearerSummary.Body.String(), "cred-usd") {
		t.Fatalf("embed summary missing cred-usd: %s", bearerSummary.Body.String())
	}

	// Query token works on badge SVG, formats "$12.34" cleanly, sets private no-store, and enforces allowlist.
	usdBadge := env.do(http.MethodGet, "/badge/cred-usd.svg?token="+embedToken, nil, nil)
	if usdBadge.Code != http.StatusOK {
		t.Fatalf("allowed usd badge = %d, body = %s", usdBadge.Code, usdBadge.Body.String())
	}
	if cc := usdBadge.Header().Get("Cache-Control"); cc != "private, no-store" {
		t.Fatalf("authenticated badge Cache-Control = %q, want private, no-store", cc)
	}
	if !strings.Contains(usdBadge.Body.String(), "$12.34") || strings.Contains(usdBadge.Body.String(), "$ 12.34") {
		t.Fatalf("USD badge formatting = %s", usdBadge.Body.String())
	}
	if deniedBadge := env.do(http.MethodGet, "/badge/cred-other.svg?token="+embedToken, nil, nil); deniedBadge.Code != http.StatusForbidden {
		t.Fatalf("disallowed cred-other badge = %d, want 403", deniedBadge.Code)
	}
	if deniedMissing := env.do(http.MethodGet, "/badge/missing-cred.svg?token="+embedToken, nil, nil); deniedMissing.Code != http.StatusForbidden {
		t.Fatalf("disallowed missing cred badge = %d, want 403 before existence probe", deniedMissing.Code)
	}
}
