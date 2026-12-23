package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"testing/fstest"
	"time"

	"github.com/google/uuid"
	"golang.org/x/crypto/bcrypt"

	"github.com/mytoken/server/internal/alerts"
	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
	"github.com/mytoken/server/internal/web"
)

const testPassword = "correct-horse"

type testEnv struct {
	t           *testing.T
	store       *storage.Store
	cipher      *mtcrypto.Cipher
	auth        *Auth
	registry    *model.Registry
	hub         *scheduler.Hub
	sched       *scheduler.NoopScheduler
	transfer    *transfer.Service
	alertEngine *alerts.Engine
	handler     http.Handler
	now         time.Time
	cookie      *http.Cookie
	workspaceID string
	userID      string
}

// ws returns the active session workspace, or the legacy default workspace
// before any admin setup ran (anonymous public-route tests).
func (e *testEnv) ws() string {
	if e.workspaceID != "" {
		return e.workspaceID
	}
	return storage.DefaultWorkspaceID
}

func (e *testEnv) captureWorkspace(recorder *httptest.ResponseRecorder) {
	e.t.Helper()
	var session sessionResponse
	if err := json.Unmarshal(recorder.Body.Bytes(), &session); err != nil {
		return
	}
	if session.Workspace != nil {
		e.workspaceID = session.Workspace.ID
	}
	if session.User != nil {
		e.userID = session.User.ID
	}
}

func newTestEnv(t *testing.T) *testEnv {
	t.Helper()
	return newTestEnvWithOptions(t, false, false)
}

func newTestEnvWithMetrics(t *testing.T, metricsEnabled, metricsPublic bool) *testEnv {
	t.Helper()
	return newTestEnvWithOptions(t, metricsEnabled, metricsPublic)
}

func newTestEnvWithOptions(t *testing.T, metricsEnabled, metricsPublic bool, configure ...func(*Deps)) *testEnv {
	t.Helper()
	ctx := context.Background()
	store, err := storage.Open(ctx, filepath.Join(t.TempDir(), "api-test.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	key := bytes.Repeat([]byte{0x44}, 32)
	cipher, err := mtcrypto.NewCipher(key)
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	env := &testEnv{
		t:        t,
		store:    store,
		cipher:   cipher,
		registry: model.NewRegistry(),
		hub:      scheduler.NewHub(),
		now:      time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC),
	}
	auth, err := NewAuth(store, key, "", WithBcryptCost(bcrypt.MinCost), WithClock(func() time.Time { return env.now }))
	if err != nil {
		t.Fatalf("NewAuth: %v", err)
	}
	env.auth = auth
	env.sched = scheduler.NewNoop(env.hub, 30*time.Second)
	env.sched.SetClock(func() time.Time { return env.now })
	env.transfer = transfer.NewService(store, cipher)
	analyticsService, err := analytics.New(analytics.Options{Store: store})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}
	alertCipher, err := mtcrypto.NewCipherWithInfo(key, mtcrypto.AlertConfigKeyInfo)
	if err != nil {
		t.Fatalf("NewCipherWithInfo: %v", err)
	}
	alertEngine, err := alerts.New(alerts.Options{
		Store:     store,
		Cipher:    alertCipher,
		Publisher: env.hub,
		ETA:       analyticsService,
		Now:       func() time.Time { return env.now },
		Location:  time.UTC,
	})
	if err != nil {
		t.Fatalf("alerts.New: %v", err)
	}
	env.alertEngine = alertEngine
	deps := Deps{
		Store:     store,
		Cipher:    cipher,
		Auth:      auth,
		Registry:  env.registry,
		Scheduler: env.sched,
		Hub:       env.hub,
		Transfer:  env.transfer,
		Alerts:    env.alertEngine,
		Static: web.New(fstest.MapFS{
			"index.html": &fstest.MapFile{Data: []byte("<html><head><title>MyToken</title></head><body>my-token-app<div id=\"root\"></div></body></html>")},
		}),
		StartedAt: env.now,
		Now:       func() time.Time { return env.now },
		// Test transfer fixtures bind loopback stub servers; production keeps
		// the default (loopback denied) and tests that need it override this.
		LANAllowLoopback: true,
		MetricsEnabled:   metricsEnabled,
		MetricsPublic:    metricsPublic,
	}
	for _, apply := range configure {
		apply(&deps)
	}
	server, err := New(deps)
	if err != nil {
		t.Fatalf("api.New: %v", err)
	}
	env.handler = server.Router()
	return env
}

func (e *testEnv) do(method, path string, body []byte, cookie *http.Cookie) *httptest.ResponseRecorder {
	e.t.Helper()
	var reader io.Reader
	if body != nil {
		reader = bytes.NewReader(body)
	}
	request := httptest.NewRequest(method, path, reader)
	if body != nil {
		request.Header.Set("Content-Type", "application/json")
	}
	if cookie != nil {
		request.AddCookie(cookie)
	}
	recorder := httptest.NewRecorder()
	e.handler.ServeHTTP(recorder, request)
	return recorder
}

