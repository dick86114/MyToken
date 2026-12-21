package providers

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

const fixtureTimeout = 15 * time.Second

type fixtureFile struct {
	SchemaVersion int           `json:"schemaVersion"`
	ProviderID    string        `json:"providerId"`
	Cases         []fixtureCase `json:"cases"`
}

type fixtureCase struct {
	Name          string                `json:"name"`
	Credential    fixtureCredential     `json:"credential"`
	Responses     []fixtureResponse     `json:"responses"`
	Expected      fixtureExpectation    `json:"expected"`
	ExpectedError *fixtureExpectedError `json:"expectedError"`
}

type fixtureExpectedError struct {
	Kind            string `json:"kind"`
	MessageContains string `json:"messageContains"`
}

type fixtureCredential struct {
	CredentialKind string            `json:"credentialKind"`
	Secret         string            `json:"secret"`
	Metadata       map[string]string `json:"metadata"`
}

type fixtureResponse struct {
	Method               string            `json:"method"`
	Path                 string            `json:"path"`
	MatchQuery           map[string]string `json:"matchQuery"`
	Status               int               `json:"status"`
	Headers              map[string]string `json:"headers"`
	ExpectHeaders        map[string]string `json:"expectHeaders"`
	ExpectHeaderPrefixes map[string]string `json:"expectHeaderPrefixes"`
	TimeoutSeconds       int               `json:"timeoutSeconds"`
	Body                 json.RawMessage   `json:"body"`
}

type fixtureExpectation struct {
	Kind           string          `json:"kind"`
	PlanName       string          `json:"planName"`
	StatusText     string          `json:"statusText"`
	BillingMode    string          `json:"billingMode"`
	SubscriptionAt *int64          `json:"subscriptionEndAt"`
	AllowedModels  []string        `json:"allowedModels"`
	HealthStatus   string          `json:"healthStatus"`
	Metrics        []fixtureMetric `json:"metrics"`
}

type fixtureMetric struct {
	ID           string   `json:"id"`
	Label        string   `json:"label"`
	Semantic     string   `json:"semantic"`
	UsedPercent  *float64 `json:"usedPercent"`
	BalanceValue *float64 `json:"balanceValue"`
	Value        *float64 `json:"value"`
	Currency     string   `json:"currency"`
	ResetAt      *int64   `json:"resetAt"`
}

// fixtureResponsesDir resolves the Docker-only provider response fixtures.
func fixtureResponsesDir(t *testing.T) string {
	t.Helper()
	dir := filepath.Join("..", "..", "testdata", "provider-responses")
	if _, err := os.Stat(dir); err != nil {
		t.Fatalf("provider response fixtures not found at %s: %v", dir, err)
	}
	return dir
}

func loadFixtureFiles(t *testing.T) map[string]fixtureFile {
	t.Helper()
	paths, err := filepath.Glob(filepath.Join(fixtureResponsesDir(t), "*.json"))
	if err != nil {
		t.Fatalf("glob fixtures: %v", err)
	}
	files := make(map[string]fixtureFile, len(paths))
	for _, path := range paths {
		raw, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("read fixture %s: %v", path, err)
		}
		var fixture fixtureFile
		if err := json.Unmarshal(raw, &fixture); err != nil {
			t.Fatalf("decode fixture %s: %v", path, err)
		}
		if fixture.SchemaVersion != 1 {
			t.Fatalf("%s schemaVersion = %d", path, fixture.SchemaVersion)
		}
		if fixture.ProviderID == "" {
			t.Fatalf("%s has no providerId", path)
		}
		files[fixture.ProviderID] = fixture
	}
	return files
}

func firstCase(t *testing.T, providerID string) fixtureCase {
	t.Helper()
	fixture, ok := loadFixtureFiles(t)[providerID]
	if !ok {
		t.Fatalf("no provider response fixture for %s", providerID)
	}
	if len(fixture.Cases) == 0 {
		t.Fatalf("fixture %s has no cases", providerID)
	}
	return fixture.Cases[0]
}

type recordedRequest struct {
	method      string
	path        string
	query       url.Values
	headers     http.Header
	at          time.Time
	deadline    time.Time
	hasDeadline bool
}

type recordingTransport struct {
	base http.RoundTripper

	mu       sync.Mutex
	requests []recordedRequest
}

