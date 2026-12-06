package llm

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestNormalizePresets(t *testing.T) {
	cases := map[string]struct {
		provider   Provider
		baseURL    string
		model      string
		needAPIKey bool
	}{
		"openai":    {ProviderOpenAI, "https://api.openai.com/v1", "gpt-4o-mini", true},
		"deepseek":  {ProviderDeepSeek, "https://api.deepseek.com/v1", "deepseek-chat", true},
		"moonshot":  {ProviderMoonshot, "https://api.moonshot.cn/v1", "moonshot-v1-8k", true},
		"qwen":      {ProviderQwen, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", true},
		"anthropic": {ProviderAnthropic, "https://api.anthropic.com", "claude-haiku-5-5", true},
		"gemini":    {ProviderGemini, "https://generativelanguage.googleapis.com", "gemini-2.0-flash", true},
		"ollama":    {ProviderOllama, "http://host.docker.internal:11434/v1", "llama3.1", false},
	}
	for name, tc := range cases {
		t.Run(name, func(t *testing.T) {
			config, err := Normalize(Config{Provider: string(tc.provider), APIKey: "sk-test"})
			if err != nil {
				t.Fatalf("Normalize: %v", err)
			}
			if config.BaseURL != tc.baseURL || config.Model != tc.model {
				t.Fatalf("preset = %+v, want base %q model %q", config, tc.baseURL, tc.model)
			}
			if config.Timeout != DefaultTimeoutSeconds*time.Second || config.MaxTokens != DefaultMaxTokens {
				t.Fatalf("defaults = %+v", config)
			}
			if !config.Enabled() {
				t.Fatal("configured provider should be enabled")
			}
			if !tc.needAPIKey {
				noKey, err := Normalize(Config{Provider: string(tc.provider)})
				if err != nil {
					t.Fatalf("Normalize without key: %v", err)
				}
				if !noKey.Enabled() {
					t.Fatal("ollama should work without an API key")
				}
			}
		})
	}
}

func TestNormalizeGLMRequiresExplicitModel(t *testing.T) {
	// A GLM Coding Plan may not include general-purpose models, so the preset
	// must never supply one implicitly.
	if _, err := Normalize(Config{Provider: string(ProviderGLM), APIKey: "sk-test"}); err == nil {
		t.Fatal("Normalize should require an explicit model for glm")
	} else if !strings.Contains(err.Error(), "请填写或获取模型") {
		t.Fatalf("glm empty-model error = %q", err)
	}

	config, err := Normalize(Config{Provider: string(ProviderGLM), APIKey: "sk-test", Model: "glm-5.3-flash"})
	if err != nil {
		t.Fatalf("Normalize: %v", err)
	}
	if config.BaseURL != "https://open.bigmodel.cn/api/paas/v4" || config.Model != "glm-5.3-flash" {
		t.Fatalf("glm config = %+v", config)
	}
}

func TestNormalizeRejectsInvalidConfig(t *testing.T) {
	cases := []Config{
		{Provider: "unknown"},
		{Provider: "custom", APIKey: "sk-test", Model: "my-model"},
		{Provider: "custom", APIKey: "sk-test", BaseURL: "https://gateway.example.com/v1"},
		{Provider: "openai", BaseURL: "ftp://example.com/v1"},
		{Provider: "openai", BaseURL: "https://user:pass@example.com/v1"},
		{Provider: "openai", Timeout: 500 * time.Second},
		{Provider: "openai", MaxTokens: 10},
	}
	for _, config := range cases {
		if _, err := Normalize(config); err == nil {
			t.Fatalf("Normalize(%+v) should fail", config)
		}
	}
}

func TestNormalizeDisabledWithoutProvider(t *testing.T) {
	config, err := Normalize(Config{APIKey: "sk-ignored"})
	if err != nil {
		t.Fatalf("Normalize: %v", err)
	}
	if config.Enabled() || config.Provider != "" {
		t.Fatalf("empty provider must disable the feature: %+v", config)
	}
}

func TestOpenAICompatibleRequest(t *testing.T) {
	var path, auth string
	var body openAIRequest
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path, auth = r.URL.Path, r.Header.Get("Authorization")
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Errorf("decode request: %v", err)
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{
				"message": map[string]string{"content": "analysis"},
			}},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "deepseek", APIKey: "sk-test", BaseURL: server.URL, Model: "deepseek-chat"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "system prompt", "user payload")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "analysis" {
		t.Fatalf("content = %q", content)
	}
	if path != "/chat/completions" || auth != "Bearer sk-test" {
		t.Fatalf("path = %q auth = %q", path, auth)
	}
	if body.Model != "deepseek-chat" || body.MaxTokens != DefaultMaxTokens || len(body.Messages) != 2 {
		t.Fatalf("body = %+v", body)
	}
	if body.Messages[0].Role != "system" || body.Messages[1].Content != "user payload" {
		t.Fatalf("messages = %+v", body.Messages)
	}
}

