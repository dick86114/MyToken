package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
)

type sseTestResponse struct {
	Status     int
	Header     http.Header
	FirstChunk string
}

func withMCPQueryTokenEnabled(t *testing.T) *testEnv {
	t.Helper()
	return newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.MCPQueryTokenEnabled = true
	})
}

func captureSlog(t *testing.T) *bytes.Buffer {
	t.Helper()
	original := slog.Default()
	var logs bytes.Buffer
	slog.SetDefault(slog.New(slog.NewTextHandler(&logs, &slog.HandlerOptions{Level: slog.LevelDebug})))
	t.Cleanup(func() { slog.SetDefault(original) })
	return &logs
}

func mcpTokenQueryPath(token string) string {
	return "/mcp?token=" + url.QueryEscape(token)
}

func doMCP(t *testing.T, env *testEnv, method, path, bearer, sessionID, body, accept string) *httptest.ResponseRecorder {
	t.Helper()
	var reader io.Reader
	if body != "" {
		reader = strings.NewReader(body)
	}
	request := httptest.NewRequest(method, path, reader)
	// Bound every recorder request so a regression that lets a GET /mcp request
	// reach the infinite SSE loop fails fast instead of hanging the suite.
	ctx, cancel := context.WithTimeout(request.Context(), 2*time.Second)
	defer cancel()
	request = request.WithContext(ctx)
	if body != "" {
		request.Header.Set("Content-Type", "application/json")
	}
	if accept != "" {
		request.Header.Set("Accept", accept)
	} else if method == http.MethodPost {
		request.Header.Set("Accept", "application/json")
	}
	if bearer != "" {
		request.Header.Set("Authorization", "Bearer "+bearer)
	}
	if sessionID != "" {
		request.Header.Set("Mcp-Session-Id", sessionID)
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func decodeErrorCode(t *testing.T, recorder *httptest.ResponseRecorder) string {
	t.Helper()
	var payload errorPayload
	if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
		t.Fatalf("decode error response %q: %v", recorder.Body.String(), err)
	}
	return payload.Error.Code
}

func assertMCPHeaders(t *testing.T, header http.Header, wantAuthChallenge bool) {
	t.Helper()
	if got := header.Get("Referrer-Policy"); got != "no-referrer" {
		t.Fatalf("Referrer-Policy = %q, want no-referrer", got)
	}
	if wantAuthChallenge {
		if got := header.Get("WWW-Authenticate"); got != "Bearer" {
			t.Fatalf("WWW-Authenticate = %q, want Bearer", got)
		}
	}
}

func initializeMCPQuery(t *testing.T, env *testEnv, token string) (string, *httptest.ResponseRecorder) {
	t.Helper()
	recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(token), "", "",
		`{"jsonrpc":"2.0","id":1,"method":"initialize",
		"params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}`, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("initialize via query status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	sessionID := recorder.Header().Get("Mcp-Session-Id")
	if sessionID == "" {
		t.Fatal("initialize via query did not return Mcp-Session-Id")
	}
	envelope := decodeRPC(t, recorder)
	var result struct {
		ProtocolVersion string `json:"protocolVersion"`
		ServerInfo      struct {
			Name string `json:"name"`
		} `json:"serverInfo"`
	}
	if err := json.Unmarshal(envelope.Result, &result); err != nil {
		t.Fatalf("decode initialize result: %v", err)
	}
	if result.ProtocolVersion != "2025-03-26" || result.ServerInfo.Name != "mytoken" {
		t.Fatalf("initialize result = %+v", result)
	}
	return sessionID, recorder
}

func fetchSSE(t *testing.T, env *testEnv, path, bearer, sessionID string) sseTestResponse {
	t.Helper()
	server := httptest.NewServer(env.handler)
	defer server.Close()

	request, err := http.NewRequest(http.MethodGet, server.URL+path, nil)
	if err != nil {
		t.Fatalf("new SSE request: %v", err)
	}
	if bearer != "" {
		request.Header.Set("Authorization", "Bearer "+bearer)
	}
	if sessionID != "" {
		request.Header.Set("Mcp-Session-Id", sessionID)
	}
	response, err := server.Client().Do(request)
	if err != nil {
		t.Fatalf("GET %s: %v", path, err)
	}
	defer response.Body.Close()

	result := sseTestResponse{Status: response.StatusCode, Header: response.Header.Clone()}
	buffer := make([]byte, 64)
	readDone := make(chan string, 1)
	go func() {
		n, _ := response.Body.Read(buffer)
		readDone <- string(buffer[:n])
	}()
	select {
	case first := <-readDone:
		result.FirstChunk = first
	case <-time.After(2 * time.Second):
		t.Fatal("no initial SSE chunk")
	}
	return result
}

func TestMCPQueryTokenDisabledByDefault(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)

	logs := captureSlog(t)
	ping := `{"jsonrpc":"2.0","id":1,"method":"ping"}`
	cases := []struct {
		name   string
		method string
		path   string
		bearer string
		body   string
	}{
		{"post query valid", http.MethodPost, mcpTokenQueryPath(mcpToken), "", ping},
		{"get query valid", http.MethodGet, mcpTokenQueryPath(mcpToken), "", ""},
		{"delete query valid", http.MethodDelete, mcpTokenQueryPath(mcpToken), "", ""},
		{"post query valid with valid bearer", http.MethodPost, mcpTokenQueryPath(mcpToken), mcpToken, ping},
		{"get query valid with valid bearer", http.MethodGet, mcpTokenQueryPath(mcpToken), mcpToken, ""},
		{"delete query valid with valid bearer", http.MethodDelete, mcpTokenQueryPath(mcpToken), mcpToken, ""},
		{"post query invalid with valid bearer", http.MethodPost, mcpTokenQueryPath("mt_invalid"), mcpToken, ping},
		{"post query empty", http.MethodPost, "/mcp?token=", "", ping},
		{"post query blank", http.MethodPost, "/mcp?token=%20%20", "", ping},
		{"post query among other params", http.MethodPost, "/mcp?a=1&token=" + url.QueryEscape(mcpToken), "", ping},
		{"post malformed query escape with valid bearer", http.MethodPost, "/mcp?token=%zz", mcpToken, ping},
		{"get malformed query escape with valid bearer", http.MethodGet, "/mcp?token=%zz", mcpToken, ""},
		{"delete malformed query escape with valid bearer", http.MethodDelete, "/mcp?token=%zz", mcpToken, ""},
		{"post semicolon query with valid bearer", http.MethodPost, "/mcp?token=a;b", mcpToken, ping},
		{"get semicolon query with valid bearer", http.MethodGet, "/mcp?token=a;b", mcpToken, ""},
		{"post uppercase Token with valid bearer", http.MethodPost, "/mcp?Token=" + url.QueryEscape(mcpToken), mcpToken, ping},
		{"get uppercase Token with valid bearer", http.MethodGet, "/mcp?Token=", mcpToken, ""},
		{"post bare token with valid bearer", http.MethodPost, "/mcp?token", mcpToken, ping},
		{"post multi value token with valid bearer", http.MethodPost, "/mcp?token=mt_invalid&token=" + url.QueryEscape(mcpToken), mcpToken, ping},
		{"post encoded token key with valid bearer", http.MethodPost, "/mcp?%74oken=" + url.QueryEscape(mcpToken), mcpToken, ping},
		{"post encoded token key six with valid bearer", http.MethodPost, "/mcp?to%6Ben=" + url.QueryEscape(mcpToken), mcpToken, ping},
		{"post malformed other segment with token and bearer", http.MethodPost, "/mcp?%zz=1&token=%zz", mcpToken, ping},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := doMCP(t, env, testCase.method, testCase.path, testCase.bearer, "", testCase.body, "")
			if recorder.Code != http.StatusUnauthorized {
				t.Fatalf("status = %d, want 401, body = %s", recorder.Code, recorder.Body.String())
			}
			if code := decodeErrorCode(t, recorder); code != "unauthorized" {
				t.Fatalf("error code = %q, want unauthorized", code)
			}
			assertMCPHeaders(t, recorder.Header(), true)
			for _, secret := range []string{mcpToken, "mt_invalid"} {
				if strings.Contains(recorder.Body.String(), secret) {
					t.Fatalf("response leaked token %q: %s", secret, recorder.Body.String())
				}
			}
		})
	}

	stored, err := env.store.GetAPITokenByHash(context.Background(), mtcrypto.TokenHash(mcpToken))
	if err != nil || stored == nil {
		t.Fatalf("stored token lookup = %+v, %v", stored, err)
	}
	if stored.LastUsedAt != nil {
		t.Fatalf("disabled query token must not authenticate or update last_used_at: %v", *stored.LastUsedAt)
	}
	if strings.Contains(logs.String(), mcpToken) || strings.Contains(logs.String(), "mt_invalid") {
		t.Fatalf("disabled query token leaked into logs: %s", logs.String())
	}
	if strings.Contains(logs.String(), "mcp token rejected") {
		t.Fatalf("disabled query token triggered token validation logging: %s", logs.String())
	}

	// Bearer without a query token keeps working normally.
	if recorder := doMCP(t, env, http.MethodPost, "/mcp", mcpToken, "", ping, ""); recorder.Code != http.StatusOK {
		t.Fatalf("bearer regression status = %d, body = %s", recorder.Code, recorder.Body.String())
	} else {
		assertMCPHeaders(t, recorder.Header(), false)
	}
	if recorder := doMCP(t, env, http.MethodPost, "/mcp", "", "", ping, ""); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous status = %d, want 401", recorder.Code)
	}
}

