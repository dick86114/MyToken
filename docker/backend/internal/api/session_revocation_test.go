package api

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func countRevokedSessions(t *testing.T, env *testEnv) int {
	t.Helper()
	var count int
	if err := env.store.DB().QueryRow(`SELECT COUNT(*) FROM revoked_sessions`).Scan(&count); err != nil {
		t.Fatalf("count revoked_sessions: %v", err)
	}
	return count
}

func TestLogoutRevokesOnlyCurrentSession(t *testing.T) {
	env := newTestEnv(t)
	firstCookie := env.setupAdmin()
	_, session := loginSuccess(t, env, "admin", testPassword)
	secondCookie, _ := loginSuccess(t, env, "admin", testPassword)
	if firstCookie.Value == secondCookie.Value {
		t.Fatal("two logins must produce distinct session cookies")
	}
	if session.Workspace == nil || session.Workspace.ID == "" {
		t.Fatalf("login session = %+v", session)
	}

	for label, cookie := range map[string]*http.Cookie{"first": firstCookie, "second": secondCookie} {
		if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, cookie); recorder.Code != http.StatusOK {
			t.Fatalf("%s session before logout = %d, %s", label, recorder.Code, recorder.Body.String())
		}
	}

	logout := env.do(http.MethodPost, "/api/auth/logout", nil, firstCookie)
	if logout.Code != http.StatusOK {
		t.Fatalf("logout = %d, %s", logout.Code, logout.Body.String())
	}
	if count := countRevokedSessions(t, env); count != 1 {
		t.Fatalf("revoked_sessions rows = %d, want 1", count)
	}

	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, firstCookie); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("logged-out session = %d, want 401 (body %s)", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, secondCookie); recorder.Code != http.StatusOK {
		t.Fatalf("other device session after logout = %d, want 200 (body %s)", recorder.Code, recorder.Body.String())
	}

	// The revocation is persisted in SQLite: a fresh Auth instance sharing the
	// database still rejects the logged-out cookie.
	key := make([]byte, 32)
	for index := range key {
		key[index] = 0x44
	}
	restarted, err := NewAuth(env.store, key, "", WithBcryptCost(4), WithClock(func() time.Time { return env.now }))
	if err != nil {
		t.Fatalf("NewAuth: %v", err)
	}
	if _, err := restarted.AuthenticateSession(context.Background(), firstCookie.Value); err == nil {
		t.Fatal("revoked session accepted by a restarted Auth")
	}

	// Logout is idempotent and safe without a valid cookie.
	if recorder := env.do(http.MethodPost, "/api/auth/logout", nil, firstCookie); recorder.Code != http.StatusOK {
		t.Fatalf("repeat logout = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodPost, "/api/auth/logout", nil, nil); recorder.Code != http.StatusOK {
		t.Fatalf("logout without cookie = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodPost, "/api/auth/logout", nil, &http.Cookie{Name: sessionCookieName, Value: "tampered"}); recorder.Code != http.StatusOK {
		t.Fatalf("logout with tampered cookie = %d", recorder.Code)
	}
	if count := countRevokedSessions(t, env); count != 1 {
		t.Fatalf("revoked_sessions after idempotent logouts = %d, want 1", count)
	}
}

func TestExpiredRevokedSessionsArePruned(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	if recorder := env.do(http.MethodPost, "/api/auth/logout", nil, cookie); recorder.Code != http.StatusOK {
		t.Fatalf("logout = %d", recorder.Code)
	}
	if count := countRevokedSessions(t, env); count != 1 {
		t.Fatalf("revoked_sessions rows = %d, want 1", count)
	}

	// Advance past the 7-day session lifetime and sign in again; the
	// authentication check prunes expired revocations opportunistically.
	env.now = env.now.Add(sessionLifetime + time.Hour)
	freshCookie, _ := loginSuccess(t, env, "admin", testPassword)
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, freshCookie); recorder.Code != http.StatusOK {
		t.Fatalf("fresh session after clock advance = %d, %s", recorder.Code, recorder.Body.String())
	}
	if count := countRevokedSessions(t, env); count != 0 {
		t.Fatalf("expired revoked_sessions rows = %d, want 0 after prune", count)
	}

	// A legacy cookie without a jti remains valid until expiry (pre-upgrade
	// compatibility) and cannot be individually revoked.
	legacyPayload, err := json.Marshal(sessionPayload{
		Subject:   env.userID,
		Workspace: env.workspaceID,
		Version:   1,
		IssuedAt:  env.now.Unix(),
		Expires:   env.now.Add(sessionLifetime).Unix(),
	})
	if err != nil {
		t.Fatalf("marshal legacy payload: %v", err)
	}
	encoded := base64.RawURLEncoding.EncodeToString(legacyPayload)
	legacyValue := encoded + "." + env.auth.sign(encoded)
	legacySession, err := env.auth.AuthenticateSession(context.Background(), legacyValue)
	if err != nil {
		t.Fatalf("legacy session authenticated: %v", err)
	}
	if legacySession.SessionID != "" {
		t.Fatalf("legacy session id = %q, want empty", legacySession.SessionID)
	}
	if err := env.auth.RevokeSession(context.Background(), legacyValue); err != nil {
		t.Fatalf("revoke legacy session: %v", err)
	}
	if _, err := env.auth.AuthenticateSession(context.Background(), legacyValue); err != nil {
		t.Fatalf("legacy session must stay valid until expiry: %v", err)
	}
}

