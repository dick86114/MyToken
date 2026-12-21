package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func doWithRemote(env *testEnv, method, path string, body []byte, cookie *http.Cookie, remoteAddr string) *httptest.ResponseRecorder {
	env.t.Helper()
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
	if remoteAddr != "" {
		request.RemoteAddr = remoteAddr
	}
	if cookie != nil {
		request.AddCookie(cookie)
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func loginRequestJSON(t *testing.T, username, password string) []byte {
	t.Helper()
	payload := map[string]string{"password": password}
	if username != "" {
		payload["username"] = username
	}
	body, err := json.Marshal(payload)
	if err != nil {
		t.Fatalf("marshal login: %v", err)
	}
	return body
}

func loginSuccess(t *testing.T, env *testEnv, username, password string) (*http.Cookie, sessionResponse) {
	t.Helper()
	recorder := env.do(http.MethodPost, "/api/auth/login", loginRequestJSON(t, username, password), nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("login %q status = %d, body = %s", username, recorder.Code, recorder.Body.String())
	}
	return sessionCookieFrom(t, recorder), decodeResponse[sessionResponse](t, recorder)
}

func loginFailureCode(t *testing.T, env *testEnv, username, password string) (int, string) {
	t.Helper()
	recorder := env.do(http.MethodPost, "/api/auth/login", loginRequestJSON(t, username, password), nil)
	payload := decodeResponse[errorPayload](t, recorder)
	return recorder.Code, payload.Error.Code
}

func TestAuthSetupLoginSessionAndLegacyPasswordOnlyCompatibility(t *testing.T) {
	env := newTestEnv(t)

	// Fresh instance: setup state is advertised and login is not possible.
	recorder := env.do(http.MethodGet, "/api/auth/session", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("session pre-setup status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	pre := decodeResponse[sessionResponse](t, recorder)
	if pre.Authenticated || !pre.NeedsSetup {
		t.Fatalf("pre-setup session = %+v", pre)
	}
	if code, errCode := loginFailureCode(t, env, "admin", testPassword); code != http.StatusConflict || errCode != "setup_required" {
		t.Fatalf("login pre-setup = %d %s", code, errCode)
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("summary pre-setup status = %d", recorder.Code)
	}

	// Setup validation.
	if recorder := env.do(http.MethodPost, "/api/auth/setup", []byte(`{"username":"ab","password":"longenough"}`), nil); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_username" {
		t.Fatalf("short username setup = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"short"}`), nil); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_password" {
		t.Fatalf("short password setup = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Setup without username defaults to "admin".
	recorder = env.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`","displayName":"Default Admin"}`), nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("setup status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	cookie := sessionCookieFrom(t, recorder)
	if cookie.Name != sessionCookieName || !cookie.HttpOnly || cookie.Path != "/" || cookie.SameSite != http.SameSiteLaxMode || cookie.MaxAge != 7*24*3600 {
		t.Fatalf("session cookie attributes = %+v", cookie)
	}
	if !strings.Contains(cookie.Value, ".") || strings.Contains(cookie.Value, testPassword) {
		t.Fatalf("session cookie value is not a signed token: %q", cookie.Value)
	}
	setupSession := decodeResponse[sessionResponse](t, recorder)
	if !setupSession.Authenticated || setupSession.NeedsSetup || setupSession.User == nil || setupSession.User.Username != "admin" || !setupSession.User.IsInstanceAdmin {
		t.Fatalf("setup session = %+v", setupSession)
	}
	if setupSession.Workspace == nil || setupSession.Workspace.Role != "owner" || setupSession.Workspace.Name != "admin 的空间" || len(setupSession.Workspaces) != 1 || setupSession.Workspaces[0].ID != setupSession.Workspace.ID {
		t.Fatalf("setup workspace = %+v / %+v", setupSession.Workspace, setupSession.Workspaces)
	}
	env.cookie = cookie
	env.captureWorkspace(recorder)

	// Setup only runs once.
	if recorder := env.do(http.MethodPost, "/api/auth/setup", []byte(`{"password":"`+testPassword+`"}`), nil); recorder.Code != http.StatusConflict || decodeResponse[errorPayload](t, recorder).Error.Code != "already_initialized" {
		t.Fatalf("second setup = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Session endpoint returns user + workspace + memberships.
	recorder = env.do(http.MethodGet, "/api/auth/session", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("session status = %d", recorder.Code)
	}
	live := decodeResponse[sessionResponse](t, recorder)
	if !live.Authenticated || live.NeedsSetup || live.User == nil || live.User.Username != "admin" || live.Workspace == nil || live.Workspace.ID != env.workspaceID || len(live.Workspaces) != 1 {
		t.Fatalf("live session = %+v", live)
	}

	// Legacy client compatibility: single-user instance accepts {"password"} only.
	legacyCookie, legacySession := loginSuccess(t, env, "", testPassword)
	if legacySession.User == nil || legacySession.User.Username != "admin" || legacySession.Workspace == nil || legacySession.Workspace.ID != env.workspaceID {
		t.Fatalf("legacy password-only login session = %+v", legacySession)
	}
	// Username matching is case-insensitive.
	_, caseSession := loginSuccess(t, env, "ADMIN", testPassword)
	if caseSession.User == nil || caseSession.User.Username != "admin" {
		t.Fatalf("case-insensitive login = %+v", caseSession)
	}

	// Logout clears the cookie (legacy behaviour unchanged).
	recorder = env.do(http.MethodPost, "/api/auth/logout", nil, legacyCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("logout status = %d", recorder.Code)
	}
	cleared := false
	for _, c := range recorder.Result().Cookies() {
		if c.Name == sessionCookieName && c.MaxAge < 0 {
			cleared = true
		}
	}
	if !cleared {
		t.Fatalf("logout did not clear cookie: %q", recorder.Header().Get("Set-Cookie"))
	}

	// Unknown/missing cookie reports unauthenticated, not an error.
	recorder = env.do(http.MethodGet, "/api/auth/session", nil, &http.Cookie{Name: sessionCookieName, Value: "bogus.value"})
	if recorder.Code != http.StatusOK || decodeResponse[sessionResponse](t, recorder).Authenticated {
		t.Fatalf("bogus session = %d %s", recorder.Code, recorder.Body.String())
	}

	// Once a second account exists, username-less login is rejected.
	createRecorder := env.do(http.MethodPost, "/api/v1/admin/users", []byte(`{"username":"bob","password":"`+testPassword+`"}`), cookie)
	if createRecorder.Code != http.StatusCreated {
		t.Fatalf("create bob = %d, %s", createRecorder.Code, createRecorder.Body.String())
	}
	if code, errCode := loginFailureCode(t, env, "", testPassword); code != http.StatusBadRequest || errCode != "username_required" {
		t.Fatalf("username-less multi-user login = %d %s", code, errCode)
	}
	// Unknown user and wrong password are indistinguishable (401, same code).
	codeUnknown, errUnknown := loginFailureCode(t, env, "no-such-user", testPassword)
	codeWrong, errWrong := loginFailureCode(t, env, "bob", "wrong-password")
	if codeUnknown != http.StatusUnauthorized || codeWrong != http.StatusUnauthorized || errUnknown != "invalid_credentials" || errWrong != "invalid_credentials" {
		t.Fatalf("login failures = %d %s / %d %s", codeUnknown, errUnknown, codeWrong, errWrong)
	}
	// Bob is a normal user: workspace login works, admin API is forbidden.
	bobCookie, bobSession := loginSuccess(t, env, "bob", testPassword)
	if bobSession.User == nil || bobSession.User.IsInstanceAdmin || bobSession.Workspace == nil || bobSession.Workspace.ID == env.workspaceID || bobSession.Workspace.Role != "owner" {
		t.Fatalf("bob session = %+v", bobSession)
	}
	if recorder := env.do(http.MethodGet, "/api/v1/admin/users", nil, bobCookie); recorder.Code != http.StatusForbidden || decodeResponse[errorPayload](t, recorder).Error.Code != "forbidden" {
		t.Fatalf("non-admin admin list = %d, %s", recorder.Code, recorder.Body.String())
	}
}

func TestLoginLockoutPerUsernameAndIP(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	createRecorder := env.do(http.MethodPost, "/api/v1/admin/users", []byte(`{"username":"bob","password":"`+testPassword+`"}`), env.cookie)
	if createRecorder.Code != http.StatusCreated {
		t.Fatalf("create bob = %d, %s", createRecorder.Code, createRecorder.Body.String())
	}

	const ipA = "198.51.100.10:4000"
	const ipB = "203.0.113.20:5000"
	for attempt := 1; attempt <= maxLoginFailures; attempt++ {
		recorder := doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "admin", "wrong-password"), nil, ipA)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("failure %d status = %d, body=%s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	// Correct password is still blocked for this username+IP.
	recorder := doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "admin", testPassword), nil, ipA)
	if recorder.Code != http.StatusTooManyRequests || decodeResponse[errorPayload](t, recorder).Error.Code != "locked" {
		t.Fatalf("locked login = %d, %s", recorder.Code, recorder.Body.String())
	}
	retryAfter := recorder.Header().Get("Retry-After")
	if retryAfter == "" || retryAfter == "0" {
		t.Fatalf("Retry-After = %q", retryAfter)
	}
	// Username case does not bypass the lock.
	recorder = doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "ADMIN", testPassword), nil, ipA)
	if recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("case-variant locked login = %d", recorder.Code)
	}
	// Another username from the same IP is unaffected.
	if recorder := doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "bob", testPassword), nil, ipA); recorder.Code != http.StatusOK {
		t.Fatalf("other username same IP = %d, %s", recorder.Code, recorder.Body.String())
	}
	// The locked username from another IP is unaffected.
	if recorder := doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "admin", testPassword), nil, ipB); recorder.Code != http.StatusOK {
		t.Fatalf("other IP same username = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Lockout expires after five minutes.
	env.now = env.now.Add(loginLockoutDuration + time.Second)
	if recorder := doWithRemote(env, http.MethodPost, "/api/auth/login", loginRequestJSON(t, "admin", testPassword), nil, ipA); recorder.Code != http.StatusOK {
		t.Fatalf("login after expiry = %d, %s", recorder.Code, recorder.Body.String())
	}
}

func TestPasswordChangeInvalidatesOtherSessionsAndDisabledAccount(t *testing.T) {
	env := newTestEnv(t)
	adminCookie := env.setupAdmin()

	recorder := env.do(http.MethodPost, "/api/v1/admin/users", []byte(`{"username":"bob","password":"`+testPassword+`","displayName":"Bob"}`), adminCookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create bob = %d, %s", recorder.Code, recorder.Body.String())
	}
	bob := decodeResponse[adminUserDTO](t, recorder)
	// Add bob to the admin's workspace as a member so both users share data.
	addRecorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"bob","role":"member"}`), adminCookie)
	if addRecorder.Code != http.StatusCreated {
		t.Fatalf("add bob member = %d, %s", addRecorder.Code, addRecorder.Body.String())
	}

	bobCookie1, bobSession1 := loginSuccess(t, env, "bob", testPassword)
	bobCookie2, _ := loginSuccess(t, env, "bob", testPassword)
	if bobSession1.Workspace == nil || len(bobSession1.Workspaces) != 2 {
		t.Fatalf("bob login session = %+v", bobSession1)
	}
	// Unknown/non-member workspace switch is a plain 404.
	if recorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"00000000-0000-4000-8000-999999999999"}`), bobCookie1); recorder.Code != http.StatusNotFound {
		t.Fatalf("switch unknown workspace = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Switch to the other workspace bob belongs to and use that cookie for
	// password change.
	targetID := ""
	targetRole := ""
	for _, ws := range bobSession1.Workspaces {
		if ws.ID != bobSession1.Workspace.ID {
			targetID, targetRole = ws.ID, ws.Role
		}
	}
	if targetID == "" {
		t.Fatalf("bob has no second workspace: %+v", bobSession1.Workspaces)
	}
	switchRecorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+targetID+`"}`), bobCookie1)
	if switchRecorder.Code != http.StatusOK {
		t.Fatalf("switch workspace = %d, %s", switchRecorder.Code, switchRecorder.Body.String())
	}
	bobCookie1 = sessionCookieFrom(t, switchRecorder)
	switched := decodeResponse[sessionResponse](t, switchRecorder)
	if !switched.Authenticated || switched.Workspace == nil || switched.Workspace.ID != targetID || switched.Workspace.Role != targetRole {
		t.Fatalf("switched session = %+v", switched)
	}

	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, bobCookie1); recorder.Code != http.StatusOK {
		t.Fatalf("bob summary before change = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Wrong current password uses the shared lockout and returns 401.
	if recorder := env.do(http.MethodPost, "/api/v1/auth/password", []byte(`{"currentPassword":"wrong-password","newPassword":"new-password-123"}`), bobCookie1); recorder.Code != http.StatusUnauthorized || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_credentials" {
		t.Fatalf("wrong current password = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Weak / unchanged new passwords are rejected.
	if recorder := env.do(http.MethodPost, "/api/v1/auth/password", []byte(`{"currentPassword":"`+testPassword+`","newPassword":"short"}`), bobCookie1); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "weak_password" {
		t.Fatalf("weak new password = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/auth/password", []byte(`{"currentPassword":"`+testPassword+`","newPassword":"`+testPassword+`"}`), bobCookie1); recorder.Code != http.StatusBadRequest {
		t.Fatalf("unchanged password = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Change succeeds and returns a fresh cookie; both old cookies die.
	recorder = env.do(http.MethodPost, "/api/v1/auth/password", []byte(`{"currentPassword":"`+testPassword+`","newPassword":"new-password-123"}`), bobCookie1)
	if recorder.Code != http.StatusOK {
		t.Fatalf("change password = %d, %s", recorder.Code, recorder.Body.String())
	}
	newCookie := sessionCookieFrom(t, recorder)
	changed := decodeResponse[sessionResponse](t, recorder)
	if !changed.Authenticated || changed.User == nil || changed.User.Username != "bob" {
		t.Fatalf("change password session = %+v", changed)
	}
	for name, oldCookie := range map[string]*http.Cookie{"cookie1": bobCookie1, "cookie2": bobCookie2} {
		if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, oldCookie); recorder.Code != http.StatusUnauthorized {
			t.Fatalf("%s still valid after password change: %d", name, recorder.Code)
		}
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, newCookie); recorder.Code != http.StatusOK {
		t.Fatalf("new cookie summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	if code, errCode := loginFailureCode(t, env, "bob", testPassword); code != http.StatusUnauthorized || errCode != "invalid_credentials" {
		t.Fatalf("old password login = %d %s", code, errCode)
	}

	// Disabling the account kills live sessions and returns 403 account_disabled on login.
	recorder = env.do(http.MethodPatch, "/api/v1/admin/users/"+bob.ID, []byte(`{"isDisabled":true}`), adminCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("disable bob = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, newCookie); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("disabled session status = %d", recorder.Code)
	}
	if code, errCode := loginFailureCode(t, env, "bob", "new-password-123"); code != http.StatusForbidden || errCode != "account_disabled" {
		t.Fatalf("disabled account login = %d %s", code, errCode)
	}
	// A wrong password on a disabled account still reports generic 401 (no account-state leak).
	if code, errCode := loginFailureCode(t, env, "bob", "not-the-password"); code != http.StatusUnauthorized || errCode != "invalid_credentials" {
		t.Fatalf("disabled wrong password = %d %s", code, errCode)
	}

	// Re-enable, log in, then admin resets the password: sessions invalidate and
	// the response never contains a password/hash.
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+bob.ID, []byte(`{"isDisabled":false}`), adminCookie); recorder.Code != http.StatusOK {
		t.Fatalf("re-enable bob = %d, %s", recorder.Code, recorder.Body.String())
	}
	bobCookie3, _ := loginSuccess(t, env, "bob", "new-password-123")
	if recorder := env.do(http.MethodPost, "/api/v1/admin/users/"+bob.ID+"/reset-password", []byte(`{"password":"short"}`), adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_password" {
		t.Fatalf("short reset = %d, %s", recorder.Code, recorder.Body.String())
	}
	recorder = env.do(http.MethodPost, "/api/v1/admin/users/"+bob.ID+"/reset-password", []byte(`{"password":"reset-password-456"}`), adminCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("reset password = %d, %s", recorder.Code, recorder.Body.String())
	}
	if body := recorder.Body.String(); strings.Contains(strings.ToLower(body), "password") || strings.Contains(strings.ToLower(body), "hash") {
		t.Fatalf("reset password response leaked credential fields: %s", body)
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, bobCookie3); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("session after reset status = %d", recorder.Code)
	}
	if code, _ := loginFailureCode(t, env, "bob", "new-password-123"); code != http.StatusUnauthorized {
		t.Fatalf("pre-reset password login = %d", code)
	}
	loginSuccess(t, env, "bob", "reset-password-456")
}

func TestAdminAccountManagementAndInstanceAdminProtections(t *testing.T) {
	env := newTestEnv(t)
	adminCookie := env.setupAdmin()

	// List has no credential material.
	recorder := env.do(http.MethodGet, "/api/v1/admin/users", nil, adminCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("list users = %d, %s", recorder.Code, recorder.Body.String())
	}
	if body := strings.ToLower(recorder.Body.String()); strings.Contains(body, "password") || strings.Contains(body, "hash") {
		t.Fatalf("user list leaked credential fields: %s", recorder.Body.String())
	}
	list := decodeResponse[struct {
		Users []adminUserDTO `json:"users"`
	}](t, recorder)
	if len(list.Users) != 1 || list.Users[0].Username != "admin" || !list.Users[0].IsInstanceAdmin {
		t.Fatalf("initial users = %+v", list.Users)
	}
	adminID := list.Users[0].ID

	// Validation.
	invalidCreates := []struct {
		body string
		code string
	}{
		{`{"username":"ab","password":"longenough"}`, "invalid_username"},
		{`{"username":"bad name","password":"longenough"}`, "invalid_username"},
		{`{"username":"` + strings.Repeat("a", 33) + `","password":"longenough"}`, "invalid_username"},
		{`{"username":"bob","password":"short"}`, "invalid_password"},
		{`{"username":"bob","password":"` + strings.Repeat("p", 73) + `"}`, "invalid_password"},
	}
	for _, input := range invalidCreates {
		recorder := env.do(http.MethodPost, "/api/v1/admin/users", []byte(input.body), adminCookie)
		if recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != input.code {
			t.Fatalf("create %s = %d, %s", input.body, recorder.Code, recorder.Body.String())
		}
	}
	recorder = env.do(http.MethodPost, "/api/v1/admin/users", []byte(`{"username":"bob","password":"`+testPassword+`","displayName":"Bob"}`), adminCookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create bob = %d, %s", recorder.Code, recorder.Body.String())
	}
	bob := decodeResponse[adminUserDTO](t, recorder)
	if bob.Username != "bob" || bob.IsInstanceAdmin || bob.DisplayName != "Bob" || bob.ID == "" {
		t.Fatalf("created bob = %+v", bob)
	}
	// Case-insensitive uniqueness.
	recorder = env.do(http.MethodPost, "/api/v1/admin/users", []byte(`{"username":"BOB","password":"`+testPassword+`"}`), adminCookie)
	if recorder.Code != http.StatusConflict || decodeResponse[errorPayload](t, recorder).Error.Code != "username_taken" {
		t.Fatalf("duplicate username = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Normal user is forbidden from all account-admin endpoints.
	bobCookie, _ := loginSuccess(t, env, "bob", testPassword)
	for _, call := range []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodGet, "/api/v1/admin/users", ""},
		{http.MethodPost, "/api/v1/admin/users", `{"username":"eve","password":"` + testPassword + `"}`},
		{http.MethodPatch, "/api/v1/admin/users/" + adminID, `{"displayName":"Hacked"}`},
		{http.MethodPost, "/api/v1/admin/users/" + adminID + "/reset-password", `{"password":"new-password-123"}`},
	} {
		recorder := env.do(call.method, call.path, []byte(call.body), bobCookie)
		if recorder.Code != http.StatusForbidden {
			t.Fatalf("non-admin %s %s = %d, %s", call.method, call.path, recorder.Code, recorder.Body.String())
		}
	}

	// Unknown target.
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/missing", []byte(`{"displayName":"x"}`), adminCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("patch unknown = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/admin/users/missing/reset-password", []byte(`{"password":"new-password-123"}`), adminCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("reset unknown = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Self-disable and last-admin protection.
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+adminID, []byte(`{"isDisabled":true}`), adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_operation" {
		t.Fatalf("self disable = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+adminID, []byte(`{"isInstanceAdmin":false}`), adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_operation" {
		t.Fatalf("demote last admin = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Display name edit works and keeps admin privileges.
	recorder = env.do(http.MethodPatch, "/api/v1/admin/users/"+adminID, []byte(`{"displayName":"Renamed Admin"}`), adminCookie)
	if recorder.Code != http.StatusOK || decodeResponse[adminUserDTO](t, recorder).DisplayName != "Renamed Admin" {
		t.Fatalf("patch admin display name = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Promote bob to instance admin; now the original admin may demote self.
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+bob.ID, []byte(`{"isInstanceAdmin":true}`), adminCookie); recorder.Code != http.StatusOK || !decodeResponse[adminUserDTO](t, recorder).IsInstanceAdmin {
		t.Fatalf("promote bob = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+adminID, []byte(`{"isInstanceAdmin":false}`), adminCookie); recorder.Code != http.StatusOK {
		t.Fatalf("demote self with another admin = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Admin cookie no longer passes instance-admin middleware.
	if recorder := env.do(http.MethodGet, "/api/v1/admin/users", nil, adminCookie); recorder.Code != http.StatusForbidden {
		t.Fatalf("demoted admin list = %d", recorder.Code)
	}
	// Bob is now the last instance admin: cannot demote or disable self.
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+bob.ID, []byte(`{"isInstanceAdmin":false}`), bobCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_operation" {
		t.Fatalf("last admin self demote = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/admin/users/"+bob.ID, []byte(`{"isDisabled":true}`), bobCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_operation" {
		t.Fatalf("last admin self disable = %d, %s", recorder.Code, recorder.Body.String())
	}
}

func TestBootstrapFromEnvironmentPasswordCreatesDefaultAdmin(t *testing.T) {
	env := newTestEnv(t)
	// Rebuild the server against the same store with an environment password.
	key := bytes.Repeat([]byte{0x44}, 32)
	auth, err := NewAuth(env.store, key, "env-bootstrap-pass", WithBcryptCost(4), WithClock(func() time.Time { return env.now }))
	if err != nil {
		t.Fatalf("NewAuth with env password: %v", err)
	}
	needsSetup, err := auth.NeedsSetup(context.Background())
	if err != nil || needsSetup {
		t.Fatalf("NeedsSetup after env bootstrap = %v, %v", needsSetup, err)
	}
	// Legacy single-user client: password-only login works with username "admin".
	loginCookie, session := loginSuccessWithAuth(t, env, auth, "", "env-bootstrap-pass")
	if loginCookie == nil || session.User == nil || session.User.Username != "admin" || !session.User.IsInstanceAdmin || session.Workspace == nil || session.Workspace.Role != "owner" {
		t.Fatalf("bootstrap login session = %+v", session)
	}
	admin, err := env.store.GetUserByUsername(context.Background(), "admin")
	if err != nil || admin == nil {
		t.Fatalf("default admin user = %+v, %v", admin, err)
	}
	if !ComparePassword(admin.PasswordHash, "env-bootstrap-pass") || ComparePassword(admin.PasswordHash, "env-bootstrap-pass2") {
		t.Fatal("stored password hash does not match env password")
	}
}

func loginSuccessWithAuth(t *testing.T, env *testEnv, auth *Auth, username, password string) (*http.Cookie, sessionResponse) {
	t.Helper()
	session, err := auth.Login(context.Background(), username, password, "198.51.100.1")
	if err != nil {
		t.Fatalf("auth.Login: %v", err)
	}
	cookieValue, err := auth.NewSession(session.User.ID, session.Workspace.ID, session.SessionVer)
	if err != nil {
		t.Fatalf("NewSession: %v", err)
	}
	return &http.Cookie{Name: sessionCookieName, Value: cookieValue}, sessionResponse{
		Authenticated: true,
		User:          sessionUserDTO(session.User),
		Workspace:     &sessionWorkspace{ID: session.Workspace.ID, Name: session.Workspace.Name, Role: session.Role},
	}
}
