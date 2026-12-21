package providers

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

const openDesignExpectedUnauthorizedMessage = "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"

type openDesignStubResponse struct {
	status  int
	headers map[string]string
	body    string
}

type openDesignRecordedRequest struct {
	path   string
	header http.Header
}

func openDesignTestServer(
	t *testing.T,
	routes map[string]openDesignStubResponse,
) (*httptest.Server, *[]openDesignRecordedRequest) {
	t.Helper()
	var mu sync.Mutex
	recorded := make([]openDesignRecordedRequest, 0, 4)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		recorded = append(recorded, openDesignRecordedRequest{path: r.URL.Path, header: r.Header.Clone()})
		mu.Unlock()
		stub, ok := routes[r.URL.Path]
		if !ok {
			http.Error(w, `{"error":"unexpected"}`, http.StatusNotFound)
			return
		}
		for key, value := range stub.headers {
			w.Header().Set(key, value)
		}
		w.Header().Set("Content-Type", "application/json")
		if stub.status != 0 {
			w.WriteHeader(stub.status)
		}
		body := stub.body
		if body == "" {
			body = "{}"
		}
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(server.Close)
	return server, &recorded
}

func openDesignProvider(t *testing.T, baseURL string) *OpenDesignProvider {
	t.Helper()
	return NewOpenDesign(Dependencies{
		BaseURL:              baseURL,
		AllowPrivateUpstream: true,
	})
}

func openDesignCredential(metadata map[string]string) model.Credential {
	if metadata == nil {
		metadata = map[string]string{}
	}
	return model.Credential{
		ID:             "opendesign-credential",
		ProviderID:     "opendesign",
		CredentialKind: "apiKey",
		Metadata:       metadata,
	}
}

const (
	openDesignCurrentBody   = `{"activeWorkspaceId":"ws-auto-1"}`
	openDesignSummaryOK     = `{"creditsPerUsd":10000,"membershipTier":"go","subscriptionStatus":"active"}`
	openDesignSummaryString = `{"creditsPerUsd":"10000","membershipTier":"plus"}`
	openDesignPreflightBoth = `{
      "schemaVersion": 1,
      "workspaceId": "ws-auto-1",
      "workspaceMemberId": "wm-1",
      "balanceUsd": "0.6375",
      "funding": "wallet",
      "codingPlan": {
        "workspaceId": "ws-auto-1",
        "eligible": true,
        "tier": "go",
        "windows": [
          {
            "policyId": "p1",
            "durationSeconds": 18000,
            "resetMode": "anchored_recurring",
            "usedCredits": "5000",
            "limitCredits": "50000",
            "remainingCredits": "45000",
            "windowStart": "2026-12-16T00:00:00.000Z",
            "resetsAt": "2026-12-16T05:00:00.000Z"
          },
          {
            "policyId": "p2",
            "durationSeconds": 604800,
            "resetMode": "anchored_recurring",
            "usedCredits": "120000",
            "limitCredits": "2200000",
            "remainingCredits": "2080000",
            "windowStart": "2026-12-15T00:00:00.000Z",
            "resetsAt": "2026-12-22T00:00:00.000Z"
          }
        ]
      }
    }`
)

func openDesignDefaultRoutes() map[string]openDesignStubResponse {
	return map[string]openDesignStubResponse{
		"/api/v1/workspaces/current":                     {body: openDesignCurrentBody},
		"/api/v1/workspaces/ws-auto-1/billing/preflight": {body: openDesignPreflightBoth},
		"/api/v1/billing/summary":                        {body: openDesignSummaryOK},
	}
}

func assertOpenDesignFloat(t *testing.T, name string, got *float64, want float64) {
	t.Helper()
	if got == nil {
		t.Errorf("%s = nil, want %v", name, want)
		return
	}
	if diff := *got - want; diff > 1e-9 || diff < -1e-9 {
		t.Errorf("%s = %v, want %v", name, *got, want)
	}
}

