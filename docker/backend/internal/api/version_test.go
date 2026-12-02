package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"

	"github.com/mytoken/server/internal/updatecheck"
)

func TestVersionEndpointReportsDockerHubUpdate(t *testing.T) {
	var calls atomic.Int32
	hub := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{
			"results": []map[string]string{
				{"name": "latest"},
				{"name": "0.0.6"},
				{"name": "0.0.7"},
				{"name": "0.0.8-rc.1"},
			},
		})
	}))
	defer hub.Close()

	checker := updatecheck.New(updatecheck.Options{
		Current: "0.0.6",
		Image:   updatecheck.DefaultImage,
		APIBase: hub.URL,
		Client:  hub.Client(),
	})
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.Version = "0.0.6"
		deps.UpdateChecker = checker
	})

	if recorder := env.do(http.MethodGet, "/api/v1/version", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("unauthenticated version status = %d, want 401", recorder.Code)
	}

	cookie := env.setupAdmin()
	recorder := env.do(http.MethodGet, "/api/v1/version", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("version status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if cacheControl := recorder.Header().Get("Cache-Control"); cacheControl != "no-store" {
		t.Fatalf("Cache-Control = %q, want no-store", cacheControl)
	}
	payload := decodeResponse[VersionResponse](t, recorder)
	if payload.Current != "0.0.6" {
		t.Fatalf("current = %q", payload.Current)
	}
	if payload.Latest == nil || *payload.Latest != "0.0.7" {
		t.Fatalf("latest = %v, want 0.0.7", payload.Latest)
	}
	if !payload.UpdateAvailable {
		t.Fatal("updateAvailable = false, want true")
	}
	if payload.Image != updatecheck.DefaultImage {
		t.Fatalf("image = %q", payload.Image)
	}

	// The checker cache serves the second request without another Hub call.
	if recorder := env.do(http.MethodGet, "/api/v1/version", nil, cookie); recorder.Code != http.StatusOK {
		t.Fatalf("second version status = %d", recorder.Code)
	}
	if calls.Load() != 1 {
		t.Fatalf("Docker Hub calls = %d, want 1", calls.Load())
	}
}

func TestVersionEndpointIsSilentWhenDockerHubFails(t *testing.T) {
	hub := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "unavailable", http.StatusServiceUnavailable)
	}))
	defer hub.Close()

	checker := updatecheck.New(updatecheck.Options{
		Current: "0.0.6",
		Image:   updatecheck.DefaultImage,
		APIBase: hub.URL,
		Client:  hub.Client(),
	})
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.Version = "0.0.6"
		deps.UpdateChecker = checker
	})
	cookie := env.setupAdmin()

	recorder := env.do(http.MethodGet, "/api/v1/version", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("version status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[VersionResponse](t, recorder)
	if payload.Current != "0.0.6" || payload.Latest != nil || payload.UpdateAvailable {
		t.Fatalf("failure payload = %+v", payload)
	}
}

func TestVersionEndpointWithoutCheckerReturnsCurrentOnly(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	recorder := env.do(http.MethodGet, "/api/v1/version", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("version status = %d", recorder.Code)
	}
	payload := decodeResponse[VersionResponse](t, recorder)
	if payload.Current == "" || payload.Latest != nil || payload.UpdateAvailable {
		t.Fatalf("payload = %+v", payload)
	}
}