func (e *testEnv) setupAdmin() *http.Cookie {
	e.t.Helper()
	recorder := e.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), nil)
	if recorder.Code != http.StatusOK {
		e.t.Fatalf("setup status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	e.cookie = sessionCookieFrom(e.t, recorder)
	e.captureWorkspace(recorder)
	return e.cookie
}

func sessionCookieFrom(t *testing.T, recorder *httptest.ResponseRecorder) *http.Cookie {
	t.Helper()
	for _, cookie := range recorder.Result().Cookies() {
		if cookie.Name == sessionCookieName {
			return cookie
		}
	}
	t.Fatalf("session cookie missing; Set-Cookie = %q", recorder.Header().Get("Set-Cookie"))
	return nil
}

func decodeResponse[T any](t *testing.T, recorder *httptest.ResponseRecorder) T {
	t.Helper()
	var value T
	if err := json.Unmarshal(recorder.Body.Bytes(), &value); err != nil {
		t.Fatalf("decode response %q: %v", recorder.Body.String(), err)
	}
	return value
}

type errorPayload struct {
	Error struct {
		Code    string `json:"code"`
		Message string `json:"message"`
	} `json:"error"`
}

type fakeProvider struct {
	id       string
	calls    atomic.Int32
	mu       sync.Mutex
	err      error
	snapshot model.Snapshot
	secret   string
}

func (p *fakeProvider) ID() string { return p.id }

func (p *fakeProvider) setError(err error) {
	p.mu.Lock()
	p.err = err
	p.mu.Unlock()
}

func (p *fakeProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	p.calls.Add(1)
	p.mu.Lock()
	defer p.mu.Unlock()
	p.secret = secret
	if p.err != nil {
		return model.Snapshot{}, p.err
	}
	snapshot := p.snapshot
	snapshot.CredentialID = credential.ID
	if snapshot.FetchedAt == 0 {
		snapshot.FetchedAt = time.Now().Unix()
	}
	return snapshot, nil
}

func TestHealthzIsPublic(t *testing.T) {
	env := newTestEnv(t)
	recorder := env.do(http.MethodGet, "/healthz", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("healthz status = %d", recorder.Code)
	}
	if contentType := recorder.Header().Get("Content-Type"); !strings.Contains(contentType, "application/json") {
		t.Fatalf("content type = %q", contentType)
	}
	health := decodeResponse[HealthResponse](t, recorder)
	if health.Status != "ok" || health.DB != "wal" || health.UptimeSec < 0 {
		t.Fatalf("health = %+v", health)
	}
}

func TestSetupSessionAndLogout(t *testing.T) {
	env := newTestEnv(t)

	session := decodeResponse[sessionResponse](t, env.do(http.MethodGet, "/api/auth/session", nil, nil))
	if session.Authenticated || !session.NeedsSetup {
		t.Fatalf("pre-setup session = %+v", session)
	}
	login := env.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"whatever"}`), nil)
	if login.Code != http.StatusConflict {
		t.Fatalf("login before setup = %d", login.Code)
	}

	cookie := env.setupAdmin()
	setCookie := env.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"another-password"}`), nil)
	if setCookie.Code != http.StatusConflict {
		t.Fatalf("second setup = %d", setCookie.Code)
	}
	header := cookie.String()
	if !strings.Contains(header, "HttpOnly") || !strings.Contains(header, "SameSite=Lax") || !strings.Contains(header, "Path=/") {
		t.Fatalf("session cookie flags: %s", header)
	}
	if cookie.Value == "" || strings.Contains(cookie.Value, testPassword) {
		t.Fatalf("suspicious cookie value %q", cookie.Value)
	}

	session = decodeResponse[sessionResponse](t, env.do(http.MethodGet, "/api/auth/session", nil, cookie))
	if !session.Authenticated || session.NeedsSetup {
		t.Fatalf("authenticated session = %+v", session)
	}
	unauthorized := env.do(http.MethodGet, "/api/v1/summary", nil, nil)
	if unauthorized.Code != http.StatusUnauthorized {
		t.Fatalf("summary without cookie = %d", unauthorized.Code)
	}
	authorized := env.do(http.MethodGet, "/api/v1/summary", nil, cookie)
	if authorized.Code != http.StatusOK {
		t.Fatalf("summary with cookie = %d", authorized.Code)
	}

	logout := env.do(http.MethodPost, "/api/auth/logout", nil, cookie)
	if logout.Code != http.StatusOK || !strings.Contains(logout.Header().Get("Set-Cookie"), "Max-Age=0") {
		t.Fatalf("logout = %d, cookie = %q", logout.Code, logout.Header().Get("Set-Cookie"))
	}
}

