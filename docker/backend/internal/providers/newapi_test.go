package providers

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

// newAPIStub serves the four endpoints the adapter calls and records the auth
// headers so the test proves the request contract, not just the parsing.
func newAPIStub(t *testing.T) (*httptest.Server, *[]http.Header) {
	t.Helper()
	headers := make([]http.Header, 0, 7)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		headers = append(headers, r.Header.Clone())
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/api/status":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"success": true,
				"data": map[string]any{
					"quota_per_unit":     "500000",
					"quota_display_type": "USD",
					"usd_exchange_rate":  "1",
				},
			})
		case "/api/user/self":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"success": true,
				"data": map[string]any{
					"quota":         "5000000",
					"used_quota":    "2500000",
					"request_count": 321,
					"group":         "default",
				},
			})
		case "/api/data/self":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"success": true,
				"data": []map[string]any{
					{"token_used": 1000, "count": 10, "quota": 500000},
				},
			})
		case "/api/log/self/stat":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"success": true,
				"data":    map[string]any{"quota": 500000, "rpm": 12, "tpm": 3456},
			})
		default:
			http.NotFound(w, r)
		}
	}))
	return server, &headers
}

func newAPICredential(baseURL, userID string) model.Credential {
	metadata := map[string]string{}
	if baseURL != "" {
		metadata["baseURL"] = baseURL
	}
	if userID != "" {
		metadata["userID"] = userID
	}
	return model.Credential{
		ID:             "newapi-test",
		ProviderID:     "newAPI",
		CredentialKind: "bearerAPIKey",
		Metadata:       metadata,
	}
}

func TestNewAPILocalStubSucceeds(t *testing.T) {
	server, headers := newAPIStub(t)
	defer server.Close()

	provider := NewNewAPI(Dependencies{HTTPClient: server.Client(), AllowPrivateUpstream: true})
	snapshot, err := provider.Fetch(context.Background(), newAPICredential(server.URL, "7"), "sk-test-newapi")
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Fatalf("health = %q", snapshot.HealthStatus)
	}
	if snapshot.PlanName != "New API · default" {
		t.Fatalf("plan = %q", snapshot.PlanName)
	}
	if len(snapshot.Metrics) != 12 {
		t.Fatalf("metrics = %d, want 12", len(snapshot.Metrics))
	}
	if len(*headers) != 7 {
		t.Fatalf("upstream requests = %d, want 7", len(*headers))
	}
	for index, header := range *headers {
		if header.Get("Authorization") != "Bearer sk-test-newapi" {
			t.Fatalf("request %d Authorization = %q", index, header.Get("Authorization"))
		}
		if header.Get("New-Api-User") != "7" {
			t.Fatalf("request %d New-Api-User = %q", index, header.Get("New-Api-User"))
		}
	}
}

func TestNewAPIConfigurationAndUpstreamErrors(t *testing.T) {
	validServer, _ := newAPIStub(t)
	defer validServer.Close()

	closed := httptest.NewServer(http.NotFoundHandler())
	closedURL := closed.URL
	closed.Close()

	unauthorized := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "unauthorized", http.StatusUnauthorized)
	}))
	defer unauthorized.Close()

	notFound := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.NotFound(w, r)
	}))
	defer notFound.Close()

	invalidJSON := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("<html>login page</html>"))
	}))
	defer invalidJSON.Close()

	cases := []struct {
		name          string
		credential    model.Credential
		allowPrivate  bool
		wantKind      model.ErrorKind
		wantTyped     bool
		wantStatus    int
		wantSubstring string
	}{
		{
			name:          "missing baseURL",
			credential:    newAPICredential("", "7"),
			wantKind:      model.ErrorInvalidCredential,
			wantTyped:     true,
			wantSubstring: "metadata.baseURL",
		},
		{
			name:          "missing userID",
			credential:    newAPICredential(validServer.URL, ""),
			allowPrivate:  true,
			wantKind:      model.ErrorInvalidCredential,
			wantTyped:     true,
			wantSubstring: "metadata.userID",
		},
		{
			name:          "non-positive userID",
			credential:    newAPICredential(validServer.URL, "0"),
			allowPrivate:  true,
			wantKind:      model.ErrorInvalidCredential,
			wantTyped:     true,
			wantSubstring: "userID must be a positive integer",
		},
		{
			name:          "private baseURL blocked",
			credential:    newAPICredential("http://127.0.0.1:9", "7"),
			wantKind:      model.ErrorInvalidCredential,
			wantTyped:     true,
			wantSubstring: "baseURL rejected",
		},
		{
			name:          "401",
			credential:    newAPICredential(unauthorized.URL, "7"),
			allowPrivate:  true,
			wantKind:      model.ErrorUnauthorized,
			wantTyped:     true,
			wantStatus:    http.StatusUnauthorized,
			wantSubstring: "/api/status",
		},
		{
			name:          "404 at wrong base path",
			credential:    newAPICredential(notFound.URL, "7"),
			allowPrivate:  true,
			wantSubstring: "/api/status",
		},
		{
			name:          "non-json login page",
			credential:    newAPICredential(invalidJSON.URL, "7"),
			allowPrivate:  true,
			wantSubstring: "invalid JSON response",
		},
		{
			name:          "unreachable upstream",
			credential:    newAPICredential(closedURL, "7"),
			allowPrivate:  true,
			wantKind:      model.ErrorProviderUnavailable,
			wantTyped:     true,
			wantSubstring: "upstream request failed",
		},
	}

	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			dependencies := Dependencies{
				HTTPClient:           validServer.Client(),
				AllowPrivateUpstream: testCase.allowPrivate,
			}
			provider := NewNewAPI(dependencies)
			_, err := provider.Fetch(context.Background(), testCase.credential, "sk-test")
			if err == nil {
				t.Fatal("Fetch succeeded, want an error")
			}
			if !strings.Contains(err.Error(), testCase.wantSubstring) {
				t.Fatalf("error = %q, want substring %q", err, testCase.wantSubstring)
			}
			kind, typed := model.KindOf(err)
			if testCase.wantTyped {
				if !typed || kind != testCase.wantKind {
					t.Fatalf("kind = %q (typed %v), want %q", kind, typed, testCase.wantKind)
				}
				if testCase.wantStatus != 0 {
					var providerErr *model.ProviderError
					if !errors.As(err, &providerErr) {
						t.Fatalf("error %v is not a ProviderError", err)
					}
					if providerErr.StatusCode != testCase.wantStatus {
						t.Fatalf("status = %d, want %d", providerErr.StatusCode, testCase.wantStatus)
					}
				}
			}
		})
	}
}