func (rt *recordingTransport) RoundTrip(request *http.Request) (*http.Response, error) {
	deadline, hasDeadline := request.Context().Deadline()
	record := recordedRequest{
		method:      request.Method,
		path:        request.URL.Path,
		query:       request.URL.Query(),
		headers:     request.Header.Clone(),
		at:          time.Now(),
		deadline:    deadline,
		hasDeadline: hasDeadline,
	}
	rt.mu.Lock()
	rt.requests = append(rt.requests, record)
	rt.mu.Unlock()

	return rt.base.RoundTrip(request)
}

func (rt *recordingTransport) snapshot() []recordedRequest {
	rt.mu.Lock()
	defer rt.mu.Unlock()
	return append([]recordedRequest(nil), rt.requests...)
}

func matchFixtureResponse(request *http.Request, responses []fixtureResponse) (int, bool) {
	query := request.URL.Query()
	for index, candidate := range responses {
		if !strings.EqualFold(candidate.Method, request.Method) || candidate.Path != request.URL.Path {
			continue
		}
		matched := true
		for key, want := range candidate.MatchQuery {
			if query.Get(key) != want {
				matched = false
				break
			}
		}
		if matched {
			return index, true
		}
	}
	return 0, false
}

func checkExpectedHeaders(t *testing.T, response fixtureResponse, request *http.Request) {
	t.Helper()
	for key, want := range response.ExpectHeaders {
		if got := request.Header.Get(key); got != want {
			t.Errorf("%s %s header %s = %q, want %q", request.Method, request.URL.Path, key, got, want)
		}
	}
	for key, prefix := range response.ExpectHeaderPrefixes {
		got := request.Header.Get(key)
		if got == "" {
			t.Errorf("%s %s header %s is missing", request.Method, request.URL.Path, key)
			continue
		}
		if !strings.HasPrefix(got, prefix) {
			t.Errorf("%s %s header %s = %q, want prefix %q", request.Method, request.URL.Path, key, got, prefix)
		}
	}
}

func newFixtureServer(
	t *testing.T,
	responses []fixtureResponse,
) (*httptest.Server, *recordingTransport, map[int]int) {
	t.Helper()
	var mu sync.Mutex
	seen := make(map[int]int)
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		index, ok := matchFixtureResponse(r, responses)
		if !ok {
			t.Errorf("unexpected upstream request %s %s?%s", r.Method, r.URL.Path, r.URL.RawQuery)
			http.Error(w, `{"error":"unexpected"}`, http.StatusNotFound)
			return
		}
		response := responses[index]
		checkExpectedHeaders(t, response, r)
		mu.Lock()
		seen[index]++
		mu.Unlock()
		for key, value := range response.Headers {
			w.Header().Set(key, value)
		}
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(response.Status)
		body := response.Body
		if len(body) == 0 {
			body = json.RawMessage(`{}`)
		}
		_, _ = w.Write(body)
	})
	server := httptest.NewServer(handler)
	baseTransport := server.Client().Transport
	recorder := &recordingTransport{base: baseTransport}
	return server, recorder, seen
}

func newProviderForFixture(t *testing.T, providerID string, client *http.Client, baseURL string) model.Provider {
	t.Helper()
	return newProviderWithDependencies(t, providerID, Dependencies{
		HTTPClient:           client,
		BaseURL:              baseURL,
		AllowPrivateUpstream: true,
	})
}

func newProviderWithDependencies(t *testing.T, providerID string, dependencies Dependencies) model.Provider {
	t.Helper()
	switch providerID {
	case "routin":
		return NewRoutin(dependencies)
	case "deepseek":
		return NewDeepSeek(dependencies)
	case "glm":
		return NewGLM(dependencies)
	case "volcengine":
		return NewVolcengine(dependencies)
	case "newAPI":
		return NewNewAPI(dependencies)
	case "commandCode":
		return NewCommandCode(dependencies)
	case "xiaomi":
		return NewXiaomi(dependencies)
	case "opencode":
		return NewOpenCode(dependencies)
	case "stepfun":
		return NewStepFun(dependencies)
	case "minimax":
		return NewMiniMax(dependencies)
	case "opendesign":
		return NewOpenDesign(dependencies)
	case "grsai":
		return NewGrsai(dependencies)
	default:
		t.Fatalf("unknown provider %q", providerID)
		return nil
	}
}