func TestVersionExposedOnSessionAndSummary(t *testing.T) {
	defaultEnv := newTestEnv(t)
	preSetup := decodeResponse[sessionResponse](t, defaultEnv.do(http.MethodGet, "/api/auth/session", nil, nil))
	if preSetup.Version != "dev" {
		t.Fatalf("pre-setup version = %q, want %q", preSetup.Version, "dev")
	}
	defaultCookie := defaultEnv.setupAdmin()
	defaultSummary := decodeResponse[SummaryResponse](t, defaultEnv.do(http.MethodGet, "/api/v1/summary", nil, defaultCookie))
	if defaultSummary.Version != "dev" {
		t.Fatalf("default summary version = %q, want %q", defaultSummary.Version, "dev")
	}

	releaseEnv := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.Version = "0.0.4"
	})
	releasePre := decodeResponse[sessionResponse](t, releaseEnv.do(http.MethodGet, "/api/auth/session", nil, nil))
	if releasePre.Version != "0.0.4" {
		t.Fatalf("release session version = %q, want %q", releasePre.Version, "0.0.4")
	}
	releaseCookie := releaseEnv.setupAdmin()
	loginRec := releaseEnv.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"`+testPassword+`"}`), nil)
	if loginRec.Code != http.StatusOK {
		t.Fatalf("login = %d, body = %s", loginRec.Code, loginRec.Body.String())
	}
	loginSession := decodeResponse[sessionResponse](t, loginRec)
	if loginSession.Version != "0.0.4" {
		t.Fatalf("login version = %q, want %q", loginSession.Version, "0.0.4")
	}
	releaseSummary := decodeResponse[SummaryResponse](t, releaseEnv.do(http.MethodGet, "/api/v1/summary", nil, releaseCookie))
	if releaseSummary.Version != "0.0.4" {
		t.Fatalf("release summary version = %q, want %q", releaseSummary.Version, "0.0.4")
	}
}

func TestLoginLockoutAfterFiveFailures(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()

	for attempt := 1; attempt <= 5; attempt++ {
		recorder := env.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"wrong-password"}`), nil)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d status = %d", attempt, recorder.Code)
		}
	}
	locked := env.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"`+testPassword+`"}`), nil)
	if locked.Code != http.StatusTooManyRequests {
		t.Fatalf("locked status = %d, body = %s", locked.Code, locked.Body.String())
	}
	if retryAfter := locked.Header().Get("Retry-After"); retryAfter == "" {
		t.Fatal("Retry-After header missing")
	}
	payload := decodeResponse[errorPayload](t, locked)
	if payload.Error.Code != "locked" {
		t.Fatalf("error code = %q", payload.Error.Code)
	}

	env.now = env.now.Add(5*time.Minute + time.Second)
	recovered := env.do(http.MethodPost, "/api/auth/login", []byte(`{"password":"`+testPassword+`"}`), nil)
	if recovered.Code != http.StatusOK {
		t.Fatalf("post-lockout login = %d, body = %s", recovered.Code, recovered.Body.String())
	}
}

func TestRefreshCooldownAndZeroUpstream(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	provider := &fakeProvider{id: "deepseek"}
	if err := env.registry.Register(provider); err != nil {
		t.Fatalf("Register: %v", err)
	}

	first := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh", nil, cookie))
	if !first.Accepted || first.Reason != "accepted" {
		t.Fatalf("first refresh = %+v", first)
	}
	second := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh", nil, cookie))
	if second.Accepted || second.Reason != "cooldown_active" || second.CooldownRemainingSeconds <= 0 {
		t.Fatalf("second refresh = %+v", second)
	}
	if provider.calls.Load() != 0 {
		t.Fatalf("refresh contacted the upstream %d times", provider.calls.Load())
	}

	env.now = env.now.Add(31 * time.Second)
	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"DeepSeek 测试",
		"providerId":"deepseek",
		"credentialKind":"apiKey",
		"secret":"sk-fakefakefakefake9f2a"
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create credential = %d, body = %s", create.Code, create.Body.String())
	}
	credential := decodeResponse[CredentialDTO](t, create)
	third := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh",
		[]byte(`{"credentialId":"`+credential.ID+`"}`), cookie))
	if !third.Accepted {
		t.Fatalf("credential refresh = %+v", third)
	}
	if provider.calls.Load() != 0 {
		t.Fatalf("manual refresh reached upstream: %d", provider.calls.Load())
	}

	percent := 42.0
	provider.mu.Lock()
	provider.snapshot = model.Snapshot{
		HealthStatus:  model.HealthNormal,
		Kind:          model.KindPeriodic,
		PlanName:      "Test Plan",
		StatusText:    "active",
		BillingMode:   "subscription",
		AllowedModels: []string{"model-a"},
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
		}},
	}
	provider.mu.Unlock()

	testRecorder := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	if testRecorder.Code != http.StatusOK {
		t.Fatalf("test credential = %d, body = %s", testRecorder.Code, testRecorder.Body.String())
	}
	var testResult struct {
		Status   string         `json:"status"`
		Snapshot model.Snapshot `json:"snapshot"`
	}
	if err := json.Unmarshal(testRecorder.Body.Bytes(), &testResult); err != nil {
		t.Fatalf("decode test result: %v", err)
	}
	if testResult.Status != "ok" || len(testResult.Snapshot.Metrics) != 1 {
		t.Fatalf("test result = %+v", testResult)
	}
	if provider.calls.Load() != 1 || provider.secret != "sk-fakefakefakefake9f2a" {
		t.Fatalf("provider calls/secret = %d/%q", provider.calls.Load(), provider.secret)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 1 {
		t.Fatalf("summary accounts = %d", len(summary.Accounts))
	}
	account := summary.Accounts[0]
	if account.HealthStatus != model.HealthNormal || account.PlanName != "Test Plan" || len(account.Metrics) != 1 {
		t.Fatalf("summary account = %+v", account)
	}
	if summary.KPIs.Total != 1 || summary.KPIs.Enabled != 1 || summary.RefreshedAt == 0 {
		t.Fatalf("summary kpis = %+v refreshedAt=%d", summary.KPIs, summary.RefreshedAt)
	}
}

func TestCredentialCRUDAndNotConfigured(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"GLM 测试",
		"providerId":"glm",
		"credentialKind":"apiKey",
		"secret":"sk-fakefakefakefake9f2a",
		"metadata":{"baseURL":"https://glm.example.invalid"}
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create = %d, body = %s", create.Code, create.Body.String())
	}
	if strings.Contains(create.Body.String(), "sk-fakefakefakefake9f2a") {
		t.Fatal("create response leaked the plaintext secret")
	}
	credential := decodeResponse[CredentialDTO](t, create)
	if credential.MaskedSecret != "sk-****9f2a" || credential.KeySuffix != "9f2a" || !credential.Enabled {
		t.Fatalf("credential DTO = %+v", credential)
	}

	list := decodeResponse[struct {
		Credentials []CredentialDTO `json:"credentials"`
	}](t, env.do(http.MethodGet, "/api/v1/credentials", nil, cookie))
	if len(list.Credentials) != 1 {
		t.Fatalf("list = %d", len(list.Credentials))
	}

	notConfigured := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	if notConfigured.Code != http.StatusOK {
		t.Fatalf("test = %d", notConfigured.Code)
	}
	result := decodeResponse[map[string]any](t, notConfigured)
	if result["status"] != "not_configured" || result["providerId"] != "glm" {
		t.Fatalf("test result = %v", result)
	}

	update := env.do(http.MethodPut, "/api/v1/credentials/"+credential.ID,
		[]byte(`{"name":"GLM 改名","enabled":false}`), cookie)
	if update.Code != http.StatusOK {
		t.Fatalf("update = %d, body = %s", update.Code, update.Body.String())
	}
	updated := decodeResponse[CredentialDTO](t, update)
	if updated.Name != "GLM 改名" || updated.Enabled || updated.MaskedSecret != "sk-****9f2a" {
		t.Fatalf("updated = %+v", updated)
	}
	if rejected := env.do(http.MethodPut, "/api/v1/credentials/"+credential.ID,
		[]byte(`{"metadata":{"evil":"x"}}`), cookie); rejected.Code != http.StatusBadRequest {
		t.Fatalf("unknown metadata accepted: %d", rejected.Code)
	}
	if rejected := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Bad Routin","providerId":"routin","credentialKind":"bearerAPIKey","secret":"sk-not-plan"
	}`), cookie); rejected.Code != http.StatusBadRequest {
		t.Fatalf("invalid routin secret accepted: %d", rejected.Code)
	}

	if deleted := env.do(http.MethodDelete, "/api/v1/credentials/"+credential.ID, nil, cookie); deleted.Code != http.StatusNoContent {
		t.Fatalf("delete = %d", deleted.Code)
	}
	if missing := env.do(http.MethodGet, "/api/v1/credentials/"+credential.ID, nil, cookie); missing.Code != http.StatusNotFound {
		t.Fatalf("get deleted = %d", missing.Code)
	}
}