func TestMCPQueryTokenEnabledPostGetDelete(t *testing.T) {
	env := withMCPQueryTokenEnabled(t)
	cookie := env.setupAdmin()
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)
	_, otherToken := createTokenForTest(t, env, cookie, `{"name":"MCP Other","scopes":["mcp"]}`)

	logs := captureSlog(t)
	sessionID, initRecorder := initializeMCPQuery(t, env, mcpToken)
	assertMCPHeaders(t, initRecorder.Header(), false)

	if recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(mcpToken), "", sessionID,
		`{"jsonrpc":"2.0","id":2,"method":"tools/list"}`, ""); recorder.Code != http.StatusOK {
		t.Fatalf("tools/list via query status = %d, body = %s", recorder.Code, recorder.Body.String())
	} else {
		assertMCPHeaders(t, recorder.Header(), false)
	}

	callRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(mcpToken), "", sessionID,
		`{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_provider_capabilities","arguments":{}}}`, "")
	if callRecorder.Code != http.StatusOK {
		t.Fatalf("tools/call via query status = %d, body = %s", callRecorder.Code, callRecorder.Body.String())
	}
	envelope := decodeRPC(t, callRecorder)
	var output toolCallOutput
	if err := json.Unmarshal(envelope.Result, &output); err != nil {
		t.Fatalf("decode tools/call result: %v", err)
	}
	var capabilities struct {
		SchemaVersion int `json:"schemaVersion"`
	}
	if err := json.Unmarshal([]byte(toolText(t, output)), &capabilities); err != nil || capabilities.SchemaVersion != 1 {
		t.Fatalf("capabilities = %+v, err = %v", capabilities, err)
	}

	// A query-created session is bound to that token: Bearer or query with the
	// same token works, a different token is still 404.
	pingBody := `{"jsonrpc":"2.0","id":4,"method":"ping"}`
	if recorder := doMCP(t, env, http.MethodPost, "/mcp", mcpToken, sessionID, pingBody, ""); recorder.Code != http.StatusOK {
		t.Fatalf("same token via Bearer status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(mcpToken), "", sessionID, pingBody, ""); recorder.Code != http.StatusOK {
		t.Fatalf("same token via query status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	crossRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(otherToken), "", sessionID, pingBody, "")
	if crossRecorder.Code != http.StatusNotFound || decodeErrorCode(t, crossRecorder) != "session_not_found" {
		t.Fatalf("cross-token session status = %d, body = %s", crossRecorder.Code, crossRecorder.Body.String())
	}

	sseQuery := fetchSSE(t, env, mcpTokenQueryPath(mcpToken), "", sessionID)
	if sseQuery.Status != http.StatusOK || !strings.HasPrefix(sseQuery.Header.Get("Content-Type"), "text/event-stream") ||
		(!strings.Contains(sseQuery.FirstChunk, ": connected") && !strings.Contains(sseQuery.FirstChunk, "retry:")) {
		t.Fatalf("GET SSE via query = %d %q %q", sseQuery.Status, sseQuery.Header.Get("Content-Type"), sseQuery.FirstChunk)
	}
	assertMCPHeaders(t, sseQuery.Header, false)

	sseBearer := fetchSSE(t, env, "/mcp", mcpToken, sessionID)
	if sseBearer.Status != http.StatusOK || !strings.HasPrefix(sseBearer.Header.Get("Content-Type"), "text/event-stream") {
		t.Fatalf("GET SSE via Bearer = %d %q", sseBearer.Status, sseBearer.Header.Get("Content-Type"))
	}
	assertMCPHeaders(t, sseBearer.Header, false)

	deleteRecorder := doMCP(t, env, http.MethodDelete, mcpTokenQueryPath(mcpToken), "", sessionID, "", "")
	if deleteRecorder.Code != http.StatusNoContent {
		t.Fatalf("DELETE via query status = %d, body = %s", deleteRecorder.Code, deleteRecorder.Body.String())
	}
	assertMCPHeaders(t, deleteRecorder.Header(), false)
	if recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(mcpToken), "", sessionID, pingBody, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("deleted session status = %d, want 404", recorder.Code)
	}

	if strings.Contains(logs.String(), mcpToken) || strings.Contains(logs.String(), otherToken) {
		t.Fatalf("query token leaked into logs: %s", logs.String())
	}
}

func TestMCPQueryTokenPriority(t *testing.T) {
	env := withMCPQueryTokenEnabled(t)
	cookie := env.setupAdmin()
	_, tokenA := createTokenForTest(t, env, cookie, `{"name":"MCP A","scopes":["mcp"]}`)
	_, tokenB := createTokenForTest(t, env, cookie, `{"name":"MCP B","scopes":["mcp"]}`)
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	logs := captureSlog(t)
	ping := `{"jsonrpc":"2.0","id":1,"method":"ping"}`

	// Valid Bearer wins over an invalid query token.
	if recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath("mt_invalid"), tokenA, "", ping, ""); recorder.Code != http.StatusOK {
		t.Fatalf("valid bearer + invalid query status = %d, body = %s", recorder.Code, recorder.Body.String())
	}

	// An invalid Bearer does not fall back to a valid query token.
	recorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(tokenA), "mt_invalid", "", ping, "")
	if recorder.Code != http.StatusUnauthorized || decodeErrorCode(t, recorder) != "invalid_token" {
		t.Fatalf("invalid bearer + valid query status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	assertMCPHeaders(t, recorder.Header(), true)
	for _, secret := range []string{tokenA, "mt_invalid"} {
		if strings.Contains(recorder.Body.String(), secret) || strings.Contains(logs.String(), secret) {
			t.Fatalf("priority rejection leaked token %q: body=%s logs=%s", secret, recorder.Body.String(), logs.String())
		}
	}

	sessionA, _ := initializeMCPQuery(t, env, tokenA)
	// Bearer B + query A must act as B, so A's session is not accessible.
	crossRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(tokenA), tokenB, sessionA, ping, "")
	if crossRecorder.Code != http.StatusNotFound || decodeErrorCode(t, crossRecorder) != "session_not_found" {
		t.Fatalf("bearer B + query A status = %d, body = %s", crossRecorder.Code, crossRecorder.Body.String())
	}
	// Bearer A + query B must act as A, so A's session is accessible.
	if okRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(tokenB), tokenA, sessionA, ping, ""); okRecorder.Code != http.StatusOK {
		t.Fatalf("bearer A + query B status = %d, body = %s", okRecorder.Code, okRecorder.Body.String())
	}

	// A Bearer without mcp scope is 403 even when the query token has mcp scope.
	scopeRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(tokenA), readToken, "", ping, "")
	if scopeRecorder.Code != http.StatusForbidden || decodeErrorCode(t, scopeRecorder) != "insufficient_scope" {
		t.Fatalf("read bearer + mcp query status = %d, body = %s", scopeRecorder.Code, scopeRecorder.Body.String())
	}
	assertMCPHeaders(t, scopeRecorder.Header(), false)
}

