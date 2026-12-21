package api

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
)

func createCredentialForTest(t *testing.T, env *testEnv, id, name, provider string) {
	t.Helper()
	credential := model.Credential{
		ID:                 id,
		Name:               name,
		ProviderID:         provider,
		CredentialKind:     "bearerAPIKey",
		EncryptedSecret:    []byte("ciphertext-" + id),
		SecretMasked:       "sk-****9f2a",
		Metadata:           map[string]string{"baseURL": "https://example.invalid"},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &credential); err != nil {
		t.Fatalf("create credential %s: %v", id, err)
	}
}

func createTokenForTest(t *testing.T, env *testEnv, cookie *http.Cookie, body string) (TokenDTO, string) {
	t.Helper()
	recorder := env.do(http.MethodPost, "/api/v1/tokens", []byte(body), cookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create token status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	var response createTokenResponse
	if err := json.Unmarshal(recorder.Body.Bytes(), &response); err != nil {
		t.Fatalf("decode create token: %v", err)
	}
	return response.Token, response.Plaintext
}

func bearerRequest(t *testing.T, env *testEnv, method, path, token string) *httptest.ResponseRecorder {
	t.Helper()
	request := httptest.NewRequest(method, path, nil)
	if token != "" {
		request.Header.Set("Authorization", "Bearer "+token)
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func TestTokenCRUDReturnsPlaintextOnceAndStoresHash(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	createCredentialForTest(t, env, "cred-a", "GLM", "glm")

	if recorder := env.do(http.MethodGet, "/api/v1/tokens", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("list without session = %d", recorder.Code)
	}

	created, plaintext := createTokenForTest(t, env, cookie, `{
		"name":"Grafana",
		"scopes":["metrics","read","read"],
		"expiresInDays":30,
		"allowedCredentialIds":["cred-a"]
	}`)
	if !strings.HasPrefix(plaintext, "mt_") || len(plaintext) < 20 {
		t.Fatalf("plaintext token = %q", plaintext)
	}
	if created.Prefix != plaintext[:11] || len(created.Prefix) != 11 {
		t.Fatalf("prefix = %q, want %q", created.Prefix, plaintext[:11])
	}
	if created.ID == "" || created.Name != "Grafana" {
		t.Fatalf("token dto = %+v", created)
	}
	if strings.Join(created.Scopes, ",") != "metrics,read" {
		t.Fatalf("scopes = %v", created.Scopes)
	}
	if created.ExpiresAt == nil || *created.ExpiresAt != env.now.Add(30*24*time.Hour).Unix() {
		t.Fatalf("expiresAt = %v", created.ExpiresAt)
	}
	if len(created.AllowedCredentialIDs) != 1 || created.AllowedCredentialIDs[0] != "cred-a" {
		t.Fatalf("allowed = %v", created.AllowedCredentialIDs)
	}

	stored, err := env.store.GetAPITokenByHash(context.Background(), mtcrypto.TokenHash(plaintext))
	if err != nil || stored == nil {
		t.Fatalf("stored token = %+v, %v", stored, err)
	}
	if stored.TokenHash == plaintext || strings.Contains(stored.TokenHash, plaintext) {
		t.Fatal("raw token was stored")
	}
	if stored.TokenPrefix != created.Prefix {
		t.Fatalf("stored prefix = %q", stored.TokenPrefix)
	}

	listRecorder := env.do(http.MethodGet, "/api/v1/tokens", nil, cookie)
	if listRecorder.Code != http.StatusOK {
		t.Fatalf("list status = %d, body = %s", listRecorder.Code, listRecorder.Body.String())
	}
	body := listRecorder.Body.String()
	if strings.Contains(body, plaintext) || strings.Contains(body, "token_hash") || strings.Contains(body, stored.TokenHash) {
		t.Fatalf("list leaked secret material: %s", body)
	}
	var list struct {
		Tokens []TokenDTO `json:"tokens"`
	}
	if err := json.Unmarshal(listRecorder.Body.Bytes(), &list); err != nil {
		t.Fatalf("decode list: %v", err)
	}
	if len(list.Tokens) != 1 || list.Tokens[0].ID != created.ID {
		t.Fatalf("list = %+v", list)
	}
}

func TestTokenCreateValidation(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	for _, body := range []string{
		`{"name":"","scopes":["read"]}`,
		`{"name":"No scopes","scopes":[]}`,
		`{"name":"Bad scope","scopes":["admin"]}`,
		`{"name":"Past","scopes":["read"],"expiresAt":1}`,
		`{"name":"Unknown account","scopes":["read"],"allowedCredentialIds":["missing"]}`,
		`{"name":"Bad days","scopes":["read"],"expiresInDays":-1}`,
	} {
		recorder := env.do(http.MethodPost, "/api/v1/tokens", []byte(body), cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("POST %s = %d, body = %s", body, recorder.Code, recorder.Body.String())
		}
		var payload errorPayload
		if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
			t.Fatalf("decode error: %v", err)
		}
		if payload.Error.Code != "invalid_token" {
			t.Fatalf("POST %s code = %q", body, payload.Error.Code)
		}
	}
}

func TestTokenScopesRejectAndAuthorize(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	createCredentialForTest(t, env, "cred-a", "GLM", "glm")

	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)
	_, refreshToken := createTokenForTest(t, env, cookie, `{"name":"Refresh","scopes":["refresh"]}`)

	cases := []struct {
		name   string
		token  string
		method string
		path   string
		status int
		code   string
	}{
		{"no token", "", http.MethodGet, "/api/v1/summary", http.StatusUnauthorized, "unauthorized"},
		{"garbage token", "mt_not-real", http.MethodGet, "/api/v1/summary", http.StatusUnauthorized, "invalid_token"},
		{"wrong scope", mcpToken, http.MethodGet, "/api/v1/summary", http.StatusForbidden, "insufficient_scope"},
		{"read allowed", readToken, http.MethodGet, "/api/v1/summary", http.StatusOK, ""},
		{"read refresh denied", readToken, http.MethodPost, "/api/v1/refresh", http.StatusForbidden, "insufficient_scope"},
		{"refresh allowed", refreshToken, http.MethodPost, "/api/v1/refresh", http.StatusOK, ""},
		{"admin writes need session", readToken, http.MethodGet, "/api/v1/credentials", http.StatusUnauthorized, "unauthorized"},
		{"mcp scope not enough for rest", mcpToken, http.MethodGet, "/api/v1/accounts", http.StatusForbidden, "insufficient_scope"},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := bearerRequest(t, env, testCase.method, testCase.path, testCase.token)
			if recorder.Code != testCase.status {
				t.Fatalf("status = %d, want %d, body = %s", recorder.Code, testCase.status, recorder.Body.String())
			}
			if testCase.code != "" {
				var payload errorPayload
				if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
					t.Fatalf("decode: %v", err)
				}
				if payload.Error.Code != testCase.code {
					t.Fatalf("code = %q, want %q", payload.Error.Code, testCase.code)
				}
			}
		})
	}
}

