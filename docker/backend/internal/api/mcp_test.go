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

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

type rpcEnvelope struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Result  json.RawMessage `json:"result"`
	Error   *struct {
		Code    int             `json:"code"`
		Message string          `json:"message"`
		Data    json.RawMessage `json:"data"`
	} `json:"error"`
}

func (e *testEnv) mcpToken(t *testing.T, scopes string) string {
	t.Helper()
	cookie := e.setupAdmin()
	_, plaintext := createTokenForTest(t, e, cookie, `{"name":"MCP","scopes":`+scopes+`}`)
	return plaintext
}

func postMCP(t *testing.T, env *testEnv, token, sessionID, body string, accept string) *httptest.ResponseRecorder {
	t.Helper()
	request := httptest.NewRequest(http.MethodPost, "/mcp", strings.NewReader(body))
	request.Header.Set("Content-Type", "application/json")
	if accept == "" {
		accept = "application/json"
	}
	request.Header.Set("Accept", accept)
	if token != "" {
		request.Header.Set("Authorization", "Bearer "+token)
	}
	if sessionID != "" {
		request.Header.Set("Mcp-Session-Id", sessionID)
	}
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	return recorder
}

func decodeRPC(t *testing.T, recorder *httptest.ResponseRecorder) rpcEnvelope {
	t.Helper()
	var envelope rpcEnvelope
	if err := json.Unmarshal(recorder.Body.Bytes(), &envelope); err != nil {
		t.Fatalf("decode rpc response %q: %v", recorder.Body.String(), err)
	}
	return envelope
}

func initializeMCP(t *testing.T, env *testEnv, token string) string {
	t.Helper()
	recorder := postMCP(t, env, token, "", `{"jsonrpc":"2.0","id":1,"method":"initialize",
		"params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}`, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("initialize status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	sessionID := recorder.Header().Get("Mcp-Session-Id")
	if sessionID == "" {
		t.Fatal("initialize did not return Mcp-Session-Id")
	}
	var result struct {
		ProtocolVersion string `json:"protocolVersion"`
		ServerInfo      struct {
			Name string `json:"name"`
		} `json:"serverInfo"`
		Capabilities map[string]any `json:"capabilities"`
	}
	envelope := decodeRPC(t, recorder)
	if err := json.Unmarshal(envelope.Result, &result); err != nil {
		t.Fatalf("decode initialize result: %v", err)
	}
	if result.ProtocolVersion != "2025-03-26" || result.ServerInfo.Name != "mytoken" {
		t.Fatalf("initialize result = %+v", result)
	}
	if _, ok := result.Capabilities["tools"]; !ok {
		t.Fatalf("capabilities = %+v", result.Capabilities)
	}
	return sessionID
}

func initializeMCPWithVersion(t *testing.T, env *testEnv, token, version string) *httptest.ResponseRecorder {
	t.Helper()
	recorder := postMCP(t, env, token, "", `{"jsonrpc":"2.0","id":9,"method":"initialize",
		"params":{"protocolVersion":"`+version+`","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}`, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("initialize(%s) status = %d, body = %s", version, recorder.Code, recorder.Body.String())
	}
	var result struct {
		ProtocolVersion string `json:"protocolVersion"`
	}
	envelope := decodeRPC(t, recorder)
	if err := json.Unmarshal(envelope.Result, &result); err != nil {
		t.Fatalf("decode initialize result: %v", err)
	}
	if result.ProtocolVersion != version {
		t.Fatalf("negotiated version = %q, want %q", result.ProtocolVersion, version)
	}
	return recorder
}

type toolCallOutput struct {
	Content []struct {
		Type string `json:"type"`
		Text string `json:"text"`
	} `json:"content"`
	StructuredContent json.RawMessage `json:"structuredContent"`
	IsError           bool            `json:"isError"`
}

func callTool(t *testing.T, env *testEnv, token, sessionID, name string, args any) (rpcEnvelope, toolCallOutput) {
	t.Helper()
	params := map[string]any{"name": name}
	if args != nil {
		params["arguments"] = args
	}
	payload, err := json.Marshal(map[string]any{
		"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": params,
	})
	if err != nil {
		t.Fatalf("marshal tool call: %v", err)
	}
	recorder := postMCP(t, env, token, sessionID, string(payload), "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("tools/call %s status = %d, body = %s", name, recorder.Code, recorder.Body.String())
	}
	envelope := decodeRPC(t, recorder)
	if envelope.Error != nil {
		return envelope, toolCallOutput{}
	}
	var output toolCallOutput
	if err := json.Unmarshal(envelope.Result, &output); err != nil {
		t.Fatalf("decode tool result %s: %v", name, err)
	}
	return envelope, output
}

func toolText(t *testing.T, output toolCallOutput) string {
	t.Helper()
	if len(output.Content) == 0 || output.Content[0].Type != "text" {
		t.Fatalf("tool content = %+v", output.Content)
	}
	return output.Content[0].Text
}

func TestMCPAuthAndSessionHeaders(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	_, mcpToken := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)

	if recorder := postMCP(t, env, "", "", `{"jsonrpc":"2.0","id":1,"method":"ping"}`, ""); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous = %d", recorder.Code)
	}
	if recorder := postMCP(t, env, readToken, "", `{"jsonrpc":"2.0","id":1,"method":"ping"}`, ""); recorder.Code != http.StatusForbidden {
		t.Fatalf("read token = %d", recorder.Code)
	}
	if recorder := postMCP(t, env, mcpToken, "", `{"jsonrpc":"2.0","id":1,"method":"ping"}`, ""); recorder.Code != http.StatusOK {
		t.Fatalf("mcp token = %d, body = %s", recorder.Code, recorder.Body.String())
	}

	sessionID := initializeMCP(t, env, mcpToken)
	if recorder := postMCP(t, env, mcpToken, sessionID, `{"jsonrpc":"2.0","id":3,"method":"ping"}`, ""); recorder.Code != http.StatusOK {
		t.Fatalf("known session = %d", recorder.Code)
	}
	if recorder := postMCP(t, env, mcpToken, "unknown-session", `{"jsonrpc":"2.0","id":3,"method":"ping"}`, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("unknown session = %d", recorder.Code)
	}
	// Sessions are bound to the token that created them.
	_, otherMCPToken := createTokenForTest(t, env, cookie, `{"name":"MCP Other","scopes":["mcp"]}`)
	if recorder := postMCP(t, env, otherMCPToken, sessionID, `{"jsonrpc":"2.0","id":3,"method":"ping"}`, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("cross-token session = %d, want 404", recorder.Code)
	}

	// The negotiated protocol version is echoed in the response header.
	negotiated := initializeMCPWithVersion(t, env, mcpToken, "2025-06-18")
	if got := negotiated.Header().Get("MCP-Protocol-Version"); got != "2025-06-18" {
		t.Fatalf("protocol header = %q, want 2025-06-18", got)
	}

	// Notifications have no id and return 202 with no body.
	if recorder := postMCP(t, env, mcpToken, sessionID, `{"jsonrpc":"2.0","method":"notifications/initialized"}`, ""); recorder.Code != http.StatusAccepted {
		t.Fatalf("notification = %d, body = %s", recorder.Code, recorder.Body.String())
	}

	// DELETE closes the session; subsequent use is a 404.
	deleteRequest := httptest.NewRequest(http.MethodDelete, "/mcp", nil)
	deleteRequest.Header.Set("Authorization", "Bearer "+mcpToken)
	deleteRequest.Header.Set("Mcp-Session-Id", sessionID)
	deleteRecorder := httptest.NewRecorder()
	env.handler.ServeHTTP(deleteRecorder, deleteRequest)
	if deleteRecorder.Code != http.StatusNoContent {
		t.Fatalf("delete session = %d", deleteRecorder.Code)
	}
	if recorder := postMCP(t, env, mcpToken, sessionID, `{"jsonrpc":"2.0","id":4,"method":"ping"}`, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("deleted session = %d", recorder.Code)
	}
}

