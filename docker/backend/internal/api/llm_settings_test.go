package api

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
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
		{http.MethodPost, "/api/v1/settings/llm/models", []byte(`{"provider":"deepseek"}`)},
	} {
		recorder := env.do(request.method, request.path, request.body, nil)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("%s %s without admin = %d", request.method, request.path, recorder.Code)
		}
	}
}

// TestLLMSettingsWritesRequireInstanceAdmin verifies that instance-level LLM
// settings can only be written or probed by an instance administrator, while
// the masked GET remains available to ordinary workspace members. Non-instance
// administrators include workspace owners of another workspace as well as
// members/admins of the instance admin's own workspace.
func TestLLMSettingsWritesRequireInstanceAdmin(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	adminCookie := env.setupAdmin()
	sharedWorkspace := env.workspaceID

	createAccountForTest(t, env, adminCookie, "wsowner", false)
	createAccountForTest(t, env, adminCookie, "wsadmin", false)
	createAccountForTest(t, env, adminCookie, "wsmember", false)

	// wsowner is an owner only of their own personal workspace.
	ownerCookie, ownerSession := loginSuccess(t, env, "wsowner", testPassword)
	if ownerSession.Workspace == nil || ownerSession.Workspace.Role != "owner" || ownerSession.Workspace.ID == sharedWorkspace {
		t.Fatalf("wsowner session = %+v", ownerSession)
	}

	// wsadmin and wsmember are added to the admin's workspace.
	for _, entry := range []struct {
		username string
		role     string
	}{
		{"wsadmin", "admin"},
		{"wsmember", "member"},
	} {
		recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"`+entry.username+`","role":"`+entry.role+`"}`), adminCookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("add %s = %d, %s", entry.username, recorder.Code, recorder.Body.String())
		}
	}
	workspaceAdminCookie, workspaceAdminSession := loginInWorkspace(t, env, "wsadmin", testPassword, sharedWorkspace)
	workspaceMemberCookie, workspaceMemberSession := loginInWorkspace(t, env, "wsmember", testPassword, sharedWorkspace)
	if workspaceAdminSession.Workspace.Role != "admin" || workspaceMemberSession.Workspace.Role != "member" {
		t.Fatalf("workspace roles = %+v / %+v", workspaceAdminSession.Workspace, workspaceMemberSession.Workspace)
	}

	writeRequests := []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodPut, "/api/v1/settings/llm", `{"enabled":true,"provider":"deepseek","apiKey":"` + llmSettingsTestKey + `"}`},
		{http.MethodPost, "/api/v1/settings/llm/test", `{"provider":"deepseek"}`},
		{http.MethodPost, "/api/v1/settings/llm/models", `{"provider":"deepseek"}`},
	}
	for _, caller := range []struct {
		name   string
		cookie *http.Cookie
	}{
		{"other-workspace owner", ownerCookie},
		{"workspace admin", workspaceAdminCookie},
		{"workspace member", workspaceMemberCookie},
	} {
		for _, request := range writeRequests {
			recorder := env.do(request.method, request.path, []byte(request.body), caller.cookie)
			if recorder.Code != http.StatusForbidden {
				t.Fatalf("%s %s %s = %d, %s (want 403)", caller.name, request.method, request.path, recorder.Code, recorder.Body.String())
			}
			if payload := decodeResponse[errorPayload](t, recorder); payload.Error.Code != "forbidden" {
				t.Fatalf("%s %s %s error code = %q", caller.name, request.method, request.path, payload.Error.Code)
			}
		}
		// The masked read remains available to workspace members.
		recorder := env.do(http.MethodGet, "/api/v1/settings/llm", nil, caller.cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("%s GET settings/llm = %d, %s", caller.name, recorder.Code, recorder.Body.String())
		}
		if view := decodeResponse[llmconfig.View](t, recorder); view.Enabled || view.Source != "none" {
			t.Fatalf("%s saw unexpected LLM config: %+v", caller.name, view)
		}
	}

	// None of the rejected writers persisted a configuration.
	before := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, adminCookie))
	if before.Enabled || before.Source != "none" || before.APIKeyMasked != "" {
		t.Fatalf("rejected writes persisted LLM config: %+v", before)
	}

	// The instance administrator can write and probe all three endpoints.
	saveBody := `{"enabled":true,"provider":"deepseek","apiKey":"` + llmSettingsTestKey + `"}`
	saveRecorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(saveBody), adminCookie)
	if saveRecorder.Code != http.StatusOK {
		t.Fatalf("instance admin PUT settings/llm = %d, %s", saveRecorder.Code, saveRecorder.Body.String())
	}
	saved := decodeResponse[llmconfig.View](t, saveRecorder)
	if !saved.Enabled || saved.Source != "db" || saved.Provider != "deepseek" || saved.APIKeyMasked != "sk-****abcd" {
		t.Fatalf("saved LLM view = %+v", saved)
	}
	if strings.Contains(saveRecorder.Body.String(), llmSettingsTestKey) {
		t.Fatalf("save response leaked the key: %s", saveRecorder.Body.String())
	}

	// Invalid provider bodies reach the handler (400 validation) instead of the
	// instance-admin middleware (403), proving the admin passed authorization.
	for _, path := range []string{"/api/v1/settings/llm/test", "/api/v1/settings/llm/models"} {
		recorder := env.do(http.MethodPost, path, []byte(`{"provider":"bogus"}`), adminCookie)
		if recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_llm_settings" {
			t.Fatalf("instance admin POST %s = %d, %s", path, recorder.Code, recorder.Body.String())
		}
	}

	// Non-instance administrators can still read the instance config, but only
	// in masked form.
	for _, caller := range []struct {
		name   string
		cookie *http.Cookie
	}{
		{"other-workspace owner", ownerCookie},
		{"workspace admin", workspaceAdminCookie},
		{"workspace member", workspaceMemberCookie},
	} {
		recorder := env.do(http.MethodGet, "/api/v1/settings/llm", nil, caller.cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("%s masked read = %d, %s", caller.name, recorder.Code, recorder.Body.String())
		}
		view := decodeResponse[llmconfig.View](t, recorder)
		if !view.Enabled || view.Source != "db" || view.APIKeyMasked != "sk-****abcd" {
			t.Fatalf("%s masked view = %+v", caller.name, view)
		}
		if strings.Contains(recorder.Body.String(), llmSettingsTestKey) {
			t.Fatalf("%s masked read leaked the key: %s", caller.name, recorder.Body.String())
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
	rawConfig, _, err := env.store.GetSystemSetting(ctx, llmconfig.SettingConfigKey)
	if err != nil {
		t.Fatalf("GetSetting config: %v", err)
	}
	rawKey, _, err := env.store.GetSystemSetting(ctx, llmconfig.SettingAPIKeyKey)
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

func TestLLMSettingsGLMRequiresExplicitModel(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	cases := []struct {
		method string
		path   string
	}{
		{http.MethodPut, "/api/v1/settings/llm"},
		{http.MethodPost, "/api/v1/settings/llm/test"},
	}
	for _, tc := range cases {
		body := `{"enabled":true,"provider":"glm","apiKey":"` + llmSettingsTestKey + `"}`
		recorder := env.do(tc.method, tc.path, []byte(body), cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("%s %s with an empty glm model = %d, want 400 (%s)", tc.method, tc.path, recorder.Code, recorder.Body.String())
		}
		payload := decodeResponse[errorPayload](t, recorder)
		if payload.Error.Code != "invalid_llm_settings" {
			t.Fatalf("%s error code = %q", tc.path, payload.Error.Code)
		}
		if !strings.Contains(payload.Error.Message, "请填写或获取模型") {
			t.Fatalf("%s error message = %q", tc.path, payload.Error.Message)
		}
		if strings.Contains(recorder.Body.String(), "glm-4-flash") {
			t.Fatalf("%s response recommends glm-4-flash: %s", tc.path, recorder.Body.String())
		}
	}

	// An explicit plan model is accepted and kept as-is.
	save := `{"enabled":true,"provider":"glm","model":"glm-5.3-flash","apiKey":"` + llmSettingsTestKey + `"}`
	saved := decodeResponse[llmconfig.View](t, env.do(http.MethodPut, "/api/v1/settings/llm", []byte(save), cookie))
	if saved.Provider != "glm" || saved.Model != "glm-5.3-flash" {
		t.Fatalf("saved glm view = %+v", saved)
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

func TestLLMSettingsDBPathUsesAnalysisTimeout(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	key := bytes.Repeat([]byte{0x44}, 32)
	llmCipher, err := mtcrypto.NewCipherWithInfo(key, mtcrypto.LLMConfigKeyInfo)
	if err != nil {
		t.Fatalf("NewCipherWithInfo: %v", err)
	}
	// A low env fallback must not leak into the db path.
	envConfig, err := llm.Normalize(llm.Config{
		Provider: "openai",
		APIKey:   "sk-env-fallback",
		BaseURL:  "https://api.openai.com/v1",
		Model:    "gpt-test",
		Timeout:  time.Second,
	})
	if err != nil {
		t.Fatalf("Normalize: %v", err)
	}
	service, err := llmconfig.New(llmconfig.Options{
		Store:  env.store,
		Cipher: llmCipher,
		Env:    envConfig,
		Now:    func() time.Time { return env.now },
	})
	if err != nil {
		t.Fatalf("llmconfig.New: %v", err)
	}
	if _, err := service.Save(context.Background(), llmconfig.Input{
		Enabled:  true,
		Provider: "deepseek",
		APIKey:   "sk-db-timeout-1234",
	}); err != nil {
		t.Fatalf("Save: %v", err)
	}

	config, source, err := service.Resolve(context.Background())
	if err != nil {
		t.Fatalf("Resolve: %v", err)
	}
	if source != "db" || !config.Enabled() {
		t.Fatalf("source = %q config = %+v", source, config)
	}
	if config.Timeout != 120*time.Second {
		t.Fatalf("db timeout = %v, want 120s", config.Timeout)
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
			wantText: []string{"模型不存在或不可用：deepseek-flash", "获取可用模型"},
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
	raw, exists, err := env.store.GetSystemSetting(context.Background(), llmconfig.SettingAPIKeyKey)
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

// fakeModelsServer records the model-list request shape and serves scripted
// responses per path, so the protocol differences (and the Ollama fallback) can
// be asserted without inventing a parallel abstraction.
type fakeModelsServer struct {
	mu                sync.Mutex
	calls             int
	paths             []string
	authorizations    []string
	apiKeys           []string
	anthropicVersions []string
	queryKeys         []string
	respond           func(path string) (int, string)
}

func (f *fakeModelsServer) start(t *testing.T) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		f.calls++
		f.paths = append(f.paths, r.URL.Path)
		f.authorizations = append(f.authorizations, r.Header.Get("Authorization"))
		f.apiKeys = append(f.apiKeys, r.Header.Get("x-api-key"))
		f.anthropicVersions = append(f.anthropicVersions, r.Header.Get("anthropic-version"))
		f.queryKeys = append(f.queryKeys, r.URL.Query().Get("key"))
		f.mu.Unlock()

		status, body := http.StatusOK, `{"data":[]}`
		if f.respond != nil {
			status, body = f.respond(r.URL.Path)
		}
		if status != 0 {
			w.WriteHeader(status)
		}
		_, _ = io.WriteString(w, body)
	}))
	t.Cleanup(server.Close)
	return server
}

func (f *fakeModelsServer) snapshot() (calls int, paths, authorizations, apiKeys, versions, queryKeys []string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.calls,
		append([]string{}, f.paths...),
		append([]string{}, f.authorizations...),
		append([]string{}, f.apiKeys...),
		append([]string{}, f.anthropicVersions...),
		append([]string{}, f.queryKeys...)
}

func (f *fakeModelsServer) callCount() int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.calls
}

func postModels(t *testing.T, env *testEnv, cookie *http.Cookie, body string) (int, string) {
	t.Helper()
	recorder := env.do(http.MethodPost, "/api/v1/settings/llm/models", []byte(body), cookie)
	return recorder.Code, recorder.Body.String()
}

func TestLLMSettingsModelsOpenAICompatible(t *testing.T) {
	fake := &fakeModelsServer{respond: func(string) (int, string) {
		return http.StatusOK, `{"data":[{"id":"gpt-c"},{"id":"gpt-a"},{"id":"gpt-a"},{"id":" "},{"id":"gpt-b"}]}`
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"provider":"openai","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
	status, raw := postModels(t, env, cookie, body)
	if status != http.StatusOK {
		t.Fatalf("status = %d body = %s", status, raw)
	}
	if strings.Contains(raw, llmSettingsTestKey) {
		t.Fatalf("models response leaked the key: %s", raw)
	}
	var decoded llmconfig.ModelsResult
	if err := json.Unmarshal([]byte(raw), &decoded); err != nil {
		t.Fatalf("decode: %v (%s)", err, raw)
	}
	if !decoded.OK || strings.Join(decoded.Models, ",") != "gpt-a,gpt-b,gpt-c" {
		t.Fatalf("result = %+v", decoded)
	}

	calls, paths, authorizations, apiKeys, versions, queryKeys := fake.snapshot()
	if calls != 1 || strings.Join(paths, ",") != "/models" {
		t.Fatalf("calls = %d paths = %v", calls, paths)
	}
	if authorizations[0] != "Bearer "+llmSettingsTestKey {
		t.Fatalf("authorization = %q", authorizations[0])
	}
	if apiKeys[0] != "" || versions[0] != "" || queryKeys[0] != "" {
		t.Fatalf("unexpected headers: %v %v %v", apiKeys, versions, queryKeys)
	}

	// Listing models must not persist the submitted key or configuration.
	view := decodeResponse[llmconfig.View](t, env.do(http.MethodGet, "/api/v1/settings/llm", nil, cookie))
	if view.Source != "none" || view.APIKeyMasked != "" {
		t.Fatalf("models request persisted settings: %+v", view)
	}
}

func TestLLMSettingsModelsAnthropicAndGeminiShapes(t *testing.T) {
	t.Run("anthropic", func(t *testing.T) {
		fake := &fakeModelsServer{respond: func(string) (int, string) {
			return http.StatusOK, `{"data":[{"id":"claude-b"},{"id":"claude-a"}]}`
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()

		body := `{"provider":"anthropic","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
		status, raw := postModels(t, env, cookie, body)
		var decoded llmconfig.ModelsResult
		if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK {
			t.Fatalf("status = %d decode = %v body = %s", status, err, raw)
		}
		if !decoded.OK || strings.Join(decoded.Models, ",") != "claude-a,claude-b" {
			t.Fatalf("result = %+v", decoded)
		}
		_, paths, authorizations, apiKeys, versions, queryKeys := fake.snapshot()
		if strings.Join(paths, ",") != "/v1/models" {
			t.Fatalf("paths = %v", paths)
		}
		if apiKeys[0] != llmSettingsTestKey || versions[0] != "2023-06-01" {
			t.Fatalf("anthropic headers = %v / %v", apiKeys, versions)
		}
		if authorizations[0] != "" || queryKeys[0] != "" {
			t.Fatalf("anthropic request used the wrong auth: %v / %v", authorizations, queryKeys)
		}
	})

	t.Run("gemini", func(t *testing.T) {
		fake := &fakeModelsServer{respond: func(string) (int, string) {
			return http.StatusOK, `{"models":[
				{"name":"models/gemini-b","supportedGenerationMethods":["generateContent"]},
				{"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
				{"name":"models/gemini-a","supportedGenerationMethods":["generateContent","countTokens"]}
			]}`
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()

		body := `{"provider":"gemini","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
		status, raw := postModels(t, env, cookie, body)
		var decoded llmconfig.ModelsResult
		if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK {
			t.Fatalf("status = %d decode = %v body = %s", status, err, raw)
		}
		if !decoded.OK || strings.Join(decoded.Models, ",") != "gemini-a,gemini-b" {
			t.Fatalf("result = %+v", decoded)
		}
		_, paths, authorizations, apiKeys, versions, queryKeys := fake.snapshot()
		if strings.Join(paths, ",") != "/v1beta/models" {
			t.Fatalf("paths = %v", paths)
		}
		if queryKeys[0] != llmSettingsTestKey {
			t.Fatalf("query key = %q", queryKeys[0])
		}
		if authorizations[0] != "" || apiKeys[0] != "" || versions[0] != "" {
			t.Fatalf("gemini request used the wrong auth: %v %v %v", authorizations, apiKeys, versions)
		}
	})
}

func TestLLMSettingsModelsOllamaFallback(t *testing.T) {
	fake := &fakeModelsServer{respond: func(path string) (int, string) {
		if path == "/v1/models" {
			return http.StatusNotFound, `{"error":{"message":"not found"}}`
		}
		return http.StatusOK, `{"models":[{"name":"qwen2.5"},{"name":"llama3.1:latest"}]}`
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"provider":"ollama","baseUrl":"` + server.URL + `/v1"}`
	status, raw := postModels(t, env, cookie, body)
	var decoded llmconfig.ModelsResult
	if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK {
		t.Fatalf("status = %d decode = %v body = %s", status, err, raw)
	}
	if !decoded.OK || strings.Join(decoded.Models, ",") != "llama3.1:latest,qwen2.5" {
		t.Fatalf("result = %+v", decoded)
	}
	_, paths, _, _, _, _ := fake.snapshot()
	if strings.Join(paths, ",") != "/v1/models,/api/tags" {
		t.Fatalf("paths = %v", paths)
	}
}

func TestLLMSettingsModelsEmptyList(t *testing.T) {
	fake := &fakeModelsServer{respond: func(string) (int, string) {
		return http.StatusOK, `{"data":[]}`
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"provider":"openai","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
	status, raw := postModels(t, env, cookie, body)
	var decoded llmconfig.ModelsResult
	if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK {
		t.Fatalf("status = %d decode = %v body = %s", status, err, raw)
	}
	if !decoded.OK || decoded.Models == nil || len(decoded.Models) != 0 {
		t.Fatalf("result = %+v", decoded)
	}
	if !strings.Contains(decoded.Message, "没有返回可用模型") {
		t.Fatalf("message = %q", decoded.Message)
	}
}

func TestLLMSettingsModelsUsesStoredAndEnvKeys(t *testing.T) {
	t.Run("stored key", func(t *testing.T) {
		fake := &fakeModelsServer{respond: func(string) (int, string) {
			return http.StatusOK, `{"data":[{"id":"model-a"}]}`
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()

		save := `{"enabled":true,"provider":"openai","baseUrl":"` + server.URL + `","model":"gpt-4o-mini","apiKey":"` + llmSettingsTestKey + `"}`
		if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(save), cookie); recorder.Code != http.StatusOK {
			t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
		}
		body := `{"provider":"openai","baseUrl":"` + server.URL + `"}`
		status, raw := postModels(t, env, cookie, body)
		var decoded llmconfig.ModelsResult
		if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK || !decoded.OK {
			t.Fatalf("status = %d result = %+v body = %s", status, decoded, raw)
		}
		_, _, authorizations, _, _, _ := fake.snapshot()
		if authorizations[0] != "Bearer "+llmSettingsTestKey {
			t.Fatalf("authorization = %q, want the stored key", authorizations[0])
		}
	})

	t.Run("env key", func(t *testing.T) {
		fake := &fakeModelsServer{respond: func(string) (int, string) {
			return http.StatusOK, `{"data":[{"id":"model-a"}]}`
		}}
		server := fake.start(t)
		env := newLLMSettingsEnv(t, envLLMConfig("http://env-config.invalid", "env-model"))
		cookie := env.setupAdmin()

		body := `{"provider":"openai","baseUrl":"` + server.URL + `"}`
		status, raw := postModels(t, env, cookie, body)
		var decoded llmconfig.ModelsResult
		if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK || !decoded.OK {
			t.Fatalf("status = %d result = %+v body = %s", status, decoded, raw)
		}
		_, _, authorizations, _, _, _ := fake.snapshot()
		if authorizations[0] != "Bearer sk-env-fallback-9999wxyz" {
			t.Fatalf("authorization = %q, want the env key", authorizations[0])
		}
	})
}

func TestLLMSettingsModelsProviderErrors(t *testing.T) {
	cases := []struct {
		name     string
		status   int
		body     string
		wantCode string
	}{
		{name: "unauthorized", status: http.StatusUnauthorized, body: `{"error":{"message":"bad key ` + llmSettingsTestKey + `"}}`, wantCode: "llm_unauthorized"},
		{name: "rate limited", status: http.StatusTooManyRequests, body: `{"error":{"message":"slow down"}}`, wantCode: "llm_rate_limited"},
		{name: "upstream error", status: http.StatusInternalServerError, body: `{"error":{"message":"boom ` + llmSettingsTestKey + `"}}`, wantCode: "llm_unavailable"},
		{name: "invalid response", status: http.StatusOK, body: `not-json`, wantCode: "llm_invalid_response"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			fake := &fakeModelsServer{respond: func(string) (int, string) {
				return tc.status, tc.body
			}}
			server := fake.start(t)
			env := newLLMSettingsEnv(t, llm.Config{})
			cookie := env.setupAdmin()

			body := `{"provider":"openai","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
			status, raw := postModels(t, env, cookie, body)
			if status != http.StatusOK {
				t.Fatalf("status = %d body = %s", status, raw)
			}
			if strings.Contains(raw, llmSettingsTestKey) {
				t.Fatalf("response leaked the key: %s", raw)
			}
			var decoded llmconfig.ModelsResult
			if err := json.Unmarshal([]byte(raw), &decoded); err != nil {
				t.Fatalf("decode: %v", err)
			}
			if decoded.OK || decoded.Code != tc.wantCode || decoded.Message == "" {
				t.Fatalf("result = %+v", decoded)
			}
		})
	}

	t.Run("unreachable", func(t *testing.T) {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
		url := server.URL
		server.Close()
		env := newLLMSettingsEnv(t, llm.Config{})
		cookie := env.setupAdmin()

		body := `{"provider":"openai","baseUrl":"` + url + `","apiKey":"` + llmSettingsTestKey + `"}`
		status, raw := postModels(t, env, cookie, body)
		var decoded llmconfig.ModelsResult
		if err := json.Unmarshal([]byte(raw), &decoded); err != nil || status != http.StatusOK {
			t.Fatalf("status = %d body = %s", status, raw)
		}
		if decoded.OK || decoded.Code != "llm_unreachable" {
			t.Fatalf("result = %+v", decoded)
		}
	})
}

func TestLLMSettingsRejectMetadataBaseURL(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	for _, baseURL := range []string{
		"http://169.254.169.254/latest",
		"http://metadata.google.internal/computeMetadata/v1",
		"http://[::ffff:169.254.169.254]/v1",
		"http://[fd00:ec2::254]/v1",
	} {
		bodies := []struct {
			method string
			path   string
			body   string
		}{
			{http.MethodPut, "/api/v1/settings/llm", `{"enabled":true,"provider":"custom","baseUrl":"` + baseURL + `","model":"m","apiKey":"sk-test-key"}`},
			{http.MethodPost, "/api/v1/settings/llm/test", `{"provider":"custom","baseUrl":"` + baseURL + `","model":"m","apiKey":"sk-test-key"}`},
			{http.MethodPost, "/api/v1/settings/llm/models", `{"provider":"custom","baseUrl":"` + baseURL + `","apiKey":"sk-test-key"}`},
		}
		for _, request := range bodies {
			recorder := env.do(request.method, request.path, []byte(request.body), cookie)
			if recorder.Code != http.StatusBadRequest {
				t.Fatalf("%s %s baseURL %q = %d (%s)", request.method, request.path, baseURL, recorder.Code, recorder.Body.String())
			}
			if payload := decodeResponse[errorPayload](t, recorder); payload.Error.Code != "invalid_llm_settings" {
				t.Fatalf("%s %s code = %q", request.method, request.path, payload.Error.Code)
			}
		}
	}
}

func TestLLMSettingsModelsValidation(t *testing.T) {
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	for _, body := range []string{
		``,
		`{"provider":"bogus"}`,
		`{"provider":"custom"}`,
		`{"provider":"openai","baseUrl":"ftp://example.com"}`,
	} {
		recorder := env.do(http.MethodPost, "/api/v1/settings/llm/models", []byte(body), cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("body %q = %d (%s)", body, recorder.Code, recorder.Body.String())
		}
		payload := decodeResponse[errorPayload](t, recorder)
		if payload.Error.Code != "invalid_llm_settings" {
			t.Fatalf("body %q code = %q", body, payload.Error.Code)
		}
	}
}

func TestLLMSettingsModelsCachingAndSaveInvalidation(t *testing.T) {
	fake := &fakeModelsServer{respond: func(string) (int, string) {
		return http.StatusOK, `{"data":[{"id":"model-a"}]}`
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()

	body := `{"provider":"openai","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
	for i := 0; i < 2; i++ {
		if status, raw := postModels(t, env, cookie, body); status != http.StatusOK {
			t.Fatalf("request %d = %d body = %s", i, status, raw)
		}
	}
	if calls := fake.callCount(); calls != 1 {
		t.Fatalf("upstream calls = %d, want the 60s cache to absorb the second request", calls)
	}

	save := `{"enabled":true,"provider":"openai","model":"gpt-4o-mini"}`
	if recorder := env.do(http.MethodPut, "/api/v1/settings/llm", []byte(save), cookie); recorder.Code != http.StatusOK {
		t.Fatalf("save = %d body = %s", recorder.Code, recorder.Body.String())
	}
	if status, raw := postModels(t, env, cookie, body); status != http.StatusOK {
		t.Fatalf("post-save = %d body = %s", status, raw)
	}
	if calls := fake.callCount(); calls != 2 {
		t.Fatalf("upstream calls = %d, want the save to clear the cache", calls)
	}
}

func TestLLMSettingsModelsLogsAreScrubbed(t *testing.T) {
	var logs bytes.Buffer
	original := slog.Default()
	slog.SetDefault(slog.New(slog.NewTextHandler(&logs, &slog.HandlerOptions{Level: slog.LevelDebug})))
	t.Cleanup(func() { slog.SetDefault(original) })

	fake := &fakeModelsServer{respond: func(string) (int, string) {
		return http.StatusUnauthorized, `{"error":{"message":"bad key ` + llmSettingsTestKey + `"}}`
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	body := `{"provider":"openai","baseUrl":"` + server.URL + `","apiKey":"` + llmSettingsTestKey + `"}`
	if status, raw := postModels(t, env, cookie, body); status != http.StatusOK || strings.Contains(raw, llmSettingsTestKey) {
		t.Fatalf("status = %d body = %s", status, raw)
	}
	if strings.Contains(logs.String(), llmSettingsTestKey) {
		t.Fatalf("log leaked the API key: %s", logs.String())
	}
}