func TestOpenDesignDualWindowsUSDAndAutoWorkspace(t *testing.T) {
	server, recorded := openDesignTestServer(t, openDesignDefaultRoutes())
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindPeriodic || snapshot.PlanName != "OpenDesign Go" {
		t.Errorf("kind/plan = %q/%q", snapshot.Kind, snapshot.PlanName)
	}
	if snapshot.StatusText != "" || snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("statusText/health = %q/%q", snapshot.StatusText, snapshot.HealthStatus)
	}
	wantIDs := []string{"five-hour", "weekly", "balance"}
	if len(snapshot.Metrics) != len(wantIDs) {
		t.Fatalf("metrics = %+v, want ids %v", snapshot.Metrics, wantIDs)
	}
	for index, id := range wantIDs {
		if snapshot.Metrics[index].ID != id {
			t.Errorf("metric[%d] = %q, want %q", index, snapshot.Metrics[index].ID, id)
		}
	}
	fiveHour := metricByID(t, snapshot, "five-hour")
	if fiveHour.Label != "5 小时用量" || fiveHour.Semantic != model.SemanticUsedQuota {
		t.Errorf("five-hour = %+v", fiveHour)
	}
	assertOpenDesignFloat(t, "five-hour usedPercent", fiveHour.UsedPercent, 10)
	if fiveHour.Currency != "USD" || fiveHour.ResetAt == nil || *fiveHour.ResetAt != 1797397200 {
		t.Errorf("five-hour currency/resetAt = %q/%v", fiveHour.Currency, fiveHour.ResetAt)
	}
	weekly := metricByID(t, snapshot, "weekly")
	assertOpenDesignFloat(t, "weekly usedPercent", weekly.UsedPercent, 120000.0/2200000.0*100)
	if weekly.Label != "每周用量" || weekly.Currency != "USD" || weekly.ResetAt == nil || *weekly.ResetAt != 1797897600 {
		t.Errorf("weekly = %+v", weekly)
	}
	balance := metricByID(t, snapshot, "balance")
	if balance.Label != "可用余额" || balance.Semantic != model.SemanticBalance || balance.Currency != "USD" {
		t.Errorf("balance = %+v", balance)
	}
	assertOpenDesignFloat(t, "balance value", balance.BalanceValue, 0.6375)

	requested := *recorded
	if len(requested) != 3 {
		t.Fatalf("recorded requests = %d, want 3", len(requested))
	}
	wantPaths := []string{
		"/api/v1/workspaces/current",
		"/api/v1/workspaces/ws-auto-1/billing/preflight",
		"/api/v1/billing/summary",
	}
	for index, path := range wantPaths {
		if requested[index].path != path {
			t.Errorf("request[%d] path = %q, want %q", index, requested[index].path, path)
		}
	}
	first := requested[0].header
	if got := first.Get("Authorization"); got != "Bearer vela_ctrl_test-key" {
		t.Errorf("Authorization = %q", got)
	}
	if got := first.Get("User-Agent"); !strings.HasPrefix(got, "Mozilla/5.0") {
		t.Errorf("User-Agent = %q, want browser-style prefix", got)
	}
	if got := first.Get("Accept"); !strings.Contains(got, "application/json") {
		t.Errorf("Accept = %q", got)
	}
}

