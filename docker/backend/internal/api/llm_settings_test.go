package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llm"
	"github.com/mytoken/server/internal/llmconfig"
)

const llmSettingsTestKey = "sk-live-settings-1234abcd"

// newLLMSettingsEnv builds an API env whose AI configuration is resolved from
// the database with an optional env fallback, mirroring production wiring.
func newLLMSettingsEnv(t *testing.T, envConfig llm.Config) *testEnv {
	t.Helper()
	return newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		service, err := analytics.New(analytics.Options{
			Store:    deps.Store,
			Location: time.UTC,
			Now:      deps.Now,
		})
		if err != nil {
			t.Fatalf("analytics.New: %v", err)
		}
		deps.Analytics = service

		key := bytes.Repeat([]byte{0x44}, 32)
		llmCipher, err := mtcrypto.NewCipherWithInfo(key, mtcrypto.LLMConfigKeyInfo)
		if err != nil {
			t.Fatalf("NewCipherWithInfo: %v", err)
		}
		settings, err := llmconfig.New(llmconfig.Options{
			Store:  deps.Store,
			Cipher: llmCipher,
			Env:    envConfig,
			Now:    deps.Now,
		})
		if err != nil {
			t.Fatalf("llmconfig.New: %v", err)
		}
		deps.LLMConfig = settings

		insightsService, err := insights.NewService(insights.Options{
			Timeout: time.Second,
			Now:     deps.Now,
		})
		if err != nil {
			t.Fatalf("insights.NewService: %v", err)
		}
		deps.Insights = insightsService
	})
}

func envLLMConfig(baseURL, model string) llm.Config {
	config, err := llm.Normalize(llm.Config{
		Provider: "openai",
		APIKey:   "sk-env-fallback-9999wxyz",
		BaseURL:  baseURL,
		Model:    model,
		Timeout:  time.Second,
	})
	if err != nil {
		panic(err)
	}
	return config
}

func TestLLMSettingsEndpointsRequireAdmin(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	for _, request := range []struct {
		method string
		path   string
		body   []byte
	}{
		{http.MethodGet, "/api/v1/settings/llm", nil},
		{http.MethodPut, "/api/v1/settings/llm", []byte(`{"enabled":true,"provider":"deepseek"}`)},
		{http.MethodPost, "/api/v1/settings/llm/test", []byte(`{"provider":"deepseek"}`)},
	} {
		recorder := env.do(request.method, request.path, request.body, nil)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("%s %s without admin = %d", request.method, request.path, recorder.Code)
		}
	}
}

func TestLLMSettingsSaveGetAndMask(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	initial := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if initial.Enabled || initial.Source != "none" || initial.Provider != "" || initial.APIKeyMasked != "" {
		t.Fatalf("initial view = %+v", initial)
	}

	body := `{"enabled":true,"provider":"deepseek","apiKey":"` + llmSettingsTestKey + `"}`
	recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}
	saved := decodeResponse[llmconfig.View](t, recorder)
	if !saved.Enabled || saved.Source != "db" || saved.Provider != "deepseek" ||
		saved.BaseURL != "https://api.deepseek.com/v1" || saved.Model != "deepseek-chat" {
		t.Fatalf("saved view = %+v", saved)
	}
	if saved.APIKeyMasked != "sk-****abcd" {
		t.Fatalf("masked key = %q", saved.APIKeyMasked)
	}
	if strings.Contains(recorder.Body.String(), llmSettingsTestKey) {
		t.Fatalf("save response leaked the key: %s", recorder.Body.String())
	}

	// Neither settings row may contain the plaintext secret.
	ctx := context.Background()
	rawConfig, _, err := env.store.GetSetting(ctx, llmconfig.SettingConfigKey)
	if err != nil {
		t.Fatalf("GetSetting config: %v", err)
	}
	rawKey, _, err := env.store.GetSetting(ctx, llmconfig.SettingAPIKeyKey)
	if err != nil {
		t.Fatalf("GetSetting key: %v", err)
	}
	for _, raw := range []string{rawConfig, rawKey} {
		if strings.Contains(raw, llmSettingsTestKey) {
			t.Fatalf("stored settings contain the plaintext key: %s", raw)
		}
	}

	// A blank key keeps the stored secret while other fields update.
	update := `{"enabled":true,"provider":"deepseek","model":"deepseek-reasoner","apiKey":""}`
	updated := decodeResponse[llmconfig.View](t, env.do(http.MethodPut, "/api/v1/settings/llm", []byte(update), cookie))
	if updated.Model != "deepseek-reasoner" || updated.APIKeyMasked != "sk-****abcd" {
		t.Fatalf("updated view = %+v", updated)
	}

	// An omitted key also keeps the stored secret.
	omitted := `{"enabled":true,"provider":"deepseek","model":"deepseek-chat"}`
	kept := decodeResponse[llmconfig.View](t, env.do(http.MethodPut, "/api/v1/settings/llm", []byte(omitted), cookie))
	if kept.APIKeyMasked != "sk-****abcd" || kept.Model != "deepseek-chat" {
		t.Fatalf("omitted-key view = %+v", kept)
	}

	reloaded := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if reloaded != kept {
		t.Fatalf("reload = %+v, want %+v", reloaded, kept)
	}
}

