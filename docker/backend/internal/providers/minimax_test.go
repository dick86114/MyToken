package providers

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

type miniMaxStubResponse struct {
	status  int
	headers map[string]string
	body    string
}

// miniMaxTestServer routes MiniMax endpoints by path and returns a stub body.
func miniMaxTestServer(t *testing.T, routes map[string]miniMaxStubResponse) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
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
		if stub.body == "" {
			stub.body = "{}"
		}
		_, _ = w.Write([]byte(stub.body))
	}))
	t.Cleanup(server.Close)
	return server
}

func miniMaxProvider(t *testing.T, baseURL string) *MiniMaxProvider {
	t.Helper()
	return NewMiniMax(Dependencies{
		BaseURL:              baseURL,
		AllowPrivateUpstream: true,
	})
}

func miniMaxCredential(usageKind string) model.Credential {
	metadata := map[string]string{}
	if usageKind != "" {
		metadata["usageKind"] = usageKind
	}
	return model.Credential{
		ID:             "minimax-credential",
		ProviderID:     "minimax",
		CredentialKind: "apiKey",
		Metadata:       metadata,
	}
}

const miniMaxPlanBody = `{"model_remains":[{"model_name":"general",
 "current_interval_used_percent":"8%","current_interval_total_percent":"100%","current_interval_status":1,
 "end_time":1767196800000,"remains_time":3600000,
 "current_weekly_used_percent":"42.5%","current_weekly_total_percent":"100%","current_weekly_status":1,
 "weekly_end_time":1767801600000,"weekly_remains_time":86400000}],
 "base_resp":{"status_code":0,"status_msg":"success"}}`

func TestMiniMaxPlanPercentAndMilliseconds(t *testing.T) {
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/backend/account/token_plan/remains_percent": {body: miniMaxPlanBody},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("plan"),
		"mm-test-subscription-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindPeriodic {
		t.Errorf("kind = %q, want periodic", snapshot.Kind)
	}
	if snapshot.PlanName != "M Plan" {
		t.Errorf("planName = %q, want M Plan", snapshot.PlanName)
	}
	if snapshot.SubscriptionEndAt != nil {
		t.Errorf("subscriptionEndAt = %v, want nil", snapshot.SubscriptionEndAt)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
	if len(snapshot.Metrics) != 2 {
		t.Fatalf("metrics = %+v, want five-hour and weekly", snapshot.Metrics)
	}

	fiveHour := metricByID(t, snapshot, "five-hour")
	if fiveHour.Label != "5 小时用量" || fiveHour.Semantic != model.SemanticUsedQuota {
		t.Errorf("five-hour = %+v", fiveHour)
	}
	if fiveHour.UsedPercent == nil || *fiveHour.UsedPercent != 8 {
		t.Errorf("five-hour usedPercent = %v, want 8", fiveHour.UsedPercent)
	}
	if fiveHour.BalanceValue != nil || fiveHour.Value != nil {
		t.Errorf("five-hour must not fabricate an absolute value: %+v", fiveHour)
	}
	if fiveHour.ResetAt == nil || *fiveHour.ResetAt != 1767196800 {
		t.Errorf("five-hour resetAt = %v, want 1767196800", fiveHour.ResetAt)
	}

	weekly := metricByID(t, snapshot, "weekly")
	if weekly.Label != "每周用量" || weekly.Semantic != model.SemanticUsedQuota {
		t.Errorf("weekly = %+v", weekly)
	}
	if weekly.UsedPercent == nil || *weekly.UsedPercent != 42.5 {
		t.Errorf("weekly usedPercent = %v, want 42.5", weekly.UsedPercent)
	}
	if weekly.ResetAt == nil || *weekly.ResetAt != 1767801600 {
		t.Errorf("weekly resetAt = %v, want 1767801600", weekly.ResetAt)
	}
}

func TestMiniMaxPlanNumericPercentUsesHealthThresholds(t *testing.T) {
	body := `{"model_remains":[{"model_name":"general",
	 "current_interval_used_percent":96,"current_interval_status":2,"end_time":1767196800000,
	 "current_weekly_used_percent":81,"current_weekly_status":1,"weekly_end_time":1767801600000}],
	 "base_resp":{"status_code":0,"status_msg":"success"}}`
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/backend/account/token_plan/remains_percent": {body: body},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("plan"),
		"mm-test-subscription-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	fiveHour := metricByID(t, snapshot, "five-hour")
	if fiveHour.UsedPercent == nil || *fiveHour.UsedPercent != 96 {
		t.Errorf("five-hour usedPercent = %v, want 96", fiveHour.UsedPercent)
	}
	if snapshot.HealthStatus != model.HealthCritical {
		t.Errorf("health = %q, want critical", snapshot.HealthStatus)
	}
}

