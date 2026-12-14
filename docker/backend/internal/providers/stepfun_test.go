package providers

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

// stepFunTestServer routes the three StepFun endpoints by path.
func stepFunTestServer(t *testing.T, paths map[string]string) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, ok := paths[r.URL.Path]
		if !ok {
			http.Error(w, `{"error":"unexpected"}`, http.StatusNotFound)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(body))
	}))
	t.Cleanup(server.Close)
	return server
}

func stepFunProvider(t *testing.T, baseURL string) *StepFunProvider {
	t.Helper()
	return NewStepFun(Dependencies{
		BaseURL:              baseURL,
		AllowPrivateUpstream: true,
	})
}

func stepFunCredential(usageKind string) model.Credential {
	return model.Credential{
		ID:             "stepfun-credential",
		ProviderID:     "stepfun",
		CredentialKind: "apiKey",
		Metadata:       map[string]string{"usageKind": usageKind},
	}
}

func metricByID(t *testing.T, snapshot model.Snapshot, id string) model.NormalizedUsageMetric {
	t.Helper()
	for _, metric := range snapshot.Metrics {
		if metric.ID == id {
			return metric
		}
	}
	t.Fatalf("metric %q not found in %+v", id, snapshot.Metrics)
	return model.NormalizedUsageMetric{}
}