func TestMCPQueryTokenErrorsAndHeaders(t *testing.T) {
	env := withMCPQueryTokenEnabled(t)
	cookie := env.setupAdmin()
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	revokedDTO, revokedToken := createTokenForTest(t, env, cookie, `{"name":"Revoked","scopes":["mcp"]}`)
	if recorder := env.do(http.MethodDelete, "/api/v1/tokens/"+revokedDTO.ID, nil, cookie); recorder.Code != http.StatusNoContent {
		t.Fatalf("revoke token status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	_, expiredToken := createTokenForTest(t, env, cookie,
		`{"name":"Expired","scopes":["mcp"],"expiresAt":`+fmt.Sprintf("%d", env.now.Add(time.Hour).Unix())+`}`)
	unknownToken := "mt_unknown_" + strings.Repeat("x", 32)
	nonMTToken := "not-mt-token"
	logs := captureSlog(t)
	ping := `{"jsonrpc":"2.0","id":1,"method":"ping"}`

	cases := []struct {
		name       string
		path       string
		wantStatus int
		wantCode   string
		secret     string
	}{
		{"missing token", "/mcp", http.StatusUnauthorized, "unauthorized", ""},
		{"empty query token", "/mcp?token=", http.StatusUnauthorized, "unauthorized", ""},
		{"blank query token", "/mcp?token=%20%20", http.StatusUnauthorized, "unauthorized", ""},
		{"non mt token", mcpTokenQueryPath(nonMTToken), http.StatusUnauthorized, "invalid_token", nonMTToken},
		{"unknown token", mcpTokenQueryPath(unknownToken), http.StatusUnauthorized, "invalid_token", unknownToken},
		{"revoked token", mcpTokenQueryPath(revokedToken), http.StatusUnauthorized, "invalid_token", revokedToken},
		{"read scope only", mcpTokenQueryPath(readToken), http.StatusForbidden, "insufficient_scope", readToken},
		{"malformed query value", "/mcp?token=%zz", http.StatusUnauthorized, "invalid_token", "%zz"},
		{"semicolon query value", "/mcp?token=a;b", http.StatusUnauthorized, "invalid_token", "a;b"},
		{"bare token parameter", "/mcp?token", http.StatusUnauthorized, "unauthorized", ""},
		{"uppercase Token parameter", "/mcp?Token=", http.StatusUnauthorized, "unauthorized", ""},
		{"encoded Token key with empty value", "/mcp?to%6Ben=", http.StatusUnauthorized, "unauthorized", ""},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := doMCP(t, env, http.MethodPost, testCase.path, "", "", ping, "")
			if recorder.Code != testCase.wantStatus {
				t.Fatalf("status = %d, want %d, body = %s", recorder.Code, testCase.wantStatus, recorder.Body.String())
			}
			if code := decodeErrorCode(t, recorder); code != testCase.wantCode {
				t.Fatalf("error code = %q, want %q", code, testCase.wantCode)
			}
			assertMCPHeaders(t, recorder.Header(), testCase.wantStatus == http.StatusUnauthorized)
			if testCase.secret != "" && strings.Contains(recorder.Body.String(), testCase.secret) {
				t.Fatalf("response leaked token %q: %s", testCase.secret, recorder.Body.String())
			}
		})
	}

	// Expired token is indistinguishable from unknown/revoked.
	env.now = env.now.Add(2 * time.Hour)
	expiredRecorder := doMCP(t, env, http.MethodPost, mcpTokenQueryPath(expiredToken), "", "", ping, "")
	if expiredRecorder.Code != http.StatusUnauthorized || decodeErrorCode(t, expiredRecorder) != "invalid_token" {
		t.Fatalf("expired token status = %d, body = %s", expiredRecorder.Code, expiredRecorder.Body.String())
	}
	assertMCPHeaders(t, expiredRecorder.Header(), true)
	if strings.Contains(expiredRecorder.Body.String(), expiredToken) {
		t.Fatalf("expired token leaked into body: %s", expiredRecorder.Body.String())
	}

	logsText := logs.String()
	for _, secret := range []string{readToken, revokedToken, expiredToken, unknownToken, nonMTToken} {
		if strings.Contains(logsText, secret) {
			t.Fatalf("logs leaked token %q: %s", secret, logsText)
		}
	}
}

