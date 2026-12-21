package api

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func (e *testEnv) createSnapshot(t *testing.T, credentialID string, snapshot model.Snapshot) {
	t.Helper()
	snapshot.CredentialID = credentialID
	snapshot.Normalize()
	if err := e.store.UpsertLatestSnapshot(context.Background(), e.ws(), snapshot); err != nil {
		t.Fatalf("upsert snapshot for %s: %v", credentialID, err)
	}
}

func floatPtr(value float64) *float64 { return &value }

func TestMetricsDisabledByDefault(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	for _, cookie := range []*http.Cookie{nil, cookie} {
		recorder := env.do(http.MethodGet, "/metrics", nil, cookie)
		if recorder.Code != http.StatusNotFound {
			t.Fatalf("disabled metrics = %d, body = %s", recorder.Code, recorder.Body.String())
		}
		var payload errorPayload
		if err := json.Unmarshal(recorder.Body.Bytes(), &payload); err != nil {
			t.Fatalf("disabled metrics must be JSON, got %q", recorder.Body.String())
		}
		if payload.Error.Code != "not_found" {
			t.Fatalf("disabled code = %q", payload.Error.Code)
		}
	}
}

func TestMetricsRequiresScopeOrPublicFlag(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, false)
	cookie := env.setupAdmin()
	_, readToken := createTokenForTest(t, env, cookie, `{"name":"Read","scopes":["read"]}`)
	_, metricsToken := createTokenForTest(t, env, cookie, `{"name":"Metrics","scopes":["metrics"]}`)

	if recorder := env.do(http.MethodGet, "/metrics", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous metrics = %d", recorder.Code)
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/metrics", readToken); recorder.Code != http.StatusForbidden {
		t.Fatalf("read token metrics = %d", recorder.Code)
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/metrics", metricsToken); recorder.Code != http.StatusOK {
		t.Fatalf("metrics token status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/metrics", nil, cookie); recorder.Code != http.StatusOK {
		t.Fatalf("admin session metrics = %d", recorder.Code)
	}

	publicEnv := newTestEnvWithMetrics(t, true, true)
	if recorder := publicEnv.do(http.MethodGet, "/metrics", nil, nil); recorder.Code != http.StatusOK {
		t.Fatalf("public metrics = %d", recorder.Code)
	}
}

func TestMetricsTextFormat(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, true)
	ctx := context.Background()
	createCredentialForTest(t, env, "cred-glm", "GLM 主号", "glm")
	createCredentialForTest(t, env, "cred-deepseek", `Deep"Seek\账号`, "deepseek")

	env.createSnapshot(t, "cred-glm", model.Snapshot{
		HealthStatus: model.HealthCritical,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(96)},
			{ID: "weekly", Label: "每周", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(82.5)},
		},
	})
	env.createSnapshot(t, "cred-deepseek", model.Snapshot{
		HealthStatus: model.HealthAuthFailed,
		Kind:         model.KindBalance,
		FetchedAt:    env.now.Add(-60).Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "balance", Label: "余额", Semantic: model.SemanticBalance, BalanceValue: floatPtr(42.5), Currency: "CNY"},
		},
	})
	for i := 0; i < 3; i++ {
		if err := env.store.IncrementCacheHit(ctx, "rest", utcDayStart(env.now)); err != nil {
			t.Fatalf("increment cache hit: %v", err)
		}
	}
	if err := env.store.IncrementCacheHit(ctx, "mcp", utcDayStart(env.now)); err != nil {
		t.Fatalf("increment mcp hit: %v", err)
	}

	recorder := env.do(http.MethodGet, "/metrics", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("metrics status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if contentType := recorder.Header().Get("Content-Type"); !strings.HasPrefix(contentType, "text/plain") {
		t.Fatalf("content type = %q", contentType)
	}
	body := recorder.Body.String()
	builder_expected := []string{
		"# TYPE mytoken_usage_percent gauge",
		`mytoken_usage_percent{account="GLM 主号",provider="glm",credential_id="cred-glm",metric_id="fiveHour"} 96`,
		`mytoken_usage_percent{account="GLM 主号",provider="glm",credential_id="cred-glm",metric_id="weekly"} 82.5`,
		`mytoken_balance_amount{account="Deep\"Seek\\账号",provider="deepseek",credential_id="cred-deepseek",currency="CNY"} 42.5`,
		`mytoken_credential_status{account="GLM 主号",provider="glm",credential_id="cred-glm"} 1`,
		`mytoken_credential_status{account="Deep\"Seek\\账号",provider="deepseek",credential_id="cred-deepseek"} 0`,
		`mytoken_last_refresh_timestamp_seconds{account="GLM 主号",provider="glm",credential_id="cred-glm"} `,
		`mytoken_cache_hits_total{source="rest"} 3`,
		`mytoken_cache_hits_total{source="mcp"} 1`,
		`mytoken_cache_hits_total{source="metrics"} 1`,
	}
	for _, expected := range builder_expected {
		if !strings.Contains(body, expected) {
			t.Fatalf("metrics missing %q\n%s", expected, body)
		}
	}
	if strings.Contains(body, "sk-") || strings.Contains(body, "secret") {
		t.Fatalf("metrics leaked credential material: %s", body)
	}
}