func TestMiniMaxPlanStatusThreeOmitsFiveHour(t *testing.T) {
	body := `{"model_remains":[{"model_name":"general",
	 "current_interval_used_percent":"0%","current_interval_status":3,"end_time":0,
	 "current_weekly_used_percent":"12%","current_weekly_status":1,"weekly_end_time":1767801600000}],
	 "base_resp":{"status_code":0,"status_msg":"success"}}`
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/backend/account/token_plan/remains_percent": {body: body},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("plan"),
		"mm-test-subscription-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "weekly" {
		t.Fatalf("metrics = %+v, want only weekly", snapshot.Metrics)
	}
	if snapshot.Metrics[0].UsedPercent == nil || *snapshot.Metrics[0].UsedPercent != 12 {
		t.Errorf("weekly usedPercent = %v, want 12", snapshot.Metrics[0].UsedPercent)
	}
}

func TestMiniMaxPlanBusinessErrorCodes(t *testing.T) {
	cases := []struct {
		name       string
		statusCode string
		statusMsg  string
		wantTyped  bool
		wantKind   model.ErrorKind
		wantText   string
	}{
		{
			name:       "invalidKey",
			statusCode: "1016",
			statusMsg:  "invalid api key",
			wantTyped:  true,
			wantKind:   model.ErrorUnauthorized,
		},
		{
			name:       "noPlanPermission",
			statusCode: "1003",
			statusMsg:  "permission denied",
			wantText:   "订阅 Key",
		},
		{
			name:       "unknownBusinessError",
			statusCode: "1001",
			statusMsg:  "boom",
			wantText:   "boom",
		},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			body := `{"model_remains":[],"base_resp":{"status_code":` + testCase.statusCode +
				`,"status_msg":"` + testCase.statusMsg + `"}}`
			server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
				"/backend/account/token_plan/remains_percent": {body: body},
			})
			_, err := miniMaxProvider(t, server.URL).Fetch(
				context.Background(),
				miniMaxCredential("plan"),
				"mm-test-subscription-key",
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
		})
	}
}

func TestMiniMaxPlanEmptyOrMalformedResponseIsInvalid(t *testing.T) {
	cases := []struct {
		name string
		body string
	}{
		{name: "malformed", body: "not-json"},
		{name: "noModelRemains", body: `{"base_resp":{"status_code":0}}`},
		{
			name: "noReadableWindow",
			body: `{"model_remains":[{"model_name":"general","current_interval_status":3,"weekly_end_time":1767801600000}],"base_resp":{"status_code":0}}`,
		},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
				"/backend/account/token_plan/remains_percent": {body: testCase.body},
			})
			_, err := miniMaxProvider(t, server.URL).Fetch(
				context.Background(),
				miniMaxCredential("plan"),
				"mm-test-subscription-key",
			)
			if err == nil {
				t.Fatal("expected an error")
			}
			if !strings.Contains(err.Error(), "invalid") {
				t.Errorf("error = %v, want an invalid response error", err)
			}
		})
	}
}

func TestMiniMaxBalanceMapping(t *testing.T) {
	body := `{"available_amount":"128.40","cash_balance":"100.00","voucher_balance":"28.40",
	 "overdraft_limit":"50.00","owed_amount":"0.00","currency":"CNY","balance_as_of":1767196800}`
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": {body: body},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindBalance {
		t.Errorf("kind = %q, want balance", snapshot.Kind)
	}
	if snapshot.PlanName != "按量余额" {
		t.Errorf("planName = %q, want 按量余额", snapshot.PlanName)
	}
	if snapshot.StatusText != "" {
		t.Errorf("statusText = %q, want empty", snapshot.StatusText)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
	wantIDs := []string{"balance", "cashBalance", "voucherBalance", "overdraftLimit", "availability"}
	if len(snapshot.Metrics) != len(wantIDs) {
		t.Fatalf("metrics = %+v, want ids %v", snapshot.Metrics, wantIDs)
	}
	for index, id := range wantIDs {
		if snapshot.Metrics[index].ID != id {
			t.Errorf("metric[%d] = %q, want %q", index, snapshot.Metrics[index].ID, id)
		}
	}
	balance := metricByID(t, snapshot, "balance")
	if balance.Semantic != model.SemanticBalance || balance.Label != "可用余额" {
		t.Errorf("balance = %+v", balance)
	}
	if balance.BalanceValue == nil || *balance.BalanceValue != 128.40 {
		t.Errorf("balance value = %v, want 128.40", balance.BalanceValue)
	}
	if balance.Currency != "CNY" || balance.ResetAt != nil {
		t.Errorf("balance currency/resetAt = %q/%v", balance.Currency, balance.ResetAt)
	}
	cash := metricByID(t, snapshot, "cashBalance")
	if cash.Label != "现金余额" || cash.Value == nil || *cash.Value != 100 {
		t.Errorf("cashBalance = %+v", cash)
	}
	voucher := metricByID(t, snapshot, "voucherBalance")
	if voucher.Label != "代金券" || voucher.Value == nil || *voucher.Value != 28.40 {
		t.Errorf("voucherBalance = %+v", voucher)
	}
	overdraft := metricByID(t, snapshot, "overdraftLimit")
	if overdraft.Label != "授信额度" || overdraft.Value == nil || *overdraft.Value != 50 {
		t.Errorf("overdraftLimit = %+v", overdraft)
	}
	availability := metricByID(t, snapshot, "availability")
	if availability.Value == nil || *availability.Value != 1 {
		t.Errorf("availability = %+v, want 1", availability)
	}
}

