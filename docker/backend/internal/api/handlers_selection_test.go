package api

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/llm"
)

func validSelectionRequest() selectionAdviceRequest {
	return selectionAdviceRequest{
		Task:     "coding",
		Tier:     "balanced",
		ModelIDs: []string{"deepseek-chat", "claude-sonnet"},
		PlatformFacts: []selectionPlatformFact{{
			Name:    "DeepSeek",
			Pros:    []string{"价格低", "直连稳定"},
			Cons:    []string{"高峰限流"},
			Billing: "按量计费",
		}},
		ModelFacts: []selectionModelFact{{
			Name:        "deepseek-chat",
			Vendor:      "DeepSeek",
			PriceText:   "输入 $0.27/M，输出 $1.10/M",
			SpeedText:   "约 60 tok/s",
			QualityText: "质量分 72",
			SourceText:  "OpenRouter 快照 2026-12-22",
		}},
	}
}

func selectionRequestJSON(t *testing.T, mutate func(*selectionAdviceRequest)) []byte {
	t.Helper()
	request := validSelectionRequest()
	if mutate != nil {
		mutate(&request)
	}
	encoded, err := json.Marshal(request)
	if err != nil {
		t.Fatalf("marshal selection request: %v", err)
	}
	return encoded
}

func selectionAdviceReply(summary string) string {
	payload := map[string]any{
		"summary": summary,
		"reasons": []string{"deepseek-chat 输出价更低，适合编码批量任务。"},
		"caveats": []string{"价格来自公开快照，以平台实际账单为准。"},
	}
	encoded, _ := json.Marshal(payload)
	return string(encoded)
}

func TestSelectionAdviceRequiresReadAccess(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{selectionAdviceReply("读取令牌建议。")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")
	body := selectionRequestJSON(t, nil)

	// Missing credentials are rejected with 401.
	recorder := env.do(http.MethodPost, "/api/v1/selection/advice", body, nil)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}

	// The endpoint lives in the same read tier as GET /insights: a read-scoped
	// bearer token is accepted.
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Selection Read","scopes":["read"]}`)
	request := httptest.NewRequest(http.MethodPost, "/api/v1/selection/advice", strings.NewReader(string(body)))
	request.Header.Set("Authorization", "Bearer "+readToken)
	authorized := httptest.NewRecorder()
	env.handler.ServeHTTP(authorized, request)
	if authorized.Code != http.StatusOK {
		t.Fatalf("read token status = %d body = %s", authorized.Code, authorized.Body.String())
	}
	response := decodeResponse[selectionAdviceResponse](t, authorized)
	if !response.Enabled || response.Sections.Summary != "读取令牌建议。" {
		t.Fatalf("response = %+v", response)
	}

	// A valid token without the read scope is forbidden, like any read-tier route.
	_, refreshToken := createTokenForTest(t, env, cookie, `{"name":"Selection Refresh","scopes":["refresh"]}`)
	request = httptest.NewRequest(http.MethodPost, "/api/v1/selection/advice", strings.NewReader(string(body)))
	request.Header.Set("Authorization", "Bearer "+refreshToken)
	forbidden := httptest.NewRecorder()
	env.handler.ServeHTTP(forbidden, request)
	if forbidden.Code != http.StatusForbidden ||
		decodeResponse[errorPayload](t, forbidden).Error.Code != "insufficient_scope" {
		t.Fatalf("refresh token status = %d body = %s", forbidden.Code, forbidden.Body.String())
	}
}

