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
	if err := env.store.CreateCredential(context.Background(), &credential); err != nil {
		t.Fatalf("create credential %s: %v", id, err)
	}
	if err := env.store.UpsertLatestSnapshot(context.Background(), model.Snapshot{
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
	env := newTestEnv(t)
	seedPublicAccount(t, env, "cred-percent", "GLM 主号", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))

	recorder := env.do(http.MethodGet,
		"/embed?theme=fjord&mode=dark&density=compact&cols=3&transparent=true&hideBalance=true&ids=cred-percent", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed page = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	headers := recorder.Header()
	if got := headers.Get("Content-Security-Policy"); !strings.Contains(got, "frame-ancestors *") {
		t.Fatalf("CSP = %q", got)
	}
	if got := headers.Get("X-Frame-Options"); got != "ALLOWALL" {
		t.Fatalf("X-Frame-Options = %q", got)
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

func TestEmbedSummaryFiltersAccountsAndHidesBalances(t *testing.T) {
	env := newTestEnv(t)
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
	if err := env.store.CreateShareLink(context.Background(), &storage.ShareLink{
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
	env := newTestEnv(t)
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
	if err := env.store.CreateCredential(context.Background(), &credential); err != nil {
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
	})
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

	cookie := env.setupAdmin()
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
