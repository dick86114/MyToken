package api

import (
	"bytes"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"testing/fstest"
	"time"

	"golang.org/x/crypto/bcrypt"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/providers"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
	"github.com/mytoken/server/internal/web"
)

type countingTransport struct {
	base  http.RoundTripper
	count atomic.Int32
}

func (t *countingTransport) RoundTrip(request *http.Request) (*http.Response, error) {
	t.count.Add(1)
	return t.base.RoundTrip(request)
}

func (t *countingTransport) Count() int { return int(t.count.Load()) }

type engineTestEnv struct {
	t        *testing.T
	handler  http.Handler
	store    *storage.Store
	cipher   *mtcrypto.Cipher
	registry *model.Registry
	hub      *scheduler.Hub
	engine   *scheduler.Engine
	cookie   *http.Cookie
}

func newEngineTestEnv(t *testing.T, upstream *httptest.Server, transport *countingTransport) *engineTestEnv {
	t.Helper()
	ctx := context.Background()
	store, err := storage.Open(ctx, filepath.Join(t.TempDir(), "api-engine.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	key := bytes.Repeat([]byte{0x55}, 32)
	cipher, err := mtcrypto.NewCipher(key)
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	auth, err := NewAuth(store, key, "", WithBcryptCost(bcrypt.MinCost))
	if err != nil {
		t.Fatalf("NewAuth: %v", err)
	}
	registry := model.NewRegistry()
	client := &http.Client{Transport: transport}
	provider := providers.NewDeepSeek(providers.Dependencies{
		HTTPClient:           client,
		BaseURL:              upstream.URL,
		AllowPrivateUpstream: true,
	})
	if err := registry.Register(provider); err != nil {
		t.Fatalf("Register: %v", err)
	}
	hub := scheduler.NewHub()
	engine, err := scheduler.New(scheduler.Options{
		Store:        store,
		Registry:     registry,
		Hub:          hub,
		Decrypt:      cipher.DecryptString,
		Workers:      4,
		Cooldown:     30 * time.Second,
		Jitter:       func(interval time.Duration) time.Duration { return interval },
		PollInterval: time.Hour,
	})
	if err != nil {
		t.Fatalf("scheduler.New: %v", err)
	}
	if err := engine.Start(ctx); err != nil {
		t.Fatalf("engine.Start: %v", err)
	}
	t.Cleanup(func() { _ = engine.Stop(context.Background()) })

	transferService := transfer.NewService(store, cipher)
	server, err := New(Deps{
		Store:     store,
		Cipher:    cipher,
		Auth:      auth,
		Registry:  registry,
		Scheduler: engine,
		Hub:       hub,
		Transfer:  transferService,
		Static: web.New(fstest.MapFS{
			"index.html": &fstest.MapFile{Data: []byte("<html>my-token-app</html>")},
		}),
	})
	if err != nil {
		t.Fatalf("api.New: %v", err)
	}
	env := &engineTestEnv{
		t:        t,
		handler:  server.Router(),
		store:    store,
		cipher:   cipher,
		registry: registry,
		hub:      hub,
		engine:   engine,
	}
	setup := env.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), nil)
	if setup.Code != http.StatusOK {
		t.Fatalf("setup = %d, body = %s", setup.Code, setup.Body.String())
	}
	env.cookie = sessionCookieFrom(t, setup)
	return env
}

func (e *engineTestEnv) do(method, path string, body []byte, cookie *http.Cookie) *httptest.ResponseRecorder {
	e.t.Helper()
	var reader *bytes.Reader
	if body != nil {
		reader = bytes.NewReader(body)
	} else {
		reader = bytes.NewReader(nil)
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

func (e *engineTestEnv) waitIdle() {
	e.t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := e.engine.WaitIdle(ctx); err != nil {
		e.t.Fatalf("WaitIdle: %v", err)
	}
}

func deepSeekUpstream() *httptest.Server {
	return httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/user/balance":
			_, _ = w.Write([]byte(`{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"88.50","granted_balance":"8.50","topped_up_balance":"80.00"}]}`))
		case "/models":
			_, _ = w.Write([]byte(`{"data":[{"id":"deepseek-chat"}]}`))
		default:
			http.Error(w, `{"error":"not found"}`, http.StatusNotFound)
		}
	}))
}