func TestMCPQueryTokenStripsTokenFromURL(t *testing.T) {
	env := withMCPQueryTokenEnabled(t)
	cookie := env.setupAdmin()
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)
	server := &Server{auth: env.auth, mcpQueryTokenEnabled: true}

	cases := []struct {
		name       string
		method     string
		path       string
		bearer     string
		wantQuery  string
		wantReqURI string
	}{
		{"post query", http.MethodPost, "/mcp?token=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"get query", http.MethodGet, "/mcp?token=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"delete query", http.MethodDelete, "/mcp?token=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"bearer with query", http.MethodPost, "/mcp?token=mt_ignored&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"query only", http.MethodPost, "/mcp?token=" + url.QueryEscape(mcpToken), "", "", "/mcp"},
		{"multiple other params", http.MethodPost, "/mcp?a=1&token=" + url.QueryEscape(mcpToken) + "&b=2", "", "a=1&b=2", "/mcp?a=1&b=2"},
		{"encoded token key", http.MethodPost, "/mcp?%74oken=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"encoded token key six", http.MethodPost, "/mcp?to%6Ben=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"post malformed query escape with bearer", http.MethodPost, "/mcp?token=%zz&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"get malformed query escape with bearer", http.MethodGet, "/mcp?token=%zz&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"delete malformed query escape with bearer", http.MethodDelete, "/mcp?token=%zz&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"semicolon query with bearer", http.MethodPost, "/mcp?token=a;b&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"bare token with bearer", http.MethodPost, "/mcp?token&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"multi value token with bearer", http.MethodPost, "/mcp?token=a&token=b&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"uppercase Token with bearer", http.MethodPost, "/mcp?Token=mt_ignored&a=1", mcpToken, "a=1", "/mcp?a=1"},
		{"uppercase Token authenticates", http.MethodPost, "/mcp?Token=" + url.QueryEscape(mcpToken) + "&a=1", "", "a=1", "/mcp?a=1"},
		{"malformed other segment preserved", http.MethodPost, "/mcp?%zz=1&token=mt_ignored&a=1", mcpToken, "%zz=1&a=1", "/mcp?%zz=1&a=1"},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			var gotQuery, gotRequestURI string
			next := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				gotQuery = r.URL.RawQuery
				gotRequestURI = r.RequestURI
				w.WriteHeader(http.StatusNoContent)
			})
			handler := server.requireMCPToken(next)
			var reader io.Reader
			if testCase.method == http.MethodPost {
				reader = strings.NewReader(`{"jsonrpc":"2.0","id":1,"method":"ping"}`)
			}
			request := httptest.NewRequest(testCase.method, testCase.path, reader)
			if testCase.bearer != "" {
				request.Header.Set("Authorization", "Bearer "+testCase.bearer)
			}
			recorder := httptest.NewRecorder()
			handler.ServeHTTP(recorder, request)
			if recorder.Code != http.StatusNoContent {
				t.Fatalf("status = %d, body = %s", recorder.Code, recorder.Body.String())
			}
			if gotQuery != testCase.wantQuery {
				t.Fatalf("next handler RawQuery = %q, want %q", gotQuery, testCase.wantQuery)
			}
			if gotRequestURI != testCase.wantReqURI {
				t.Fatalf("next handler RequestURI = %q, want %q", gotRequestURI, testCase.wantReqURI)
			}
			assertMCPHeaders(t, recorder.Header(), false)
		})
	}
}