func TestStepFunAPIUsageBalance(t *testing.T) {
	server := stepFunTestServer(t, map[string]string{
		"/v1/accounts": `{"object":"account","type":"prepaid","balance":128.40,"total_cash_balance":100.00,"total_voucher_balance":28.40}`,
		"/v1/models":   `{"object":"list","data":[{"id":"step-5"},{"id":"step-3.7-flash"},{"id":""}]}`,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("api"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindBalance {
		t.Errorf("kind = %q, want %q", snapshot.Kind, model.KindBalance)
	}
	if snapshot.PlanName != "API 余额" {
		t.Errorf("planName = %q", snapshot.PlanName)
	}
	if snapshot.BillingMode != "预付费" {
		t.Errorf("billingMode = %q, want 预付费", snapshot.BillingMode)
	}
	if snapshot.StatusText != "" {
		t.Errorf("statusText = %q, want empty", snapshot.StatusText)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
	wantModels := []string{"step-5", "step-3.7-flash"}
	if strings.Join(snapshot.AllowedModels, ",") != strings.Join(wantModels, ",") {
		t.Errorf("allowedModels = %v, want %v", snapshot.AllowedModels, wantModels)
	}
	wantIDs := []string{"balance", "toppedUpBalance", "grantedBalance", "availability"}
	if len(snapshot.Metrics) != len(wantIDs) {
		t.Fatalf("metrics = %+v, want ids %v", snapshot.Metrics, wantIDs)
	}
	for index, id := range wantIDs {
		if snapshot.Metrics[index].ID != id {
			t.Errorf("metric[%d] = %q, want %q", index, snapshot.Metrics[index].ID, id)
		}
	}
	balance := metricByID(t, snapshot, "balance")
	if balance.Semantic != model.SemanticBalance || balance.Label != "余额" {
		t.Errorf("balance metric = %+v", balance)
	}
	if balance.BalanceValue == nil || *balance.BalanceValue != 128.40 {
		t.Errorf("balance value = %v, want 128.40", balance.BalanceValue)
	}
	if balance.Currency != "CNY" {
		t.Errorf("balance currency = %q", balance.Currency)
	}
	toppedUp := metricByID(t, snapshot, "toppedUpBalance")
	if toppedUp.Label != "充值余额" || toppedUp.Value == nil || *toppedUp.Value != 100 {
		t.Errorf("toppedUpBalance = %+v", toppedUp)
	}
	granted := metricByID(t, snapshot, "grantedBalance")
	if granted.Label != "赠金余额" || granted.Value == nil || *granted.Value != 28.40 {
		t.Errorf("grantedBalance = %+v", granted)
	}
	availability := metricByID(t, snapshot, "availability")
	if availability.Label != "账户状态" || availability.Value == nil || *availability.Value != 1 {
		t.Errorf("availability = %+v", availability)
	}
}

func TestStepFunAPIUsagePostpaidZeroBalanceStaysNormal(t *testing.T) {
	server := stepFunTestServer(t, map[string]string{
		"/v1/accounts": `{"object":"account","type":"postpaid","balance":0,"total_cash_balance":0,"total_voucher_balance":0}`,
		"/v1/models":   `{"object":"list","data":[]}`,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("api"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.BillingMode != "后付费" {
		t.Errorf("billingMode = %q, want 后付费", snapshot.BillingMode)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal for postpaid zero balance", snapshot.HealthStatus)
	}
	if !stringsEqual(snapshot.AllowedModels, []string{}) {
		t.Errorf("allowedModels = %v, want empty", snapshot.AllowedModels)
	}
	availability := metricByID(t, snapshot, "availability")
	if availability.Value == nil || *availability.Value != 1 {
		t.Errorf("availability = %+v, want 1", availability)
	}
}

func TestStepFunPlanMonthlyQuota(t *testing.T) {
	body := `{"schema_version":1,"observed_at_ms":1767196800000,"scope":"personal_account",
	 "account":{"id":"1"},
	 "plan":{"state":"known","family":"token","name":"Token-Plus-月付-官方原价","subscription":{"id":"42","expires_at_ms":1769875200000}},
	 "quota":{"state":"known","allowed":true,"reason":null,"windows":[],
	   "credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"983000000","used_percent":38.5625,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}`
	server := stepFunTestServer(t, map[string]string{
		"/step_plan/v1/usage": body,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("plan"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.Kind != model.KindPeriodic {
		t.Errorf("kind = %q, want periodic", snapshot.Kind)
	}
	if snapshot.PlanName != "Token-Plus-月付-官方原价" {
		t.Errorf("planName = %q", snapshot.PlanName)
	}
	if snapshot.BillingMode != "月付" {
		t.Errorf("billingMode = %q, want 月付", snapshot.BillingMode)
	}
	if snapshot.SubscriptionEndAt == nil || *snapshot.SubscriptionEndAt != 1769875200 {
		t.Errorf("subscriptionEndAt = %v, want 1769875200", snapshot.SubscriptionEndAt)
	}
	total := metricByID(t, snapshot, "plan-total")
	if total.Label != "本月额度" || total.Semantic != model.SemanticUsedQuota {
		t.Errorf("plan-total = %+v", total)
	}
	if total.UsedPercent == nil || *total.UsedPercent < 38.5624 || *total.UsedPercent > 38.5626 {
		t.Errorf("plan-total usedPercent = %v, want 38.5625", total.UsedPercent)
	}
	if total.ResetAt == nil || *total.ResetAt != 1769875200 {
		t.Errorf("plan-total resetAt = %v, want 1769875200", total.ResetAt)
	}
	status := metricByID(t, snapshot, "plan-status")
	if status.Value == nil || *status.Value != 1 {
		t.Errorf("plan-status = %+v, want 1", status)
	}
}

func TestStepFunPlanBonusBucketsSortByExpiry(t *testing.T) {
	body := `{"plan":{"state":"known","name":"Token-Pro-季付","subscription":{"id":"7","expires_at_ms":1775000000000}},
	 "quota":{"allowed":true,"reason":null,"windows":[],
	   "credit_buckets":[
	     {"type":"bonus","total":"1600000000","remaining":"900000000","used_percent":43.75,"resets_at_ms":null,"expires_at_ms":1767000000000},
	     {"type":"subscription","total":"8000000000","remaining":"2960000000","used_percent":63,"resets_at_ms":null,"expires_at_ms":1769875200000}
	   ]}}`
	server := stepFunTestServer(t, map[string]string{
		"/step_plan/v1/usage": body,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("plan"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.BillingMode != "季付" {
		t.Errorf("billingMode = %q, want 季付", snapshot.BillingMode)
	}
	var progress []model.NormalizedUsageMetric
	for _, metric := range snapshot.Metrics {
		if metric.Semantic == model.SemanticUsedQuota {
			progress = append(progress, metric)
		}
	}
	if len(progress) != 2 {
		t.Fatalf("progress metrics = %+v, want 2", progress)
	}
	if progress[0].ID != "bonus-bonus" || progress[0].Label != "加油包额度" {
		t.Errorf("progress[0] = %+v, want bonus bucket first", progress[0])
	}
	if progress[1].ID != "plan-total" || progress[1].Label != "本月额度" {
		t.Errorf("progress[1] = %+v, want plan-total second", progress[1])
	}
	if progress[0].ResetAt == nil || *progress[0].ResetAt >= *progress[1].ResetAt {
		t.Errorf("bonus expiry %v should precede plan expiry %v", progress[0].ResetAt, progress[1].ResetAt)
	}
}

func TestStepFunPlanUnsubscribedIsReadable(t *testing.T) {
	server := stepFunTestServer(t, map[string]string{
		"/step_plan/v1/usage": `{"plan":{"state":"none"},"quota":{"state":"unknown","allowed":false,"reason":"no_plan","windows":[],"credit_buckets":[]}}`,
	})
	_, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("plan"),
		"sk-test-stepfun",
	)
	if err == nil {
		t.Fatal("expected an error for an unsubscribed key")
	}
	if !strings.Contains(err.Error(), "未订阅 Step Plan") {
		t.Errorf("error = %q, want 未订阅 Step Plan", err.Error())
	}
	if !strings.Contains(err.Error(), "按量") {
		t.Errorf("error = %q, want a switch-to-api hint", err.Error())
	}
}

func TestStepFunPlanNotAllowedKeepsSnapshot(t *testing.T) {
	body := `{"plan":{"state":"known","name":"Token-Plus-月付","subscription":{"id":"1","expires_at_ms":1769875200000}},
	 "quota":{"allowed":false,"reason":"credit_exhausted","windows":[],
	   "credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"0","used_percent":100,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}`
	server := stepFunTestServer(t, map[string]string{
		"/step_plan/v1/usage": body,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("plan"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.StatusText != "credit_exhausted" {
		t.Errorf("statusText = %q, want credit_exhausted", snapshot.StatusText)
	}
	status := metricByID(t, snapshot, "plan-status")
	if status.Value == nil || *status.Value != 0 {
		t.Errorf("plan-status = %+v, want 0", status)
	}
	total := metricByID(t, snapshot, "plan-total")
	if total.UsedPercent == nil || *total.UsedPercent != 100 {
		t.Errorf("plan-total usedPercent = %v, want 100", total.UsedPercent)
	}
}

func TestStepFunPlanRecomputesMissingUsedPercent(t *testing.T) {
	body := `{"plan":{"state":"known","name":"Token-Max-年付","subscription":{"id":"9","expires_at_ms":1769875200000}},
	 "quota":{"allowed":true,"reason":null,"credit_buckets":[{"type":"subscription","total":"20000000000","remaining":"15000000000"}]}}`
	server := stepFunTestServer(t, map[string]string{
		"/step_plan/v1/usage": body,
	})
	snapshot, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("plan"),
		"sk-test-stepfun",
	)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	total := metricByID(t, snapshot, "plan-total")
	if total.UsedPercent == nil || *total.UsedPercent != 25 {
		t.Errorf("plan-total usedPercent = %v, want 25", total.UsedPercent)
	}
	if snapshot.BillingMode != "年付" {
		t.Errorf("billingMode = %q, want 年付", snapshot.BillingMode)
	}
}

func TestStepFunHTTPStatusMapping(t *testing.T) {
	for _, status := range []int{401, 403} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.WriteHeader(status)
		}))
		_, err := stepFunProvider(t, server.URL).Fetch(
			context.Background(),
			stepFunCredential("api"),
			"sk-test-stepfun",
		)
		server.Close()
		kind, ok := model.KindOf(err)
		if !ok || kind != model.ErrorUnauthorized {
			t.Errorf("status %d: error = %v, want unauthorized", status, err)
		}
	}

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusPaymentRequired)
		_, _ = w.Write([]byte(`{"error":{"message":"insufficient balance"}}`))
	}))
	defer server.Close()
	_, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("api"),
		"sk-test-stepfun",
	)
	if err == nil || !strings.Contains(err.Error(), "余额不足") {
		t.Errorf("402 error = %v, want a readable 余额不足 message", err)
	}

	for _, status := range []int{429, 500, 503} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.WriteHeader(status)
		}))
		_, err := stepFunProvider(t, server.URL).Fetch(
			context.Background(),
			stepFunCredential("api"),
			"sk-test-stepfun",
		)
		server.Close()
		kind, ok := model.KindOf(err)
		want := model.ErrorRateLimited
		if status >= 500 {
			want = model.ErrorProviderUnavailable
		}
		if !ok || kind != want {
			t.Errorf("status %d: error = %v, want %q", status, err, want)
		}
	}
}

func TestStepFunEmptyOrMalformedResponseIsInvalid(t *testing.T) {
	server := stepFunTestServer(t, map[string]string{
		"/v1/accounts": `{"object":"account"}`,
	})
	_, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("api"),
		"sk-test-stepfun",
	)
	if err == nil {
		t.Fatal("expected an error for a response without balance")
	}
	var providerErr *model.ProviderError
	if errors.As(err, &providerErr) || !strings.Contains(err.Error(), "invalid") {
		t.Errorf("error = %v, want an invalid response error", err)
	}
}

func TestStepFunRejectsInvalidUsageKindMetadata(t *testing.T) {
	server := stepFunTestServer(t, map[string]string{})
	_, err := stepFunProvider(t, server.URL).Fetch(
		context.Background(),
		stepFunCredential("weekly"),
		"sk-test-stepfun",
	)
	kind, ok := model.KindOf(err)
	if !ok || kind != model.ErrorInvalidCredential {
		t.Errorf("error = %v, want invalid credential", err)
	}
}

func stringsEqual(left, right []string) bool {
	if len(left) != len(right) {
		return false
	}
	for index := range left {
		if left[index] != right[index] {
			return false
		}
	}
	return true
}