func TestProviderFixtures(t *testing.T) {
	files := loadFixtureFiles(t)
	wantProviders := []string{"routin", "deepseek", "glm", "volcengine", "newAPI", "commandCode", "xiaomi", "opencode", "stepfun", "minimax", "opendesign", "grsai"}
	for _, providerID := range wantProviders {
		fixture, ok := files[providerID]
		if !ok {
			t.Fatalf("missing provider response fixture for %s", providerID)
		}
		t.Run(providerID, func(t *testing.T) {
			for _, testCase := range fixture.Cases {
				testCase := testCase
				t.Run(testCase.Name, func(t *testing.T) {
					server, recorder, seen := newFixtureServer(t, testCase.Responses)
					defer server.Close()

					metadata := make(map[string]string, len(testCase.Credential.Metadata))
					for key, value := range testCase.Credential.Metadata {
						metadata[key] = strings.ReplaceAll(value, "${BASE_URL}", server.URL)
					}
					credential := model.Credential{
						ID:             "fixture-credential",
						ProviderID:     fixture.ProviderID,
						CredentialKind: testCase.Credential.CredentialKind,
						Metadata:       metadata,
					}
					client := &http.Client{Transport: recorder}
					provider := newProviderForFixture(t, fixture.ProviderID, client, server.URL)
					if provider.ID() != fixture.ProviderID {
						t.Fatalf("provider ID = %q", provider.ID())
					}

					snapshot, err := provider.Fetch(context.Background(), credential, testCase.Credential.Secret)
					if testCase.ExpectedError != nil {
						assertFixtureError(t, err, testCase.ExpectedError, testCase.Credential.Secret)
					} else {
						if err != nil {
							t.Fatalf("Fetch: %v", err)
						}
						assertSnapshotMatches(t, snapshot, testCase.Expected)
					}

					for index, response := range testCase.Responses {
						if seen[index] == 0 {
							t.Errorf("fixture response %s %s was never requested", response.Method, response.Path)
						}
					}
					assertRequestTimeouts(t, recorder.snapshot(), testCase.Responses)
				})
			}
		})
	}
}

func assertRequestTimeouts(t *testing.T, requests []recordedRequest, responses []fixtureResponse) {
	t.Helper()
	for _, request := range requests {
		if !request.hasDeadline {
			t.Errorf("%s %s has no request deadline", request.method, request.path)
			continue
		}
		index, ok := matchRecordedResponse(request, responses)
		if !ok {
			continue
		}
		expected := fixtureTimeout
		if responses[index].TimeoutSeconds > 0 {
			expected = time.Duration(responses[index].TimeoutSeconds) * time.Second
		}
		remaining := request.deadline.Sub(request.at)
		if remaining < expected-time.Second || remaining > expected+time.Second {
			t.Errorf("%s %s timeout = %v, want %v", request.method, request.path, remaining, expected)
		}
	}
}

func matchRecordedResponse(request recordedRequest, responses []fixtureResponse) (int, bool) {
	for index, candidate := range responses {
		if !strings.EqualFold(candidate.Method, request.method) || candidate.Path != request.path {
			continue
		}
		matched := true
		for key, want := range candidate.MatchQuery {
			if request.query.Get(key) != want {
				matched = false
				break
			}
		}
		if matched {
			return index, true
		}
	}
	return 0, false
}

func assertFixtureError(
	t *testing.T,
	err error,
	expected *fixtureExpectedError,
	secret string,
) {
	t.Helper()
	if err == nil {
		t.Fatal("Fetch succeeded, want error")
	}
	if secret != "" && strings.Contains(err.Error(), secret) {
		t.Fatalf("error leaked the secret: %v", err)
	}
	kind, typed := model.KindOf(err)
	switch expected.Kind {
	case "unauthorized":
		if !typed || kind != model.ErrorUnauthorized {
			t.Fatalf("error = %v (kind %q, typed %v), want unauthorized", err, kind, typed)
		}
	case "rate_limited":
		if !typed || kind != model.ErrorRateLimited {
			t.Fatalf("error = %v (kind %q, typed %v), want rate_limited", err, kind, typed)
		}
	case "provider_unavailable":
		if !typed || kind != model.ErrorProviderUnavailable {
			t.Fatalf("error = %v (kind %q, typed %v), want provider_unavailable", err, kind, typed)
		}
	case "provider_message":
		if typed {
			t.Fatalf("error = %v (kind %q), want untyped provider message", err, kind)
		}
	case "invalid_response":
		if typed {
			t.Fatalf("error = %v (kind %q), want untyped invalid response", err, kind)
		}
	default:
		t.Fatalf("unknown expectedError kind %q", expected.Kind)
	}
	if expected.MessageContains != "" && !strings.Contains(err.Error(), expected.MessageContains) {
		t.Fatalf("error = %v, want message containing %q", err, expected.MessageContains)
	}
}

