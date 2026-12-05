package api

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/analytics"
	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llm"
	"github.com/mytoken/server/internal/model"
)

const insightsTestKey = "sk-insights-test-secret"

type fakeLLMServer struct {
	mu       sync.Mutex
	calls    int
	replies  []string
	status   int
	errBody  string
	lastUser string
}

func (f *fakeLLMServer) start(t *testing.T) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var request struct {
			Messages []struct {
				Role    string `json:"role"`
				Content string `json:"content"`
			} `json:"messages"`
		}
		_ = json.NewDecoder(r.Body).Decode(&request)
		f.mu.Lock()
		f.calls++
		if len(request.Messages) > 1 {
			f.lastUser = request.Messages[len(request.Messages)-1].Content
		}
		status := f.status
		errBody := f.errBody
		reply := ""
		if len(f.replies) > 0 {
			reply = f.replies[0]
			if len(f.replies) > 1 {
				f.replies = f.replies[1:]
			}
		}
		f.mu.Unlock()

		if status != 0 {
			w.WriteHeader(status)
			_, _ = w.Write([]byte(errBody))
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{
				"message": map[string]string{"content": reply},
			}},
		})
	}))
	t.Cleanup(server.Close)
	return server
}

func (f *fakeLLMServer) callCount() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.calls
}

func (f *fakeLLMServer) lastPrompt() string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.lastUser
}

func analysisReply(summary string) string {
	payload := map[string]any{
		"summary": summary,
		"highlights": []map[string]any{
			{"tone": "warning", "title": "配额接近上限", "detail": "窗口峰值 92%。", "account": "GLM 主号"},
		},
		"suggestions": []map[string]any{
			{"priority": "high", "text": "降低批处理并发。", "reason": "两小时消耗 28 个百分点。"},
		},
		"caveats": []string{"窗口仅 24 小时，日均消耗为线性折算。"},
	}
	encoded, _ := json.Marshal(payload)
	return string(encoded)
}

func newInsightsEnv(t *testing.T, llmURL string, configure func(*Deps)) *testEnv {
	t.Helper()
	var env *testEnv
	env = newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		service, err := analytics.New(analytics.Options{
			Store:    deps.Store,
			Location: time.UTC,
			Now:      deps.Now,
		})
		if err != nil {
			t.Fatalf("analytics.New: %v", err)
		}
		deps.Analytics = service
		if llmURL != "" {
			client, err := llm.NewClient(llm.Config{
				Provider: "deepseek",
				APIKey:   insightsTestKey,
				BaseURL:  llmURL,
				Model:    "deepseek-chat",
				Timeout:  time.Second,
			})
			if err != nil {
				t.Fatalf("llm.NewClient: %v", err)
			}
			service, err := insights.NewService(insights.Options{
				Client:   client,
				Provider: "deepseek",
				Model:    "deepseek-chat",
				Timeout:  time.Second,
				Now:      deps.Now,
			})
			if err != nil {
				t.Fatalf("insights.NewService: %v", err)
			}
			deps.Insights = service
		}
		if configure != nil {
			configure(deps)
		}
	})
	return env
}

func seedInsightsAccounts(t *testing.T, env *testEnv) (glmID, deepseekID string) {
	t.Helper()
	glm := seedTrendCredential(t, env, "GLM 主号", "glm")
	deepseek := seedTrendCredential(t, env, "DeepSeek 主号", "deepseek")
	resetAt := env.now.Add(2 * time.Hour).Unix()
	seedTrendSnapshot(t, env, glm.ID, []model.NormalizedUsageMetric{percentTrendMetric(88, resetAt)})
	seedTrendSnapshot(t, env, deepseek.ID, []model.NormalizedUsageMetric{balanceTrendMetric(80)})

	seedTrendSample(t, env, glm.ID, percentTrendMetric(60, resetAt), env.now.Add(-2*time.Hour).Unix())
	seedTrendSample(t, env, glm.ID, percentTrendMetric(74, resetAt), env.now.Add(-time.Hour).Unix())
	seedTrendSample(t, env, glm.ID, percentTrendMetric(88, resetAt), env.now.Add(-5*time.Minute).Unix())

	seedTrendSample(t, env, deepseek.ID, balanceTrendMetric(100), env.now.Add(-2*time.Hour).Unix())
	seedTrendSample(t, env, deepseek.ID, balanceTrendMetric(90), env.now.Add(-time.Hour).Unix())
	seedTrendSample(t, env, deepseek.ID, balanceTrendMetric(80), env.now.Add(-5*time.Minute).Unix())
	return glm.ID, deepseek.ID
}

func TestInsightsNotConfigured(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	var response map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &response); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if response["enabled"] != false || response["reason"] != "not_configured" {
		t.Fatalf("body = %s", recorder.Body.String())
	}
}

func TestInsightsRequiresReadScope(t *testing.T) {
	env := newInsightsEnv(t, "", nil)
	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h", nil, nil)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
}