func TestAnthropicRequest(t *testing.T) {
	var path, apiKey, version string
	var body anthropicRequest
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path = r.URL.Path
		apiKey = r.Header.Get("x-api-key")
		version = r.Header.Get("anthropic-version")
		_ = json.NewDecoder(r.Body).Decode(&body)
		_ = json.NewEncoder(w).Encode(map[string]any{
			"content": []map[string]string{{"type": "text", "text": "claude says"}},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "anthropic", APIKey: "sk-ant", BaseURL: server.URL, Model: "claude-test", MaxTokens: 256})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "claude says" {
		t.Fatalf("content = %q", content)
	}
	if path != "/v1/messages" || apiKey != "sk-ant" || version != "2023-06-01" {
		t.Fatalf("path = %q apiKey = %q version = %q", path, apiKey, version)
	}
	if body.System != "sys" || body.MaxTokens != 256 || body.Model != "claude-test" {
		t.Fatalf("body = %+v", body)
	}
}

func TestGeminiRequest(t *testing.T) {
	var path, key, method string
	var body geminiRequest
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path, key, method = r.URL.Path, r.URL.Query().Get("key"), r.Method
		_ = json.NewDecoder(r.Body).Decode(&body)
		_ = json.NewEncoder(w).Encode(map[string]any{
			"candidates": []map[string]any{{
				"content": map[string]any{"parts": []map[string]string{{"text": "gemini says"}}},
			}},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "gemini", APIKey: "gm-key", BaseURL: server.URL, Model: "gemini-test"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "gemini says" {
		t.Fatalf("content = %q", content)
	}
	if path != "/v1beta/models/gemini-test:generateContent" || key != "gm-key" || method != http.MethodPost {
		t.Fatalf("path = %q key = %q method = %q", path, key, method)
	}
	if body.SystemInstruction == nil || body.SystemInstruction.Parts[0].Text != "sys" {
		t.Fatalf("system instruction = %+v", body.SystemInstruction)
	}
	if len(body.Contents) != 1 || body.Contents[0].Parts[0].Text != "usr" {
		t.Fatalf("contents = %+v", body.Contents)
	}
}

func TestErrorsNeverLeakAPIKey(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
		_, _ = w.Write([]byte(`{"error":{"message":"bad key sk-secret-value for request"}}`))
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "openai", APIKey: "sk-secret-value", BaseURL: server.URL, Model: "gpt-test"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if err == nil {
		t.Fatal("expected an error")
	}
	if strings.Contains(err.Error(), "sk-secret-value") {
		t.Fatalf("error leaked the API key: %v", err)
	}
	if !strings.Contains(err.Error(), "HTTP 500") {
		t.Fatalf("error = %v", err)
	}
}

func TestCompleteHonorsContextDeadline(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		time.Sleep(200 * time.Millisecond)
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "openai", APIKey: "sk-test", BaseURL: server.URL, Model: "gpt-test"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Millisecond)
	defer cancel()
	start := time.Now()
	if _, err := client.Complete(ctx, "sys", "usr"); err == nil {
		t.Fatal("expected timeout error")
	}
	if elapsed := time.Since(start); elapsed > 150*time.Millisecond {
		t.Fatalf("Complete ignored the deadline: %v", elapsed)
	}
}

func TestClassifiedProviderErrors(t *testing.T) {
	const secret = "sk-classified-secret"
	cases := []struct {
		name       string
		provider   string
		status     int
		body       string
		model      string
		wantKind   ErrorKind
		wantText   []string
		wantAbsent []string
	}{
		{
			name:       "deepseek model not exist",
			provider:   "deepseek",
			status:     http.StatusBadRequest,
			body:       `{"error":{"message":"Model Not Exist","type":"invalid_request_error","code":"invalid_request_error"}}`,
			model:      "deepseek-flash",
			wantKind:   KindInvalidModel,
			wantText:   []string{"模型不存在或不可用：deepseek-flash", "获取可用模型"},
			wantAbsent: []string{"可用模型：", "deepseek-chat"},
		},
		{
			name:       "openai model does not exist",
			provider:   "openai",
			status:     http.StatusNotFound,
			body:       `{"error":{"message":"The model 'gpt-nope' does not exist","code":"model_not_found"}}`,
			model:      "gpt-nope",
			wantKind:   KindInvalidModel,
			wantText:   []string{"模型不存在或不可用：gpt-nope", "获取可用模型"},
			wantAbsent: []string{"gpt-4o-mini"},
		},
		{
			name:       "gemini model is not found",
			provider:   "gemini",
			status:     http.StatusNotFound,
			body:       `{"error":{"code":404,"message":"models/gemini-nope is not found for API version v1beta","status":"NOT_FOUND"}}`,
			model:      "gemini-nope",
			wantKind:   KindInvalidModel,
			wantText:   []string{"模型不存在或不可用：gemini-nope", "获取可用模型"},
			wantAbsent: []string{"gemini-2.0-flash"},
		},
		{
			name:       "anthropic not_found_error",
			provider:   "anthropic",
			status:     http.StatusNotFound,
			body:       `{"type":"error","error":{"type":"not_found_error","message":"model: claude-nope"}}`,
			model:      "claude-nope",
			wantKind:   KindInvalidModel,
			wantText:   []string{"模型不存在或不可用：claude-nope", "获取可用模型"},
			wantAbsent: []string{"claude-haiku-5-5"},
		},
		{
			name:     "wrong endpoint path is not a model error",
			provider: "openai",
			status:   http.StatusNotFound,
			body:     `{"error":{"message":"Invalid URL (POST /v1/chat/completions)"}}`,
			model:    "gpt-test",
			wantKind: KindUnavailable,
			wantText: []string{"上游返回 HTTP 404", "Invalid URL"},
		},
		{
			name:     "gateway hides model error behind 200",
			status:   http.StatusOK,
			body:     `{"error":{"message":"Model Not Exist"}}`,
			model:    "deepseek-flash",
			wantKind: KindInvalidModel,
			wantText: []string{"模型不存在或不可用：deepseek-flash"},
		},
		{
			name:     "unauthorized",
			status:   http.StatusUnauthorized,
			body:     `{"error":{"message":"bad key ` + secret + ` at https://api.example.com/v1"}}`,
			model:    "deepseek-chat",
			wantKind: KindUnauthorized,
			wantText: []string{"API Key 无效或无权限"},
		},
		{
			name:     "forbidden",
			status:   http.StatusForbidden,
			body:     `{"error":{"message":"forbidden"}}`,
			model:    "deepseek-chat",
			wantKind: KindUnauthorized,
			wantText: []string{"API Key 无效或无权限"},
		},
		{
			name:     "rate limited",
			status:   http.StatusTooManyRequests,
			body:     `{"error":{"message":"slow down"}}`,
			model:    "deepseek-chat",
			wantKind: KindRateLimited,
			wantText: []string{"触发限流，请稍后重试"},
		},
		{
			name:     "other non-2xx keeps the sanitized upstream message",
			status:   http.StatusInternalServerError,
			body:     `{"error":{"message":"boom key ` + secret + ` at https://api.example.com/v1"}}`,
			model:    "deepseek-chat",
			wantKind: KindUnavailable,
			wantText: []string{"上游返回 HTTP 500", "boom", "[redacted]", "[url]"},
		},
		{
			name:       "empty content is generic and does not blame the model",
			status:     http.StatusOK,
			body:       `{"choices":[]}`,
			model:      "deepseek-flash",
			wantKind:   KindInvalidResponse,
			wantText:   []string{"模型未返回有效内容"},
			wantAbsent: []string{"deepseek-flash", "检查模型名称", "deepseek-chat / deepseek-reasoner"},
		},
		{
			name:     "invalid json",
			status:   http.StatusOK,
			body:     `not-json`,
			model:    "deepseek-chat",
			wantKind: KindInvalidResponse,
			wantText: []string{"无法解析的响应"},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.WriteHeader(tc.status)
				_, _ = w.Write([]byte(tc.body))
			}))
			defer server.Close()

			provider := tc.provider
			if provider == "" {
				provider = "deepseek"
			}
			client, err := NewClient(Config{
				Provider: provider,
				APIKey:   secret,
				BaseURL:  server.URL,
				Model:    tc.model,
			})
			if err != nil {
				t.Fatalf("NewClient: %v", err)
			}
			_, err = client.Complete(context.Background(), "sys", "usr")
			if err == nil {
				t.Fatal("expected an error")
			}
			kind, ok := KindOf(err)
			if !ok || kind != tc.wantKind {
				t.Fatalf("kind = %q (%v), want %q; error = %v", kind, ok, tc.wantKind, err)
			}
			message := UserMessage(err)
			for _, want := range tc.wantText {
				if !strings.Contains(message, want) {
					t.Fatalf("message %q missing %q", message, want)
				}
			}
			for _, absent := range tc.wantAbsent {
				if strings.Contains(message, absent) {
					t.Fatalf("message %q must not contain %q", message, absent)
				}
			}
			if strings.Contains(message, secret) || strings.Contains(err.Error(), secret) {
				t.Fatalf("error leaked the API key: %v", err)
			}
		})
	}
}