func TestCredentialTestScrubsErrorsAndPausesOnUnauthorized(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	provider := &fakeProvider{id: "glm"}
	if err := env.registry.Register(provider); err != nil {
		t.Fatalf("Register: %v", err)
	}
	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"GLM 测试","providerId":"glm","credentialKind":"apiKey","secret":"sk-fakefakefakefake9f2a"
	}`), cookie)
	credential := decodeResponse[CredentialDTO](t, create)

	provider.setError(fmt.Errorf("upstream rejected sk-leaksecret9999"))
	recorder := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("test = %d", recorder.Code)
	}
	if strings.Contains(recorder.Body.String(), "sk-leaksecret9999") {
		t.Fatalf("provider error leaked a secret: %s", recorder.Body.String())
	}
	result := decodeResponse[map[string]any](t, recorder)
	if result["status"] != "error" {
		t.Fatalf("status = %v", result["status"])
	}

	provider.setError(model.Unauthorized("credential rejected"))
	recorder = env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	result = decodeResponse[map[string]any](t, recorder)
	if result["status"] != "unauthorized" {
		t.Fatalf("unauthorized status = %v", result["status"])
	}
	stored := decodeResponse[CredentialDTO](t, env.do(http.MethodGet, "/api/v1/credentials/"+credential.ID, nil, cookie))
	if !stored.AutoPaused || stored.PauseReason == "" {
		t.Fatalf("credential was not auto-paused: %+v", stored)
	}

	provider.setError(nil)
	verified := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	result = decodeResponse[map[string]any](t, verified)
	if result["status"] != "ok" {
		t.Fatalf("successful verification = %v", result)
	}
	stored = decodeResponse[CredentialDTO](t, env.do(http.MethodGet, "/api/v1/credentials/"+credential.ID, nil, cookie))
	if stored.AutoPaused || stored.PauseReason != "" {
		t.Fatalf("successful verification did not resume the credential: %+v", stored)
	}
}

func TestSummaryEmptyDatabase(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	recorder := env.do(http.MethodGet, "/api/v1/summary", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("summary = %d", recorder.Code)
	}
	var raw map[string]json.RawMessage
	if err := json.Unmarshal(recorder.Body.Bytes(), &raw); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if len(raw) != 5 {
		t.Fatalf("top-level keys = %v", raw)
	}
	if string(raw["accounts"]) != "[]" {
		t.Fatalf("accounts = %s", raw["accounts"])
	}
	summary := decodeResponse[SummaryResponse](t, recorder)
	if summary.Version != "dev" {
		t.Fatalf("version = %q, want dev", summary.Version)
	}
	if len(summary.Accounts) != 0 {
		t.Fatalf("accounts = %d", len(summary.Accounts))
	}
	if summary.KPIs.Total != 0 || summary.KPIs.Enabled != 0 || summary.KPIs.Warning != 0 ||
		summary.KPIs.Critical != 0 || summary.KPIs.Stale != 0 || summary.RefreshedAt != 0 {
		t.Fatalf("kpis = %+v refreshedAt = %d", summary.KPIs, summary.RefreshedAt)
	}
	if summary.KPIs.NextRefreshAt != nil {
		t.Fatalf("nextRefreshAt = %v, want null", *summary.KPIs.NextRefreshAt)
	}
	if summary.KPIs.CacheHitRate == nil || *summary.KPIs.CacheHitRate != 1 {
		t.Fatalf("cacheHitRate = %v, want 1 after the first read", summary.KPIs.CacheHitRate)
	}
	if summary.Settings != (SummarySettings{Theme: "default", Appearance: "system", Density: "full", BackgroundMaterial: "solid"}) {
		t.Fatalf("settings = %+v", summary.Settings)
	}
}

func TestSummaryWithoutSnapshotUsesStale(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"No snapshot","providerId":"glm","credentialKind":"apiKey","secret":"sk-fakefakefakefake9f2a"
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create = %d", create.Code)
	}
	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 1 {
		t.Fatalf("accounts = %d", len(summary.Accounts))
	}
	account := summary.Accounts[0]
	if account.HealthStatus != model.HealthStale || account.FetchedAt != 0 || account.Metrics == nil || len(account.Metrics) != 0 {
		t.Fatalf("stale account = %+v", account)
	}
	if summary.KPIs.Stale != 1 {
		t.Fatalf("stale KPI = %d", summary.KPIs.Stale)
	}
}

func TestAPITokenScopes(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	rawToken := "mt_readtoken1234567890"
	if _, err := env.store.DB().Exec(
		`INSERT INTO api_tokens (id, workspace_id, name, token_prefix, token_hash, scopes_json, is_revoked, created_at)
		 VALUES (?, ?, ?, ?, ?, ?, 0, ?)`,
		uuid.NewString(), env.ws(), "test", "mt_read", mtcrypto.TokenHash(rawToken), `["read"]`, time.Now().Unix(),
	); err != nil {
		t.Fatalf("insert token: %v", err)
	}
	request := httptest.NewRequest(http.MethodGet, "/api/v1/summary", nil)
	request.Header.Set("Authorization", "Bearer "+rawToken)
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if recorder.Code != http.StatusOK {
		t.Fatalf("read token summary = %d, body = %s", recorder.Code, recorder.Body.String())
	}

	request = httptest.NewRequest(http.MethodPost, "/api/v1/credentials", strings.NewReader(`{"name":"x"}`))
	request.Header.Set("Authorization", "Bearer "+rawToken)
	recorder = httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("read token mutation = %d", recorder.Code)
	}

	request = httptest.NewRequest(http.MethodPost, "/api/v1/refresh", nil)
	request.Header.Set("Authorization", "Bearer "+rawToken)
	recorder = httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	// A valid token without the refresh scope is authenticated but forbidden.
	if recorder.Code != http.StatusForbidden {
		t.Fatalf("read token refresh = %d", recorder.Code)
	}
}

func TestBackupImportDryRunApplyAndExport(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	fixture, err := os.ReadFile(filepath.Join("..", "transfer", "testdata", "configuration-backup-v1.fixture.json"))
	if err != nil {
		t.Fatalf("read fixture: %v", err)
	}

	dryRun := env.do(http.MethodPost, "/api/v1/backup/import?dryRun=true&mode=merge", fixture, cookie)
	if dryRun.Code != http.StatusOK {
		t.Fatalf("dry run = %d, body = %s", dryRun.Code, dryRun.Body.String())
	}
	preview := decodeResponse[transfer.ImportPreview](t, dryRun)
	if !preview.DryRun || len(preview.Added) != 2 || len(preview.Updated) != 0 {
		t.Fatalf("preview = %+v", preview)
	}
	if credentials, _ := env.store.ListCredentials(context.Background(), env.ws()); len(credentials) != 0 {
		t.Fatalf("dry run wrote %d credentials", len(credentials))
	}

	apply := env.do(http.MethodPost, "/api/v1/backup/import?mode=merge", fixture, cookie)
	if apply.Code != http.StatusOK {
		t.Fatalf("apply = %d, body = %s", apply.Code, apply.Body.String())
	}
	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 2 || summary.Settings.Theme != "fjord" || summary.Settings.Density != "compact" {
		t.Fatalf("summary after import = %+v", summary)
	}

	export := env.do(http.MethodGet, "/api/v1/backup/export?mode=full", nil, cookie)
	if export.Code != http.StatusOK {
		t.Fatalf("export = %d, body = %s", export.Code, export.Body.String())
	}
	if contentType := export.Header().Get("Content-Type"); !strings.Contains(contentType, "application/json") {
		t.Fatalf("export content type = %q", contentType)
	}
	if disposition := export.Header().Get("Content-Disposition"); !strings.Contains(disposition, "attachment") {
		t.Fatalf("export disposition = %q", disposition)
	}
	var document struct {
		SchemaVersion int            `json:"schemaVersion"`
		Settings      map[string]any `json:"settings"`
		Credentials   []struct {
			ID     string `json:"id"`
			Secret string `json:"secret"`
		} `json:"credentials"`
	}
	if err := json.Unmarshal(export.Body.Bytes(), &document); err != nil {
		t.Fatalf("decode export: %v", err)
	}
	if document.SchemaVersion != 1 || len(document.Credentials) != 2 {
		t.Fatalf("export document = %+v", document)
	}
	secrets := map[string]string{}
	for _, credential := range document.Credentials {
		secrets[credential.ID] = credential.Secret
	}
	if secrets["A1B2C3D4-1111-4000-8000-000000000001"] != "sk-fakefakefakefake9f2a" {
		t.Fatalf("export secrets = %v", secrets)
	}

	masked := env.do(http.MethodGet, "/api/v1/backup/export?mode=masked", nil, cookie)
	if masked.Code != http.StatusOK {
		t.Fatalf("masked export = %d", masked.Code)
	}
	if strings.Contains(masked.Body.String(), "sk-fakefakefakefake9f2a") {
		t.Fatal("masked export leaked a secret")
	}

	badSchema := env.do(http.MethodPost, "/api/v1/backup/import", []byte(`{"schemaVersion":2,"settings":{},"credentials":[]}`), cookie)
	if badSchema.Code != http.StatusBadRequest {
		t.Fatalf("bad schema = %d", badSchema.Code)
	}
	if payload := decodeResponse[errorPayload](t, badSchema); payload.Error.Code != "unsupported_schema" {
		t.Fatalf("bad schema code = %q", payload.Error.Code)
	}
	if unauthorized := env.do(http.MethodGet, "/api/v1/backup/export", nil, nil); unauthorized.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated export = %d", unauthorized.Code)
	}
}

func TestStaticSPAFallbackAndReservedAPI(t *testing.T) {
	env := newTestEnv(t)
	recorder := env.do(http.MethodGet, "/dashboard", nil, nil)
	if recorder.Code != http.StatusOK || !strings.Contains(recorder.Body.String(), "my-token-app") {
		t.Fatalf("SPA fallback = %d, %q", recorder.Code, recorder.Body.String())
	}
	recorder = env.do(http.MethodGet, "/api/v1/does-not-exist", nil, nil)
	if recorder.Code != http.StatusNotFound {
		t.Fatalf("unknown api = %d", recorder.Code)
	}
	recorder = env.do(http.MethodPost, "/", nil, nil)
	if recorder.Code != http.StatusMethodNotAllowed && recorder.Code != http.StatusOK {
		t.Fatalf("static POST = %d", recorder.Code)
	}
}

func TestEventsStreamSendsReadyEvent(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	request := httptest.NewRequest(http.MethodGet, "/api/v1/events", nil).WithContext(ctx)
	request.AddCookie(cookie)
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if contentType := recorder.Header().Get("Content-Type"); !strings.Contains(contentType, "text/event-stream") {
		t.Fatalf("SSE content type = %q", contentType)
	}
	body := recorder.Body.String()
	if !strings.Contains(body, "retry: 3000") || !strings.Contains(body, "event: ready") {
		t.Fatalf("SSE body = %q", body)
	}
	var ready struct {
		Type string `json:"type"`
		At   int64  `json:"at"`
	}
	for _, line := range strings.Split(body, "\n") {
		if strings.HasPrefix(line, "data: ") {
			if err := json.Unmarshal([]byte(strings.TrimPrefix(line, "data: ")), &ready); err != nil {
				t.Fatalf("decode ready event %q: %v", line, err)
			}
		}
	}
	if ready.Type != "ready" || ready.At == 0 {
		t.Fatalf("ready event = %+v", ready)
	}
}

func TestCookieSecureModesAndGlobalNoSniff(t *testing.T) {
	// Default cookieSecure = "auto": HTTP leaves Secure false, X-Forwarded-Proto: https sets Secure true.
	autoEnv := newTestEnv(t)
	setupHTTP := autoEnv.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), nil)
	if got := setupHTTP.Header().Get("X-Content-Type-Options"); got != "nosniff" {
		t.Fatalf("API X-Content-Type-Options = %q, want nosniff", got)
	}
	if c := sessionCookieFrom(t, setupHTTP); c.Secure {
		t.Fatal("auto mode over plain HTTP set Secure=true")
	}
	loginReq := httptest.NewRequest(http.MethodPost, "/api/auth/login", strings.NewReader(`{"password":"`+testPassword+`"}`))
	loginReq.Header.Set("Content-Type", "application/json")
	loginReq.Header.Set("X-Forwarded-Proto", "https")
	loginHTTPS := httptest.NewRecorder()
	autoEnv.handler.ServeHTTP(loginHTTPS, loginReq)
	if loginHTTPS.Code != http.StatusOK {
		t.Fatalf("HTTPS forwarded login = %d", loginHTTPS.Code)
	}
	if c := sessionCookieFrom(t, loginHTTPS); !c.Secure {
		t.Fatal("auto mode with X-Forwarded-Proto=https did not set Secure=true")
	}

	// Explicit CookieSecure = "true" forces Secure=true even on plain HTTP.
	alwaysEnv := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.CookieSecure = "true"
	})
	setupAlways := alwaysEnv.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), nil)
	if c := sessionCookieFrom(t, setupAlways); !c.Secure {
		t.Fatal("cookieSecure=true did not set Secure=true on HTTP")
	}

	// Explicit CookieSecure = "false" forces Secure=false even with X-Forwarded-Proto=https.
	neverEnv := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.CookieSecure = "false"
	})
	_ = neverEnv.setupAdmin()
	neverReq := httptest.NewRequest(http.MethodPost, "/api/auth/login", strings.NewReader(`{"password":"`+testPassword+`"}`))
	neverReq.Header.Set("Content-Type", "application/json")
	neverReq.Header.Set("X-Forwarded-Proto", "https")
	neverResp := httptest.NewRecorder()
	neverEnv.handler.ServeHTTP(neverResp, neverReq)
	if c := sessionCookieFrom(t, neverResp); c.Secure {
		t.Fatal("cookieSecure=false unexpectedly set Secure=true")
	}
}

func TestReorderCredentialsValidationAndPersistence(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	create := func(name string) CredentialDTO {
		body := fmt.Sprintf(`{"name":%q,"providerId":"glm","credentialKind":"apiKey","secret":"sk-fakefakefakefake9f2a"}`, name)
		resp := env.do(http.MethodPost, "/api/v1/credentials", []byte(body), cookie)
		if resp.Code != http.StatusCreated {
			t.Fatalf("create %s = %d", name, resp.Code)
		}
		return decodeResponse[CredentialDTO](t, resp)
	}
	a := create("First")
	b := create("Second")
	c := create("Third")

	for _, bad := range []string{
		fmt.Sprintf(`{"ids":[%q,%q]}`, b.ID, a.ID),
		fmt.Sprintf(`{"ids":[%q,%q,%q]}`, a.ID, a.ID, c.ID),
		fmt.Sprintf(`{"ids":[%q,%q,"non-existent"]}`, a.ID, b.ID),
	} {
		resp := env.do(http.MethodPut, "/api/v1/credentials/reorder", []byte(bad), cookie)
		if resp.Code != http.StatusBadRequest {
			t.Fatalf("bad reorder %s = %d, body = %s", bad, resp.Code, resp.Body.String())
		}
	}

	okResp := env.do(http.MethodPut, "/api/v1/credentials/reorder",
		[]byte(fmt.Sprintf(`{"ids":[%q,%q,%q]}`, c.ID, a.ID, b.ID)), cookie)
	if okResp.Code != http.StatusOK {
		t.Fatalf("reorder = %d, body = %s", okResp.Code, okResp.Body.String())
	}
	var list struct {
		Credentials []CredentialDTO `json:"credentials"`
	}
	if err := json.Unmarshal(okResp.Body.Bytes(), &list); err != nil {
		t.Fatalf("decode reorder response: %v", err)
	}
	if len(list.Credentials) != 3 || list.Credentials[0].ID != c.ID || list.Credentials[1].ID != a.ID || list.Credentials[2].ID != b.ID {
		t.Fatalf("reordered credentials = %+v", list.Credentials)
	}
}

func TestAccountDetailUptimeEventsAndSummaryBackoffFields(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	resp := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Backoff Key","providerId":"glm","credentialKind":"apiKey","secret":"sk-secret-value-9f2a"
	}`), cookie)
	if resp.Code != http.StatusCreated {
		t.Fatalf("create = %d", resp.Code)
	}
	cred := decodeResponse[CredentialDTO](t, resp)

	futureCooldown := env.now.Add(5 * time.Minute).Unix()
	if err := env.store.SetCredentialPaused(ctx, env.ws(), cred.ID, true, "HTTP 401 unauthorized bearer sk-secret-value-9f2a", env.now.Unix()); err != nil {
		t.Fatalf("SetCredentialPaused: %v", err)
	}
	if err := env.store.SetCredentialCooldown(ctx, env.ws(), cred.ID, futureCooldown, 2, env.now.Unix()); err != nil {
		t.Fatalf("SetCredentialCooldown: %v", err)
	}
	http429 := 429
	if _, err := env.store.AppendSyncAudit(ctx, env.ws(), storage.SyncAuditLog{
		CredentialID: cred.ID,
		TriggerType:  "scheduled",
		Status:       "ok",
		DurationMS:   40,
		CreatedAt:    env.now.Add(-2 * time.Hour).Unix(),
	}); err != nil {
		t.Fatalf("AppendSyncAudit ok: %v", err)
	}
	if _, err := env.store.AppendSyncAudit(ctx, env.ws(), storage.SyncAuditLog{
		CredentialID: cred.ID,
		TriggerType:  "scheduled",
		Status:       "rate_limited",
		HTTPStatus:   &http429,
		DurationMS:   80,
		CreatedAt:    env.now.Add(-1 * time.Hour).Unix(),
	}); err != nil {
		t.Fatalf("AppendSyncAudit 429: %v", err)
	}
	if _, err := env.store.InsertAlertHistory(ctx, env.ws(), &storage.AlertHistoryRecord{
		RuleID:                "rule-1",
		CredentialID:          cred.ID,
		MetricID:              "fiveHour",
		CycleKey:              "cycle-1",
		Severity:              "critical",
		Message:               "alert Bearer sk-topsecret123456 triggered",
		DeliveredChannelsJSON: `[]`,
		Status:                "sent",
		FiredAt:               env.now.Add(-30 * time.Minute).Unix(),
	}); err != nil {
		t.Fatalf("InsertAlertHistory: %v", err)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 1 {
		t.Fatalf("summary accounts = %d", len(summary.Accounts))
	}
	acct := summary.Accounts[0]
	if !acct.AutoPaused || acct.CooldownUntil == nil || *acct.CooldownUntil != futureCooldown {
		t.Fatalf("summary backoff/pause = %+v", acct)
	}
	if strings.Contains(acct.PauseReason, "sk-secret-value-9f2a") {
		t.Fatalf("pauseReason leaked secret: %q", acct.PauseReason)
	}

	detail := decodeResponse[AccountDetailResponse](t, env.do(http.MethodGet, "/api/v1/accounts/"+cred.ID, nil, cookie))
	if detail.Uptime24h == nil || *detail.Uptime24h != 0.5 {
		t.Fatalf("uptime24h = %v, want 0.5", detail.Uptime24h)
	}
	if len(detail.RecentEvents) != 2 {
		t.Fatalf("recentEvents = %+v", detail.RecentEvents)
	}
	if strings.Contains(detail.RecentEvents[0].Detail, "sk-topsecret123456") {
		t.Fatalf("recentEvent leaked token: %q", detail.RecentEvents[0].Detail)
	}
	// Expired cooldown must not be reported as an active cooldown.
	env.now = env.now.Add(10 * time.Minute)
	after := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if after.Accounts[0].CooldownUntil != nil {
		t.Fatalf("expired cooldown still returned: %v", *after.Accounts[0].CooldownUntil)
	}
}

