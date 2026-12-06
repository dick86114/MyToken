package api

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/llm"
)

func saveInsightsLLM(t *testing.T, env *testEnv, cookie *http.Cookie, baseURL string, extra string) {
	t.Helper()
	body := fmt.Sprintf(
		`{"enabled":true,"provider":"deepseek","baseUrl":%q,"model":"deepseek-chat","apiKey":%q%s}`,
		baseURL, insightsTestKey, extra,
	)
	recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("save LLM settings = %d body = %s", recorder.Code, recorder.Body.String())
	}
}

func TestInsightsResponseIncludesGenerationStats(t *testing.T) {
	fake := &fakeLLMServer{
		replies:      []string{analysisReply("带统计的分析。")},
		promptTokens: 1200,
		outputTokens: 340,
	}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, server.URL, "")

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.Stats == nil {
		t.Fatalf("missing stats: %s", recorder.Body.String())
	}
	stats := response.Stats
	if stats.Provider != "deepseek" || stats.Model != "deepseek-chat" || stats.Cached ||
		stats.InputTokens != 1200 || stats.OutputTokens != 340 || stats.TotalTokens != 1540 {
		t.Fatalf("stats = %+v", stats)
	}
	if stats.GeneratedAt != response.GeneratedAt || stats.DurationMs < 0 {
		t.Fatalf("stats timing = %+v response generatedAt = %d", stats, response.GeneratedAt)
	}
	if response.CacheTTLMinutes != 10 {
		t.Fatalf("cacheTtlMinutes = %d", response.CacheTTLMinutes)
	}

	cachedRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
	cached := decodeResponse[InsightsResponse](t, cachedRecorder)
	if cached.Stats == nil || !cached.Cached || !cached.Stats.Cached {
		t.Fatalf("cached response = %+v", cached.Stats)
	}
	if cached.Stats.InputTokens != 1200 || cached.Stats.OutputTokens != 340 ||
		cached.Stats.TotalTokens != 1540 || cached.Stats.GeneratedAt != stats.GeneratedAt {
		t.Fatalf("cache hit did not keep stats: %+v", cached.Stats)
	}
	if fake.callCount() != 1 {
		t.Fatalf("cache hit called the model: %d", fake.callCount())
	}
}

func TestInsightsCacheTTLSettingControlsExpiry(t *testing.T) {
	t.Run("five minutes", func(t *testing.T) {
		fake := &fakeLLMServer{replies: []string{
			analysisReply("第一次。"), analysisReply("重新生成。"),
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		seedInsightsAccounts(t, env)
		saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":5`)

		first := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if first.CacheTTLMinutes != 5 {
			t.Fatalf("cacheTtlMinutes = %d", first.CacheTTLMinutes)
		}
		env.now = env.now.Add(4 * time.Minute)
		cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if !cached.Cached || fake.callCount() != 1 {
			t.Fatalf("5-minute cache expired early: cached=%v calls=%d", cached.Cached, fake.callCount())
		}
		env.now = env.now.Add(2 * time.Minute)
		refreshed := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if refreshed.Cached || fake.callCount() != 2 {
			t.Fatalf("5-minute cache did not expire: cached=%v calls=%d", refreshed.Cached, fake.callCount())
		}
	})

	t.Run("sixty minutes", func(t *testing.T) {
		fake := &fakeLLMServer{replies: []string{analysisReply("一小时内复用。")}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		seedInsightsAccounts(t, env)
		saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":60`)

		env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
		env.now = env.now.Add(30 * time.Minute)
		cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if !cached.Cached || fake.callCount() != 1 {
			t.Fatalf("60-minute cache expired early: cached=%v calls=%d", cached.Cached, fake.callCount())
		}
	})

	t.Run("manual", func(t *testing.T) {
		fake := &fakeLLMServer{replies: []string{
			analysisReply("手动第一次。"), analysisReply("手动刷新。"),
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		seedInsightsAccounts(t, env)
		saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":0`)

		first := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if first.CacheTTLMinutes != 0 {
			t.Fatalf("cacheTtlMinutes = %d", first.CacheTTLMinutes)
		}
		env.now = env.now.Add(48 * time.Hour)
		cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if !cached.Cached || fake.callCount() != 1 {
			t.Fatalf("manual mode regenerated: cached=%v calls=%d", cached.Cached, fake.callCount())
		}
		refreshed := decodeResponse[InsightsResponse](
			t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all&refresh=1", nil, cookie),
		)
		if refreshed.Cached || fake.callCount() != 2 {
			t.Fatalf("manual refresh did not regenerate: cached=%v calls=%d", refreshed.Cached, fake.callCount())
		}
	})
}

func TestInsightsFinishesAndCachesAfterClientDisconnects(t *testing.T) {
	fake := &fakeLLMServer{
		replies:      []string{analysisReply("断开后仍完成。")},
		delay:        200 * time.Millisecond,
		promptTokens: 500,
		outputTokens: 100,
	}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, server.URL, "")

	ctx, cancel := context.WithCancel(context.Background())
	request := httptest.NewRequest(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil)
	request = request.WithContext(ctx)
	request.AddCookie(cookie)
	recorder := httptest.NewRecorder()

	done := make(chan struct{})
	go func() {
		env.handler.ServeHTTP(recorder, request)
		close(done)
	}()
	time.Sleep(50 * time.Millisecond)
	cancel()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("handler did not finish after the client disconnected")
	}

	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.Summary != "断开后仍完成。" || response.Stats == nil || response.Stats.InputTokens != 500 {
		t.Fatalf("response = %+v", response)
	}
	if fake.callCount() != 1 {
		t.Fatalf("calls = %d", fake.callCount())
	}

	// The detached generation must have written the cache: a fresh client gets
	// the result without another model call.
	cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if !cached.Cached || cached.Summary != "断开后仍完成。" || fake.callCount() != 1 {
		t.Fatalf("cache after disconnect: cached=%v summary=%q calls=%d", cached.Cached, cached.Summary, fake.callCount())
	}
}

func TestLLMSettingsSavesCacheTTLInterval(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"enabled":true,"provider":"deepseek","apiKey":"` + llmSettingsTestKey + `","cacheTtlMinutes":30}`
	recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}
	var saved map[string]any
	if err := json.Unmarshal(recorder.Body.Bytes(), &saved); err != nil {
		t.Fatalf("decode: %v", err)
	}
	if saved["cacheTtlMinutes"] != float64(30) {
		t.Fatalf("saved cacheTtlMinutes = %v", saved["cacheTtlMinutes"])
	}

	// Omitting the field keeps the stored interval.
	keep := decodeResponse[map[string]any](t, env.do(
		http.MethodPut, "/api/v1/settings/llm",
		[]byte(`{"enabled":true,"provider":"deepseek","model":"deepseek-reasoner"}`), cookie,
	))
	if keep["cacheTtlMinutes"] != float64(30) {
		t.Fatalf("omitted interval = %v", keep["cacheTtlMinutes"])
	}

	bad := env.do(http.MethodPut, "/api/v1/settings/llm",
		[]byte(`{"enabled":true,"provider":"deepseek","cacheTtlMinutes":7}`), cookie)
	if bad.Code != http.StatusBadRequest || !strings.Contains(bad.Body.String(), "分析刷新间隔") {
		t.Fatalf("invalid interval = %d body = %s", bad.Code, bad.Body.String())
	}
}
