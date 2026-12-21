package api

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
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
	mu            sync.Mutex
	calls         int
	replies       []string
	status        int
	errBody       string
	delay         time.Duration
	lastUser      string
	lastSystem    string
	lastMaxTokens int
	promptTokens  int
	outputTokens  int
}

func (f *fakeLLMServer) start(t *testing.T) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var request struct {
			MaxTokens int `json:"max_tokens"`
			Messages  []struct {
				Role    string `json:"role"`
				Content string `json:"content"`
			} `json:"messages"`
		}
		_ = json.Unmarshal(raw, &request)
		f.mu.Lock()
		f.calls++
		f.lastMaxTokens = request.MaxTokens
		if len(request.Messages) > 0 && request.Messages[0].Role == "system" {
			f.lastSystem = request.Messages[0].Content
		}
		if len(request.Messages) > 1 {
			f.lastUser = request.Messages[len(request.Messages)-1].Content
		}
		status := f.status
		errBody := f.errBody
		delay := f.delay
		reply := ""
		if len(f.replies) > 0 {
			reply = f.replies[0]
			if len(f.replies) > 1 {
				f.replies = f.replies[1:]
			}
		}
		f.mu.Unlock()

		if delay > 0 {
			time.Sleep(delay)
		}

		if status != 0 {
			w.WriteHeader(status)
			_, _ = w.Write([]byte(errBody))
			return
		}
		payload := map[string]any{
			"choices": []map[string]any{{
				"message": map[string]string{"content": reply},
			}},
		}
		f.mu.Lock()
		if f.promptTokens != 0 || f.outputTokens != 0 {
			payload["usage"] = map[string]int{
				"prompt_tokens":     f.promptTokens,
				"completion_tokens": f.outputTokens,
				"total_tokens":      f.promptTokens + f.outputTokens,
			}
		}
		f.mu.Unlock()
		_ = json.NewEncoder(w).Encode(payload)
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

func (f *fakeLLMServer) systemPrompt() string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.lastSystem
}

func (f *fakeLLMServer) maxTokens() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.lastMaxTokens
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
	payload := decodeResponse[insightLLMError](t, recorder)
	if payload.Code != "llm_unauthorized" || payload.Error.Code != "llm_unauthorized" {
		t.Fatalf("error = %+v", payload)
	}
	if payload.Message != "API Key 无效或无权限" || payload.Error.Message != payload.Message {
		t.Fatalf("readable message = %+v", payload)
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

func TestInsightsMapsProviderErrors(t *testing.T) {
	cases := []struct {
		name        string
		status      int
		errBody     string
		replies     []string
		delay       time.Duration
		closeServer bool
		wantCode    string
		wantText    []string
	}{
		{
			name:     "invalid model",
			status:   http.StatusBadRequest,
			errBody:  `{"error":{"message":"Model Not Exist"}}`,
			wantCode: "llm_invalid_model",
			wantText: []string{"模型不存在或不可用：deepseek-chat", "获取可用模型"},
		},
		{
			name:     "unauthorized",
			status:   http.StatusUnauthorized,
			errBody:  `{"error":{"message":"bad key ` + insightsTestKey + `"}}`,
			wantCode: "llm_unauthorized",
			wantText: []string{"API Key 无效或无权限"},
		},
		{
			name:     "rate limited",
			status:   http.StatusTooManyRequests,
			errBody:  `{"error":{"message":"too many requests"}}`,
			wantCode: "llm_rate_limited",
			wantText: []string{"触发限流，请稍后重试"},
		},
		{
			name:     "invalid response",
			replies:  []string{""},
			wantCode: "llm_invalid_response",
			wantText: []string{"模型未返回有效内容"},
		},
		{
			name:     "other upstream error",
			status:   http.StatusInternalServerError,
			errBody:  `{"error":{"message":"upstream boom"}}`,
			wantCode: "llm_unavailable",
			wantText: []string{"上游返回 HTTP 500", "upstream boom"},
		},
		{
			name:     "timeout",
			delay:    1500 * time.Millisecond,
			wantCode: "llm_timeout",
			wantText: []string{"模型响应超时"},
		},
		{
			name:        "unreachable",
			closeServer: true,
			wantCode:    "llm_unreachable",
			wantText:    []string{"无法连接 Base URL"},
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			fake := &fakeLLMServer{status: tc.status, errBody: tc.errBody, replies: tc.replies, delay: tc.delay}
			server := fake.start(t)
			url := server.URL
			if tc.closeServer {
				server.Close()
			} else {
				defer server.Close()
			}
			env := newInsightsEnv(t, url, nil)
			env.setupAdmin()
			seedInsightsAccounts(t, env)

			recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
			if recorder.Code != http.StatusBadGateway {
				t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
			}
			payload := decodeResponse[insightLLMError](t, recorder)
			if payload.Code != tc.wantCode || payload.Error.Code != tc.wantCode {
				t.Fatalf("codes = %q / %q, want %q (body %s)", payload.Code, payload.Error.Code, tc.wantCode, recorder.Body.String())
			}
			for _, want := range tc.wantText {
				if !strings.Contains(payload.Message, want) {
					t.Fatalf("message %q missing %q", payload.Message, want)
				}
			}
			if payload.Error.Message != payload.Message {
				t.Fatalf("nested message = %q, top message = %q", payload.Error.Message, payload.Message)
			}
			if strings.Contains(recorder.Body.String(), insightsTestKey) {
				t.Fatalf("response leaked the API key: %s", recorder.Body.String())
			}
		})
	}
}