func TestMetricsMethodNotAllowedReturnsJSON(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, true)
	recorder := env.do(http.MethodPost, "/metrics", []byte(`{}`), nil)
	if recorder.Code != http.StatusMethodNotAllowed {
		t.Fatalf("POST metrics = %d", recorder.Code)
	}
}

func TestMetricsTokenLastUsedRecorded(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, false)
	cookie := env.setupAdmin()
	_, metricsToken := createTokenForTest(t, env, cookie, `{"name":"Metrics","scopes":["metrics"]}`)
	request := httptest.NewRequest(http.MethodGet, "/metrics", nil)
	request.Header.Set("Authorization", "Bearer "+metricsToken)
	recorder := httptest.NewRecorder()
	env.handler.ServeHTTP(recorder, request)
	if recorder.Code != http.StatusOK {
		t.Fatalf("metrics = %d", recorder.Code)
	}
}

func TestMetricsTokenAllowlistDisambiguationAndDisabledStatus(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, false)
	cookie := env.setupAdmin()

	// Two credentials share the same display name and provider; credential_id
	// prevents Prometheus series collision. A third disabled credential has a
	// stale healthy snapshot whose metric status must be forced to 0.
	createCredentialForTest(t, env, "cred-a", "Shared", "glm")
	createCredentialForTest(t, env, "cred-b", "Shared", "glm")
	disabledCred := model.Credential{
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
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &disabledCred); err != nil {
		t.Fatalf("create disabled credential: %v", err)
	}

	env.createSnapshot(t, "cred-a", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(25)},
		},
	})
	env.createSnapshot(t, "cred-b", model.Snapshot{
		HealthStatus: model.HealthWarning,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(88)},
		},
	})
	env.createSnapshot(t, "cred-off", model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		FetchedAt:    env.now.Unix(),
		Metrics: []model.NormalizedUsageMetric{
			{ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: floatPtr(12)},
		},
	})

	_, unrestrictedToken := createTokenForTest(t, env, cookie, `{"name":"All Metrics","scopes":["metrics"]}`)
	_, restrictedToken := createTokenForTest(t, env, cookie, `{"name":"Scoped Metrics","scopes":["metrics"],"allowedCredentialIds":["cred-a"]}`)

	allResp := bearerRequest(t, env, http.MethodGet, "/metrics", unrestrictedToken)
	if allResp.Code != http.StatusOK {
		t.Fatalf("unrestricted metrics = %d, body = %s", allResp.Code, allResp.Body.String())
	}
	allBody := allResp.Body.String()
	for _, want := range []string{
		`mytoken_usage_percent{account="Shared",provider="glm",credential_id="cred-a",metric_id="fiveHour"} 25`,
		`mytoken_usage_percent{account="Shared",provider="glm",credential_id="cred-b",metric_id="fiveHour"} 88`,
		`mytoken_credential_status{account="Disabled",provider="glm",credential_id="cred-off"} 0`,
		`mytoken_cache_hits_total{source="metrics"} 1`,
	} {
		if !strings.Contains(allBody, want) {
			t.Fatalf("unrestricted metrics missing %q\n%s", want, allBody)
		}
	}

	scopedResp := bearerRequest(t, env, http.MethodGet, "/metrics", restrictedToken)
	if scopedResp.Code != http.StatusOK {
		t.Fatalf("restricted metrics = %d, body = %s", scopedResp.Code, scopedResp.Body.String())
	}
	scopedBody := scopedResp.Body.String()
	if !strings.Contains(scopedBody, `credential_id="cred-a"`) {
		t.Fatalf("restricted metrics missing allowed cred-a:\n%s", scopedBody)
	}
	for _, forbidden := range []string{`credential_id="cred-b"`, `credential_id="cred-off"`, "mytoken_cache_hits_total"} {
		if strings.Contains(scopedBody, forbidden) {
			t.Fatalf("restricted metrics leaked global/disallowed %q:\n%s", forbidden, scopedBody)
		}
	}
}