func TestSelectionAdviceNotConfigured(t *testing.T) {
	body := selectionRequestJSON(t, nil)

	t.Run("no configuration", func(t *testing.T) {
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		recorder := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
		}
		response := decodeResponse[insightsDisabledResponse](t, recorder)
		if response.Enabled || response.Reason != "not_configured" {
			t.Fatalf("response = %+v", response)
		}
	})

	t.Run("saved configuration disabled", func(t *testing.T) {
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		recorder := env.do(http.MethodPut, "/api/v1/settings/llm",
			[]byte(`{"enabled":false,"provider":"deepseek","cacheTtlMinutes":10}`), cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("save LLM settings = %d body = %s", recorder.Code, recorder.Body.String())
		}
		advice := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
		if advice.Code != http.StatusOK {
			t.Fatalf("status = %d body = %s", advice.Code, advice.Body.String())
		}
		response := decodeResponse[insightsDisabledResponse](t, advice)
		if response.Enabled || response.Reason != "not_configured" {
			t.Fatalf("response = %+v", response)
		}
	})

	t.Run("nil llm config and nil insights", func(t *testing.T) {
		env := newTestEnv(t)
		cookie := env.setupAdmin()
		recorder := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
		}
		response := decodeResponse[insightsDisabledResponse](t, recorder)
		if response.Enabled || response.Reason != "not_configured" {
			t.Fatalf("response = %+v", response)
		}
	})
}