func TestMCPToolsList(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	recorder := postMCP(t, env, token, sessionID, `{"jsonrpc":"2.0","id":2,"method":"tools/list"}`, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("tools/list = %d", recorder.Code)
	}
	var result struct {
		Tools []struct {
			Name        string         `json:"name"`
			Description string         `json:"description"`
			InputSchema map[string]any `json:"inputSchema"`
		} `json:"tools"`
	}
	envelope := decodeRPC(t, recorder)
	if err := json.Unmarshal(envelope.Result, &result); err != nil {
		t.Fatalf("decode tools: %v", err)
	}
	want := []string{
		"get_usage_summary", "get_account_detail", "get_usage_trend",
		"list_alerts", "get_provider_capabilities", "trigger_refresh",
	}
	if len(result.Tools) != len(want) {
		t.Fatalf("tool count = %d, want %d", len(result.Tools), len(want))
	}
	for index, name := range want {
		if result.Tools[index].Name != name {
			t.Fatalf("tool[%d] = %q, want %q", index, result.Tools[index].Name, name)
		}
		if result.Tools[index].Description == "" {
			t.Fatalf("tool %q has no description", name)
		}
		if result.Tools[index].InputSchema["type"] != "object" {
			t.Fatalf("tool %q input schema = %+v", name, result.Tools[index].InputSchema)
		}
	}
}

