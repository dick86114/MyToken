package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"testing/fstest"
	"time"

	"golang.org/x/crypto/bcrypt"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
	"github.com/mytoken/server/internal/web"
)

// TestThousandReadCallsNeverReachUpstream wires the real scheduler engine (not
// started, so no periodic collection) with a provider whose Fetch counter is
// the upstream-call oracle. 1000 concurrent REST + MCP reads must leave it at
// zero while serving every response from SQLite.
func TestThousandReadCallsNeverReachUpstream(t *testing.T) {
	ctx := context.Background()
	store, err := storage.Open(ctx, filepath.Join(t.TempDir(), "zero-upstream.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })

	key := bytes.Repeat([]byte{0x33}, 32)
	cipher, err := mtcrypto.NewCipher(key)
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	now := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	auth, err := NewAuth(store, key, "", WithBcryptCost(bcrypt.MinCost), WithClock(func() time.Time { return now }))
	if err != nil {
		t.Fatalf("NewAuth: %v", err)
	}

	provider := &fakeProvider{id: "glm"}
	registry := model.NewRegistry()
	if err := registry.Register(provider); err != nil {
		t.Fatalf("register provider: %v", err)
	}
	encrypted, err := cipher.EncryptString("sk-fakefakefakefake9f2a")
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	credential := model.Credential{
		ID:                 "cred-zero",
		Name:               "Zero",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    encrypted,
		SecretMasked:       "sk-****9f2a",
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          now.Unix(),
		UpdatedAt:          now.Unix(),
	}
	hub := scheduler.NewHub()
	engine, err := scheduler.New(scheduler.Options{
		Store:    store,
		Registry: registry,
		Hub:      hub,
		Decrypt:  cipher.DecryptString,
		Cooldown: 30 * time.Second,
		Now:      func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("scheduler.New: %v", err)
	}
	// Intentionally not Start()ed: any upstream call would come from a read path.

	server, err := New(Deps{
		Store:     store,
		Cipher:    cipher,
		Auth:      auth,
		Registry:  registry,
		Scheduler: engine,
		Hub:       hub,
		Transfer:  transfer.NewService(store, cipher),
		Static: web.New(fstest.MapFS{
			"index.html": &fstest.MapFile{Data: []byte("<html><head></head><body>my-token-app</body></html>")},
		}),
		StartedAt: now,
		Now:       func() time.Time { return now },
		EmbedPolicy: &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: true,
			FrameAncestors:   "'self'",
		},
	})
	if err != nil {
		t.Fatalf("api.New: %v", err)
	}
	handler := server.Router()

	call := func(method, path string, body []byte, bearer string) *httptest.ResponseRecorder {
		request := httptest.NewRequest(method, path, bytes.NewReader(body))
		if body != nil {
			request.Header.Set("Content-Type", "application/json")
		}
		if bearer != "" {
			request.Header.Set("Authorization", "Bearer "+bearer)
		}
		recorder := httptest.NewRecorder()
		handler.ServeHTTP(recorder, request)
		return recorder
	}

	// Admin setup issues the cookie used for token management.
	setup := call(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), "")
	if setup.Code != http.StatusOK {
		t.Fatalf("setup = %d, body = %s", setup.Code, setup.Body.String())
	}
	cookie := sessionCookieFrom(t, setup)
	var setupSession sessionResponse
	if err := json.Unmarshal(setup.Body.Bytes(), &setupSession); err != nil || setupSession.Workspace == nil {
		t.Fatalf("decode setup session: %v, body = %s", err, setup.Body.String())
	}
	if err := store.CreateCredential(ctx, setupSession.Workspace.ID, &credential); err != nil {
		t.Fatalf("create credential: %v", err)
	}

	createToken := func(scopes string) string {
		request := httptest.NewRequest(http.MethodPost, "/api/v1/tokens", strings.NewReader(
			`{"name":"load","scopes":`+scopes+`}`))
		request.Header.Set("Content-Type", "application/json")
		request.AddCookie(cookie)
		recorder := httptest.NewRecorder()
		handler.ServeHTTP(recorder, request)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("create token = %d, body = %s", recorder.Code, recorder.Body.String())
		}
		var response createTokenResponse
		if err := json.Unmarshal(recorder.Body.Bytes(), &response); err != nil {
			t.Fatalf("decode token: %v", err)
		}
		return response.Plaintext
	}
	readToken := createToken(`["read"]`)
	mcpToken := createToken(`["mcp"]`)

	initRequest := httptest.NewRequest(http.MethodPost, "/mcp", strings.NewReader(
		`{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}`))
	initRequest.Header.Set("Content-Type", "application/json")
	initRequest.Header.Set("Authorization", "Bearer "+mcpToken)
	initRecorder := httptest.NewRecorder()
	handler.ServeHTTP(initRecorder, initRequest)
	if initRecorder.Code != http.StatusOK {
		t.Fatalf("initialize = %d", initRecorder.Code)
	}
	sessionID := initRecorder.Header().Get("Mcp-Session-Id")

	const total = 1000
	const workers = 20
	var failures atomic.Int32
	var waitGroup sync.WaitGroup
	for worker := 0; worker < workers; worker++ {
		waitGroup.Add(1)
		go func(worker int) {
			defer waitGroup.Done()
			for index := 0; index < total/workers; index++ {
				var recorder *httptest.ResponseRecorder
				if (worker+index)%2 == 0 {
					recorder = call(http.MethodGet, "/api/v1/summary", nil, readToken)
				} else {
					request := httptest.NewRequest(http.MethodPost, "/mcp", strings.NewReader(
						`{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_usage_summary","arguments":{}}}`))
					request.Header.Set("Content-Type", "application/json")
					request.Header.Set("Authorization", "Bearer "+mcpToken)
					request.Header.Set("Mcp-Session-Id", sessionID)
					recorder = httptest.NewRecorder()
					handler.ServeHTTP(recorder, request)
				}
				if recorder.Code != http.StatusOK {
					failures.Add(1)
					t.Errorf("read %d/%d status = %d, body = %s", worker, index, recorder.Code, recorder.Body.String())
					return
				}
			}
		}(worker)
	}
	waitGroup.Wait()
	if failures.Load() != 0 {
		t.Fatalf("%d read calls failed", failures.Load())
	}
	if calls := provider.calls.Load(); calls != 0 {
		t.Fatalf("upstream provider calls = %d after %d reads, want 0", calls, total)
	}

	// Anonymous embed/share/badge reads must also stay on the cache path.
	shareRequest := httptest.NewRequest(http.MethodPost, "/api/v1/shares", strings.NewReader(
		`{"theme":"fjord","mode":"dark","hideBalance":true,"credentialIds":["cred-zero"]}`))
	shareRequest.Header.Set("Content-Type", "application/json")
	shareRequest.AddCookie(cookie)
	shareRecorder := httptest.NewRecorder()
	handler.ServeHTTP(shareRecorder, shareRequest)
	if shareRecorder.Code != http.StatusCreated {
		t.Fatalf("create share = %d, body = %s", shareRecorder.Code, shareRecorder.Body.String())
	}
	var shareResponse createShareResponse
	if err := json.Unmarshal(shareRecorder.Body.Bytes(), &shareResponse); err != nil {
		t.Fatalf("decode share: %v", err)
	}
	for index := 0; index < 25; index++ {
		for _, path := range []string{
			"/embed?hideBalance=true",
			"/api/v1/embed/summary?hideBalance=true",
			"/share/" + shareResponse.Token,
			"/api/v1/share/" + shareResponse.Token + "/summary",
			"/badge/cred-zero.svg?hideBalance=true",
			"/badge/summary.svg",
		} {
			if recorder := call(http.MethodGet, path, nil, ""); recorder.Code != http.StatusOK {
				t.Fatalf("anonymous read %s = %d, body = %s", path, recorder.Code, recorder.Body.String())
			}
		}
	}
	if calls := provider.calls.Load(); calls != 0 {
		t.Fatalf("upstream provider calls = %d after anonymous reads, want 0", calls)
	}

	hits, err := store.CacheHitTotalsBySource(ctx, utcDayStart(now))
	if err != nil {
		t.Fatalf("cache hit totals: %v", err)
	}
	if hits["rest"] != total/2 || hits["mcp"] != total/2 {
		t.Fatalf("cache hit totals = %+v, want rest=%d mcp=%d", hits, total/2, total/2)
	}
}
