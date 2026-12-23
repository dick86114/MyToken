package api

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"strconv"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func postLoginWithRemoteXFF(t *testing.T, env *testEnv, remoteAddr, xff, username, password string) *httptest.ResponseRecorder {
	t.Helper()
	request := httptest.NewRequest(http.MethodPost, "/api/auth/login", bytes.NewReader(loginRequestJSON(t, username, password)))
	request.Header.Set("Content-Type", "application/json")
	if remoteAddr != "" {
		request.RemoteAddr = remoteAddr
	}
	if xff != "" {
		request.Header.Set("X-Forwarded-For", xff)
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func TestResolveClientIPTrustedProxyChain(t *testing.T) {
	trusted := []netip.Prefix{
		netip.MustParsePrefix("127.0.0.1/32"),
		netip.MustParsePrefix("10.0.0.0/8"),
	}
	newRequest := func(remote, xff string) *http.Request {
		request := httptest.NewRequest(http.MethodGet, "/", nil)
		request.RemoteAddr = remote
		if xff != "" {
			request.Header.Set("X-Forwarded-For", xff)
		}
		return request
	}

	cases := []struct {
		name     string
		remote   string
		xff      string
		trusted  []netip.Prefix
		expected string
	}{
		{name: "untrusted peer ignores xff", remote: "198.51.100.20:4321", xff: "203.0.113.7", trusted: nil, expected: "198.51.100.20"},
		{name: "trusted peer no xff", remote: "127.0.0.1:4321", trusted: trusted, expected: "127.0.0.1"},
		{name: "trusted peer single xff", remote: "127.0.0.1:4321", xff: "203.0.113.7", trusted: trusted, expected: "203.0.113.7"},
		{name: "trusted chain skips trusted hops", remote: "127.0.0.1:4321", xff: "203.0.113.7, 10.1.2.3", trusted: trusted, expected: "203.0.113.7"},
		{name: "spoofed left entry ignored", remote: "127.0.0.1:4321", xff: "1.2.3.4, 203.0.113.7", trusted: trusted, expected: "203.0.113.7"},
		{name: "multiple headers joined", remote: "127.0.0.1:4321", xff: "203.0.113.7, 10.1.2.3", trusted: trusted, expected: "203.0.113.7"},
		{name: "ipv6 client", remote: "127.0.0.1:4321", xff: "2001:db8::1", trusted: trusted, expected: "2001:db8::1"},
		{name: "trusted peer with port in xff", remote: "127.0.0.1:4321", xff: "203.0.113.7:5555", trusted: trusted, expected: "203.0.113.7"},
		{name: "malformed xff falls back to peer", remote: "127.0.0.1:4321", xff: "not-an-ip", trusted: trusted, expected: "127.0.0.1"},
		{name: "all hops trusted returns leftmost", remote: "127.0.0.1:4321", xff: "10.0.0.5, 10.0.0.6", trusted: trusted, expected: "10.0.0.5"},
		{name: "unparsable peer keeps legacy host", remote: "proxy.local:8080", xff: "203.0.113.7", trusted: nil, expected: "proxy.local"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			request := newRequest(tc.remote, tc.xff)
			if got := resolveClientIP(request, tc.trusted); got != tc.expected {
				t.Fatalf("resolveClientIP = %q, want %q", got, tc.expected)
			}
		})
	}

	// Multiple X-Forwarded-For headers are equivalent to one comma-separated header.
	request := newRequest("127.0.0.1:4321", "")
	request.Header.Add("X-Forwarded-For", "203.0.113.7")
	request.Header.Add("X-Forwarded-For", "10.1.2.3")
	if got := resolveClientIP(request, trusted); got != "203.0.113.7" {
		t.Fatalf("multiple headers resolveClientIP = %q", got)
	}
}

func TestLoginLockoutIsPerClientIPBehindTrustedProxy(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.TrustedProxies = []netip.Prefix{netip.MustParsePrefix("127.0.0.1/32")}
	})
	env.setupAdmin()

	for attempt := 0; attempt < maxLoginFailures; attempt++ {
		recorder := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", "198.51.100.10", "admin", "wrong-password")
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("failure %d = %d, %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	locked := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", "198.51.100.10", "admin", "wrong-password")
	if locked.Code != http.StatusTooManyRequests || decodeResponse[errorPayload](t, locked).Error.Code != "locked" {
		t.Fatalf("same client after %d failures = %d, %s", maxLoginFailures, locked.Code, locked.Body.String())
	}

	// A different real client behind the same proxy is not locked out.
	other := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", "198.51.100.11", "admin", "wrong-password")
	if other.Code != http.StatusUnauthorized || decodeResponse[errorPayload](t, other).Error.Code != "invalid_credentials" {
		t.Fatalf("other client login = %d, %s", other.Code, other.Body.String())
	}
	success := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", "198.51.100.11", "admin", testPassword)
	if success.Code != http.StatusOK {
		t.Fatalf("other client success = %d, %s", success.Code, success.Body.String())
	}
}