func TestMCPUsageToolsNeverLeakSecrets(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	createCredentialForTest(t, env, "cred-glm", "GLM 主号", "glm")
	env.createSnapshot(t, "cred-glm", model.Snapshot{
		HealthStatus:  model.HealthNormal,
		Kind:          model.KindPeriodic,
		PlanName:      "Coding Plan",
		AllowedModels: []string{"glm-4.6", "glm-4.5"},
		FetchedAt:     env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(30), ResetAt: int64Ptr(env.now.Add(2 * time.Hour).Unix())},
			{ID: "weekly", Label: "每周", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(55)},
		},
	})
	createCredentialForTest(t, env, "cred-ds", "DeepSeek", "deepseek")
	env.createSnapshot(t, "cred-ds", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindBalance,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "balance", Label: "余额", Semantic: model.SemanticBalance, BalanceValue: floatPtr(42.5), Currency: "CNY"},
		},
	})

	_, summaryOutput := callTool(t, env, token, sessionID, "get_usage_summary", nil)
	if summaryOutput.IsError {
		t.Fatalf("summary tool error: %s", toolText(t, summaryOutput))
	}
	text := toolText(t, summaryOutput)
	for _, forbidden := range []string{"keySuffix", "maskedSecret", "accessKeyID", "9f2a", "sk-", "encryptedSecret", "secret"} {
		if strings.Contains(text, forbidden) {
			t.Fatalf("summary leaked %q: %s", forbidden, text)
		}
	}
	var summary struct {
		Accounts []struct {
			AccountID    string `json:"accountId"`
			Name         string `json:"name"`
			HealthStatus string `json:"healthStatus"`
			Metrics      []struct {
				ID               string   `json:"id"`
				UsedPercent      *float64 `json:"usedPercent"`
				RemainingPercent *float64 `json:"remainingPercent"`
				ResetInSeconds   *int64   `json:"resetInSeconds"`
			} `json:"metrics"`
		} `json:"accounts"`
		RecommendedRoutingOrder []struct {
			AccountID        string   `json:"accountId"`
			RemainingPercent *float64 `json:"remainingPercent"`
		} `json:"recommendedRoutingOrder"`
		CachedAt                int64 `json:"cachedAt"`
		UpstreamCallsSavedToday int64 `json:"upstreamCallsSavedToday"`
	}
	if err := json.Unmarshal([]byte(text), &summary); err != nil {
		t.Fatalf("decode summary json: %v\n%s", err, text)
	}
	if len(summary.Accounts) != 2 {
		t.Fatalf("accounts = %+v", summary.Accounts)
	}
	if summary.CachedAt != env.now.Unix() {
		t.Fatalf("cachedAt = %d", summary.CachedAt)
	}
	if summary.UpstreamCallsSavedToday < 0 {
		t.Fatalf("upstreamCallsSavedToday = %d", summary.UpstreamCallsSavedToday)
	}
	if len(summary.RecommendedRoutingOrder) != 2 {
		t.Fatalf("routing = %+v", summary.RecommendedRoutingOrder)
	}
	if summary.RecommendedRoutingOrder[0].AccountID != "cred-glm" || summary.RecommendedRoutingOrder[0].RemainingPercent == nil || *summary.RecommendedRoutingOrder[0].RemainingPercent != 70 {
		t.Fatalf("routing order = %+v", summary.RecommendedRoutingOrder)
	}
	if summary.RecommendedRoutingOrder[1].AccountID != "cred-ds" {
		t.Fatalf("balance-only account should follow quota accounts: %+v", summary.RecommendedRoutingOrder)
	}

	_, detailOutput := callTool(t, env, token, sessionID, "get_account_detail", map[string]any{"account_id": "cred-glm"})
	if detailOutput.IsError {
		t.Fatalf("detail tool error: %s", toolText(t, detailOutput))
	}
	detailText := toolText(t, detailOutput)
	for _, forbidden := range []string{"keySuffix", "maskedSecret", "accessKeyID", "9f2a", "sk-"} {
		if strings.Contains(detailText, forbidden) {
			t.Fatalf("detail leaked %q: %s", forbidden, detailText)
		}
	}
	var detail struct {
		AccountID     string   `json:"accountId"`
		AllowedModels []string `json:"allowedModels"`
		Metrics       []struct {
			ID             string `json:"id"`
			ResetAt        *int64 `json:"resetAt"`
			ResetInSeconds *int64 `json:"resetInSeconds"`
		} `json:"metrics"`
		Uptime24h *float64 `json:"uptime24h"`
	}
	if err := json.Unmarshal([]byte(detailText), &detail); err != nil {
		t.Fatalf("decode detail: %v", err)
	}
	if detail.AccountID != "cred-glm" || len(detail.AllowedModels) != 2 {
		t.Fatalf("detail = %+v", detail)
	}
	if len(detail.Metrics) != 2 || detail.Metrics[0].ResetInSeconds == nil || *detail.Metrics[0].ResetInSeconds != 7200 {
		t.Fatalf("detail metrics = %+v", detail.Metrics)
	}

	_, missingOutput := callTool(t, env, token, sessionID, "get_account_detail", map[string]any{"account_id": "missing"})
	if !missingOutput.IsError {
		t.Fatal("missing account must produce an isError tool result")
	}
}