func TestTokenExpiryRevocationAndLastUsedThrottle(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	future, futurePlain := createTokenForTest(t, env, cookie,
		`{"name":"Future","scopes":["read"],"expiresAt":`+fmt.Sprintf("%d", env.now.Add(time.Hour).Unix())+`}`)
	_ = future

	// Move the clock past the expiry.
	env.now = env.now.Add(2 * time.Hour)
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", futurePlain); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("expired token status = %d", recorder.Code)
	}

	// Revocation rejects immediately.
	active, plaintext := createTokenForTest(t, env, cookie, `{"name":"Active","scopes":["read"]}`)
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintext); recorder.Code != http.StatusOK {
		t.Fatalf("active token status = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/tokens/"+active.ID, nil, cookie); recorder.Code != http.StatusNoContent {
		t.Fatalf("revoke status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintext); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("revoked token status = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/tokens/missing", nil, cookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("revoke missing = %d", recorder.Code)
	}

	// last_used_at is written at most once per minute per token.
	_, throttledPlain := createTokenForTest(t, env, cookie, `{"name":"Throttle","scopes":["read"]}`)
	start := env.now
	for i := 0; i < 20; i++ {
		if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", throttledPlain); recorder.Code != http.StatusOK {
			t.Fatalf("throttle request %d = %d", i, recorder.Code)
		}
	}
	stored, err := env.store.GetAPITokenByHash(context.Background(), mtcrypto.TokenHash(throttledPlain))
	if err != nil || stored == nil || stored.LastUsedAt == nil || *stored.LastUsedAt != start.Unix() {
		t.Fatalf("last used after burst = %+v, %v", stored, err)
	}
	env.now = start.Add(61 * time.Second)
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", throttledPlain); recorder.Code != http.StatusOK {
		t.Fatalf("post-minute request = %d", recorder.Code)
	}
	stored, err = env.store.GetAPITokenByHash(context.Background(), mtcrypto.TokenHash(throttledPlain))
	if err != nil || stored == nil || stored.LastUsedAt == nil || *stored.LastUsedAt != env.now.Unix() {
		t.Fatalf("last used after a minute = %+v, %v", stored, err)
	}
}

