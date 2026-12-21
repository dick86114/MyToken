package providers

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

func TestProviderHTTPStatusMapping(t *testing.T) {
	providers := []string{"routin", "deepseek", "glm", "volcengine", "newAPI", "commandCode", "xiaomi", "opencode", "grsai"}
	type statusCase struct {
		name           string
		status         int
		retryAfter     func() string
		wantKind       model.ErrorKind
		wantStatusCode int
		wantRetryMin   time.Duration
		wantRetryMax   time.Duration
		wantUntyped    bool
	}
	cases := []statusCase{
		{name: "401", status: http.StatusUnauthorized, wantKind: model.ErrorUnauthorized, wantStatusCode: 401},
		{name: "403", status: http.StatusForbidden, wantKind: model.ErrorUnauthorized, wantStatusCode: 403},
		{
			name:           "429_seconds",
			status:         http.StatusTooManyRequests,
			retryAfter:     func() string { return "7" },
			wantKind:       model.ErrorRateLimited,
			wantStatusCode: 429,
			wantRetryMin:   7 * time.Second,
			wantRetryMax:   7 * time.Second,
		},
		{
			name:   "429_http_date",
			status: http.StatusTooManyRequests,
			retryAfter: func() string {
				return time.Now().Add(90 * time.Second).UTC().Format(http.TimeFormat)
			},
			wantKind:       model.ErrorRateLimited,
			wantStatusCode: 429,
			wantRetryMin:   85 * time.Second,
			wantRetryMax:   95 * time.Second,
		},
		{
			name:           "429_missing_retry_after",
			status:         http.StatusTooManyRequests,
			wantKind:       model.ErrorRateLimited,
			wantStatusCode: 429,
			wantRetryMin:   0,
			wantRetryMax:   0,
		},
		{name: "500", status: http.StatusInternalServerError, wantKind: model.ErrorProviderUnavailable, wantStatusCode: 500},
		{name: "503", status: http.StatusServiceUnavailable, wantKind: model.ErrorProviderUnavailable, wantStatusCode: 503},
		{name: "418", status: http.StatusTeapot, wantUntyped: true},
	}

	for _, providerID := range providers {
		providerID := providerID
		t.Run(providerID, func(t *testing.T) {
			testCase := firstCase(t, providerID)
			for _, scenario := range cases {
				scenario := scenario
				t.Run(scenario.name, func(t *testing.T) {
					server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
						if scenario.retryAfter != nil {
							w.Header().Set("Retry-After", scenario.retryAfter())
						}
						w.Header().Set("Content-Type", "application/json")
						w.WriteHeader(scenario.status)
						_, _ = w.Write([]byte(`{"error":{"message":"upstream rejected"}}`))
					}))
					defer server.Close()

					metadata := make(map[string]string, len(testCase.Credential.Metadata))
					for key, value := range testCase.Credential.Metadata {
						metadata[key] = strings.ReplaceAll(value, "${BASE_URL}", server.URL)
					}
					credential := model.Credential{
						ID:             "status-credential",
						ProviderID:     providerID,
						CredentialKind: testCase.Credential.CredentialKind,
						Metadata:       metadata,
					}
					provider := newProviderForFixture(t, providerID, server.Client(), server.URL)
					snapshot, err := provider.Fetch(context.Background(), credential, testCase.Credential.Secret)
					if err == nil {
						t.Fatalf("Fetch succeeded with HTTP %d: %+v", scenario.status, snapshot)
					}
					kind, typed := model.KindOf(err)
					if scenario.wantUntyped {
						if typed {
							t.Fatalf("HTTP %d mapped to typed error %q: %v", scenario.status, kind, err)
						}
						return
					}
					if !typed {
						t.Fatalf("HTTP %d error is not typed: %v", scenario.status, err)
					}
					if kind != scenario.wantKind {
						t.Fatalf("kind = %q, want %q (err: %v)", kind, scenario.wantKind, err)
					}
					var providerErr *model.ProviderError
					if !errors.As(err, &providerErr) {
						t.Fatalf("error is not *ProviderError: %v", err)
					}
					if providerErr.StatusCode != scenario.wantStatusCode {
						t.Errorf("statusCode = %d, want %d", providerErr.StatusCode, scenario.wantStatusCode)
					}
					if providerErr.RetryAfter < scenario.wantRetryMin || providerErr.RetryAfter > scenario.wantRetryMax {
						t.Errorf("retryAfter = %v, want between %v and %v",
							providerErr.RetryAfter, scenario.wantRetryMin, scenario.wantRetryMax)
					}
					if providerErr.Message == "" {
						t.Error("provider error message is empty")
					}
				})
			}
		})
	}
}

func newStatusServer(t *testing.T, status int, retryAfter string) *httptest.Server {
	t.Helper()
	return httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if retryAfter != "" {
			w.Header().Set("Retry-After", retryAfter)
		}
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(status)
		_, _ = w.Write([]byte(`{"error":{"message":"upstream rejected"}}`))
	}))
}

func TestRetryAfterParsing(t *testing.T) {
	now := time.Date(2026, 12, 1, 8, 0, 0, 0, time.UTC)
	cases := []struct {
		name   string
		header string
		want   time.Duration
	}{
		{name: "seconds", header: "120", want: 120 * time.Second},
		{name: "zero", header: "0", want: 0},
		{name: "invalid", header: "soon", want: 0},
		{name: "past_date", header: now.Add(-time.Minute).Format(http.TimeFormat), want: 0},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			if got := parseRetryAfter(testCase.header, now); got != testCase.want {
				t.Fatalf("parseRetryAfter(%q) = %v, want %v", testCase.header, got, testCase.want)
			}
		})
	}
	future := now.Add(90 * time.Second).UTC().Format(http.TimeFormat)
	if got := parseRetryAfter(future, now); got < 89*time.Second || got > 91*time.Second {
		t.Fatalf("parseRetryAfter(future) = %v", got)
	}
}