// newChatRepliesServer serves the given raw chat-completion bodies in order and
// records every decoded request body.
func newChatRepliesServer(t *testing.T, replies ...string) (*httptest.Server, func() []map[string]any) {
	t.Helper()
	var mu sync.Mutex
	var bodies []map[string]any
	index := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Errorf("decode request: %v", err)
		}
		mu.Lock()
		bodies = append(bodies, body)
		reply := ""
		if index < len(replies) {
			reply = replies[index]
		}
		index++
		mu.Unlock()
		_, _ = w.Write([]byte(reply))
	}))
	t.Cleanup(server.Close)
	return server, func() []map[string]any {
		mu.Lock()
		defer mu.Unlock()
		copied := make([]map[string]any, len(bodies))
		copy(copied, bodies)
		return copied
	}
}

func assertNoThinkingParams(t *testing.T, bodies []map[string]any) {
	t.Helper()
	for _, body := range bodies {
		for _, key := range []string{"thinking", "thinking_config", "enable_thinking"} {
			if _, ok := body[key]; ok {
				t.Fatalf("request body must not contain %q: %v", key, body)
			}
		}
	}
}

func TestOpenAICompatibleThinkingModelRetriesWithLargerBudget(t *testing.T) {
	server, bodies := newChatRepliesServer(t,
		`{"choices":[{"message":{"content":""},"finish_reason":"length"}],"usage":{"prompt_tokens":10,"completion_tokens":2000,"total_tokens":2010}}`,
		`{"choices":[{"message":{"content":"analysis","reasoning_content":"思考完成"},"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":100,"total_tokens":110}}`,
	)
	client, err := NewClient(Config{
		Provider:  "glm",
		APIKey:    "sk-test",
		BaseURL:   server.URL,
		Model:     "glm-5.3-flash",
		MaxTokens: 2000,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "analysis" {
		t.Fatalf("content = %q", content)
	}
	requests := bodies()
	if len(requests) != 2 {
		t.Fatalf("requests = %d, want 2 (one retry)", len(requests))
	}
	if got := int(requests[0]["max_tokens"].(float64)); got != 2000 {
		t.Fatalf("first max_tokens = %d", got)
	}
	if got := int(requests[1]["max_tokens"].(float64)); got != 4000 {
		t.Fatalf("retry max_tokens = %d, want 4000", got)
	}
	assertNoThinkingParams(t, requests)
}

func TestOpenAICompatibleReasoningOnlyRetries(t *testing.T) {
	server, bodies := newChatRepliesServer(t,
		`{"choices":[{"message":{"content":"","reasoning_content":"先想想……"},"finish_reason":"stop"}]}`,
		`{"choices":[{"message":{"content":"final answer"},"finish_reason":"stop"}]}`,
	)
	client, err := NewClient(Config{
		Provider:  "glm",
		APIKey:    "sk-test",
		BaseURL:   server.URL,
		Model:     "glm-5.3-flash",
		MaxTokens: 1024,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "final answer" {
		t.Fatalf("content = %q", content)
	}
	requests := bodies()
	if len(requests) != 2 {
		t.Fatalf("requests = %d, want 2", len(requests))
	}
	if got := int(requests[1]["max_tokens"].(float64)); got != 2048 {
		t.Fatalf("retry max_tokens = %d, want 2048", got)
	}
	assertNoThinkingParams(t, requests)
}

func TestOpenAICompatibleThinkingModelRetryRespectsCap(t *testing.T) {
	reply := `{"choices":[{"message":{"content":"","reasoning_content":"一直思考"},"finish_reason":"length"}]}`
	server, bodies := newChatRepliesServer(t, reply, reply)
	client, err := NewClient(Config{
		Provider:  "glm",
		APIKey:    "sk-test",
		BaseURL:   server.URL,
		Model:     "glm-5.3-flash",
		MaxTokens: 20000,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if err == nil {
		t.Fatal("expected a thinking-budget error")
	}
	if kind, ok := KindOf(err); !ok || kind != KindInvalidResponse {
		t.Fatalf("kind = %q (%v), error = %v", kind, ok, err)
	}
	message := UserMessage(err)
	for _, want := range []string{"模型思考占用了输出上限", "max_tokens=32000", "换用非思考模型"} {
		if !strings.Contains(message, want) {
			t.Fatalf("message %q missing %q", message, want)
		}
	}
	requests := bodies()
	if len(requests) != 2 {
		t.Fatalf("requests = %d, want 2", len(requests))
	}
	if got := int(requests[1]["max_tokens"].(float64)); got != 32000 {
		t.Fatalf("retry max_tokens = %d, want the 32000 cap", got)
	}
	assertNoThinkingParams(t, requests)
}

func TestOpenAICompatibleThinkingModelAtCapDoesNotRetry(t *testing.T) {
	reply := `{"choices":[{"message":{"content":"","reasoning_content":"一直思考"},"finish_reason":"length"}]}`
	server, bodies := newChatRepliesServer(t, reply)
	client, err := NewClient(Config{
		Provider:  "glm",
		APIKey:    "sk-test",
		BaseURL:   server.URL,
		Model:     "glm-5.3-flash",
		MaxTokens: MaxMaxTokens,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if err == nil {
		t.Fatal("expected a thinking-budget error")
	}
	if message := UserMessage(err); !strings.Contains(message, "max_tokens=32000") {
		t.Fatalf("message = %q", message)
	}
	if got := len(bodies()); got != 1 {
		t.Fatalf("requests = %d, want no retry at the cap", got)
	}
}

func TestOpenAICompatibleEmptyContentWithoutThinkingIsNotRetried(t *testing.T) {
	server, bodies := newChatRepliesServer(t,
		`{"choices":[{"message":{"content":""},"finish_reason":"stop"}]}`,
	)
	client, err := NewClient(Config{
		Provider: "deepseek",
		APIKey:   "sk-test",
		BaseURL:  server.URL,
		Model:    "deepseek-flash",
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if err == nil {
		t.Fatal("expected an empty-content error")
	}
	message := UserMessage(err)
	if !strings.Contains(message, "模型未返回有效内容") {
		t.Fatalf("message = %q", message)
	}
	for _, absent := range []string{"检查模型名称", "deepseek-flash", "deepseek-chat / deepseek-reasoner"} {
		if strings.Contains(message, absent) {
			t.Fatalf("message %q must not contain %q", message, absent)
		}
	}
	if got := len(bodies()); got != 1 {
		t.Fatalf("requests = %d, want no retry", got)
	}
}

func TestConnectionFailuresAreUnreachable(t *testing.T) {
	// A closed listener refuses connections.
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	url := server.URL
	server.Close()

	client, err := NewClient(Config{Provider: "openai", APIKey: "sk-test", BaseURL: url, Model: "gpt-test"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if err == nil {
		t.Fatal("expected a connection error")
	}
	kind, ok := KindOf(err)
	if !ok || kind != KindUnreachable {
		t.Fatalf("kind = %q (%v), want %q", kind, ok, KindUnreachable)
	}
	if message := UserMessage(err); !strings.Contains(message, "无法连接 Base URL") {
		t.Fatalf("message = %q", message)
	}
}

func TestModelCallTimeoutIsNotUnreachable(t *testing.T) {
	slow := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		time.Sleep(1500 * time.Millisecond)
		_, _ = w.Write([]byte(`{"choices":[{"message":{"content":"late"}}]}`))
	}))
	defer slow.Close()

	client, err := NewClient(Config{
		Provider: "openai", APIKey: "sk-test", BaseURL: slow.URL, Model: "gpt-test",
		Timeout: time.Second,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	kind, ok := KindOf(err)
	if !ok || kind != KindTimeout {
		t.Fatalf("timeout kind = %q (%v), error = %v", kind, ok, err)
	}
	message := UserMessage(err)
	if !strings.Contains(message, "模型响应超时") {
		t.Fatalf("message = %q", message)
	}
	if strings.Contains(message, "无法连接 Base URL") {
		t.Fatalf("timeout must not be reported as unreachable: %q", message)
	}
	if strings.Contains(message, slow.URL) {
		t.Fatalf("message leaked the request URL: %q", message)
	}
}

func TestTimeoutMessageUsesConfiguredSeconds(t *testing.T) {
	client := &Client{timeout: 120 * time.Second}
	err := client.transportError(context.DeadlineExceeded)
	if err.Kind != KindTimeout {
		t.Fatalf("kind = %q", err.Kind)
	}
	if !strings.Contains(err.Message, "超过 120 秒") {
		t.Fatalf("message = %q", err.Message)
	}
}

type timeoutNetError struct{}

func (timeoutNetError) Error() string   { return "i/o timeout" }
func (timeoutNetError) Timeout() bool   { return true }
func (timeoutNetError) Temporary() bool { return true }

func TestNetworkTimeoutIsClassifiedAsTimeout(t *testing.T) {
	client := &Client{timeout: 15 * time.Second}
	err := client.transportError(timeoutNetError{})
	if err.Kind != KindTimeout {
		t.Fatalf("kind = %q", err.Kind)
	}
	if !strings.Contains(err.Message, "超过 15 秒") {
		t.Fatalf("message = %q", err.Message)
	}
}

func TestBodyReadTimeoutIsClassifiedAsTimeout(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusOK)
		if flusher, ok := w.(http.Flusher); ok {
			flusher.Flush()
		}
		time.Sleep(1500 * time.Millisecond)
		_, _ = w.Write([]byte(`{"choices":[]}`))
	}))
	defer server.Close()

	client, err := NewClient(Config{
		Provider: "openai", APIKey: "sk-test", BaseURL: server.URL, Model: "gpt-test",
		Timeout: time.Second,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	_, err = client.Complete(context.Background(), "sys", "usr")
	if kind, ok := KindOf(err); !ok || kind != KindTimeout {
		t.Fatalf("body-read timeout kind = %q (%v), error = %v", kind, ok, err)
	}
}

func TestThinkingRetryGetsIndependentAttemptTimeout(t *testing.T) {
	var mu sync.Mutex
	calls := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		calls++
		call := calls
		mu.Unlock()

		// Each request takes 700ms. A single 1s budget for the whole Complete
		// would cut the retry off; independent per-request budgets let both
		// requests finish even though their sum exceeds 1s.
		time.Sleep(700 * time.Millisecond)
		if call == 1 {
			_ = json.NewEncoder(w).Encode(map[string]any{
				"choices": []map[string]any{{
					"message":       map[string]string{"content": "", "reasoning_content": "thinking..."},
					"finish_reason": "length",
				}},
			})
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{
				"message":       map[string]string{"content": "ok"},
				"finish_reason": "stop",
			}},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{
		Provider: "glm", APIKey: "sk-test", BaseURL: server.URL, Model: "glm-5.3-flash",
		Timeout: time.Second,
	})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	content, err := client.Complete(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("Complete: %v", err)
	}
	if content != "ok" {
		t.Fatalf("content = %q", content)
	}
	mu.Lock()
	defer mu.Unlock()
	if calls != 2 {
		t.Fatalf("calls = %d, want one thinking retry", calls)
	}
}
