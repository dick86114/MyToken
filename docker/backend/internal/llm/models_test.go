package llm

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

const modelsTestKey = "sk-models-test-secret-9876"

type capturedModelsRequest struct {
	method           string
	path             string
	authorization    string
	apiKeyHeader     string
	anthropicVersion string
	keyQuery         string
}

func newModelsServer(t *testing.T, status int, body string) (*httptest.Server, func() capturedModelsRequest) {
	t.Helper()
	var mu sync.Mutex
	var last capturedModelsRequest
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		last = capturedModelsRequest{
			method:           r.Method,
			path:             r.URL.Path,
			authorization:    r.Header.Get("Authorization"),
			apiKeyHeader:     r.Header.Get("x-api-key"),
			anthropicVersion: r.Header.Get("anthropic-version"),
			keyQuery:         r.URL.Query().Get("key"),
		}
		mu.Unlock()
		if status != 0 {
			w.WriteHeader(status)
		}
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(server.Close)
	return server, func() capturedModelsRequest {
		mu.Lock()
		defer mu.Unlock()
		return last
	}
}

func mustModelsTarget(t *testing.T, provider, baseURL, key string) ModelsTarget {
	t.Helper()
	target, err := NormalizeModelsTarget(provider, baseURL, key, 2*time.Second)
	if err != nil {
		t.Fatalf("NormalizeModelsTarget(%s): %v", provider, err)
	}
	return target
}

func TestListModelsOpenAICompatible(t *testing.T) {
	server, last := newModelsServer(t, 0, `{"data":[
		{"id":"gpt-b"},{"id":"gpt-a"},{"id":"gpt-a"},{"id":"  "},{"id":"gpt-c"}
	]}`)
	models, err := ListModels(context.Background(), mustModelsTarget(t, "openai", server.URL, modelsTestKey))
	if err != nil {
		t.Fatalf("ListModels: %v", err)
	}
	if strings.Join(models, ",") != "gpt-a,gpt-b,gpt-c" {
		t.Fatalf("models = %v, want deduplicated alphabetical order", models)
	}
	request := last()
	if request.method != http.MethodGet || request.path != "/models" {
		t.Fatalf("request = %s %s", request.method, request.path)
	}
	if request.authorization != "Bearer "+modelsTestKey {
		t.Fatalf("authorization = %q", request.authorization)
	}
	if request.apiKeyHeader != "" || request.keyQuery != "" {
		t.Fatalf("unexpected provider headers: %+v", request)
	}
}

func TestListModelsAnthropic(t *testing.T) {
	server, last := newModelsServer(t, 0, `{"data":[{"id":"claude-b"},{"id":"claude-a"}]}`)
	models, err := ListModels(context.Background(), mustModelsTarget(t, "anthropic", server.URL, modelsTestKey))
	if err != nil {
		t.Fatalf("ListModels: %v", err)
	}
	if strings.Join(models, ",") != "claude-a,claude-b" {
		t.Fatalf("models = %v", models)
	}
	request := last()
	if request.method != http.MethodGet || request.path != "/v1/models" {
		t.Fatalf("request = %s %s", request.method, request.path)
	}
	if request.apiKeyHeader != modelsTestKey || request.anthropicVersion != "2023-06-01" {
		t.Fatalf("anthropic headers = %+v", request)
	}
	if request.authorization != "" {
		t.Fatalf("anthropic request must not send a Bearer header: %q", request.authorization)
	}
	if request.keyQuery != "" {
		t.Fatalf("anthropic request must not put the key in the query: %q", request.keyQuery)
	}
}

func TestListModelsGeminiFiltersAndStripsPrefix(t *testing.T) {
	server, last := newModelsServer(t, 0, `{"models":[
		{"name":"models/gemini-b","supportedGenerationMethods":["generateContent"]},
		{"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
		{"name":"models/gemini-a","supportedGenerationMethods":["generateContent","countTokens"]},
		{"name":"gemini-c","supportedGenerationMethods":["generateContent"]}
	]}`)
	models, err := ListModels(context.Background(), mustModelsTarget(t, "gemini", server.URL, modelsTestKey))
	if err != nil {
		t.Fatalf("ListModels: %v", err)
	}
	if strings.Join(models, ",") != "gemini-a,gemini-b,gemini-c" {
		t.Fatalf("models = %v, want generateContent models only", models)
	}
	request := last()
	if request.method != http.MethodGet || request.path != "/v1beta/models" {
		t.Fatalf("request = %s %s", request.method, request.path)
	}
	if request.keyQuery != modelsTestKey {
		t.Fatalf("query key = %q", request.keyQuery)
	}
	if request.authorization != "" || request.apiKeyHeader != "" {
		t.Fatalf("gemini request must not send auth headers: %+v", request)
	}
}