func assertSnapshotMatches(t *testing.T, snapshot model.Snapshot, expected fixtureExpectation) {
	t.Helper()
	snapshot.Normalize()
	if string(snapshot.Kind) != expected.Kind {
		t.Errorf("kind = %q, want %q", snapshot.Kind, expected.Kind)
	}
	if snapshot.PlanName != expected.PlanName {
		t.Errorf("planName = %q, want %q", snapshot.PlanName, expected.PlanName)
	}
	if snapshot.StatusText != expected.StatusText {
		t.Errorf("statusText = %q, want %q", snapshot.StatusText, expected.StatusText)
	}
	if snapshot.BillingMode != expected.BillingMode {
		t.Errorf("billingMode = %q, want %q", snapshot.BillingMode, expected.BillingMode)
	}
	checkInt64Ptr(t, "subscriptionEndAt", snapshot.SubscriptionEndAt, expected.SubscriptionAt)
	wantModels := expected.AllowedModels
	if wantModels == nil {
		wantModels = []string{}
	}
	if !slices.Equal(snapshot.AllowedModels, wantModels) {
		t.Errorf("allowedModels = %v, want %v", snapshot.AllowedModels, wantModels)
	}
	if expected.HealthStatus != "" && string(snapshot.HealthStatus) != expected.HealthStatus {
		t.Errorf("healthStatus = %q, want %q", snapshot.HealthStatus, expected.HealthStatus)
	}
	if snapshot.FetchedAt == 0 {
		t.Error("fetchedAt was not set")
	}
	if len(snapshot.Metrics) != len(expected.Metrics) {
		t.Fatalf("metrics = %d, want %d: %+v", len(snapshot.Metrics), len(expected.Metrics), snapshot.Metrics)
	}
	for index, want := range expected.Metrics {
		got := snapshot.Metrics[index]
		checkMetric(t, index, got, want)
	}
}

func checkMetric(t *testing.T, index int, got model.NormalizedUsageMetric, want fixtureMetric) {
	t.Helper()
	if got.ID != want.ID {
		t.Errorf("metric[%d].id = %q, want %q", index, got.ID, want.ID)
	}
	if got.Label != want.Label {
		t.Errorf("metric[%d].label = %q, want %q", index, got.Label, want.Label)
	}
	if string(got.Semantic) != want.Semantic {
		t.Errorf("metric[%d].semantic = %q, want %q", index, got.Semantic, want.Semantic)
	}
	checkFloatPtr(t, "metric["+want.ID+"].usedPercent", got.UsedPercent, want.UsedPercent)
	checkFloatPtr(t, "metric["+want.ID+"].balanceValue", got.BalanceValue, want.BalanceValue)
	checkFloatPtr(t, "metric["+want.ID+"].value", got.Value, want.Value)
	if got.Currency != want.Currency {
		t.Errorf("metric[%d].currency = %q, want %q", index, got.Currency, want.Currency)
	}
	checkInt64Ptr(t, "metric["+want.ID+"].resetAt", got.ResetAt, want.ResetAt)
}

func checkFloatPtr(t *testing.T, name string, got, want *float64) {
	t.Helper()
	switch {
	case got == nil && want == nil:
		return
	case got == nil || want == nil:
		t.Errorf("%s = %v, want %v", name, got, want)
	case abs(*got-*want) > 1e-9:
		t.Errorf("%s = %v, want %v", name, *got, *want)
	}
}

func checkInt64Ptr(t *testing.T, name string, got, want *int64) {
	t.Helper()
	switch {
	case got == nil && want == nil:
		return
	case got == nil || want == nil:
		t.Errorf("%s = %v, want %v", name, got, want)
	case *got != *want:
		t.Errorf("%s = %d, want %d", name, *got, *want)
	}
}

func abs(value float64) float64 {
	if value < 0 {
		return -value
	}
	return value
}
