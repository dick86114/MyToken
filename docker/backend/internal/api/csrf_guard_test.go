package api

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestSameOriginWriteGuardRejectsCrossSiteMutations(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()

	do := func(method, path string, body []byte, headers map[string]string) *httptest.ResponseRecorder {
		request := httptest.NewRequest(method, path, bytes.NewReader(body))
		request.Header.Set("Content-Type", "application/json")
		for key, value := range headers {
			request.Header.Set(key, value)
		}
		recorder := httptest.NewRecorder()
		env.handler.ServeHTTP(recorder, request)
		return recorder
	}
	loginBody := []byte(`{"username":"admin","password":"` + testPassword + `"}`)

	crossOrigin := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{"Origin": "https://evil.example"})
	if crossOrigin.Code != http.StatusForbidden {
		t.Fatalf("cross-origin login status = %d, body = %s", crossOrigin.Code, crossOrigin.Body.String())
	}
	crossSite := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{"Sec-Fetch-Site": "cross-site"})
	if crossSite.Code != http.StatusForbidden {
		t.Fatalf("cross-site login status = %d, body = %s", crossSite.Code, crossSite.Body.String())
	}
	sameSite := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{"Sec-Fetch-Site": "same-site"})
	if sameSite.Code != http.StatusForbidden {
		t.Fatalf("same-site login status = %d, body = %s", sameSite.Code, sameSite.Body.String())
	}
	badScheme := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{"Origin": "null"})
	if badScheme.Code != http.StatusForbidden {
		t.Fatalf("null origin login status = %d, body = %s", badScheme.Code, badScheme.Body.String())
	}

	// A same-origin browser request (Origin matches Host) and a same-origin
	// Sec-Fetch-Site are accepted.
	sameOrigin := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin":         "http://example.com",
		"Sec-Fetch-Site": "same-origin",
	})
	if sameOrigin.Code != http.StatusOK {
		t.Fatalf("same-origin login status = %d, body = %s", sameOrigin.Code, sameOrigin.Body.String())
	}
	// Requests without either header (CLI, API token, MCP clients) keep working.
	plain := do(http.MethodPost, "/api/auth/login", loginBody, nil)
	if plain.Code != http.StatusOK {
		t.Fatalf("headerless login status = %d, body = %s", plain.Code, plain.Body.String())
	}
	// A local Vite dev proxy rewrites Host but the browser still asserts
	// Sec-Fetch-Site: same-origin, so the origin mismatch is accepted.
	devProxy := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin":         "http://localhost:5173",
		"Sec-Fetch-Site": "same-origin",
	})
	if devProxy.Code != http.StatusOK {
		t.Fatalf("dev proxy login status = %d, body = %s", devProxy.Code, devProxy.Body.String())
	}
	// Arbitrary extension Origins are rejected by default, just like any other
	// cross-origin caller, until configured in MYTOKEN_EXTENSION_ORIGINS.
	extension := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin":         "chrome-extension://abcdefghijklmnopabcdefghijklmnop",
		"Sec-Fetch-Site": "cross-site",
	})
	if extension.Code != http.StatusForbidden {
		t.Fatalf("default extension login status = %d, want 403; body = %s", extension.Code, extension.Body.String())
	}
	extensionFirefox := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin": "moz-extension://12345678-1234-1234-1234-123456789abc",
	})
	if extensionFirefox.Code != http.StatusForbidden {
		t.Fatalf("default firefox extension login status = %d, want 403; body = %s", extensionFirefox.Code, extensionFirefox.Body.String())
	}
	// GET reads are not blocked even when a cross-site Origin header is present.
	crossGet := httptest.NewRequest(http.MethodGet, "/api/auth/session", nil)
	crossGet.Header.Set("Origin", "https://evil.example")
	crossGetRecorder := httptest.NewRecorder()
	env.handler.ServeHTTP(crossGetRecorder, crossGet)
	if crossGetRecorder.Code != http.StatusOK {
		t.Fatalf("cross-origin GET status = %d", crossGetRecorder.Code)
	}
}

func TestSameOriginWriteGuardAllowsWhitelistedExtensionOriginsAndHeaderlessBearer(t *testing.T) {
	const allowedChrome = "chrome-extension://abcdefghijklmnopabcdefghijklmnop"
	const allowedFirefox = "moz-extension://12345678-1234-1234-1234-123456789abc"
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.ExtensionOrigins = []string{allowedChrome, allowedFirefox}
	})
	cookie := env.setupAdmin()
	send := func(method, path string, body []byte, headers map[string]string) *httptest.ResponseRecorder {
		request := httptest.NewRequest(method, path, bytes.NewReader(body))
		request.Header.Set("Content-Type", "application/json")
		for key, value := range headers {
			request.Header.Set(key, value)
		}
		recorder := httptest.NewRecorder()
		env.handler.ServeHTTP(recorder, request)
		return recorder
	}
	loginBody := []byte(`{"username":"admin","password":"` + testPassword + `"}`)

	for label, headers := range map[string]map[string]string{
		"configured chrome":    {"Origin": allowedChrome, "Sec-Fetch-Site": "cross-site"},
		"configured firefox":   {"Origin": allowedFirefox},
		"configured uppercase": {"Origin": strings.ToUpper(allowedChrome), "Sec-Fetch-Site": "cross-site"},
	} {
		recorder := send(http.MethodPost, "/api/auth/login", loginBody, headers)
		if recorder.Code != http.StatusOK {
			t.Fatalf("%s login status = %d, body = %s", label, recorder.Code, recorder.Body.String())
		}
	}
	for _, origin := range []string{
		"chrome-extension://bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
		"moz-extension://87654321-4321-4321-4321-cba987654321",
		"safari-web-extension://ABCDEF00-0000-0000-0000-000000000000",
	} {
		for label, headers := range map[string]map[string]string{
			"with cross-site": {"Origin": origin, "Sec-Fetch-Site": "cross-site"},
			"origin only":     {"Origin": origin},
		} {
			recorder := send(http.MethodPost, "/api/auth/login", loginBody, headers)
			if recorder.Code != http.StatusForbidden {
				t.Fatalf("%s origin %s %s status = %d, want 403; body = %s", label, origin, label, recorder.Code, recorder.Body.String())
			}
		}
	}

	// A bearer-token CLI request without Origin/Sec-Fetch-Site still passes the
	// guard and reaches the refresh handler.
	_, token := createTokenForTest(t, env, cookie, `{"name":"Refresh","scopes":["refresh"]}`)
	request := httptest.NewRequest(http.MethodPost, "/api/v1/refresh", strings.NewReader(`{}`))
	request.Header.Set("Authorization", "Bearer "+token)
	request.Header.Set("Content-Type", "application/json")
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if recorder.Code != http.StatusOK {
		t.Fatalf("headerless bearer refresh status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
}