func TestLoggedOutSessionRejectedOnSessionScopedRoutes(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	if recorder := env.do(http.MethodPost, "/api/auth/logout", nil, cookie); recorder.Code != http.StatusOK {
		t.Fatalf("logout = %d", recorder.Code)
	}
	sessionProbe := env.do(http.MethodGet, "/api/auth/session", nil, cookie)
	if sessionProbe.Code != http.StatusOK {
		t.Fatalf("session probe = %d", sessionProbe.Code)
	}
	var payload sessionResponse
	if err := json.Unmarshal(sessionProbe.Body.Bytes(), &payload); err != nil || payload.Authenticated {
		t.Fatalf("logged-out session probe = %+v, %v", payload, err)
	}
	for _, path := range []string{"/api/v1/summary", "/api/v1/credentials"} {
		if recorder := env.do(http.MethodGet, path, nil, cookie); recorder.Code != http.StatusUnauthorized {
			t.Fatalf("logged-out %s = %d, want 401", path, recorder.Code)
		}
	}
}

func loginSuccessWithCookie(t *testing.T, env *testEnv, username, password string, cookie *http.Cookie) (*http.Cookie, sessionResponse) {
	t.Helper()
	recorder := env.do(http.MethodPost, "/api/auth/login", loginRequestJSON(t, username, password), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("login %q status = %d, body = %s", username, recorder.Code, recorder.Body.String())
	}
	return sessionCookieFrom(t, recorder), decodeResponse[sessionResponse](t, recorder)
}

func TestLoginRevokesPreviousBrowserSessionOnly(t *testing.T) {
	env := newTestEnv(t)
	oldCookie := env.setupAdmin()

	// A browser re-login posts the existing session cookie; that old jti is
	// revoked while the new cookie and other devices stay valid.
	newCookie, _ := loginSuccessWithCookie(t, env, "admin", testPassword, oldCookie)
	if newCookie.Value == oldCookie.Value {
		t.Fatal("re-login must issue a fresh jti")
	}
	otherDevice, _ := loginSuccess(t, env, "admin", testPassword)

	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, oldCookie); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("old browser session after re-login = %d, want 401 (body %s)", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, newCookie); recorder.Code != http.StatusOK {
		t.Fatalf("new session after re-login = %d, want 200 (body %s)", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, otherDevice); recorder.Code != http.StatusOK {
		t.Fatalf("other device session = %d, want 200 (body %s)", recorder.Code, recorder.Body.String())
	}
}

func TestSwitchWorkspaceRevokesPreviousBrowserSessionOnly(t *testing.T) {
	env := newTestEnv(t)
	adminCookie := env.setupAdmin()
	createAccountForTest(t, env, adminCookie, "bob", false)
	if recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"bob","role":"member"}`), adminCookie); recorder.Code != http.StatusCreated {
		t.Fatalf("add bob member = %d, %s", recorder.Code, recorder.Body.String())
	}

	oldCookie, session := loginSuccess(t, env, "bob", testPassword)
	if len(session.Workspaces) != 2 {
		t.Fatalf("bob workspaces = %+v, want 2", session.Workspaces)
	}
	targetID := ""
	for _, ws := range session.Workspaces {
		if session.Workspace != nil && ws.ID != session.Workspace.ID {
			targetID = ws.ID
			break
		}
	}
	if targetID == "" {
		t.Fatalf("bob has no second workspace: %+v", session.Workspaces)
	}
	otherDevice, _ := loginSuccess(t, env, "bob", testPassword)

	switchRecorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+targetID+`"}`), oldCookie)
	if switchRecorder.Code != http.StatusOK {
		t.Fatalf("switch workspace = %d, %s", switchRecorder.Code, switchRecorder.Body.String())
	}
	switchedCookie := sessionCookieFrom(t, switchRecorder)

	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, oldCookie); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("pre-switch session = %d, want 401 (body %s)", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, switchedCookie); recorder.Code != http.StatusOK {
		t.Fatalf("switched session = %d, want 200 (body %s)", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, otherDevice); recorder.Code != http.StatusOK {
		t.Fatalf("other device session after switch = %d, want 200 (body %s)", recorder.Code, recorder.Body.String())
	}
}

func TestLogoutRevokesEvenWhenRequestContextCanceled(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	request := httptest.NewRequest(http.MethodPost, "/api/auth/logout", bytes.NewReader(nil)).WithContext(ctx)
	request.AddCookie(cookie)
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if recorder.Code != http.StatusOK {
		t.Fatalf("logout with canceled context = %d, %s", recorder.Code, recorder.Body.String())
	}
	if count := countRevokedSessions(t, env); count != 1 {
		t.Fatalf("revoked_sessions rows after canceled-context logout = %d, want 1", count)
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, cookie); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("session after canceled-context logout = %d, want 401", recorder.Code)
	}
}

func TestLogoutReturns500AndKeepsCookieWhenRevocationFails(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	if err := env.store.Close(); err != nil {
		t.Fatalf("close store: %v", err)
	}

	recorder := env.do(http.MethodPost, "/api/auth/logout", nil, cookie)
	if recorder.Code != http.StatusInternalServerError {
		t.Fatalf("logout with failed store = %d, want 500 (body %s)", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "internal_error" {
		t.Fatalf("logout error code = %q, want internal_error", payload.Error.Code)
	}
	if got := recorder.Header().Get("Set-Cookie"); got != "" {
		t.Fatalf("failed logout must not clear session cookie, got Set-Cookie=%q", got)
	}
}