func TestOpenDesignWeeklyOnlyPlusTier(t *testing.T) {
	preflight := `{"balanceUsd":"12","codingPlan":{"eligible":true,"tier":"plus","windows":[
      {"durationSeconds":604800,"usedCredits":"100","limitCredits":"2900000","remainingCredits":"2899900","resetsAt":"2026-12-22T00:00:00Z"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/current":                     {body: openDesignCurrentBody},
		"/api/v1/workspaces/ws-auto-1/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                        {body: openDesignSummaryString},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.PlanName != "OpenDesign Go Plus" {
		t.Errorf("planName = %q, want OpenDesign Go Plus", snapshot.PlanName)
	}
	if len(snapshot.Metrics) != 2 || snapshot.Metrics[0].ID != "weekly" || snapshot.Metrics[1].ID != "balance" {
		t.Fatalf("metrics = %+v, want weekly and balance", snapshot.Metrics)
	}
	weekly := snapshot.Metrics[0]
	assertOpenDesignFloat(t, "weekly usedPercent", weekly.UsedPercent, 100.0/2900000.0*100)
	if weekly.ResetAt == nil || *weekly.ResetAt != 1797897600 {
		t.Errorf("weekly resetAt = %v", weekly.ResetAt)
	}
	balance := snapshot.Metrics[1]
	assertOpenDesignFloat(t, "balance", balance.BalanceValue, 12)
}

func TestOpenDesignPeriodFallbackWindow(t *testing.T) {
	preflight := `{"balanceUsd":"1.5","codingPlan":{"eligible":true,"tier":"max","windows":[
      {"durationSeconds":2592000,"usedCredits":"500","limitCredits":"1000","remainingCredits":"500","resetsAt":"2027-01-15T00:00:00.000Z"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-manual/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                        {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-manual"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.PlanName != "OpenDesign Go Max" {
		t.Errorf("planName = %q", snapshot.PlanName)
	}
	period := metricByID(t, snapshot, "period-2592000")
	if period.Label != "30 天用量" || period.Semantic != model.SemanticUsedQuota {
		t.Errorf("period metric = %+v", period)
	}
	assertOpenDesignFloat(t, "period usedPercent", period.UsedPercent, 50)
	if period.ResetAt == nil || *period.ResetAt != 1799971200 {
		t.Errorf("period resetAt = %v", period.ResetAt)
	}
}

func TestOpenDesignOverQuotaCritical(t *testing.T) {
	preflight := `{"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
      {"durationSeconds":18000,"usedCredits":"60000","limitCredits":"50000","remainingCredits":"0","resetsAt":"2026-12-16T05:00:00.000Z"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-over/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                      {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-over"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	fiveHour := metricByID(t, snapshot, "five-hour")
	assertOpenDesignFloat(t, "five-hour usedPercent", fiveHour.UsedPercent, 120)
	if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "five-hour" {
		t.Fatalf("metrics = %+v, want five-hour only (no zero-balance metric with active windows)", snapshot.Metrics)
	}
	if snapshot.HealthStatus != model.HealthCritical {
		t.Errorf("health = %q, want critical", snapshot.HealthStatus)
	}
}

func TestOpenDesignZeroWalletBalanceWithActiveWindowsIsNormal(t *testing.T) {
	preflight := `{"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
      {"durationSeconds":18000,"usedCredits":"25000","limitCredits":"50000","remainingCredits":"25000","resetsAt":"2026-12-16T05:00:00.000Z"},
      {"durationSeconds":604800,"usedCredits":"300000","limitCredits":"1000000","remainingCredits":"700000","resetsAt":"2026-12-22T00:00:00.000Z"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-zero/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                       {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-zero"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if len(snapshot.Metrics) != 2 || snapshot.Metrics[0].ID != "five-hour" || snapshot.Metrics[1].ID != "weekly" {
		t.Fatalf("metrics = %+v, want five-hour and weekly only", snapshot.Metrics)
	}
	assertOpenDesignFloat(t, "five-hour usedPercent", snapshot.Metrics[0].UsedPercent, 50)
	assertOpenDesignFloat(t, "weekly usedPercent", snapshot.Metrics[1].UsedPercent, 30)
	if snapshot.StatusText != "" {
		t.Errorf("statusText = %q, want empty", snapshot.StatusText)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
}

func TestOpenDesignZeroWalletBalanceOverQuotaWindowStillCritical(t *testing.T) {
	preflight := `{"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
      {"durationSeconds":18000,"usedCredits":"60000","limitCredits":"50000","remainingCredits":"0","resetsAt":"2026-12-16T05:00:00.000Z"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-zero-over/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                           {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-zero-over"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "five-hour" {
		t.Fatalf("metrics = %+v, want five-hour only", snapshot.Metrics)
	}
	assertOpenDesignFloat(t, "five-hour usedPercent", snapshot.Metrics[0].UsedPercent, 120)
	if snapshot.HealthStatus != model.HealthCritical {
		t.Errorf("health = %q, want critical", snapshot.HealthStatus)
	}
}

func TestOpenDesignZeroWalletBalanceIneligibleStillCriticalWithBalance(t *testing.T) {
	preflight := `{"balanceUsd":"0","codingPlan":{"eligible":false,"tier":"go","windows":[
      {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-zero-ineligible/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                                 {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-zero-ineligible"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.StatusText != "Coding Plan 未开通或不可用" {
		t.Errorf("statusText = %q", snapshot.StatusText)
	}
	if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "balance" {
		t.Fatalf("metrics = %+v, want balance only", snapshot.Metrics)
	}
	assertOpenDesignFloat(t, "balance value", snapshot.Metrics[0].BalanceValue, 0)
	if snapshot.HealthStatus != model.HealthCritical {
		t.Errorf("health = %q, want critical", snapshot.HealthStatus)
	}
}

func TestOpenDesignIneligibleGivesExplicitStatus(t *testing.T) {
	preflight := `{"balanceUsd":"3.25","codingPlan":{"eligible":false,"tier":"go","windows":[
      {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
    ]}}`
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/ws-false/billing/preflight": {body: preflight},
		"/api/v1/billing/summary":                       {body: openDesignSummaryOK},
	})
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "ws-false"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.StatusText != "Coding Plan 未开通或不可用" {
		t.Errorf("statusText = %q", snapshot.StatusText)
	}
	if snapshot.PlanName != "OpenDesign Go" {
		t.Errorf("planName = %q", snapshot.PlanName)
	}
	if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "balance" {
		t.Fatalf("metrics = %+v, want balance only", snapshot.Metrics)
	}
}

func TestOpenDesignBalanceWarningThreshold(t *testing.T) {
	server, _ := openDesignTestServer(t, openDesignDefaultRoutes())
	snapshot, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"balanceWarningThreshold": "5"}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.HealthStatus != model.HealthWarning {
		t.Errorf("health = %q, want warning", snapshot.HealthStatus)
	}
}

func TestOpenDesignMissingOrZeroCreditsPerUsdIsError(t *testing.T) {
	for _, summary := range []string{`{}`, `{"creditsPerUsd":0}`, `{"creditsPerUsd":"-5"}`} {
		server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
			"/api/v1/workspaces/current":                     {body: openDesignCurrentBody},
			"/api/v1/workspaces/ws-auto-1/billing/preflight": {body: openDesignPreflightBoth},
			"/api/v1/billing/summary":                        {body: summary},
		})
		_, err := openDesignProvider(t, server.URL).Fetch(
			context.Background(),
			openDesignCredential(nil),
			"vela_ctrl_test-key",
		)
		if err == nil || !strings.Contains(err.Error(), "invalid") {
			t.Errorf("summary %s: error = %v, want invalid response error", summary, err)
		}
	}
}

func TestOpenDesignManualWorkspaceSkipsCurrentLookup(t *testing.T) {
	server, recorded := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/current":                     {status: http.StatusInternalServerError, body: "{}"},
		"/api/v1/workspaces/ws-manual/billing/preflight": {body: openDesignPreflightBoth},
		"/api/v1/billing/summary":                        {body: openDesignSummaryOK},
	})
	_, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(map[string]string{"workspaceId": "  ws-manual  "}),
		"vela_ctrl_test-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	requested := *recorded
	wantPaths := []string{
		"/api/v1/workspaces/ws-manual/billing/preflight",
		"/api/v1/billing/summary",
	}
	if len(requested) != len(wantPaths) {
		t.Fatalf("requests = %+v, want paths %v", requested, wantPaths)
	}
	for index, path := range wantPaths {
		if requested[index].path != path {
			t.Errorf("request[%d] = %q, want %q", index, requested[index].path, path)
		}
	}
}

func TestOpenDesignWorkspaceResolutionFailureGuidesManualEntry(t *testing.T) {
	// 200 without a workspace id field
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/current": {body: "{}"},
	})
	_, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"vela_ctrl_test-key",
	)
	if err == nil || !strings.Contains(err.Error(), "Workspace ID") {
		t.Errorf("empty current payload: error = %v, want manual Workspace ID hint", err)
	}
	if _, typed := model.KindOf(err); typed {
		t.Errorf("hint error should be untyped message, got %v", err)
	}

	// 401 keeps unauthorized semantics
	server401, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/current": {status: http.StatusUnauthorized},
	})
	_, err = openDesignProvider(t, server401.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"vela_ctrl_test-key",
	)
	if kind, ok := model.KindOf(err); !ok || kind != model.ErrorUnauthorized {
		t.Errorf("401 current: error = %v, want unauthorized", err)
	}
	var providerErr *model.ProviderError
	if !errors.As(err, &providerErr) || providerErr.Message != openDesignExpectedUnauthorizedMessage {
		t.Errorf("401 current: error = %v, want message %q", err, openDesignExpectedUnauthorizedMessage)
	}

	// 5xx keeps provider unavailable semantics
	server503, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
		"/api/v1/workspaces/current": {status: http.StatusServiceUnavailable},
	})
	_, err = openDesignProvider(t, server503.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"vela_ctrl_test-key",
	)
	if kind, ok := model.KindOf(err); !ok || kind != model.ErrorProviderUnavailable {
		t.Errorf("503 current: error = %v, want provider unavailable", err)
	}
}

