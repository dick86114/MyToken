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
	if err := e.store.UpsertLatestSnapshot(context.Background(), snapshot); err != nil {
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
	for _, expected := range []string{
		"# TYPE mytoken_usage_percent gauge",
		`mytoken_usage_percent{account="GLM 主号",provider="glm",metric_id="fiveHour"} 96`,
		`mytoken_usage_percent{account="GLM 主号",provider="glm",metric_id="weekly"} 82.5`,
		`mytoken_balance_amount{account="Deep\"Seek\\账号",provider="deepseek",currency="CNY"} 42.5`,
		`mytoken_credential_status{account="GLM 主号",provider="glm"} 1`,
		`mytoken_credential_status{account="Deep\"Seek\\账号",provider="deepseek"} 0`,
		`mytoken_last_refresh_timestamp_seconds{account="GLM 主号",provider="glm"} `,
		`mytoken_cache_hits_total{source="rest"} 3`,
		`mytoken_cache_hits_total{source="mcp"} 1`,
	} {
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