func TestDiagnosticsExportAdminAndScrubbed(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	if unauth := env.do(http.MethodGet, "/api/v1/diagnostics/export", nil, nil); unauth.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated diagnostics export = %d", unauth.Code)
	}

	secret := "sk-live-supersecret-9f2a"
	encrypted, _ := env.cipher.EncryptString(secret)
	if err := env.store.CreateCredential(ctx, env.ws(), &model.Credential{
		ID:                 "cred-diag",
		Name:               "Diag Account",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    encrypted,
		SecretMasked:       "sk-****9f2a",
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	if err := env.store.UpsertLatestSnapshot(ctx, env.ws(), model.Snapshot{
		CredentialID: "cred-diag",
		HealthStatus: model.HealthAuthFailed,
		Kind:         model.KindPeriodic,
		LastError:    "upstream failed Authorization: Bearer my-bearer-secret-xyz?token=raw-query-tok",
		FetchedAt:    env.now.Unix(),
	}); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}
	if _, err := env.store.InsertAlertHistory(ctx, env.ws(), &storage.AlertHistoryRecord{
		RuleID:                "r1",
		CredentialID:          "cred-diag",
		MetricID:              "fiveHour",
		CycleKey:              "c1",
		Severity:              "warning",
		Message:               "webhook error https://hooks.example.com?api_key=leakme999",
		DeliveredChannelsJSON: `[]`,
		Status:                "failed",
		FiredAt:               env.now.Unix(),
	}); err != nil {
		t.Fatalf("InsertAlertHistory: %v", err)
	}

	resp := env.do(http.MethodGet, "/api/v1/diagnostics/export", nil, cookie)
	if resp.Code != http.StatusOK {
		t.Fatalf("diagnostics export = %d, body = %s", resp.Code, resp.Body.String())
	}
	if disp := resp.Header().Get("Content-Disposition"); !strings.Contains(disp, "attachment") || !strings.Contains(disp, "mytoken-diagnostics-") {
		t.Fatalf("Content-Disposition = %q", disp)
	}
	raw := resp.Body.String()
	for _, forbidden := range []string{secret, "my-bearer-secret-xyz", "raw-query-tok", "leakme999", "encryptedSecret"} {
		if strings.Contains(raw, forbidden) {
			t.Fatalf("diagnostics export leaked %q: %s", forbidden, raw)
		}
	}
	bundle := decodeResponse[DiagnosticsExport](t, resp)
	if bundle.Database.SchemaVersion != storage.SchemaVersion || len(bundle.Accounts) != 1 || len(bundle.RecentAlerts) != 1 {
		t.Fatalf("diagnostics bundle = %+v", bundle)
	}
}