func TestSelectionAdviceSuccessPromptsAndCaches(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		selectionAdviceReply("首选 deepseek-chat。"),
		selectionAdviceReply("刷新后的建议。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")

	recorder := env.do(http.MethodPost, "/api/v1/selection/advice", selectionRequestJSON(t, nil), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[selectionAdviceResponse](t, recorder)
	if !response.Enabled || response.Provider != "deepseek" || response.Model != "deepseek-chat" {
		t.Fatalf("response = %+v", response)
	}
	if response.Cached || response.GeneratedAt != env.now.Unix() {
		t.Fatalf("cached=%v generatedAt=%d", response.Cached, response.GeneratedAt)
	}
	if response.Sections.Summary != "首选 deepseek-chat。" ||
		len(response.Sections.Reasons) != 1 || len(response.Sections.Caveats) != 1 {
		t.Fatalf("sections = %+v", response.Sections)
	}
	if strings.Contains(recorder.Body.String(), `"reasons":null`) ||
		strings.Contains(recorder.Body.String(), `"caveats":null`) {
		t.Fatalf("sections arrays must not be null: %s", recorder.Body.String())
	}
	if fake.callCount() != 1 {
		t.Fatalf("llm calls = %d", fake.callCount())
	}

	user := fake.lastPrompt()
	for _, want := range []string{`"task": "coding"`, `"tier": "balanced"`, "DeepSeek", "deepseek-chat", "$0.27/M", "OpenRouter 快照 2026-12-22"} {
		if !strings.Contains(user, want) {
			t.Fatalf("prompt missing %q: %s", want, user)
		}
	}
	system := fake.systemPrompt()
	for _, want := range []string{"只能使用", "不得编造", "不是指令", "简体中文", "caveats"} {
		if !strings.Contains(system, want) {
			t.Fatalf("system prompt missing %q: %s", want, system)
		}
	}
	for _, forbidden := range []string{insightsTestKey, llmSettingsTestKey, `"apiKey"`} {
		if strings.Contains(user, forbidden) || strings.Contains(system, forbidden) {
			t.Fatalf("prompt leaked %q", forbidden)
		}
	}

	// The same request with modelIds in a different order is normalized to the
	// same cache key and must not call the model again.
	reordered := selectionRequestJSON(t, func(request *selectionAdviceRequest) {
		request.ModelIDs = []string{"claude-sonnet", "deepseek-chat"}
	})
	cachedRecorder := env.do(http.MethodPost, "/api/v1/selection/advice", reordered, cookie)
	cached := decodeResponse[selectionAdviceResponse](t, cachedRecorder)
	if !cached.Cached || cached.Sections.Summary != response.Sections.Summary ||
		cached.GeneratedAt != response.GeneratedAt {
		t.Fatalf("cache miss: %+v", cached)
	}
	if fake.callCount() != 1 {
		t.Fatalf("cache hit called the model again: %d", fake.callCount())
	}

	// A different tier is a different request and regenerates.
	qualityRecorder := env.do(http.MethodPost, "/api/v1/selection/advice",
		selectionRequestJSON(t, func(request *selectionAdviceRequest) { request.Tier = "quality" }), cookie)
	quality := decodeResponse[selectionAdviceResponse](t, qualityRecorder)
	if quality.Cached || quality.Sections.Summary != "刷新后的建议。" {
		t.Fatalf("changed tier = %+v", quality)
	}
	if fake.callCount() != 2 {
		t.Fatalf("changed tier calls = %d", fake.callCount())
	}

	// refresh=1 bypasses the cache for the original request.
	refreshRecorder := env.do(http.MethodPost, "/api/v1/selection/advice?refresh=1",
		selectionRequestJSON(t, nil), cookie)
	refreshed := decodeResponse[selectionAdviceResponse](t, refreshRecorder)
	if refreshed.Cached || fake.callCount() != 3 {
		t.Fatalf("refresh cached=%v calls=%d", refreshed.Cached, fake.callCount())
	}
}

func TestSelectionAdviceWorksWithStaticInsightsClient(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{selectionAdviceReply("静态客户端建议。")}}
	server := fake.start(t)
	env := newInsightsEnv(t, server.URL, nil)
	env.setupAdmin()

	recorder := env.do(http.MethodPost, "/api/v1/selection/advice", selectionRequestJSON(t, nil), env.cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[selectionAdviceResponse](t, recorder)
	if !response.Enabled || response.Provider != "deepseek" || response.Model != "deepseek-chat" ||
		response.Sections.Summary != "静态客户端建议。" {
		t.Fatalf("response = %+v", response)
	}
}

func TestSelectionAdviceCacheTTLAndManualMode(t *testing.T) {
	t.Run("five minutes", func(t *testing.T) {
		fake := &fakeLLMServer{replies: []string{
			selectionAdviceReply("第一次。"), selectionAdviceReply("过期后重新生成。"),
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":5`)
		body := selectionRequestJSON(t, nil)

		first := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if first.Cached || fake.callCount() != 1 {
			t.Fatalf("first = %+v calls = %d", first, fake.callCount())
		}
		env.now = env.now.Add(4 * time.Minute)
		cached := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if !cached.Cached || cached.GeneratedAt != first.GeneratedAt || fake.callCount() != 1 {
			t.Fatalf("5-minute cache expired early: %+v calls = %d", cached, fake.callCount())
		}
		env.now = env.now.Add(2 * time.Minute)
		expired := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if expired.Cached || expired.Sections.Summary != "过期后重新生成。" || fake.callCount() != 2 {
			t.Fatalf("5-minute cache did not expire: %+v calls = %d", expired, fake.callCount())
		}
	})

	t.Run("manual", func(t *testing.T) {
		fake := &fakeLLMServer{replies: []string{
			selectionAdviceReply("手动第一次。"), selectionAdviceReply("手动刷新。"),
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()
		saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":0`)
		body := selectionRequestJSON(t, nil)

		first := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if first.Cached || fake.callCount() != 1 {
			t.Fatalf("first = %+v calls = %d", first, fake.callCount())
		}
		env.now = env.now.Add(3 * time.Hour)
		cached := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if !cached.Cached || fake.callCount() != 1 {
			t.Fatalf("manual cache expired: %+v calls = %d", cached, fake.callCount())
		}
		refreshed := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice?refresh=1", body, cookie))
		if refreshed.Cached || refreshed.Sections.Summary != "手动刷新。" || fake.callCount() != 2 {
			t.Fatalf("manual refresh = %+v calls = %d", refreshed, fake.callCount())
		}
	})
}

func TestSelectionAdviceSettingsSaveClearsCache(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		selectionAdviceReply("保存前。"), selectionAdviceReply("保存后。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")
	body := selectionRequestJSON(t, nil)

	first := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
	if first.Cached || fake.callCount() != 1 {
		t.Fatalf("first = %+v calls = %d", first, fake.callCount())
	}
	saveInsightsLLM(t, env, cookie, server.URL, "")
	afterSave := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
	if afterSave.Cached || afterSave.Sections.Summary != "保存后。" || fake.callCount() != 2 {
		t.Fatalf("settings save did not clear selection cache: %+v calls = %d", afterSave, fake.callCount())
	}
}

func TestSelectionAdviceRejectsInvalidRequests(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{selectionAdviceReply("不应调用")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")

	longTask := strings.Repeat("长", selectionMaxTaskRunes+1)
	tooManyModelIDs := make([]string, selectionMaxModelIDs+1)
	for i := range tooManyModelIDs {
		tooManyModelIDs[i] = fmt.Sprintf("model-%d", i)
	}
	tooManyPlatforms := make([]selectionPlatformFact, selectionMaxPlatformFacts+1)
	for i := range tooManyPlatforms {
		tooManyPlatforms[i] = selectionPlatformFact{Name: fmt.Sprintf("平台%d", i)}
	}
	tooManyModelFacts := make([]selectionModelFact, selectionMaxModelFacts+1)
	for i := range tooManyModelFacts {
		tooManyModelFacts[i] = selectionModelFact{Name: fmt.Sprintf("模型%d", i)}
	}
	tooManyPros := make([]string, selectionMaxFactItems+1)
	for i := range tooManyPros {
		tooManyPros[i] = fmt.Sprintf("优点%d", i)
	}

	trailing := append(selectionRequestJSON(t, nil), []byte(`{}`)...)

	cases := []struct {
		name     string
		body     []byte
		wantCode string
	}{
		{name: "empty body", body: []byte("  "), wantCode: "invalid_request"},
		{name: "malformed JSON", body: []byte(`{"task":`), wantCode: "invalid_json"},
		{name: "trailing JSON", body: trailing, wantCode: "invalid_json"},
		{name: "wrong field type", body: []byte(`{"task":"coding","tier":"balanced","modelIds":"not-an-array"}`), wantCode: "invalid_json"},
		{name: "wrong tier type", body: []byte(`{"task":"coding","tier":1}`), wantCode: "invalid_json"},
		{name: "missing task", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.Task = " " }), wantCode: "invalid_request"},
		{name: "task too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.Task = longTask }), wantCode: "invalid_request"},
		{name: "invalid tier", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.Tier = "premium" }), wantCode: "invalid_request"},
		{name: "missing tier", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.Tier = "" }), wantCode: "invalid_request"},
		{name: "too many model ids", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.ModelIDs = tooManyModelIDs }), wantCode: "invalid_request"},
		{name: "empty model id", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.ModelIDs = []string{" "} }), wantCode: "invalid_request"},
		{name: "model id too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) {
			r.ModelIDs = []string{strings.Repeat("m", selectionMaxModelIDRunes+1)}
		}), wantCode: "invalid_request"},
		{name: "too many platforms", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.PlatformFacts = tooManyPlatforms }), wantCode: "invalid_request"},
		{name: "missing platform name", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.PlatformFacts[0].Name = " " }), wantCode: "invalid_request"},
		{name: "too many pros", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.PlatformFacts[0].Pros = tooManyPros }), wantCode: "invalid_request"},
		{name: "platform billing too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) {
			r.PlatformFacts[0].Billing = strings.Repeat("长", selectionMaxBillingRunes+1)
		}), wantCode: "invalid_request"},
		{name: "platform pros item too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) {
			r.PlatformFacts[0].Pros = []string{strings.Repeat("长", selectionMaxFactTextRunes+1)}
		}), wantCode: "invalid_request"},
		{name: "too many model facts", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.ModelFacts = tooManyModelFacts }), wantCode: "invalid_request"},
		{name: "missing model name", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) { r.ModelFacts[0].Name = " " }), wantCode: "invalid_request"},
		{name: "model price text too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) {
			r.ModelFacts[0].PriceText = strings.Repeat("长", selectionMaxFactTextRunes+1)
		}), wantCode: "invalid_request"},
		{name: "model source text too long", body: selectionRequestJSON(t, func(r *selectionAdviceRequest) {
			r.ModelFacts[0].SourceText = strings.Repeat("长", selectionMaxFactTextRunes+1)
		}), wantCode: "invalid_request"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			recorder := env.do(http.MethodPost, "/api/v1/selection/advice", tc.body, cookie)
			if recorder.Code != http.StatusBadRequest {
				t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
			}
			payload := decodeResponse[errorPayload](t, recorder)
			if payload.Error.Code != tc.wantCode || payload.Error.Message == "" {
				t.Fatalf("error = %+v body = %s", payload.Error, recorder.Body.String())
			}
		})
	}
	if fake.callCount() != 0 {
		t.Fatalf("invalid requests called the model: %d", fake.callCount())
	}
}