func TestMCPUsageTrendAndResources(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	createCredentialForTest(t, env, "cred-glm", "GLM", "glm")
	env.createSnapshot(t, "cred-glm", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(97)},
		},
	})
	metrics := []model.NormalizedUsageMetric{
		{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(50),
			ResetAt: int64Ptr(env.now.Add(2 * time.Hour).Unix())},
	}
	for offset := int64(0); offset < 6; offset++ {
		value := 97 - float64(offset)*8
		metrics[0].UsedPercent = &value
		if err := env.store.InsertUsageSamples(context.Background(), env.ws(), "cred-glm", metrics, env.now.Unix()-offset*1800); err != nil {
			t.Fatalf("insert samples: %v", err)
		}
	}

	_, trendOutput := callTool(t, env, token, sessionID, "get_usage_trend", map[string]any{
		"account_id": "cred-glm", "range": "24h", "metric_id": "fiveHour",
	})
	if trendOutput.IsError {
		t.Fatalf("trend tool error: %s", toolText(t, trendOutput))
	}
	var trend struct {
		AccountID  string `json:"accountId"`
		MetricID   string `json:"metricId"`
		Range      string `json:"range"`
		DataSource string `json:"dataSource"`
		Points     []struct {
			T       int64    `json:"t"`
			Percent *float64 `json:"percent"`
		} `json:"points"`
		HitCount int `json:"hitCount"`
		Empty    bool
	}
	if err := json.Unmarshal([]byte(toolText(t, trendOutput)), &trend); err != nil {
		t.Fatalf("decode trend: %v", err)
	}
	if trend.AccountID != "cred-glm" || trend.MetricID != "fiveHour" || trend.Range != "24h" {
		t.Fatalf("trend = %+v", trend)
	}
	if len(trend.Points) == 0 || trend.Empty {
		t.Fatalf("trend points = %+v", trend)
	}
	if trend.HitCount < 1 {
		t.Fatalf("hitCount = %d", trend.HitCount)
	}

	recorder := postMCP(t, env, token, sessionID, `{"jsonrpc":"2.0","id":9,"method":"resources/list"}`, "")
	var resources struct {
		Resources []struct {
			URI      string `json:"uri"`
			Name     string `json:"name"`
			MimeType string `json:"mimeType"`
		} `json:"resources"`
	}
	envelope := decodeRPC(t, recorder)
	if err := json.Unmarshal(envelope.Result, &resources); err != nil {
		t.Fatalf("decode resources: %v", err)
	}
	if len(resources.Resources) != 2 || resources.Resources[0].URI != "mytoken://summary" ||
		resources.Resources[1].URI != "mytoken://alerts/active" {
		t.Fatalf("resources = %+v", resources)
	}

	readResource := func(uri string) rpcEnvelope {
		payload, _ := json.Marshal(map[string]any{
			"jsonrpc": "2.0", "id": 10, "method": "resources/read",
			"params": map[string]any{"uri": uri},
		})
		recorder := postMCP(t, env, token, sessionID, string(payload), "")
		if recorder.Code != http.StatusOK {
			t.Fatalf("resources/read status = %d", recorder.Code)
		}
		return decodeRPC(t, recorder)
	}

	summaryEnvelope := readResource("mytoken://summary")
	var summaryResource struct {
		Contents []struct {
			URI      string `json:"uri"`
			MimeType string `json:"mimeType"`
			Text     string `json:"text"`
		} `json:"contents"`
	}
	if err := json.Unmarshal(summaryEnvelope.Result, &summaryResource); err != nil {
		t.Fatalf("decode summary resource: %v", err)
	}
	if len(summaryResource.Contents) != 1 || summaryResource.Contents[0].MimeType != "application/json" {
		t.Fatalf("summary resource = %+v", summaryResource)
	}
	if strings.Contains(summaryResource.Contents[0].Text, "keySuffix") {
		t.Fatalf("summary resource leaked keySuffix: %s", summaryResource.Contents[0].Text)
	}

	alertsEnvelope := readResource("mytoken://alerts/active")
	if alertsEnvelope.Error != nil {
		t.Fatalf("alerts resource error: %+v", alertsEnvelope.Error)
	}
	unknownEnvelope := readResource("mytoken://unknown")
	if unknownEnvelope.Error == nil || unknownEnvelope.Error.Code != -32602 {
		t.Fatalf("unknown resource = %+v", unknownEnvelope.Error)
	}
}