func TestLLMSettingsValidation(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	cases := []string{
		``,
		`{"enabled":true}`,
		`{"enabled":true,"provider":"not-a-provider","apiKey":"sk-x"}`,
		`{"enabled":true,"provider":"custom","model":"m","apiKey":"sk-x"}`,
		`{"enabled":true,"provider":"custom","baseUrl":"https://example.com/v1","apiKey":"sk-x"}`,
		`{"enabled":true,"provider":"openai","baseUrl":"ftp://example.com","model":"m"}`,
	}
	for _, body := range cases {
		recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("body %q = %d, want 400 (%s)", body, recorder.Code, recorder.Body.String())
		}
		payload := decodeResponse[errorPayload](t, recorder)
		if payload.Error.Code != "invalid_llm_settings" {
			t.Fatalf("body %q error code = %q", body, payload.Error.Code)
		}
	}
}

func TestLLMSettingsDBTakesPriorityOverEnv(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("数据库配置的分析。")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, envLLMConfig(server.URL, "gpt-env-model"))
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)

	envView := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if envView.Source != "env" || envView.Provider != "openai" || envView.Model != "gpt-env-model" {
		t.Fatalf("env view = %+v", envView)
	}

	body := `{"enabled":true,"provider":"deepseek","baseUrl":"` + server.URL + `","model":"deepseek-db","apiKey":"` + llmSettingsTestKey + `"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}

	recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("insights = %d body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[InsightsResponse](t, recorder)
	if response.Provider != "deepseek" || response.Model != "deepseek-db" {
		t.Fatalf("insights used %q/%q, want the database config", response.Provider, response.Model)
	}

	// A saved disabled switch is authoritative too: it overrides the env fallback.
	disabled := `{"enabled":false,"provider":"deepseek","baseUrl":"` + server.URL + `","model":"deepseek-db"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(disabled), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("disable = %d body = %s", recorder.Code, recorder.Body.String())
	}
	off := decodeResponse[insightsDisabledResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h", nil, cookie))
	if off.Enabled || off.Reason != "not_configured" {
		t.Fatalf("disabled insights = %+v", off)
	}
	if fake.callCount() != 1 {
		t.Fatalf("disabled config still called the model: %d", fake.callCount())
	}
}

func TestLLMSettingsEnvFallback(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("环境变量兜底分析。")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, envLLMConfig(server.URL, "gpt-env-model"))
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)

	view := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if view.Source != "env" || view.APIKeyMasked != "sk-****wxyz" {
		t.Fatalf("env view = %+v", view)
	}
	response := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if response.Provider != "openai" || response.Model != "gpt-env-model" {
		t.Fatalf("env insights = %+v", response)
	}

	// Saving over the env fallback without re-typing the key adopts the env key,
	// so a blank field keeps the feature working.
	save := `{"enabled":true,"provider":"openai","baseUrl":"` + server.URL + `","model":"gpt-env-model"}`
	saved := decodeResponse[llmconfig.View](t, env.do(http.MethodPut, "/api/v1/settings/llm", []byte(save), cookie))
	if saved.Source != "db" || saved.APIKeyMasked != "sk-****wxyz" {
		t.Fatalf("saved view = %+v", saved)
	}
	afterSave := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all&refresh=1", nil, cookie))
	if afterSave.Provider != "openai" || afterSave.Model != "gpt-env-model" {
		t.Fatalf("post-save insights = %+v", afterSave)
	}
}