func TestInsightsSuccessCachesAndRefreshes(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		analysisReply("GLM 主号配额已用 88%，接近上限。"),
		analysisReply("刷新后的分析。"),
	}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if !response.Enabled || response.Provider != "deepseek" || response.Model != "deepseek-chat" {
		t.Fatalf("response = %+v", response)
	}
	if response.Summary == "" || len(response.Highlights) != 1 || len(response.Suggestions) != 1 {
		t.Fatalf("analysis = %+v", response)
	}
	if response.Highlights[0].Tone != "warning" || response.Suggestions[0].Priority != "high" {
		t.Fatalf("highlight/suggestion = %+v/%+v", response.Highlights[0], response.Suggestions[0])
	}
	if response.Cached || response.GeneratedAt != env.now.Unix() {
		t.Fatalf("cached=%v generatedAt=%d", response.Cached, response.GeneratedAt)
	}
	if response.DataWindow == nil || response.DataWindow.Range != "24h" || response.DataWindow.WindowMinutes != 1440 {
		t.Fatalf("dataWindow = %+v", response.DataWindow)
	}
	if fake.callCount() != 1 {
		t.Fatalf("llm calls = %d", fake.callCount())
	}

	// The prompt carries aggregates only, never the credential secret or raw points.
	user := fake.lastPrompt()
	for _, want := range []string{"GLM 主号", "DeepSeek 主号", `"dailyConsumption"`, `"crossed80"`} {
		if !strings.Contains(user, want) {
			t.Fatalf("prompt missing %q: %s", want, user)
		}
	}
	for _, forbidden := range []string{insightsTestKey, "secret-GLM 主号", `"points"`, `"encrypted"`} {
		if strings.Contains(user, forbidden) {
			t.Fatalf("prompt leaked %q", forbidden)
		}
	}

	cachedRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	cached := decodeResponse[InsightsResponse](t, cachedRecorder)
	if !cached.Cached || cached.Summary != response.Summary || cached.GeneratedAt != response.GeneratedAt {
		t.Fatalf("cache miss: %+v", cached)
	}
	if fake.callCount() != 1 {
		t.Fatalf("cache hit called the model again: %d", fake.callCount())
	}

	refreshRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all&refresh=1", nil, env.cookie)
	refreshed := decodeResponse[InsightsResponse](t, refreshRecorder)
	if refreshed.Cached || refreshed.Summary != "刷新后的分析。" {
		t.Fatalf("refresh = %+v", refreshed)
	}
	if fake.callCount() != 2 {
		t.Fatalf("refresh did not call the model: %d", fake.callCount())
	}
}

func TestInsightsRetriesInvalidJSON(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{"this is not json", analysisReply("重试后的分析。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.Summary != "重试后的分析。" || fake.callCount() != 2 {
		t.Fatalf("summary=%q calls=%d", response.Summary, fake.callCount())
	}
}

func TestInsightsInvalidOutputReturns502(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{"nope", "still nope"}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusBadGateway {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "llm_invalid_response" {
		t.Fatalf("code = %q", payload.Error.Code)
	}
	if fake.callCount() != 2 {
		t.Fatalf("calls = %d", fake.callCount())
	}
}

func TestInsightsUpstreamErrorIsSanitized(t *testing.T) {
	fake := &fakeLLMServer{
		status:  http.StatusUnauthorized,
		errBody: `{"error":{"message":"invalid key ` + insightsTestKey + ` at https://api.example.com/v1"}}`,
	}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusBadGateway {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	if strings.Contains(recorder.Body.String(), insightsTestKey) {
		t.Fatalf("response leaked the API key: %s", recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "llm_unavailable" || payload.Error.Message == "" {
		t.Fatalf("error = %+v", payload.Error)
	}
}

func TestInsightsNoDataShortCircuits(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("不应调用")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if !response.Enabled || !strings.Contains(response.Summary, "没有可分析") {
		t.Fatalf("response = %+v", response)
	}
	if fake.callCount() != 0 {
		t.Fatalf("empty data should not call the model: %d", fake.callCount())
	}
}

func TestInsightsAccountFilterOnlySendsThatAccount(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("单账户分析。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	glmID, _ := seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, fmt.Sprintf("/api/v1/insights?range=24h&account_id=%s", glmID), nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	user := fake.lastPrompt()
	if !strings.Contains(user, "GLM 主号") || strings.Contains(user, "DeepSeek 主号") {
		t.Fatalf("filtered prompt = %s", user)
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.DataWindow == nil || response.DataWindow.Range != "24h" {
		t.Fatalf("dataWindow = %+v", response.DataWindow)
	}
}

func TestInsightsAcceptsContinuousWindow(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("6 小时窗口分析。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	seedInsightsAccounts(t, env)

	recorder := env.do(http.MethodGet, "/api/v1/insights?windowMinutes=360&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.DataWindow == nil || response.DataWindow.WindowMinutes != 360 || response.DataWindow.Range != "6h" {
		t.Fatalf("dataWindow = %+v", response.DataWindow)
	}
	if !strings.Contains(fake.lastPrompt(), "短于 24 小时") {
		t.Fatalf("prompt missing short-window note: %s", fake.lastPrompt())
	}
}