func TestMCPListAlertsFromCachedHealth(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	for index, entry := range []struct {
		id     string
		health model.HealthStatus
	}{
		{"cred-warning", model.HealthWarning},
		{"cred-critical", model.HealthCritical},
		{"cred-auth", model.HealthAuthFailed},
		{"cred-normal", model.HealthNormal},
	} {
		createCredentialForTest(t, env, entry.id, entry.id, "glm")
		env.createSnapshot(t, entry.id, model.Snapshot{
			HealthStatus: entry.health,
			Kind:         model.KindPeriodic,
			FetchedAt:    env.now.Unix() + int64(index),
			Metrics: []model.NormalizedUsageMetric{
				{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(85 + float64(index))},
			},
		})
	}

	_, output := callTool(t, env, token, sessionID, "list_alerts", nil)
	if output.IsError {
		t.Fatalf("alerts error: %s", toolText(t, output))
	}
	var alerts struct {
		Alerts []struct {
			AccountID    string `json:"accountId"`
			HealthStatus string `json:"healthStatus"`
			Severity     string `json:"severity"`
		} `json:"alerts"`
		Note string `json:"note"`
	}
	if err := json.Unmarshal([]byte(toolText(t, output)), &alerts); err != nil {
		t.Fatalf("decode alerts: %v", err)
	}
	if len(alerts.Alerts) != 3 {
		t.Fatalf("alerts = %+v", alerts.Alerts)
	}
	if alerts.Note == "" {
		t.Fatal("alerts note must explain that history is not persisted yet")
	}
	for _, alert := range alerts.Alerts {
		if alert.AccountID == "cred-normal" {
			t.Fatalf("normal account listed as alert: %+v", alerts.Alerts)
		}
	}

	_, limited := callTool(t, env, token, sessionID, "list_alerts", map[string]any{"limit": 1})
	var limitedAlerts struct {
		Alerts []json.RawMessage `json:"alerts"`
	}
	if err := json.Unmarshal([]byte(toolText(t, limited)), &limitedAlerts); err != nil {
		t.Fatalf("decode limited alerts: %v", err)
	}
	if len(limitedAlerts.Alerts) != 1 {
		t.Fatalf("limited alerts = %+v", limitedAlerts)
	}
}

func TestMCPTriggerRefreshScopeAndCooldown(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	_, mcpOnly := createTokenForTest(t, env, cookie, `{"name":"MCP","scopes":["mcp"]}`)
	_, mcpRefresh := createTokenForTest(t, env, cookie, `{"name":"MCP Refresh","scopes":["mcp","refresh"]}`)
	createCredentialForTest(t, env, "cred-a", "Allowed", "glm")

	sessionID := initializeMCP(t, env, mcpOnly)
	envelope, output := callTool(t, env, mcpOnly, sessionID, "trigger_refresh", map[string]any{"account_id": "cred-a"})
	if envelope.Error == nil || envelope.Error.Code != -32003 {
		t.Fatalf("missing refresh scope = %+v", envelope.Error)
	}
	if output.Content != nil {
		t.Fatalf("unexpected tool content = %+v", output)
	}

	sessionID = initializeMCP(t, env, mcpRefresh)
	_, accepted := callTool(t, env, mcpRefresh, sessionID, "trigger_refresh", map[string]any{"account_id": "cred-a"})
	var first struct {
		Accepted                 bool   `json:"accepted"`
		Reason                   string `json:"reason"`
		CooldownRemainingSeconds int    `json:"cooldownRemainingSeconds"`
	}
	if err := json.Unmarshal([]byte(toolText(t, accepted)), &first); err != nil {
		t.Fatalf("decode refresh: %v", err)
	}
	if !first.Accepted {
		t.Fatalf("first refresh = %+v", first)
	}

	_, cooled := callTool(t, env, mcpRefresh, sessionID, "trigger_refresh", map[string]any{"account_id": "cred-a"})
	var second struct {
		Accepted                 bool   `json:"accepted"`
		Reason                   string `json:"reason"`
		CooldownRemainingSeconds int    `json:"cooldownRemainingSeconds"`
	}
	if err := json.Unmarshal([]byte(toolText(t, cooled)), &second); err != nil {
		t.Fatalf("decode cooled refresh: %v", err)
	}
	if second.Accepted || second.Reason != "cooldown_active" || second.CooldownRemainingSeconds <= 0 {
		t.Fatalf("cooled refresh = %+v", second)
	}
}

func TestMCPTriggerRefreshRespectsCredentialAllowlist(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	createCredentialForTest(t, env, "cred-a", "Allowed", "glm")
	createCredentialForTest(t, env, "cred-b", "Hidden", "deepseek")
	_, token := createTokenForTest(t, env, cookie,
		`{"name":"Restricted","scopes":["mcp","refresh"],"allowedCredentialIds":["cred-a"]}`)

	sessionID := initializeMCP(t, env, token)
	_, output := callTool(t, env, token, sessionID, "trigger_refresh", map[string]any{"account_id": "cred-b"})
	if !output.IsError {
		t.Fatal("refresh of a disallowed account must be an error result")
	}
}