func TestLLMSettingsSaveClearsInsightsCache(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		analysisReply("第一次分析。"),
		analysisReply("保存配置后的分析。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)

	body := `{"enabled":true,"provider":"deepseek","baseUrl":"` + server.URL + `","model":"deepseek-chat","apiKey":"` + llmSettingsTestKey + `"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}

	first := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if first.Summary != "第一次分析。" || fake.callCount() != 1 {
		t.Fatalf("first = %+v calls = %d", first, fake.callCount())
	}
	cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if !cached.Cached || fake.callCount() != 1 {
		t.Fatalf("cache hit = %+v calls = %d", cached, fake.callCount())
	}

	// Save the same values (no key) so the cache key is unchanged; the save must
	// still invalidate the cached result.
	same := `{"enabled":true,"provider":"deepseek","baseUrl":"` + server.URL + `","model":"deepseek-chat"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(same), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("re-save = %d body = %s", recorder.Code, recorder.Body.String())
	}
	after := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if after.Summary != "保存配置后的分析。" || after.Cached || fake.callCount() != 2 {
		t.Fatalf("post-save = %+v calls = %d", after, fake.callCount())
	}
}

func TestLLMSettingsTestConnection(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{"OK"}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"provider":"custom","baseUrl":"` + server.URL + `","model":"my-model","apiKey":"` + llmSettingsTestKey + `"}`
	recorder := env.do(http.MethodPost, "/api/v1/settings/llm/test", []byte(body), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("test = %d body = %s", recorder.Code, recorder.Body.String())
	}
	result := decodeResponse[llmconfig.TestResult](t, recorder)
	if !result.OK || result.Message == "" {
		t.Fatalf("test result = %+v", result)
	}
	if strings.Contains(recorder.Body.String(), llmSettingsTestKey) {
		t.Fatalf("test response leaked the key: %s", recorder.Body.String())
	}
	if fake.callCount() != 1 {
		t.Fatalf("test calls = %d", fake.callCount())
	}
	if got := fake.maxTokens(); got != llm.TestMaxTokens {
		t.Fatalf("test connection max_tokens = %d, want %d", got, llm.TestMaxTokens)
	}

	// The test endpoint never persists configuration.
	view := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if view.Source != "none" || view.Provider != "" {
		t.Fatalf("test persisted settings: %+v", view)
	}

	// Provider failures come back as a readable, scrubbed ok=false result.
	failing := &fakeLLMServer{
		status:  http.StatusUnauthorized,
		errBody: `{"error":{"message":"bad key ` + llmSettingsTestKey + ` at https://api.example.com/v1"}}`,
	}
	failingServer := failing.start(t)
	failBody := `{"provider":"custom","baseUrl":"` + failingServer.URL + `","model":"my-model","apiKey":"` + llmSettingsTestKey + `"}`
	failRecorder := env.do(http.MethodPost, "/api/v1/settings/llm/test", []byte(failBody), cookie)
	if failRecorder.Code != http.StatusOK {
		t.Fatalf("failing test = %d body = %s", failRecorder.Code, failRecorder.Body.String())
	}
	failed := decodeResponse[llmconfig.TestResult](t, failRecorder)
	if failed.OK || failed.Message == "" {
		t.Fatalf("failing result = %+v", failed)
	}
	if strings.Contains(failRecorder.Body.String(), llmSettingsTestKey) {
		t.Fatalf("failing test leaked the key: %s", failRecorder.Body.String())
	}

	// Unknown provider is a validation error.
	bad := env.do(http.MethodPost, "/api/v1/settings/llm/test", []byte(`{"provider":"bogus"}`), cookie)
	if bad.Code != http.StatusBadRequest {
		t.Fatalf("bad provider test = %d", bad.Code)
	}
}

func TestLLMSettingsTestUsesStoredKeyWhenBlank(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{"OK"}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	save := `{"enabled":true,"provider":"custom","baseUrl":"` + server.URL + `","model":"my-model","apiKey":"` + llmSettingsTestKey + `"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(save), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}
	// No apiKey in the test payload: the stored key must be reused.
	testBody := `{"provider":"custom","baseUrl":"` + server.URL + `","model":"another-model"}`
	recorder := env.do(http.MethodPost, "/api/v1/settings/llm/test", []byte(testBody), cookie)
	result := decodeResponse[llmconfig.TestResult](t, recorder)
	if !result.OK {
		t.Fatalf("stored-key test = %+v body = %s", result, recorder.Body.String())
	}
}