func TestOpenDesignHTTPStatusMapping(t *testing.T) {
	cases := []struct {
		name        string
		status      int
		headers     map[string]string
		body        string
		wantTyped   bool
		wantKind    model.ErrorKind
		wantText    string
		wantMessage string
	}{
		{name: "401", status: http.StatusUnauthorized, wantTyped: true, wantKind: model.ErrorUnauthorized, wantMessage: openDesignExpectedUnauthorizedMessage},
		{name: "403", status: http.StatusForbidden, wantTyped: true, wantKind: model.ErrorUnauthorized, wantMessage: openDesignExpectedUnauthorizedMessage},
		{name: "402", status: http.StatusPaymentRequired, wantText: "402"},
		{name: "404", status: http.StatusNotFound, wantText: "Workspace ID"},
		{name: "429", status: http.StatusTooManyRequests, headers: map[string]string{"Retry-After": "3"}, wantTyped: true, wantKind: model.ErrorRateLimited},
		{name: "503", status: http.StatusServiceUnavailable, wantTyped: true, wantKind: model.ErrorProviderUnavailable},
		{name: "400", status: http.StatusBadRequest, wantText: "HTTP 400"},
		{name: "malformed", status: http.StatusOK, body: "not-json", wantText: "invalid"},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			stub := openDesignStubResponse{status: testCase.status, headers: testCase.headers, body: testCase.body}
			server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
				"/api/v1/workspaces/current":                     {body: openDesignCurrentBody},
				"/api/v1/workspaces/ws-auto-1/billing/preflight": stub,
				"/api/v1/billing/summary":                        {body: openDesignSummaryOK},
			})
			_, err := openDesignProvider(t, server.URL).Fetch(
				context.Background(),
				openDesignCredential(nil),
				"vela_ctrl_test-key",
			)
			if err == nil {
				t.Fatal("expected an error")
			}
			kind, typed := model.KindOf(err)
			if typed != testCase.wantTyped {
				t.Errorf("typed = %v, want %v (error %v)", typed, testCase.wantTyped, err)
			}
			if testCase.wantTyped && kind != testCase.wantKind {
				t.Errorf("kind = %q, want %q", kind, testCase.wantKind)
			}
			if testCase.wantText != "" && !strings.Contains(err.Error(), testCase.wantText) {
				t.Errorf("error = %q, want it to contain %q", err.Error(), testCase.wantText)
			}
			if testCase.wantMessage != "" {
				var providerErr *model.ProviderError
				if !errors.As(err, &providerErr) || providerErr.Message != testCase.wantMessage {
					t.Errorf("error = %v, want message %q", err, testCase.wantMessage)
				}
			}
			if testCase.name == "429" {
				var providerErr *model.ProviderError
				if !errors.As(err, &providerErr) || providerErr.RetryAfter != 3*time.Second {
					t.Errorf("429 retryAfter = %v, want 3s", err)
				}
			}
		})
	}
}