func TestMiniMaxBalanceNumericAmountsAndCurrency(t *testing.T) {
	body := `{"available_amount":12.5,"cash_balance":12.5,"voucher_balance":0,"overdraft_limit":0,
	 "owed_amount":0,"currency":"usd","balance_as_of":1767196800}`
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": {body: body},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	balance := metricByID(t, snapshot, "balance")
	if balance.Currency != "USD" {
		t.Errorf("currency = %q, want USD", balance.Currency)
	}
	if _, ok := metricLookup(snapshot, "voucherBalance"); ok {
		t.Error("zero-valued voucherBalance should be omitted")
	}
}

func TestMiniMaxBalanceOwedIsCritical(t *testing.T) {
	body := `{"available_amount":"-12.50","cash_balance":"0","voucher_balance":"0",
	 "overdraft_limit":"0","owed_amount":"12.50","currency":"USD","balance_as_of":1767196800}`
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": {body: body},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.HealthStatus != model.HealthCritical {
		t.Errorf("health = %q, want critical", snapshot.HealthStatus)
	}
	if snapshot.StatusText != "欠费或可用余额为负" {
		t.Errorf("statusText = %q", snapshot.StatusText)
	}
	wantIDs := []string{"balance", "owedAmount", "availability"}
	if len(snapshot.Metrics) != len(wantIDs) {
		t.Fatalf("metrics = %+v, want ids %v", snapshot.Metrics, wantIDs)
	}
	balance := metricByID(t, snapshot, "balance")
	if balance.BalanceValue == nil || *balance.BalanceValue != -12.5 {
		t.Errorf("balance value = %v, want -12.5", balance.BalanceValue)
	}
	owed := metricByID(t, snapshot, "owedAmount")
	if owed.Label != "欠费金额" || owed.Value == nil || *owed.Value != 12.5 {
		t.Errorf("owedAmount = %+v", owed)
	}
	availability := metricByID(t, snapshot, "availability")
	if availability.Value == nil || *availability.Value != 0 {
		t.Errorf("availability = %+v, want 0", availability)
	}
}

func TestMiniMaxBalanceWarningThreshold(t *testing.T) {
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": {body: `{"available_amount":"10","currency":"CNY"}`},
	})
	credential := miniMaxCredential("api")
	credential.Metadata["balanceWarningThreshold"] = "20"
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		credential,
		"mm-test-admin-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.HealthStatus != model.HealthWarning {
		t.Errorf("health = %q, want warning", snapshot.HealthStatus)
	}
}