func TestMCPProviderCapabilitiesEmbedded(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	_, output := callTool(t, env, token, sessionID, "get_provider_capabilities", nil)
	if output.IsError {
		t.Fatalf("capabilities error: %s", toolText(t, output))
	}
	var capabilities struct {
		SchemaVersion int `json:"schemaVersion"`
		Providers     []struct {
			ProviderID   string         `json:"providerId"`
			Capabilities map[string]any `json:"capabilities"`
		} `json:"providers"`
	}
	if err := json.Unmarshal([]byte(toolText(t, output)), &capabilities); err != nil {
		t.Fatalf("decode capabilities: %v", err)
	}
	if capabilities.SchemaVersion != 1 || len(capabilities.Providers) != 11 {
		t.Fatalf("capabilities = %+v", capabilities)
	}
	if capabilities.Providers[0].ProviderID != "routin" || capabilities.Providers[0].Capabilities["fiveHour"] != true {
		t.Fatalf("first provider = %+v", capabilities.Providers[0])
	}
	last := capabilities.Providers[len(capabilities.Providers)-1]
	if last.ProviderID != "opendesign" || last.Capabilities["balance"] != true || last.Capabilities["weekly"] != true {
		t.Fatalf("last provider = %+v", last)
	}
}

func TestMCPStreamingAndStandardErrors(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	// SSE response when the client prefers text/event-stream.
	recorder := postMCP(t, env, token, sessionID, `{"jsonrpc":"2.0","id":5,"method":"ping"}`, "application/json, text/event-stream")
	if recorder.Code != http.StatusOK || !strings.HasPrefix(recorder.Header().Get("Content-Type"), "text/event-stream") {
		t.Fatalf("streaming response = %d %q", recorder.Code, recorder.Header().Get("Content-Type"))
	}
	if !strings.Contains(recorder.Body.String(), "event: message") || !strings.Contains(recorder.Body.String(), `"jsonrpc":"2.0"`) {
		t.Fatalf("streaming body = %q", recorder.Body.String())
	}

	cases := []struct {
		name string
		body string
		code int
	}{
		{"invalid json", `{`, -32700},
		{"missing method", `{"jsonrpc":"2.0","id":1}`, -32600},
		{"unknown method", `{"jsonrpc":"2.0","id":1,"method":"nope"}`, -32601},
		{"batch", `[{"jsonrpc":"2.0","id":1,"method":"ping"}]`, -32600},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := postMCP(t, env, token, sessionID, testCase.body, "")
			envelope := decodeRPC(t, recorder)
			if envelope.Error == nil || envelope.Error.Code != testCase.code {
				t.Fatalf("%s error = %+v, body = %s", testCase.name, envelope.Error, recorder.Body.String())
			}
		})
	}

	// Invalid tool arguments are JSON-RPC invalid params.
	envelope, _ := callTool(t, env, token, sessionID, "get_account_detail", map[string]any{})
	if envelope.Error == nil || envelope.Error.Code != -32602 {
		t.Fatalf("missing account_id = %+v", envelope.Error)
	}
}