func TestReadPathsNeverReachUpstreamAndRefreshIsSingleFlighted(t *testing.T) {
	upstream := deepSeekUpstream()
	defer upstream.Close()
	transport := &countingTransport{base: upstream.Client().Transport}
	env := newEngineTestEnv(t, upstream, transport)

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"DeepSeek Integration",
		"providerId":"deepseek",
		"credentialKind":"apiKey",
		"secret":"sk-integration-secret-9f2a"
	}`), env.cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create = %d, body = %s", create.Code, create.Body.String())
	}
	credential := decodeResponse[CredentialDTO](t, create)
	// Creating an enabled credential enqueues an immediate background sync
	// without consuming the manual refresh cooldown.
	env.waitIdle()
	if count := transport.Count(); count != 2 {
		t.Fatalf("initial immediate fetch made %d upstream requests, want 2 (balance + models)", count)
	}

	// Read endpoints must serve SQLite only, even when a credential exists.
	for index := 0; index < 100; index++ {
		if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie); recorder.Code != http.StatusOK {
			t.Fatalf("summary = %d", recorder.Code)
		}
		if recorder := env.do(http.MethodGet, "/api/v1/accounts", nil, env.cookie); recorder.Code != http.StatusOK {
			t.Fatalf("accounts = %d", recorder.Code)
		}
		if recorder := env.do(http.MethodGet, "/api/v1/accounts/"+credential.ID, nil, env.cookie); recorder.Code != http.StatusOK {
			t.Fatalf("account = %d", recorder.Code)
		}
	}
	if count := transport.Count(); count != 2 {
		t.Fatalf("read paths reached upstream %d total times, want 2 (initial fetch only)", count)
	}

	refresh := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh",
		[]byte(`{"credentialId":"`+credential.ID+`"}`), env.cookie))
	if !refresh.Accepted {
		t.Fatalf("refresh = %+v", refresh)
	}
	env.waitIdle()
	if count := transport.Count(); count != 4 {
		t.Fatalf("refresh made %d total upstream requests, want 4", count)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie))
	if len(summary.Accounts) != 1 {
		t.Fatalf("summary accounts = %d", len(summary.Accounts))
	}
	account := summary.Accounts[0]
	if account.PlanName != "API 余额" || account.HealthStatus == "" || len(account.Metrics) != 4 {
		t.Fatalf("summary account = %+v", account)
	}

	for index := 0; index < 100; index++ {
		_ = env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie)
	}
	if count := transport.Count(); count != 4 {
		t.Fatalf("read paths after refresh reached upstream: %d", count)
	}

	blocked := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh",
		[]byte(`{"credentialId":"`+credential.ID+`"}`), env.cookie))
	if blocked.Accepted || blocked.Reason != "cooldown_active" || blocked.CooldownRemainingSeconds <= 0 {
		t.Fatalf("cooldown refresh = %+v", blocked)
	}
	if count := transport.Count(); count != 4 {
		t.Fatalf("cooldown refresh pierced to upstream: %d", count)
	}
}

func TestEmptyDatabaseRefreshDoesNotContactUpstream(t *testing.T) {
	upstream := deepSeekUpstream()
	defer upstream.Close()
	transport := &countingTransport{base: upstream.Client().Transport}
	env := newEngineTestEnv(t, upstream, transport)

	empty := decodeResponse[scheduler.RefreshResult](t, env.do(http.MethodPost, "/api/v1/refresh", nil, env.cookie))
	if !empty.Accepted {
		t.Fatalf("empty refresh = %+v", empty)
	}
	env.waitIdle()
	if count := transport.Count(); count != 0 {
		t.Fatalf("empty refresh contacted upstream %d times", count)
	}
	if summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie)); len(summary.Accounts) != 0 {
		t.Fatalf("empty summary = %+v", summary)
	}
}

func TestCredentialTestUsesRealAdapterAndMasksUpstreamErrors(t *testing.T) {
	var sawAuthorization atomic.Bool
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.Header.Get("Authorization"), "Bearer sk-integration-secret-9f2a") {
			sawAuthorization.Store(true)
		}
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/user/balance":
			_, _ = w.Write([]byte(`{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"5.00","granted_balance":"0","topped_up_balance":"5.00"}]}`))
		case "/models":
			_, _ = w.Write([]byte(`{"data":[]}`))
		default:
			http.Error(w, `{"error":"not found"}`, http.StatusNotFound)
		}
	}))
	defer upstream.Close()
	transport := &countingTransport{base: upstream.Client().Transport}
	env := newEngineTestEnv(t, upstream, transport)

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"DeepSeek Test",
		"providerId":"deepseek",
		"credentialKind":"apiKey",
		"secret":"sk-integration-secret-9f2a"
	}`), env.cookie)
	credential := decodeResponse[CredentialDTO](t, create)
	recorder := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("test = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if strings.Contains(recorder.Body.String(), "sk-integration-secret-9f2a") {
		t.Fatalf("test response leaked the secret: %s", recorder.Body.String())
	}
	result := decodeResponse[map[string]any](t, recorder)
	if result["status"] != "ok" {
		t.Fatalf("test result = %v", result)
	}
	if !sawAuthorization.Load() {
		t.Fatal("adapter did not send the stored secret")
	}
	snapshot := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie))
	if snapshot.Accounts[0].PlanName != "API 余额" {
		t.Fatalf("test snapshot was not persisted: %+v", snapshot.Accounts[0])
	}

	unauthorizedUpstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusUnauthorized)
		// Deliberately echo the credential to prove messages are sanitized.
		_, _ = fmt.Fprintf(w, `{"error":{"message":"bad key %s"}}`, "sk-integration-secret-9f2a")
	}))
	defer unauthorizedUpstream.Close()
	unauthorizedTransport := &countingTransport{base: unauthorizedUpstream.Client().Transport}
	env = newEngineTestEnv(t, unauthorizedUpstream, unauthorizedTransport)
	create = env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"DeepSeek Bad",
		"providerId":"deepseek",
		"credentialKind":"apiKey",
		"secret":"sk-integration-secret-9f2a"
	}`), env.cookie)
	credential = decodeResponse[CredentialDTO](t, create)
	recorder = env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, env.cookie)
	if strings.Contains(recorder.Body.String(), "sk-integration-secret-9f2a") {
		t.Fatalf("unauthorized response leaked the secret: %s", recorder.Body.String())
	}
	payload := decodeResponse[map[string]any](t, recorder)
	if payload["status"] != "unauthorized" {
		t.Fatalf("unauthorized status = %v", payload["status"])
	}
	stored := decodeResponse[CredentialDTO](t, env.do(http.MethodGet, "/api/v1/credentials/"+credential.ID, nil, env.cookie))
	if !stored.AutoPaused {
		t.Fatalf("credential was not paused: %+v", stored)
	}
}