func seedInsightSnapshot(t *testing.T, env *testEnv, credentialID string, health model.HealthStatus, metrics []model.NormalizedUsageMetric) {
	t.Helper()
	if err := env.store.UpsertLatestSnapshot(context.Background(), env.ws(), model.Snapshot{
		CredentialID: credentialID,
		HealthStatus: health,
		Kind:         model.KindPeriodic,
		Metrics:      metrics,
		FetchedAt:    env.now.Unix(),
	}); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}
}

func decodeInsightsPrompt(t *testing.T, prompt string) insightsPayload {
	t.Helper()
	start := strings.Index(prompt, "{")
	end := strings.LastIndex(prompt, "}")
	if start < 0 || end < start {
		t.Fatalf("prompt has no JSON payload: %s", prompt)
	}
	var payload insightsPayload
	if err := json.Unmarshal([]byte(prompt[start:end+1]), &payload); err != nil {
		t.Fatalf("decode prompt: %v", err)
	}
	return payload
}

func TestInsightsKPIsMatchAccountHealthAndSeparateSkipped(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("KPI 一致性分析。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	resetAt := env.now.Add(2 * time.Hour).Unix()

	normal := seedTrendCredential(t, env, "正常账户", "deepseek")
	seedInsightSnapshot(t, env, normal.ID, model.HealthNormal, []model.NormalizedUsageMetric{percentTrendMetric(20, resetAt)})

	warning := seedTrendCredential(t, env, "警告账户", "deepseek")
	seedInsightSnapshot(t, env, warning.ID, model.HealthWarning, []model.NormalizedUsageMetric{percentTrendMetric(85, resetAt)})

	critical := seedTrendCredential(t, env, "严重账户", "deepseek")
	seedInsightSnapshot(t, env, critical.ID, model.HealthCritical, []model.NormalizedUsageMetric{percentTrendMetric(96, resetAt)})

	// No snapshot: the raw sample still makes it analyzable, and its health is
	// stale, exactly as /summary reports it.
	stale := seedTrendCredential(t, env, "过期账户", "deepseek")
	seedTrendSample(t, env, stale.ID, percentTrendMetric(50, resetAt), env.now.Add(-time.Hour).Unix())

	// A disabled account with a critical snapshot must show disabled and must
	// not contribute to criticalAccounts.
	disabledCritical := seedTrendCredential(t, env, "停用严重账户", "deepseek")
	disabledCritical.Enabled = false
	if err := env.store.UpdateCredential(context.Background(), env.ws(), &disabledCritical); err != nil {
		t.Fatalf("UpdateCredential: %v", err)
	}
	seedInsightSnapshot(t, env, disabledCritical.ID, model.HealthCritical, []model.NormalizedUsageMetric{percentTrendMetric(97, resetAt)})

	// No analyzable primary metric: must be reported as skipped, never counted
	// as critical.
	valueOnly := seedTrendCredential(t, env, "仅数值账户", "deepseek")
	value := 1.0
	seedInsightSnapshot(t, env, valueOnly.ID, model.HealthCritical, []model.NormalizedUsageMetric{{
		ID: "value", Label: "数值", Semantic: model.SemanticValue, Value: &value,
	}})
	noMetric := seedTrendCredential(t, env, "无指标账户", "deepseek")

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeInsightsPrompt(t, fake.lastPrompt())

	if payload.KPIs.TotalAccounts != 7 || payload.KPIs.EnabledAccounts != 6 || payload.KPIs.DisabledAccounts != 1 {
		t.Fatalf("account totals = %+v", payload.KPIs)
	}
	if payload.KPIs.AnalyzedAccounts != len(payload.Accounts) || payload.KPIs.AnalyzedAccounts != 5 {
		t.Fatalf("analyzed = %d, accounts = %d", payload.KPIs.AnalyzedAccounts, len(payload.Accounts))
	}
	if payload.KPIs.SkippedAccounts != len(payload.Skipped) || payload.KPIs.SkippedAccounts != 2 {
		t.Fatalf("skipped = %d, list = %d (%+v)", payload.KPIs.SkippedAccounts, len(payload.Skipped), payload.Skipped)
	}
	if payload.KPIs.WarningAccounts != 1 || payload.KPIs.CriticalAccounts != 1 || payload.KPIs.StaleAccounts != 1 {
		t.Fatalf("health counters = %+v", payload.KPIs)
	}

	healthCounts := map[string]int{}
	for _, account := range payload.Accounts {
		healthCounts[account.Health]++
	}
	if healthCounts["warning"] != payload.KPIs.WarningAccounts ||
		healthCounts["critical"] != payload.KPIs.CriticalAccounts ||
		healthCounts["stale"] != payload.KPIs.StaleAccounts {
		t.Fatalf("counters %+v do not match account health %+v", payload.KPIs, healthCounts)
	}
	if healthCounts["disabled"] != 1 {
		t.Fatalf("disabled account health = %+v", healthCounts)
	}

	skippedNames := map[string]bool{}
	for _, account := range payload.Skipped {
		skippedNames[account.Name] = true
	}
	if !skippedNames[valueOnly.Name] || !skippedNames[noMetric.Name] {
		t.Fatalf("skipped names = %+v", skippedNames)
	}
	if !strings.Contains(strings.Join(payload.Notes, " "), "未计入健康计数") {
		t.Fatalf("notes do not explain skipped accounts: %+v", payload.Notes)
	}
}

func TestInsightsKPIsMatchSummaryWhenAllAccountsAreAnalyzed(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("与 summary 对齐。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()
	resetAt := env.now.Add(2 * time.Hour).Unix()

	normal := seedTrendCredential(t, env, "正常账户", "deepseek")
	seedInsightSnapshot(t, env, normal.ID, model.HealthNormal, []model.NormalizedUsageMetric{percentTrendMetric(20, resetAt)})
	warning := seedTrendCredential(t, env, "警告账户", "deepseek")
	seedInsightSnapshot(t, env, warning.ID, model.HealthWarning, []model.NormalizedUsageMetric{percentTrendMetric(85, resetAt)})
	critical := seedTrendCredential(t, env, "严重账户", "deepseek")
	seedInsightSnapshot(t, env, critical.ID, model.HealthCritical, []model.NormalizedUsageMetric{percentTrendMetric(96, resetAt)})
	stale := seedTrendCredential(t, env, "过期账户", "deepseek")
	seedTrendSample(t, env, stale.ID, percentTrendMetric(50, resetAt), env.now.Add(-time.Hour).Unix())
	disabledCritical := seedTrendCredential(t, env, "停用严重账户", "deepseek")
	disabledCritical.Enabled = false
	if err := env.store.UpdateCredential(context.Background(), env.ws(), &disabledCritical); err != nil {
		t.Fatalf("UpdateCredential: %v", err)
	}
	seedInsightSnapshot(t, env, disabledCritical.ID, model.HealthCritical, []model.NormalizedUsageMetric{percentTrendMetric(97, resetAt)})

	insightsRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, env.cookie)
	if insightsRecorder.Code != http.StatusOK {
		t.Fatalf("insights status = %d body = %s", insightsRecorder.Code, insightsRecorder.Body.String())
	}
	payload := decodeInsightsPrompt(t, fake.lastPrompt())
	if payload.KPIs.SkippedAccounts != 0 || len(payload.Skipped) != 0 {
		t.Fatalf("unexpected skipped accounts: %+v", payload.Skipped)
	}

	summaryRecorder := env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie)
	if summaryRecorder.Code != http.StatusOK {
		t.Fatalf("summary status = %d body = %s", summaryRecorder.Code, summaryRecorder.Body.String())
	}
	summary := decodeResponse[SummaryResponse](t, summaryRecorder)
	if payload.KPIs.TotalAccounts != summary.KPIs.Total ||
		payload.KPIs.EnabledAccounts != summary.KPIs.Enabled ||
		payload.KPIs.WarningAccounts != summary.KPIs.Warning ||
		payload.KPIs.CriticalAccounts != summary.KPIs.Critical ||
		payload.KPIs.StaleAccounts != summary.KPIs.Stale {
		t.Fatalf("insights KPIs %+v do not match summary KPIs %+v", payload.KPIs, summary.KPIs)
	}
	if payload.KPIs.CriticalAccounts != 1 {
		t.Fatalf("critical = %d, want only the enabled critical account", payload.KPIs.CriticalAccounts)
	}
}