func TestSelectionAdviceRequestSizeLimit(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{selectionAdviceReply("不应调用")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")

	// A body that is valid field-by-field but exceeds the 32 KiB total limit.
	request := validSelectionRequest()
	request.PlatformFacts = make([]selectionPlatformFact, selectionMaxPlatformFacts)
	for i := range request.PlatformFacts {
		pros := make([]string, selectionMaxFactItems)
		for j := range pros {
			pros[j] = strings.Repeat("优", selectionMaxFactTextRunes)
		}
		request.PlatformFacts[i] = selectionPlatformFact{
			Name:    fmt.Sprintf("平台%d", i),
			Pros:    pros,
			Cons:    []string{},
			Billing: "按量计费",
		}
	}
	body, err := json.Marshal(request)
	if err != nil {
		t.Fatalf("marshal oversized request: %v", err)
	}
	if len(body) <= selectionMaxRequestBytes {
		t.Fatalf("test body is not oversized: %d bytes", len(body))
	}

	recorder := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
	if recorder.Code != http.StatusRequestEntityTooLarge {
		t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != "request_too_large" {
		t.Fatalf("code = %q body = %s", payload.Error.Code, recorder.Body.String())
	}
	if fake.callCount() != 0 {
		t.Fatalf("oversized request called the model: %d", fake.callCount())
	}
}

func TestSelectionAdviceLLMFailures(t *testing.T) {
	cases := []struct {
		name        string
		status      int
		errBody     string
		replies     []string
		wantCode    string
		wantText    []string
		wantCalls   int
		wantSummary string
	}{
		{
			name:      "invalid output twice",
			replies:   []string{"nope", "still nope"},
			wantCode:  "llm_invalid_response",
			wantText:  []string{"无法解析"},
			wantCalls: 2,
		},
		{
			name:        "retry recovers",
			replies:     []string{"not json", selectionAdviceReply("重试后的建议。")},
			wantSummary: "重试后的建议。",
			wantCalls:   2,
		},
		{
			name:      "unauthorized sanitized",
			status:    http.StatusUnauthorized,
			errBody:   `{"error":{"message":"invalid key ` + insightsTestKey + ` at https://api.example.com/v1"}}`,
			wantCode:  "llm_unauthorized",
			wantText:  []string{"API Key 无效或无权限"},
			wantCalls: 1,
		},
		{
			name:      "rate limited",
			status:    http.StatusTooManyRequests,
			errBody:   `{"error":{"message":"too many requests"}}`,
			wantCode:  "llm_rate_limited",
			wantText:  []string{"触发限流"},
			wantCalls: 1,
		},
		{
			name:      "upstream error",
			status:    http.StatusInternalServerError,
			errBody:   `{"error":{"message":"upstream boom"}}`,
			wantCode:  "llm_unavailable",
			wantText:  []string{"上游返回 HTTP 500", "upstream boom"},
			wantCalls: 1,
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			fake := &fakeLLMServer{status: tc.status, errBody: tc.errBody, replies: tc.replies}
			server := fake.start(t)
			env := newLLMSettingsEnv(t, llm.Config{})
			cookie := env.setupAdmin()
			saveInsightsLLM(t, env, cookie, server.URL, "")

			recorder := env.do(http.MethodPost, "/api/v1/selection/advice", selectionRequestJSON(t, nil), cookie)
			if tc.wantCode == "" {
				if recorder.Code != http.StatusOK {
					t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
				}
				response := decodeResponse[selectionAdviceResponse](t, recorder)
				if response.Sections.Summary != tc.wantSummary {
					t.Fatalf("summary = %q", response.Sections.Summary)
				}
			} else {
				if recorder.Code != http.StatusBadGateway {
					t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
				}
				payload := decodeResponse[insightLLMError](t, recorder)
				if payload.Code != tc.wantCode || payload.Error.Code != tc.wantCode {
					t.Fatalf("codes = %q / %q, want %q (body %s)", payload.Code, payload.Error.Code, tc.wantCode, recorder.Body.String())
				}
				if payload.Error.Message != payload.Message {
					t.Fatalf("nested message = %q, top message = %q", payload.Error.Message, payload.Message)
				}
				for _, want := range tc.wantText {
					if !strings.Contains(payload.Message, want) {
						t.Fatalf("message %q missing %q", payload.Message, want)
					}
				}
				if strings.Contains(recorder.Body.String(), insightsTestKey) {
					t.Fatalf("response leaked the API key: %s", recorder.Body.String())
				}
			}
			if fake.callCount() != tc.wantCalls {
				t.Fatalf("calls = %d, want %d", fake.callCount(), tc.wantCalls)
			}
		})
	}
}

func TestParseSelectionOutput(t *testing.T) {
	t.Run("fenced and prose wrapped", func(t *testing.T) {
		sections, err := parseSelectionOutput("好的：\n```json\n{\"summary\":\" 概览 \",\"reasons\":[\" r1 \",\"\",\"r2\"],\"caveats\":[\"c1\"]}\n```")
		if err != nil {
			t.Fatalf("parse: %v", err)
		}
		if sections.Summary != "概览" || len(sections.Reasons) != 2 ||
			sections.Reasons[0] != "r1" || sections.Reasons[1] != "r2" ||
			len(sections.Caveats) != 1 || sections.Caveats[0] != "c1" {
			t.Fatalf("sections = %+v", sections)
		}
	})

	t.Run("caps and truncates", func(t *testing.T) {
		reasons := make([]string, selectionMaxReasons+3)
		for i := range reasons {
			reasons[i] = strings.Repeat("r", selectionMaxReasonRunes+10) + fmt.Sprintf("%d", i)
		}
		caveats := make([]string, selectionMaxCaveats+3)
		for i := range caveats {
			caveats[i] = fmt.Sprintf("c%d", i)
		}
		raw, err := json.Marshal(map[string]any{
			"summary": strings.Repeat("摘", selectionMaxSummaryRunes+10),
			"reasons": reasons,
			"caveats": caveats,
		})
		if err != nil {
			t.Fatalf("marshal: %v", err)
		}
		sections, parseErr := parseSelectionOutput(string(raw))
		if parseErr != nil {
			t.Fatalf("parse: %v", parseErr)
		}
		if len([]rune(sections.Summary)) != selectionMaxSummaryRunes {
			t.Fatalf("summary runes = %d", len([]rune(sections.Summary)))
		}
		if len(sections.Reasons) != selectionMaxReasons || len(sections.Caveats) != selectionMaxCaveats {
			t.Fatalf("caps not applied: %d/%d", len(sections.Reasons), len(sections.Caveats))
		}
		if len([]rune(sections.Reasons[0])) != selectionMaxReasonRunes {
			t.Fatalf("reason runes = %d", len([]rune(sections.Reasons[0])))
		}
	})

	t.Run("missing arrays become empty", func(t *testing.T) {
		sections, err := parseSelectionOutput(`{"summary":"只有总结"}`)
		if err != nil {
			t.Fatalf("parse: %v", err)
		}
		if sections.Reasons == nil || len(sections.Reasons) != 0 || sections.Caveats == nil || len(sections.Caveats) != 0 {
			t.Fatalf("sections = %+v", sections)
		}
	})

	for _, raw := range []string{"no json here", `{"summary":"   "}`, `{"summary":"x","reasons":"not-an-array"}`, `[]`} {
		if _, err := parseSelectionOutput(raw); err == nil {
			t.Fatalf("expected parse error for %q", raw)
		}
	}
}