func TestOpenDesignRejectsInvalidCredential(t *testing.T) {
	server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{})
	cases := []struct {
		name       string
		credential model.Credential
		secret     string
	}{
		{
			name:       "wrong provider",
			credential: model.Credential{ProviderID: "minimax", CredentialKind: "apiKey", Metadata: map[string]string{}},
			secret:     "vela_ctrl_test",
		},
		{
			name:       "wrong kind",
			credential: model.Credential{ProviderID: "opendesign", CredentialKind: "bearerAPIKey", Metadata: map[string]string{}},
			secret:     "vela_ctrl_test",
		},
		{
			name:       "blank secret",
			credential: openDesignCredential(nil),
			secret:     "   ",
		},
		{
			name:       "missing prefix",
			credential: openDesignCredential(nil),
			secret:     "sk-not-a-control-key",
		},
		{
			name:       "unknown metadata key",
			credential: openDesignCredential(map[string]string{"unknownKey": "value"}),
			secret:     "vela_ctrl_test",
		},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			_, err := openDesignProvider(t, server.URL).Fetch(
				context.Background(),
				testCase.credential,
				testCase.secret,
			)
			kind, ok := model.KindOf(err)
			if !ok || kind != model.ErrorInvalidCredential {
				t.Errorf("error = %v, want invalid credential", err)
			}
		})
	}
}

