package api

import (
	"bytes"
	"net/http"
	"net/http/httptest"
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
	// The Chrome extension's Docker sync posts from its service worker
	// (Origin: chrome-extension://...), even though Sec-Fetch-Site is cross-site.
	extension := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin":         "chrome-extension://abcdefghijklmnopabcdefghijklmnop",
		"Sec-Fetch-Site": "cross-site",
	})
	if extension.Code != http.StatusOK {
		t.Fatalf("extension login status = %d, body = %s", extension.Code, extension.Body.String())
	}
	extensionFirefox := do(http.MethodPost, "/api/auth/login", loginBody, map[string]string{
		"Origin": "moz-extension://12345678-1234-1234-1234-123456789abc",
	})
	if extensionFirefox.Code != http.StatusOK {
		t.Fatalf("firefox extension login status = %d, body = %s", extensionFirefox.Code, extensionFirefox.Body.String())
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
