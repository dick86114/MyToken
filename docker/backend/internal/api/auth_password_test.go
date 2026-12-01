package api

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/bcrypt"
)

const newTestPassword = "correct-battery-staple"

func changePasswordBody(current, next string) []byte {
	return []byte(`{"currentPassword":"` + current + `","newPassword":"` + next + `"}`)
}

func loginBody(password string) []byte {
	return []byte(`{"password":"` + password + `"}`)
}

func TestChangePasswordRequiresSession(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()

	recorder := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody(testPassword, newTestPassword), nil)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated change = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "unauthorized" {
		t.Fatalf("error code = %q", payload.Error.Code)
	}
}

func TestChangePasswordRejectsWrongCurrentPassword(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	recorder := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody("wrong-password", newTestPassword), cookie)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("wrong current password = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "invalid_credentials" {
		t.Fatalf("error code = %q", payload.Error.Code)
	}

	// The failed attempt must not rotate anything: the old password still logs in.
	login := env.do(http.MethodPost, "/api/auth/login", loginBody(testPassword), nil)
	if login.Code != http.StatusOK {
		t.Fatalf("login with old password = %d, body = %s", login.Code, login.Body.String())
	}
}

func TestChangePasswordValidatesNewPassword(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	cases := []struct {
		name string
		body []byte
	}{
		{"too short", changePasswordBody(testPassword, "short")},
		{"too long", changePasswordBody(testPassword, strings.Repeat("a", maxPasswordBytes+1))},
		{"same as current", changePasswordBody(testPassword, testPassword)},
		{"bad json", []byte(`{"currentPassword":`)},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := env.do(http.MethodPost, "/api/v1/auth/password", testCase.body, cookie)
			payload := decodeResponse[errorPayload](t, recorder)
			switch testCase.name {
			case "bad json":
				if recorder.Code != http.StatusBadRequest || payload.Error.Code != "invalid_json" {
					t.Fatalf("bad json = %d %q", recorder.Code, payload.Error.Code)
				}
			default:
				if recorder.Code != http.StatusBadRequest || payload.Error.Code != "weak_password" {
					t.Fatalf("%s = %d %q", testCase.name, recorder.Code, payload.Error.Code)
				}
			}
			if strings.Contains(payload.Error.Message, "$2a$") {
				t.Fatalf("error message leaked a hash: %q", payload.Error.Message)
			}
		})
	}

	// None of the rejected requests changed the password.
	login := env.do(http.MethodPost, "/api/auth/login", loginBody(testPassword), nil)
	if login.Code != http.StatusOK {
		t.Fatalf("login after rejected changes = %d", login.Code)
	}
}

func TestChangePasswordRotatesSessions(t *testing.T) {
	env := newTestEnv(t)
	firstCookie := env.setupAdmin()

	// A second signed-in browser, to prove all other sessions die.
	secondLogin := env.do(http.MethodPost, "/api/auth/login", loginBody(testPassword), nil)
	if secondLogin.Code != http.StatusOK {
		t.Fatalf("second login = %d", secondLogin.Code)
	}
	secondCookie := sessionCookieFrom(t, secondLogin)

	recorder := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody(testPassword, newTestPassword), firstCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("change password = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	body := recorder.Body.String()
	if strings.Contains(body, newTestPassword) || strings.Contains(body, testPassword) || strings.Contains(body, "$2a$") {
		t.Fatalf("response leaked password material: %s", body)
	}
	session := decodeResponse[sessionResponse](t, recorder)
	if !session.Authenticated || session.NeedsSetup {
		t.Fatalf("change response = %+v", session)
	}
	freshCookie := sessionCookieFrom(t, recorder)
	if freshCookie.Value == firstCookie.Value {
		t.Fatal("change password reissued the same cookie value")
	}

	for name, cookie := range map[string]*http.Cookie{"old setup session": firstCookie, "second login session": secondCookie} {
		if got := env.do(http.MethodGet, "/api/v1/summary", nil, cookie).Code; got != http.StatusUnauthorized {
			t.Fatalf("%s after change = %d, want 401", name, got)
		}
	}
	if got := env.do(http.MethodGet, "/api/v1/summary", nil, freshCookie).Code; got != http.StatusOK {
		t.Fatalf("fresh cookie after change = %d, want 200", got)
	}

	oldLogin := env.do(http.MethodPost, "/api/auth/login", loginBody(testPassword), nil)
	if oldLogin.Code != http.StatusUnauthorized {
		t.Fatalf("login with old password = %d, want 401", oldLogin.Code)
	}
	if payload := decodeResponse[errorPayload](t, oldLogin); payload.Error.Code != "invalid_credentials" {
		t.Fatalf("old password error code = %q", payload.Error.Code)
	}
	newLogin := env.do(http.MethodPost, "/api/auth/login", loginBody(newTestPassword), nil)
	if newLogin.Code != http.StatusOK {
		t.Fatalf("login with new password = %d, body = %s", newLogin.Code, newLogin.Body.String())
	}
}

func TestChangePasswordAppliesLoginLockout(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	for attempt := 1; attempt <= maxLoginFailures; attempt++ {
		recorder := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody("wrong-password", newTestPassword), cookie)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d = %d", attempt, recorder.Code)
		}
	}
	locked := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody(testPassword, newTestPassword), cookie)
	if locked.Code != http.StatusTooManyRequests {
		t.Fatalf("locked change = %d, body = %s", locked.Code, locked.Body.String())
	}
	if retryAfter := locked.Header().Get("Retry-After"); retryAfter == "" {
		t.Fatal("Retry-After header missing")
	}
	if payload := decodeResponse[errorPayload](t, locked); payload.Error.Code != "locked" {
		t.Fatalf("locked error code = %q", payload.Error.Code)
	}

	env.now = env.now.Add(loginLockoutDuration + time.Second)
	recovered := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody(testPassword, newTestPassword), cookie)
	if recovered.Code != http.StatusOK {
		t.Fatalf("post-lockout change = %d, body = %s", recovered.Code, recovered.Body.String())
	}
}