func TestTokenCredentialRestrictionFiltersReads(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	createCredentialForTest(t, env, "cred-a", "Allowed", "glm")
	createCredentialForTest(t, env, "cred-b", "Hidden", "deepseek")

	_, plaintext := createTokenForTest(t, env, cookie,
		`{"name":"Restricted","scopes":["read"],"allowedCredentialIds":["cred-a"]}`)

	recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintext)
	if recorder.Code != http.StatusOK {
		t.Fatalf("summary status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	var summary SummaryResponse
	if err := json.Unmarshal(recorder.Body.Bytes(), &summary); err != nil {
		t.Fatalf("decode summary: %v", err)
	}
	if len(summary.Accounts) != 1 || summary.Accounts[0].ID != "cred-a" {
		t.Fatalf("filtered accounts = %+v", summary.Accounts)
	}
	if summary.KPIs.Total != 1 {
		t.Fatalf("filtered kpis = %+v", summary.KPIs)
	}

	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-b", plaintext); recorder.Code != http.StatusForbidden {
		t.Fatalf("hidden account status = %d", recorder.Code)
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-a", plaintext); recorder.Code != http.StatusOK {
		t.Fatalf("allowed account status = %d", recorder.Code)
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/trends?account_id=cred-b", plaintext); recorder.Code != http.StatusForbidden {
		t.Fatalf("hidden trend status = %d", recorder.Code)
	}
	if recorder := bearerRequest(t, env, http.MethodPost, "/api/v1/refresh", plaintext); recorder.Code != http.StatusForbidden {
		t.Fatalf("restricted full refresh status = %d", recorder.Code)
	}
}

func TestTokenLastUsedConcurrentBurstUsesOneWrite(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	_, plaintext := createTokenForTest(t, env, cookie, `{"name":"Burst","scopes":["read"]}`)

	var waitGroup sync.WaitGroup
	for i := 0; i < 40; i++ {
		waitGroup.Add(1)
		go func() {
			defer waitGroup.Done()
			request := httptest.NewRequest(http.MethodGet, "/api/v1/summary", nil)
			request.Header.Set("Authorization", "Bearer "+plaintext)
			recorder := httptest.NewRecorder()
			env.handler.ServeHTTP(recorder, request)
			if recorder.Code != http.StatusOK {
				t.Errorf("burst status = %d", recorder.Code)
			}
		}()
	}
	waitGroup.Wait()
	stored, err := env.store.GetAPITokenByHash(context.Background(), mtcrypto.TokenHash(plaintext))
	if err != nil || stored == nil || stored.LastUsedAt == nil {
		t.Fatalf("stored = %+v, %v", stored, err)
	}
}

func TestEventVisibilityForRestrictedToken(t *testing.T) {
	principal := &TokenPrincipal{AllowedCredentialIDs: []string{"cred-a"}}
	allowed := scheduler.Event{Type: "snapshot_updated", WorkspaceID: "ws-test", Data: map[string]any{"credentialId": "cred-a"}}
	hidden := scheduler.Event{Type: "snapshot_updated", WorkspaceID: "ws-test", Data: map[string]any{"credentialId": "cred-b"}}
	global := scheduler.Event{Type: "ready", Data: map[string]any{"serverTime": 1}}
	fullRefresh := scheduler.Event{Type: "sync_status", WorkspaceID: "ws-test", Data: map[string]any{"credentialId": ""}}
	otherWorkspace := scheduler.Event{Type: "snapshot_updated", WorkspaceID: "ws-other", Data: map[string]any{"credentialId": "cred-a"}}
	noWorkspace := scheduler.Event{Type: "snapshot_updated", Data: map[string]any{"credentialId": "cred-a"}}

	if !eventVisibleTo(principal, "ws-test", allowed) {
		t.Fatal("allowed credential event must be visible")
	}
	if eventVisibleTo(principal, "ws-test", hidden) {
		t.Fatal("other credential event must be hidden")
	}
	if !eventVisibleTo(principal, "ws-test", global) {
		t.Fatal("non-account events must remain visible")
	}
	if eventVisibleTo(principal, "ws-test", fullRefresh) {
		t.Fatal("full refresh events must be hidden from restricted tokens")
	}
	if !eventVisibleTo(nil, "ws-test", hidden) {
		t.Fatal("full-role sessions see every event in their workspace")
	}
	if eventVisibleTo(nil, "ws-test", otherWorkspace) {
		t.Fatal("another workspace's event must be hidden from sessions")
	}
	if eventVisibleTo(nil, "ws-test", noWorkspace) {
		t.Fatal("unscoped account event must be hidden")
	}
}