func TestMCPStreamableGET(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	server := httptest.NewServer(env.handler)
	defer server.Close()

	request, err := http.NewRequest(http.MethodGet, server.URL+"/mcp", nil)
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	request.Header.Set("Authorization", "Bearer "+token)
	request.Header.Set("Mcp-Session-Id", sessionID)
	response, err := server.Client().Do(request)
	if err != nil {
		t.Fatalf("GET /mcp: %v", err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		t.Fatalf("GET /mcp = %d", response.StatusCode)
	}
	if !strings.HasPrefix(response.Header.Get("Content-Type"), "text/event-stream") {
		t.Fatalf("GET content type = %q", response.Header.Get("Content-Type"))
	}
	buffer := make([]byte, 64)
	readDone := make(chan string, 1)
	go func() {
		n, _ := response.Body.Read(buffer)
		readDone <- string(buffer[:n])
	}()
	select {
	case first := <-readDone:
		if !strings.Contains(first, ": connected") && !strings.Contains(first, "retry:") {
			t.Fatalf("first stream chunk = %q", first)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("no initial SSE chunk")
	}
}

func int64Ptr(value int64) *int64 { return &value }

var _ = fmt.Sprintf

func TestMCPRequiredSchemasAndDisabledRoutingExclusion(t *testing.T) {
	env := newTestEnv(t)
	token := env.mcpToken(t, `["mcp"]`)
	sessionID := initializeMCP(t, env, token)

	recorder := postMCP(t, env, token, sessionID, `{"jsonrpc":"2.0","id":21,"method":"tools/list"}`, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("tools/list = %d", recorder.Code)
	}
	var list struct {
		Tools []struct {
			Name        string         `json:"name"`
			Description string         `json:"description"`
			InputSchema map[string]any `json:"inputSchema"`
		} `json:"tools"`
	}
	envelope := decodeRPC(t, recorder)
	if err := json.Unmarshal(envelope.Result, &list); err != nil {
		t.Fatalf("decode tools/list: %v", err)
	}
	byName := map[string]struct {
		Description string
		InputSchema map[string]any
	}{}
	for _, tool := range list.Tools {
		byName[tool.Name] = struct {
			Description string
			InputSchema map[string]any
		}{tool.Description, tool.InputSchema}
	}
	for _, toolName := range []string{"get_account_detail", "get_usage_trend"} {
		required, _ := byName[toolName].InputSchema["required"].([]any)
		if len(required) != 1 || required[0] != "account_id" {
			t.Fatalf("%s inputSchema.required = %v, want [account_id]", toolName, byName[toolName].InputSchema["required"])
		}
	}
	alertsDesc := byName["list_alerts"].Description
	if strings.Contains(alertsDesc, "Phase 2") || !strings.Contains(alertsDesc, "alert_history") {
		t.Fatalf("unexpected list_alerts description: %q", alertsDesc)
	}

	// Enabled account + disabled account with healthy snapshot: disabled must
	// never appear in recommendedRoutingOrder.
	createCredentialForTest(t, env, "cred-on", "Active", "glm")
	env.createSnapshot(t, "cred-on", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(20)},
		},
	})
	if err := env.store.CreateCredential(context.Background(), env.ws(), &model.Credential{
		ID:                 "cred-off",
		Name:               "Disabled",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext"),
		SecretMasked:       "sk-****0000",
		Enabled:            false,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}); err != nil {
		t.Fatalf("create disabled: %v", err)
	}
	env.createSnapshot(t, "cred-off", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(1)},
		},
	})

	_, sumOut := callTool(t, env, token, sessionID, "get_usage_summary", nil)
	var sum struct {
		Accounts []struct {
			AccountID    string `json:"accountId"`
			HealthStatus string `json:"healthStatus"`
		} `json:"accounts"`
		RecommendedRoutingOrder []struct {
			AccountID string `json:"accountId"`
		} `json:"recommendedRoutingOrder"`
	}
	if err := json.Unmarshal([]byte(toolText(t, sumOut)), &sum); err != nil {
		t.Fatalf("decode summary: %v", err)
	}
	if len(sum.RecommendedRoutingOrder) != 1 || sum.RecommendedRoutingOrder[0].AccountID != "cred-on" {
		t.Fatalf("routing = %+v, want only cred-on", sum.RecommendedRoutingOrder)
	}
	for _, acct := range sum.Accounts {
		if acct.AccountID == "cred-off" && acct.HealthStatus != string(model.HealthDisabled) {
			t.Fatalf("disabled account healthStatus = %q, want disabled", acct.HealthStatus)
		}
	}
}