func TestImmediateSyncEnqueuedOnCreateReenableAndImport(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	// Create disabled credential: no immediate sync queued.
	disabledResp := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Off","providerId":"glm","credentialKind":"apiKey","secret":"sk-secret-value-1111","enabled":false
	}`), cookie)
	if disabledResp.Code != http.StatusCreated {
		t.Fatalf("create disabled = %d", disabledResp.Code)
	}
	disabled := decodeResponse[CredentialDTO](t, disabledResp)
	if queued := env.sched.EnqueuedImmediate(); len(queued) != 0 {
		t.Fatalf("disabled credential queued immediate sync: %v", queued)
	}

	// Re-enabling queues immediate sync.
	enableResp := env.do(http.MethodPut, "/api/v1/credentials/"+disabled.ID, []byte(`{"enabled":true}`), cookie)
	if enableResp.Code != http.StatusOK {
		t.Fatalf("re-enable = %d, body = %s", enableResp.Code, enableResp.Body.String())
	}
	if queued := env.sched.EnqueuedImmediate(); len(queued) != 1 || queued[0] != disabled.ID {
		t.Fatalf("after re-enable EnqueuedImmediate = %v, want [%s]", queued, disabled.ID)
	}

	// Dry-run backup import must NOT queue; real apply import queues enabled IDs only.
	backupPayload := `{
		"schemaVersion":1,
		"exportedAt":"2026-12-01T10:00:00Z",
		"settings":{"refreshMinutes":5},
		"credentials":[
			{"id":"11111111-1111-4000-8000-000000000001","name":"Imported Active","secret":"sk-import-1111","sortOrder":0,"isEnabled":true,"providerID":"deepseek","credentialKind":"apiKey","metadata":{}},
			{"id":"22222222-2222-4000-8000-000000000002","name":"Imported Off","secret":"sk-import-2222","sortOrder":1,"isEnabled":false,"providerID":"glm","credentialKind":"apiKey","metadata":{}}
		]
	}`
	dryResp := env.do(http.MethodPost, "/api/v1/backup/import?dryRun=true&mode=merge", []byte(backupPayload), cookie)
	if dryResp.Code != http.StatusOK {
		t.Fatalf("dry-run import = %d, body = %s", dryResp.Code, dryResp.Body.String())
	}
	if queued := env.sched.EnqueuedImmediate(); len(queued) != 1 {
		t.Fatalf("dry-run queued unexpected sync: %v", queued)
	}
	applyResp := env.do(http.MethodPost, "/api/v1/backup/import?dryRun=false&mode=merge", []byte(backupPayload), cookie)
	if applyResp.Code != http.StatusOK {
		t.Fatalf("apply import = %d, body = %s", applyResp.Code, applyResp.Body.String())
	}
	if queued := env.sched.EnqueuedImmediate(); len(queued) != 2 || queued[1] != "11111111-1111-4000-8000-000000000001" {
		t.Fatalf("apply import EnqueuedImmediate = %v", queued)
	}
}