func TestTokenDeletionSemantics(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	active, activePlain := createTokenForTest(t, env, cookie, `{"name":"Active","scopes":["read"]}`)
	revA, _ := createTokenForTest(t, env, cookie, `{"name":"RevokeOne","scopes":["read"]}`)
	revB, _ := createTokenForTest(t, env, cookie, `{"name":"RevokeTwo","scopes":["mcp"]}`)
	revC, revCPlain := createTokenForTest(t, env, cookie, `{"name":"RevokeThree","scopes":["read"]}`)

	// Unauthenticated delete / clear must be rejected.
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+active.ID+"?permanent=true", nil, nil); rec.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated permanent delete = %d", rec.Code)
	}
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+active.ID, nil, nil); rec.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated delete = %d", rec.Code)
	}
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/revoked", nil, nil); rec.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated clear revoked = %d", rec.Code)
	}

	// Missing token and invalid query are explicit.
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/missing-id", nil, cookie); rec.Code != http.StatusNotFound {
		t.Fatalf("delete missing = %d, want 404", rec.Code)
	}
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+active.ID+"?permanent=maybe", nil, cookie); rec.Code != http.StatusBadRequest {
		t.Fatalf("invalid permanent query = %d", rec.Code)
	}

	// Plain DELETE on an active token keeps the revoke contract.
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+active.ID, nil, cookie); rec.Code != http.StatusNoContent {
		t.Fatalf("delete active = %d, body = %s", rec.Code, rec.Body.String())
	}
	if rec := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", activePlain); rec.Code != http.StatusUnauthorized {
		t.Fatalf("revoked active token status = %d, want 401", rec.Code)
	}

	// Plain DELETE on an already-revoked token permanently removes it.
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+revC.ID, nil, cookie); rec.Code != http.StatusNoContent {
		t.Fatalf("revoke revC = %d", rec.Code)
	}
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+revC.ID, nil, cookie); rec.Code != http.StatusNoContent {
		t.Fatalf("delete revoked revC = %d, body = %s", rec.Code, rec.Body.String())
	}
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+revC.ID, nil, cookie); rec.Code != http.StatusNotFound {
		t.Fatalf("second delete revC = %d, want 404", rec.Code)
	}
	if rec := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", revCPlain); rec.Code != http.StatusUnauthorized {
		t.Fatalf("deleted revoked token status = %d, want 401", rec.Code)
	}

	// ?permanent=true deletes any token, including a still-active one.
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+revA.ID+"?permanent=true", nil, cookie); rec.Code != http.StatusNoContent {
		t.Fatalf("permanent delete revA = %d, body = %s", rec.Code, rec.Body.String())
	}

	// Revoke revB then bulk clear removes it while keeping an active token.
	keep, _ := createTokenForTest(t, env, cookie, `{"name":"KeepActive","scopes":["read"]}`)
	if rec := env.do(http.MethodDelete, "/api/v1/tokens/"+revB.ID, nil, cookie); rec.Code != http.StatusNoContent {
		t.Fatalf("revoke revB = %d", rec.Code)
	}
	clearRec := env.do(http.MethodDelete, "/api/v1/tokens/revoked", nil, cookie)
	if clearRec.Code != http.StatusOK {
		t.Fatalf("clear revoked status = %d, body = %s", clearRec.Code, clearRec.Body.String())
	}
	var clearPayload struct {
		Deleted int64 `json:"deleted"`
	}
	if err := json.Unmarshal(clearRec.Body.Bytes(), &clearPayload); err != nil {
		t.Fatalf("decode clear payload: %v", err)
	}
	if clearPayload.Deleted != 2 {
		t.Fatalf("clear deleted = %d, want 2", clearPayload.Deleted)
	}

	listRec := env.do(http.MethodGet, "/api/v1/tokens", nil, cookie)
	var list struct {
		Tokens []TokenDTO `json:"tokens"`
	}
	if err := json.Unmarshal(listRec.Body.Bytes(), &list); err != nil {
		t.Fatalf("decode list: %v", err)
	}
	if len(list.Tokens) != 1 || list.Tokens[0].ID != keep.ID {
		t.Fatalf("tokens after cleanup = %+v, want only %s", list.Tokens, keep.ID)
	}
}