func TestListModelsOllamaFallsBackToTags(t *testing.T) {
	var mu sync.Mutex
	var paths []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		paths = append(paths, r.URL.Path)
		mu.Unlock()
		switch r.URL.Path {
		case "/v1/models":
			w.WriteHeader(http.StatusNotFound)
			_, _ = w.Write([]byte(`{"error":{"message":"not found"}}`))
		case "/api/tags":
			_, _ = w.Write([]byte(`{"models":[{"name":"qwen2.5"},{"name":"llama3.1:latest"}]}`))
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer server.Close()

	models, err := ListModels(context.Background(), mustModelsTarget(t, "ollama", server.URL+"/v1", ""))
	if err != nil {
		t.Fatalf("ListModels: %v", err)
	}
	if strings.Join(models, ",") != "llama3.1:latest,qwen2.5" {
		t.Fatalf("models = %v", models)
	}
	mu.Lock()
	defer mu.Unlock()
	if strings.Join(paths, ",") != "/v1/models,/api/tags" {
		t.Fatalf("paths = %v, want the tags fallback", paths)
	}
}

func TestListModelsClassifiedErrors(t *testing.T) {
	cases := []struct {
		name     string
		status   int
		body     string
		wantKind ErrorKind
	}{
		{name: "unauthorized", status: http.StatusUnauthorized, body: `{"error":{"message":"bad key ` + modelsTestKey + `"}}`, wantKind: KindUnauthorized},
		{name: "forbidden", status: http.StatusForbidden, body: `{"error":{"message":"forbidden"}}`, wantKind: KindUnauthorized},
		{name: "rate limited", status: http.StatusTooManyRequests, body: `{"error":{"message":"slow down"}}`, wantKind: KindRateLimited},
		{name: "upstream error", status: http.StatusInternalServerError, body: `{"error":{"message":"boom ` + modelsTestKey + ` at https://api.example.com/v1"}}`, wantKind: KindUnavailable},
		{name: "invalid json", status: http.StatusOK, body: `not-json`, wantKind: KindInvalidResponse},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			server, _ := newModelsServer(t, tc.status, tc.body)
			_, err := ListModels(context.Background(), mustModelsTarget(t, "openai", server.URL, modelsTestKey))
			if err == nil {
				t.Fatal("expected an error")
			}
			kind, classified := KindOf(err)
			if !classified || kind != tc.wantKind {
				t.Fatalf("kind = %q (%v), want %q; err = %v", kind, classified, tc.wantKind, err)
			}
			if strings.Contains(UserMessage(err), modelsTestKey) || strings.Contains(err.Error(), modelsTestKey) {
				t.Fatalf("error leaked the API key: %v", err)
			}
		})
	}
}

func TestListModelsUnreachable(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	url := server.URL
	server.Close()

	_, err := ListModels(context.Background(), mustModelsTarget(t, "openai", url, modelsTestKey))
	if err == nil {
		t.Fatal("expected a connection error")
	}
	if kind, _ := KindOf(err); kind != KindUnreachable {
		t.Fatalf("kind = %q, want %q", kind, KindUnreachable)
	}
}

func TestListModelsTimeoutIsNotUnreachable(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		time.Sleep(200 * time.Millisecond)
		_, _ = w.Write([]byte(`{"data":[]}`))
	}))
	defer server.Close()

	target, err := NormalizeModelsTarget("openai", server.URL, modelsTestKey, 50*time.Millisecond)
	if err != nil {
		t.Fatalf("NormalizeModelsTarget: %v", err)
	}
	_, err = ListModels(context.Background(), target)
	if kind, ok := KindOf(err); !ok || kind != KindTimeout {
		t.Fatalf("kind = %q (%v), error = %v", kind, ok, err)
	}
	if message := UserMessage(err); !strings.Contains(message, "模型响应超时") {
		t.Fatalf("message = %q", message)
	}
}

func TestListModelsRequiresKeyExceptOllama(t *testing.T) {
	_, err := ListModels(context.Background(), mustModelsTarget(t, "openai", "https://example.com/v1", ""))
	if err == nil {
		t.Fatal("expected a missing-key error")
	}
	if kind, _ := KindOf(err); kind != KindUnauthorized {
		t.Fatalf("kind = %q", kind)
	}
	if !strings.Contains(UserMessage(err), "API Key") {
		t.Fatalf("message = %q", UserMessage(err))
	}
}

func TestNormalizeModelsTarget(t *testing.T) {
	if _, err := NormalizeModelsTarget("bogus", "", "", 0); err == nil {
		t.Fatal("unknown provider must fail")
	}
	if _, err := NormalizeModelsTarget("custom", "", "", 0); err == nil {
		t.Fatal("custom without a base URL must fail")
	}
	if _, err := NormalizeModelsTarget("openai", "ftp://example.com", "", 0); err == nil {
		t.Fatal("non-http base URL must fail")
	}
	target, err := NormalizeModelsTarget("deepseek", "", "", 0)
	if err != nil {
		t.Fatalf("preset base URL: %v", err)
	}
	if target.BaseURL != "https://api.deepseek.com/v1" || target.Timeout != DefaultModelsTimeout {
		t.Fatalf("target = %+v", target)
	}
}