func TestPasswordPersistsAcrossRestartUnlessForceReset(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	if resp := env.do(http.MethodPost, "/api/v1/auth/password", changePasswordBody(testPassword, newTestPassword), cookie); resp.Code != http.StatusOK {
		t.Fatalf("change password = %d, body = %s", resp.Code, resp.Body.String())
	}

	// Restart with non-empty MYTOKEN_ADMIN_PASSWORD and forceReset=false: DB hash must stay intact.
	key := bytes.Repeat([]byte{0x44}, 32)
	keptAuth, err := NewAuth(env.store, key, "env-default-password", WithBcryptCost(bcrypt.MinCost), WithClock(func() time.Time { return env.now }))
	if err != nil {
		t.Fatalf("NewAuth restart: %v", err)
	}
	keptServer, err := New(Deps{
		Store:     env.store,
		Cipher:    env.cipher,
		Auth:      keptAuth,
		Scheduler: env.sched,
		Transfer:  env.transfer,
	})
	if err != nil {
		t.Fatalf("New server: %v", err)
	}
	keptHandler := keptServer.Router()

	tryLogin := func(handler http.Handler, password string) int {
		req := httptest.NewRequest(http.MethodPost, "/api/auth/login", bytes.NewReader(loginBody(password)))
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, req)
		return rec.Code
	}
	if code := tryLogin(keptHandler, newTestPassword); code != http.StatusOK {
		t.Fatalf("login with changed password after restart = %d, want 200", code)
	}
	if code := tryLogin(keptHandler, "env-default-password"); code != http.StatusUnauthorized {
		t.Fatalf("login with env password after restart = %d, want 401", code)
	}

	// Restart with MYTOKEN_FORCE_RESET_PASSWORD=true: overrides DB password with env value.
	resetAuth, err := NewAuth(env.store, key, "env-default-password",
		WithBcryptCost(bcrypt.MinCost),
		WithClock(func() time.Time { return env.now }),
		WithForceResetPassword(true),
	)
	if err != nil {
		t.Fatalf("NewAuth force reset: %v", err)
	}
	resetServer, err := New(Deps{
		Store:     env.store,
		Cipher:    env.cipher,
		Auth:      resetAuth,
		Scheduler: env.sched,
		Transfer:  env.transfer,
	})
	if err != nil {
		t.Fatalf("New reset server: %v", err)
	}
	resetHandler := resetServer.Router()
	if code := tryLogin(resetHandler, "env-default-password"); code != http.StatusOK {
		t.Fatalf("login with force-reset env password = %d, want 200", code)
	}
	if code := tryLogin(resetHandler, newTestPassword); code != http.StatusUnauthorized {
		t.Fatalf("old changed password still accepted after force reset = %d", code)
	}
}