func TestLoginLockoutIgnoresForwardedForWhenProxyUntrusted(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	for attempt := 0; attempt < maxLoginFailures; attempt++ {
		xff := "198.51.100." + strconv.Itoa(attempt+1)
		recorder := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", xff, "admin", "wrong-password")
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("failure %d = %d, %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	// Even a fresh X-Forwarded-For value shares the untrusted peer bucket.
	locked := postLoginWithRemoteXFF(t, env, "127.0.0.1:4000", "198.51.100.99", "admin", "wrong-password")
	if locked.Code != http.StatusTooManyRequests || decodeResponse[errorPayload](t, locked).Error.Code != "locked" {
		t.Fatalf("untrusted peer after failures = %d, %s", locked.Code, locked.Body.String())
	}
}

func TestLoginRateLimitPerIP(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.LoginRateLimit = 2
	})
	env.setupAdmin()

	for attempt := 0; attempt < 2; attempt++ {
		recorder := postLoginWithRemoteXFF(t, env, "198.51.100.10:4000", "", "admin", "wrong-password")
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d = %d, %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	limited := postLoginWithRemoteXFF(t, env, "198.51.100.10:4000", "", "admin", "wrong-password")
	if limited.Code != http.StatusTooManyRequests {
		t.Fatalf("limited login = %d, %s", limited.Code, limited.Body.String())
	}
	if payload := decodeResponse[errorPayload](t, limited); payload.Error.Code != "rate_limited" {
		t.Fatalf("limited login code = %q, want rate_limited", payload.Error.Code)
	}
	if limited.Header().Get("Retry-After") == "" {
		t.Fatal("rate limited login has no Retry-After")
	}
	// The IP budget is separate from the username+IP lockout: another IP still
	// reaches the credential check.
	other := postLoginWithRemoteXFF(t, env, "198.51.100.11:4000", "", "admin", testPassword)
	if other.Code != http.StatusOK {
		t.Fatalf("other IP login = %d, %s", other.Code, other.Body.String())
	}
}

func TestAnonymousRateLimitIncludesEmbedTokenHash(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.AnonymousRateLimit = 2
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			RequireToken:     true,
			ForceHideBalance: true,
			FrameAncestors:   "'self'",
		}
	})
	cookie := env.setupAdmin()
	seedPublicAccount(t, env, "cred-percent", "GLM", "glm", model.HealthNormal, "",
		publicPercentMetric("fiveHour", "5 小时", 32))
	_, tokenA := createTokenForTest(t, env, cookie, `{"name":"Embed A","scopes":["embed"]}`)
	_, tokenB := createTokenForTest(t, env, cookie, `{"name":"Embed B","scopes":["embed"]}`)

	embedPath := func(token string) string { return "/embed?token=" + url.QueryEscape(token) }
	summaryPath := func(token string) string {
		return "/api/v1/embed/summary?token=" + url.QueryEscape(token)
	}
	badgePath := func(token string) string {
		return "/badge/summary.svg?token=" + url.QueryEscape(token)
	}

	// Two requests from the same IP for token A exhaust both the IP and token A
	// buckets for the embed-page scope.
	for index := 0; index < 2; index++ {
		if recorder := anonymousRequest(env, http.MethodGet, embedPath(tokenA), "198.51.100.10:4000"); recorder.Code != http.StatusOK {
			t.Fatalf("embed page %d = %d, %s", index, recorder.Code, recorder.Body.String())
		}
	}
	// A different IP using the same token shares the hashed token bucket.
	if recorder := anonymousRequest(env, http.MethodGet, embedPath(tokenA), "198.51.100.11:4000"); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("same token from second IP = %d, want 429", recorder.Code)
	}
	// A different token from a fresh IP gets its own budget.
	if recorder := anonymousRequest(env, http.MethodGet, embedPath(tokenB), "198.51.100.12:4000"); recorder.Code != http.StatusOK {
		t.Fatalf("different token from fresh IP = %d, %s", recorder.Code, recorder.Body.String())
	}
	// The original IP's bucket is still keyed separately.
	if recorder := anonymousRequest(env, http.MethodGet, embedPath(tokenB), "198.51.100.10:4000"); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("exhausted IP with new token = %d, want 429", recorder.Code)
	}

	// The same token-hash dimension applies to embed summary and badge scopes.
	for index := 0; index < 2; index++ {
		if recorder := anonymousRequest(env, http.MethodGet, summaryPath(tokenA), "198.51.100.13:4000"); recorder.Code != http.StatusOK {
			t.Fatalf("embed summary %d = %d, %s", index, recorder.Code, recorder.Body.String())
		}
	}
	if recorder := anonymousRequest(env, http.MethodGet, summaryPath(tokenA), "198.51.100.14:4000"); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("embed summary same token second IP = %d, want 429", recorder.Code)
	}
	for index := 0; index < 2; index++ {
		if recorder := anonymousRequest(env, http.MethodGet, badgePath(tokenA), "198.51.100.15:4000"); recorder.Code != http.StatusOK {
			t.Fatalf("badge %d = %d, %s", index, recorder.Code, recorder.Body.String())
		}
	}
	if recorder := anonymousRequest(env, http.MethodGet, badgePath(tokenA), "198.51.100.16:4000"); recorder.Code != http.StatusTooManyRequests {
		t.Fatalf("badge same token second IP = %d, want 429", recorder.Code)
	}
}