func TestMCPListAlertsHistoryActiveMergingAndHighestMetric(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	createCredentialForTest(t, env, "cred-opencode", "OpenCode", "opencode")
	env.createSnapshot(t, "cred-opencode", model.Snapshot{
		HealthStatus: model.HealthCritical,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(0)},
			{ID: "monthly", Label: "月度", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(98.27)},
		},
	})

	_, allToken := createTokenForTest(t, env, cookie, `{"name":"MCP All","scopes":["mcp"]}`)
	_, scopedToken := createTokenForTest(t, env, cookie, `{"name":"MCP Scoped","scopes":["mcp"],"allowedCredentialIds":["cred-opencode"]}`)
	sessionID := initializeMCP(t, env, allToken)

	createCredentialForTest(t, env, "cred-hist", "Hist", "glm")
	env.createSnapshot(t, "cred-hist", model.Snapshot{
		HealthStatus: model.HealthCritical,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(97)},
		},
	})
	if _, err := env.store.InsertAlertHistory(ctx, env.ws(), &storage.AlertHistoryRecord{
		RuleID:                "rule-1",
		CredentialID:          "cred-hist",
		MetricID:              "fiveHour",
		CycleKey:              "c1",
		Severity:              "critical",
		Message:               "Hist reached 97% Bearer sk-topsecret1234",
		DeliveredChannelsJSON: `[]`,
		Status:                "sent",
		FiredAt:               env.now.Add(-time.Minute).Unix(),
	}); err != nil {
		t.Fatalf("InsertAlertHistory: %v", err)
	}

	if err := env.store.CreateCredential(ctx, env.ws(), &model.Credential{
		ID:                 "cred-off",
		Name:               "Off",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext"),
		SecretMasked:       "sk-****0000",
		Enabled:            false,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}); err != nil {
		t.Fatalf("create cred-off: %v", err)
	}
	env.createSnapshot(t, "cred-off", model.Snapshot{
		HealthStatus: model.HealthCritical,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
	})

	_, activeOut := callTool(t, env, allToken, sessionID, "list_alerts", map[string]any{"status": "active"})
	var active struct {
		Alerts []mcpAlert `json:"alerts"`
		Note   string     `json:"note"`
	}
	if err := json.Unmarshal([]byte(toolText(t, activeOut)), &active); err != nil {
		t.Fatalf("decode active alerts: %v", err)
	}
	if strings.Contains(active.Note, "Phase 2") {
		t.Fatalf("stale note: %q", active.Note)
	}
	if len(active.Alerts) != 2 {
		t.Fatalf("active alerts count = %d (%+v), want 2 (cred-off excluded, cred-hist not duplicated)", len(active.Alerts), active.Alerts)
	}
	found := map[string]mcpAlert{}
	for _, a := range active.Alerts {
		found[a.AccountID] = a
		if strings.Contains(a.Message, "sk-topsecret1234") {
			t.Fatalf("alert leaked secret: %q", a.Message)
		}
	}
	oc, ok := found["cred-opencode"]
	if !ok || oc.MetricID != "monthly" || oc.UsedPercent == nil || *oc.UsedPercent != 98.27 || oc.Source != "snapshot" {
		t.Fatalf("cred-opencode alert = %+v, want monthly 98.27%% snapshot", oc)
	}
	if h, ok := found["cred-hist"]; !ok || h.Source != "history" {
		t.Fatalf("cred-hist alert = %+v, want source=history", h)
	}

	// Resource mytoken://alerts/active matches list_alerts active view.
	resReq := postMCP(t, env, allToken, sessionID, `{"jsonrpc":"2.0","id":31,"method":"resources/read","params":{"uri":"mytoken://alerts/active"}}`, "")
	if resReq.Code != http.StatusOK || !strings.Contains(resReq.Body.String(), "98.27") {
		t.Fatalf("mytoken://alerts/active = %d %s", resReq.Code, resReq.Body.String())
	}

	// status=all returns persisted history rows, filtered & scrubbed for restricted tokens.
	_, allHistory := callTool(t, env, allToken, sessionID, "list_alerts", map[string]any{"status": "all"})
	var histOut struct {
		Alerts []mcpAlert `json:"alerts"`
	}
	if err := json.Unmarshal([]byte(toolText(t, allHistory)), &histOut); err != nil {
		t.Fatalf("decode all history: %v", err)
	}
	if len(histOut.Alerts) != 1 || histOut.Alerts[0].AccountID != "cred-hist" || histOut.Alerts[0].Source != "history" {
		t.Fatalf("all history alerts = %+v", histOut.Alerts)
	}

	scopedSession := initializeMCP(t, env, scopedToken)
	_, scopedHistory := callTool(t, env, scopedToken, scopedSession, "list_alerts", map[string]any{"status": "all"})
	var scopedOut struct {
		Alerts []mcpAlert `json:"alerts"`
	}
	if err := json.Unmarshal([]byte(toolText(t, scopedHistory)), &scopedOut); err != nil {
		t.Fatalf("decode scoped history: %v", err)
	}
	if len(scopedOut.Alerts) != 0 {
		t.Fatalf("restricted token saw unpermitted alert history: %+v", scopedOut.Alerts)
	}
}

func TestMCPSessionEvictionAndIdleTimeout(t *testing.T) {
	now := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.Now = func() time.Time { return now }
	})
	env.now = now
	server, err := New(Deps{
		Store:     env.store,
		Cipher:    env.cipher,
		Auth:      env.auth,
		Registry:  env.registry,
		Scheduler: env.sched,
		Hub:       env.hub,
		Transfer:  env.transfer,
		StartedAt: now,
		Now:       func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	env.handler = server.Router()
	token := env.mcpToken(t, `["mcp"]`)

	// Fill session capacity; creating one more evicts the oldest and closes its closed channel.
	firstID := initializeMCP(t, env, token)
	firstSession := server.mcpSessions.get(firstID, now)
	if firstSession == nil {
		t.Fatal("first session missing")
	}
	for i := 1; i < mcpMaxSessions; i++ {
		now = now.Add(time.Second)
		_ = initializeMCP(t, env, token)
	}
	now = now.Add(time.Second)
	_ = initializeMCP(t, env, token)

	select {
	case <-firstSession.closed:
	case <-time.After(time.Second):
		t.Fatal("evicted MCP session did not close its SSE channel")
	}
	if evicted := postMCP(t, env, token, firstID, `{"jsonrpc":"2.0","id":2,"method":"ping"}`, ""); evicted.Code != http.StatusNotFound {
		t.Fatalf("evicted session request = %d, want 404", evicted.Code)
	}

	// Idle session past TTL is cleaned up and closes its SSE channel.
	idleID := initializeMCP(t, env, token)
	idleSession := server.mcpSessions.get(idleID, now)
	if idleSession == nil {
		t.Fatal("idle session missing")
	}
	now = now.Add(mcpSessionIdleTTL + time.Minute)
	if expired := postMCP(t, env, token, idleID, `{"jsonrpc":"2.0","id":3,"method":"ping"}`, ""); expired.Code != http.StatusNotFound {
		t.Fatalf("idle expired session request = %d, want 404", expired.Code)
	}
	select {
	case <-idleSession.closed:
	case <-time.After(time.Second):
		t.Fatal("idle expired MCP session did not close its SSE channel")
	}
}