func TestOpenDesignPrefixIsCaseInsensitive(t *testing.T) {
	server, _ := openDesignTestServer(t, openDesignDefaultRoutes())
	_, err := openDesignProvider(t, server.URL).Fetch(
		context.Background(),
		openDesignCredential(nil),
		"VELA_CTRL_upper-case-key",
	)
	if err != nil {
		t.Fatalf("Fetch with uppercase prefix: %v", err)
	}
}

func TestOpenDesignEmptyPayloadSanitizesErrors(t *testing.T) {
	// A 200 whose body is not an object must not fabricate metrics.
	for _, body := range []string{"not-json", "[]", `{"codingPlan":{"eligible":true,"windows":[]},"balanceUsd":"1"}`} {
		server, _ := openDesignTestServer(t, map[string]openDesignStubResponse{
			"/api/v1/workspaces/current":                     {body: `{"activeWorkspaceId":"ws-auto-1"}`},
			"/api/v1/workspaces/ws-auto-1/billing/preflight": {body: body},
			"/api/v1/billing/summary":                        {body: openDesignSummaryOK},
		})
		snapshot, err := openDesignProvider(t, server.URL).Fetch(
			context.Background(),
			openDesignCredential(nil),
			"vela_ctrl_test-key",
		)
		if body == `{"codingPlan":{"eligible":true,"windows":[]},"balanceUsd":"1"}` {
			if err != nil {
				t.Fatalf("empty windows payload: %v", err)
			}
			if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "balance" {
				t.Errorf("empty windows metrics = %+v, want balance only", snapshot.Metrics)
			}
			continue
		}
		if err == nil || !strings.Contains(err.Error(), "invalid") {
			t.Errorf("preflight %q: error = %v, want invalid response", body, err)
		}
	}
}