func TestMiniMaxHTTPStatusMapping(t *testing.T) {
	server401 := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": {status: http.StatusUnauthorized},
	})
	defer server401.Close()
	_, err := miniMaxProvider(t, server401.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	kind, ok := model.KindOf(err)
	if !ok || kind != model.ErrorUnauthorized {
		t.Errorf("status 401: error = %v, want unauthorized", err)
	}

	tokenTypeMismatch := miniMaxStubResponse{
		status: http.StatusForbidden,
		body:   `{"error":{"type":"invalid_request_error","code":"token_type_mismatch","message":"wrong token type"}}`,
	}
	server403 := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": tokenTypeMismatch,
	})
	defer server403.Close()
	_, err = miniMaxProvider(t, server403.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-subscription-key",
	)
	if err == nil {
		t.Fatal("expected an error for token_type_mismatch")
	}
	if _, typed := model.KindOf(err); typed {
		t.Errorf("token_type_mismatch error = %v, want an untyped actionable message", err)
	}
	for _, fragment := range []string{"Admin Key", "订阅 Key"} {
		if !strings.Contains(err.Error(), fragment) {
			t.Errorf("error = %q, want it to mention %q", err.Error(), fragment)
		}
	}

	otherForbidden := miniMaxStubResponse{
		status: http.StatusForbidden,
		body:   `{"error":{"code":"forbidden","message":"nope"}}`,
	}
	server403Other := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": otherForbidden,
	})
	defer server403Other.Close()
	_, err = miniMaxProvider(t, server403Other.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	kind, ok = model.KindOf(err)
	if !ok || kind != model.ErrorUnauthorized {
		t.Errorf("plain 403: error = %v, want unauthorized", err)
	}

	rateLimited := miniMaxStubResponse{
		status:  http.StatusTooManyRequests,
		headers: map[string]string{"Retry-After": "3"},
	}
	server429 := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": rateLimited,
	})
	defer server429.Close()
	_, err = miniMaxProvider(t, server429.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	kind, ok = model.KindOf(err)
	if !ok || kind != model.ErrorRateLimited {
		t.Errorf("429: error = %v, want rate limited", err)
	}
	var providerErr *model.ProviderError
	if !errors.As(err, &providerErr) || providerErr.RetryAfter != 3*time.Second {
		t.Errorf("429 retryAfter = %v, want 3s", err)
	}

	unavailable := miniMaxStubResponse{status: http.StatusServiceUnavailable}
	server503 := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": unavailable,
	})
	defer server503.Close()
	_, err = miniMaxProvider(t, server503.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	kind, ok = model.KindOf(err)
	if !ok || kind != model.ErrorProviderUnavailable {
		t.Errorf("503: error = %v, want provider unavailable", err)
	}

	malformed := miniMaxStubResponse{body: "not-json"}
	serverMalformed := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": malformed,
	})
	defer serverMalformed.Close()
	_, err = miniMaxProvider(t, serverMalformed.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	if err == nil || !strings.Contains(err.Error(), "invalid") {
		t.Errorf("malformed: error = %v, want invalid response", err)
	}

	missingAmount := miniMaxStubResponse{body: `{"currency":"CNY"}`}
	serverMissing := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/v1/admin/balance": missingAmount,
	})
	defer serverMissing.Close()
	_, err = miniMaxProvider(t, serverMissing.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"mm-test-admin-key",
	)
	if err == nil || !strings.Contains(err.Error(), "invalid") {
		t.Errorf("missing amount: error = %v, want invalid response", err)
	}
}

func TestMiniMaxDefaultsToPlanUsageKind(t *testing.T) {
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{
		"/backend/account/token_plan/remains_percent": {body: miniMaxPlanBody},
	})
	snapshot, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential(""),
		"mm-test-subscription-key",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindPeriodic {
		t.Errorf("kind = %q, want periodic for the default usageKind", snapshot.Kind)
	}
}

func TestMiniMaxRejectsInvalidCredential(t *testing.T) {
	server := miniMaxTestServer(t, map[string]miniMaxStubResponse{})
	cases := []model.Credential{
		func() model.Credential {
			credential := miniMaxCredential("api")
			credential.Metadata["usageKind"] = "weekly"
			return credential
		}(),
		{
			ProviderID:     "minimax",
			CredentialKind: "bearerAPIKey",
		},
		{
			ProviderID:     "stepfun",
			CredentialKind: "apiKey",
		},
	}
	for _, credential := range cases {
		_, err := miniMaxProvider(t, server.URL).Fetch(context.Background(), credential, "mm-test-key")
		kind, ok := model.KindOf(err)
		if !ok || kind != model.ErrorInvalidCredential {
			t.Errorf("credential %+v: error = %v, want invalid credential", credential, err)
		}
	}

	_, err := miniMaxProvider(t, server.URL).Fetch(
		context.Background(),
		miniMaxCredential("api"),
		"   ",
	)
	kind, ok := model.KindOf(err)
	if !ok || kind != model.ErrorInvalidCredential {
		t.Errorf("empty secret: error = %v, want invalid credential", err)
	}
}

func metricLookup(snapshot model.Snapshot, id string) (model.NormalizedUsageMetric, bool) {
	for _, metric := range snapshot.Metrics {
		if metric.ID == id {
			return metric, true
		}
	}
	return model.NormalizedUsageMetric{}, false
}