func TestMCPQueryTokenDoesNotEnableOtherRoutes(t *testing.T) {
	env := newTestEnvWithOptions(t, true, false, func(deps *Deps) {
		deps.MCPQueryTokenEnabled = true
	})
	cookie := env.setupAdmin()
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	_, metricsToken := createTokenForTest(t, env, cookie, `{"name":"Metrics","scopes":["metrics"]}`)
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)

	if recorder := env.do(http.MethodGet, "/api/v1/summary?token="+url.QueryEscape(readToken), nil, nil); recorder.Code != http.StatusUnauthorized || decodeErrorCode(t, recorder) != "unauthorized" {
		t.Fatalf("/api/v1/summary?token= status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/metrics?token="+url.QueryEscape(metricsToken), nil, nil); recorder.Code != http.StatusUnauthorized || decodeErrorCode(t, recorder) != "unauthorized" {
		t.Fatalf("/metrics?token= status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/mcp/unknown?token="+url.QueryEscape(mcpToken), nil, nil); recorder.Code != http.StatusNotFound || decodeErrorCode(t, recorder) != "not_found" {
		t.Fatalf("/mcp/unknown?token= status = %d, body = %s", recorder.Code, recorder.Body.String())
	}

	// Existing /api/v1/events?token= behavior is intentionally unchanged.
	events := fetchSSE(t, env, "/api/v1/events?token="+url.QueryEscape(readToken), "", "")
	if events.Status != http.StatusOK || !strings.HasPrefix(events.Header.Get("Content-Type"), "text/event-stream") ||
		(!strings.Contains(events.FirstChunk, "retry:") && !strings.Contains(events.FirstChunk, "event: ready")) {
		t.Fatalf("/api/v1/events?token= = %d %q %q", events.Status, events.Header.Get("Content-Type"), events.FirstChunk)
	}
}