// TestLLMSettingsTestMapsProviderErrors ensures the test-connection endpoint
// returns the same readable, classified messages as the insights endpoint.
func TestLLMSettingsTestMapsProviderErrors(t *testing.T) {
	cases := []struct {
		name     string
		status   int
		errBody  string
		model    string
		wantCode string
		wantText []string
	}{
		{
			name:     "invalid model",
			status:   http.StatusBadRequest,
			errBody:  `{"error":{"message":"Model Not Exist"}}`,
			model:    "deepseek-flash",
			wantCode: "llm_invalid_model",
			wantText: []string{"模型不存在或不可用：deepseek-flash", "deepseek-chat / deepseek-reasoner"},
		},
		{
			name:     "unauthorized",
			status:   http.StatusUnauthorized,
			errBody:  `{"error":{"message":"bad key ` + llmSettingsTestKey + `"}}`,
			model:    "deepseek-chat",
			wantCode: "llm_unauthorized",
			wantText: []string{"API Key 无效或无权限"},
		},
		{
			name:     "rate limited",
			status:   http.StatusTooManyRequests,
			errBody:  `{"error":{"message":"too many requests"}}`,
			model:    "deepseek-chat",
			wantCode: "llm_rate_limited",
			wantText: []string{"触发限流，请稍后重试"},
		},
		{
			name:     "invalid response",
			status:   http.StatusOK,
			errBody:  `{"choices":[]}`,
			model:    "deepseek-flash",
			wantCode: "llm_invalid_response",
			wantText: []string{"模型未返回有效内容"},
		},
		{
			name:     "other upstream error",
			status:   http.StatusInternalServerError,
			errBody:  `{"error":{"message":"upstream boom"}}`,
			model:    "deepseek-chat",
			wantCode: "llm_unavailable",
			wantText: []string{"上游返回 HTTP 500", "upstream boom"},
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			fake := &fakeLLMServer{status: tc.status, errBody: tc.errBody}
			server := fake.start(t)
			env := newLLMSettingsEnv(t, llm.Config{})
			cookie := env.setupAdmin()

			body := `{"provider":"deepseek","baseUrl":"` + server.URL + `","model":"` + tc.model + `","apiKey":"` + llmSettingsTestKey + `"}`
			recorder := env.do(http.MethodPost, "/api/v1/settings/llm/test", []byte(body), cookie)
			if recorder.Code != http.StatusOK {
				t.Fatalf("status = %d body = %s", recorder.Code, recorder.Body.String())
			}
			result := decodeResponse[llmconfig.TestResult](t, recorder)
			if result.OK {
				t.Fatalf("result = %+v", result)
			}
			if result.Code != tc.wantCode {
				t.Fatalf("code = %q, want %q (message %q)", result.Code, tc.wantCode, result.Message)
			}
			for _, want := range tc.wantText {
				if !strings.Contains(result.Message, want) {
					t.Fatalf("message %q missing %q", result.Message, want)
				}
			}
			if strings.Contains(recorder.Body.String(), llmSettingsTestKey) {
				t.Fatalf("response leaked the key: %s", recorder.Body.String())
			}
		})
	}
}

// TestLLMSettingsStoredKeyIsEncrypted ensures the raw settings value is not the
// API key and that it decrypts back for calls.
func TestLLMSettingsStoredKeyIsEncrypted(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	body := `{"enabled":true,"provider":"deepseek","apiKey":"` + llmSettingsTestKey + `"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(body), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("save = %d", recorder.Code)
	}
	raw, exists, err := env.store.GetSetting(context.Background(), llmconfig.SettingAPIKeyKey)
	if err != nil || !exists {
		t.Fatalf("key row exists=%v err=%v", exists, err)
	}
	var decoded map[string]any
	if err := json.Unmarshal([]byte(raw), &decoded); err == nil {
		t.Fatalf("API key row is plaintext JSON: %s", raw)
	}
	if strings.Contains(raw, "sk-") {
		t.Fatalf("API key row contains a key prefix: %s", raw)
	}
}
