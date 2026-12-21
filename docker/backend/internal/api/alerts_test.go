package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/alerts"
	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
)

func newPrivateAlertEnv(t *testing.T) *testEnv {
	t.Helper()
	env := newTestEnv(t)
	analyticsService, err := analytics.New(analytics.Options{Store: env.store})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}
	alertCipher, err := mtcrypto.NewCipherWithInfo(bytes.Repeat([]byte{0x44}, 32), mtcrypto.AlertConfigKeyInfo)
	if err != nil {
		t.Fatalf("NewCipherWithInfo: %v", err)
	}
	alertEngine, err := alerts.New(alerts.Options{
		Store:        env.store,
		Cipher:       alertCipher,
		Publisher:    env.hub,
		ETA:          analyticsService,
		AllowPrivate: true,
		Now:          func() time.Time { return env.now },
		Location:     time.UTC,
	})
	if err != nil {
		t.Fatalf("alerts.New: %v", err)
	}
	env.alertEngine = alertEngine
	server, err := New(Deps{
		Store:     env.store,
		Cipher:    env.cipher,
		Auth:      env.auth,
		Registry:  env.registry,
		Scheduler: env.sched,
		Hub:       env.hub,
		Transfer:  env.transfer,
		Alerts:    alertEngine,
		StartedAt: env.now,
		Now:       func() time.Time { return env.now },
	})
	if err != nil {
		t.Fatalf("api.New: %v", err)
	}
	env.handler = server.Router()
	return env
}

func decodeEnvelope(t *testing.T, recorder *httptest.ResponseRecorder) map[string]any {
	t.Helper()
	decoded := map[string]any{}
	if err := json.Unmarshal(recorder.Body.Bytes(), &decoded); err != nil {
		t.Fatalf("decode response: %v (%s)", err, recorder.Body.String())
	}
	return decoded
}

func TestAlertChannelAdminAPIEncryptsAndRedacts(t *testing.T) {
	// Production default (AllowPrivate=false) blocks loopback as well as cloud metadata.
	strictEnv := newTestEnv(t)
	strictCookie := strictEnv.setupAdmin()
	for _, blocked := range []string{"http://127.0.0.1:8080/hook", "http://169.254.169.254/latest"} {
		body := fmt.Sprintf(`{"type":"webhook","name":"bad","config":{"url":%q}}`, blocked)
		resp := strictEnv.do(http.MethodPost, "/api/v1/alerts/channels", []byte(body), strictCookie)
		if resp.Code != http.StatusBadRequest || !strings.Contains(resp.Body.String(), "invalid_alert") {
			t.Fatalf("blocked %s = %d %s", blocked, resp.Code, resp.Body.String())
		}
	}

	env := newPrivateAlertEnv(t)
	cookie := env.setupAdmin()
	receiver := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"ok":true}`))
	}))
	defer receiver.Close()

	body := fmt.Sprintf(`{"type":"webhook","name":"Ops","config":{"url":%q,"secret":"s3cr3t-value"}}`, receiver.URL+"/hook/s3cr3t-value")
	recorder := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(body), cookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if strings.Contains(recorder.Body.String(), "s3cr3t-value") {
		t.Fatalf("create response leaked a secret: %s", recorder.Body.String())
	}
	created := decodeEnvelope(t, recorder)
	channelID, _ := created["id"].(string)
	if channelID == "" {
		t.Fatalf("channel id missing: %+v", created)
	}
	config, _ := created["config"].(map[string]any)
	if config["secret"] != "••••••" {
		t.Fatalf("secret was not redacted: %+v", config)
	}
	if !strings.HasSuffix(fmt.Sprint(config["url"]), "/…") {
		t.Fatalf("url was not redacted: %v", config["url"])
	}

	rawConfig, err := env.store.ListAlertChannels(context.Background(), env.ws())
	if err != nil || len(rawConfig) != 1 {
		t.Fatalf("ListAlertChannels: %v %+v", err, rawConfig)
	}
	if strings.Contains(string(rawConfig[0].EncryptedConfig), "s3cr3t-value") {
		t.Fatal("plaintext secret was persisted")
	}

	list := env.do(http.MethodGet, "/api/v1/alerts/channels", nil, cookie)
	if list.Code != http.StatusOK || !strings.Contains(list.Body.String(), channelID) {
		t.Fatalf("list = %d %s", list.Code, list.Body.String())
	}

	update := env.do(http.MethodPut, "/api/v1/alerts/channels/"+channelID, []byte(`{"name":"Ops 2"}`), cookie)
	if update.Code != http.StatusOK {
		t.Fatalf("update = %d %s", update.Code, update.Body.String())
	}
	updated := decodeEnvelope(t, update)
	if updated["name"] != "Ops 2" {
		t.Fatalf("updated channel = %+v", updated)
	}

	test := env.do(http.MethodPost, "/api/v1/alerts/channels/"+channelID+"/test", nil, cookie)
	if test.Code != http.StatusOK || !strings.Contains(test.Body.String(), `"sent":true`) {
		t.Fatalf("test send = %d %s", test.Code, test.Body.String())
	}

	invalid := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(
		`{"type":"webhook","name":"bad","config":{"url":"http://169.254.169.254/latest"}}`), cookie)
	if invalid.Code != http.StatusBadRequest || !strings.Contains(invalid.Body.String(), "invalid_alert") {
		t.Fatalf("invalid channel = %d %s", invalid.Code, invalid.Body.String())
	}

	missing := env.do(http.MethodGet, "/api/v1/alerts/channels/does-not-exist", nil, cookie)
	if missing.Code != http.StatusNotFound {
		t.Fatalf("missing channel = %d", missing.Code)
	}

	remove := env.do(http.MethodDelete, "/api/v1/alerts/channels/"+channelID, nil, cookie)
	if remove.Code != http.StatusNoContent {
		t.Fatalf("delete = %d %s", remove.Code, remove.Body.String())
	}
}

func TestAlertRulesAdminAPI(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	recorder := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(`{"ruleType":"quota_percent"}`), cookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create rule = %d %s", recorder.Code, recorder.Body.String())
	}
	created := decodeEnvelope(t, recorder)
	ruleID, _ := created["id"].(string)
	threshold, _ := created["threshold"].(map[string]any)
	if threshold["warning"] != float64(80) || threshold["critical"] != float64(95) {
		t.Fatalf("defaults = %+v", threshold)
	}
	quiet, _ := created["quietHours"].(map[string]any)
	if quiet["enabled"] != true || quiet["start"] != "23:00" {
		t.Fatalf("quiet hours = %+v", quiet)
	}

	updateBody := `{"ruleType":"quota_percent","threshold":{"warning":75,"critical":90},` +
		`"cooldownSec":120,"quietHours":{"enabled":false,"start":"22:00","end":"07:00","allowCritical":true},"enabled":true}`
	update := env.do(http.MethodPut, "/api/v1/alerts/rules/"+ruleID, []byte(updateBody), cookie)
	if update.Code != http.StatusOK {
		t.Fatalf("update rule = %d %s", update.Code, update.Body.String())
	}
	updated := decodeEnvelope(t, update)
	threshold, _ = updated["threshold"].(map[string]any)
	if threshold["warning"] != float64(75) || updated["cooldownSec"] != float64(120) {
		t.Fatalf("updated rule = %+v", updated)
	}

	list := env.do(http.MethodGet, "/api/v1/alerts/rules", nil, cookie)
	if list.Code != http.StatusOK || !strings.Contains(list.Body.String(), ruleID) {
		t.Fatalf("list rules = %d %s", list.Code, list.Body.String())
	}

	invalidType := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(`{"ruleType":"nope"}`), cookie)
	if invalidType.Code != http.StatusBadRequest {
		t.Fatalf("invalid rule type = %d", invalidType.Code)
	}
	missingCredential := env.do(http.MethodPost, "/api/v1/alerts/rules",
		[]byte(`{"ruleType":"auth_failed","credentialId":"missing"}`), cookie)
	if missingCredential.Code != http.StatusBadRequest {
		t.Fatalf("missing credential = %d %s", missingCredential.Code, missingCredential.Body.String())
	}

	remove := env.do(http.MethodDelete, "/api/v1/alerts/rules/"+ruleID, nil, cookie)
	if remove.Code != http.StatusNoContent {
		t.Fatalf("delete rule = %d %s", remove.Code, remove.Body.String())
	}
}

func TestAlertHistoryAPIAndTestFailure(t *testing.T) {
	env := newPrivateAlertEnv(t)
	cookie := env.setupAdmin()
	receiver := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"ok":true}`))
	}))
	defer receiver.Close()

	channelBody := fmt.Sprintf(`{"type":"webhook","name":"Ops","config":{"url":%q}}`, receiver.URL)
	channelRecorder := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(channelBody), cookie)
	if channelRecorder.Code != http.StatusCreated {
		t.Fatalf("create channel = %d %s", channelRecorder.Code, channelRecorder.Body.String())
	}
	ruleRecorder := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(`{"ruleType":"quota_percent"}`), cookie)
	if ruleRecorder.Code != http.StatusCreated {
		t.Fatalf("create rule = %d %s", ruleRecorder.Code, ruleRecorder.Body.String())
	}

	encrypted, err := env.cipher.EncryptString("secret")
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	credential := model.Credential{
		ID:                 uuid.NewString(),
		Name:               "GLM 主号",
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    encrypted,
		SecretMasked:       "sk-****1234",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	percent := 99.0
	resetAt := env.now.Unix() + 3600
	env.alertEngine.SnapshotEvaluated(context.Background(), credential, model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthCritical,
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
			ResetAt:     &resetAt,
		}},
	})

	history := env.do(http.MethodGet, "/api/v1/alerts/history", nil, cookie)
	if history.Code != http.StatusOK {
		t.Fatalf("history = %d %s", history.Code, history.Body.String())
	}
	body := decodeEnvelope(t, history)
	entries, _ := body["history"].([]any)
	if len(entries) != 1 {
		t.Fatalf("history entries = %+v", body)
	}
	entry, _ := entries[0].(map[string]any)
	if entry["status"] != "sent" || entry["severity"] != "critical" {
		t.Fatalf("history entry = %+v", entry)
	}
	if entry["credentialName"] != "GLM 主号" || entry["ruleType"] != "quota_percent" {
		t.Fatalf("history enrichment = %+v", entry)
	}
	channels, _ := entry["channels"].([]any)
	if len(channels) != 1 {
		t.Fatalf("channel results = %+v", entry["channels"])
	}

	invalidLimit := env.do(http.MethodGet, "/api/v1/alerts/history?limit=abc", nil, cookie)
	if invalidLimit.Code != http.StatusBadRequest {
		t.Fatalf("invalid limit = %d", invalidLimit.Code)
	}

	failing := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusInternalServerError)
	}))
	defer failing.Close()
	failingBody := fmt.Sprintf(`{"type":"webhook","name":"Broken","config":{"url":%q}}`, failing.URL)
	failingRecorder := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(failingBody), cookie)
	if failingRecorder.Code != http.StatusCreated {
		t.Fatalf("create failing channel = %d", failingRecorder.Code)
	}
	failingID, _ := decodeEnvelope(t, failingRecorder)["id"].(string)
	test := env.do(http.MethodPost, "/api/v1/alerts/channels/"+failingID+"/test", nil, cookie)
	if test.Code != http.StatusBadGateway || !strings.Contains(test.Body.String(), "delivery_failed") {
		t.Fatalf("failing test = %d %s", test.Code, test.Body.String())
	}
}

func TestAlertRoutesRequireAdminSession(t *testing.T) {
	env := newTestEnv(t)
	for _, path := range []string{"/api/v1/alerts/channels", "/api/v1/alerts/rules", "/api/v1/alerts/history"} {
		recorder := env.do(http.MethodGet, path, nil, nil)
		if recorder.Code != http.StatusUnauthorized {
			t.Fatalf("%s without session = %d", path, recorder.Code)
		}
	}
}

func TestSummaryActiveAlertsFollowsPersistedAlertHistory(t *testing.T) {
	env := newPrivateAlertEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()

	credential := seedTrendCredential(t, env, "GLM 主号", "glm")
	seedTrendSnapshot(t, env, credential.ID, []model.NormalizedUsageMetric{percentTrendMetric(92, env.now.Unix()+3600)})
	// Snapshot itself has HealthWarning, so kpis.Warning == 1, yet alert_history is empty.
	if err := env.store.UpsertLatestSnapshot(ctx, env.ws(), model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthWarning,
		Kind:         model.KindPeriodic,
		Metrics:      []model.NormalizedUsageMetric{percentTrendMetric(92, env.now.Unix()+3600)},
		FetchedAt:    env.now.Unix(),
	}); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}

	before := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if before.KPIs.Warning != 1 {
		t.Fatalf("before KPIs.Warning = %d, want 1", before.KPIs.Warning)
	}
	if before.KPIs.ActiveAlerts != 0 || before.KPIs.AlertHistoryCount != 0 {
		t.Fatalf("empty alert_history must yield ActiveAlerts=0/HistoryCount=0, got %+v", before.KPIs)
	}

	// Trigger a real delivered alert record into alert_history + alert_dedup
	receiver := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	defer receiver.Close()
	channelBody := fmt.Sprintf(`{"type":"webhook","name":"Ops","config":{"url":%q}}`, receiver.URL)
	if rec := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(channelBody), cookie); rec.Code != http.StatusCreated {
		t.Fatalf("create channel = %d %s", rec.Code, rec.Body.String())
	}
	if rec := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(`{"ruleType":"quota_percent","threshold":{"warning":80,"critical":95,"notifyRecovery":true},"cooldownSec":60}`), cookie); rec.Code != http.StatusCreated {
		t.Fatalf("create rule = %d %s", rec.Code, rec.Body.String())
	}

	pctHigh := 97.0
	resetAt := env.now.Unix() + 3600
	env.alertEngine.SnapshotEvaluated(ctx, credential, model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthCritical,
		Metrics: []model.NormalizedUsageMetric{{
			ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: &pctHigh, ResetAt: &resetAt,
		}},
	})

	fired := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if fired.KPIs.ActiveAlerts != 1 || fired.KPIs.AlertHistoryCount != 1 || fired.KPIs.LatestAlertID == 0 {
		t.Fatalf("fired KPIs = %+v, want ActiveAlerts=1/AlertHistoryCount=1", fired.KPIs)
	}

	// Recovery clears activeAlerts back to 0 even though historyCount grows
	pctLow := 12.0
	env.alertEngine.SnapshotEvaluated(ctx, credential, model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthNormal,
		Metrics: []model.NormalizedUsageMetric{{
			ID: "fiveHour", Label: "5 小时", Semantic: model.SemanticUsedQuota, UsedPercent: &pctLow, ResetAt: &resetAt,
		}},
	})

	recovered := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if recovered.KPIs.ActiveAlerts != 0 {
		t.Fatalf("recovered KPIs.ActiveAlerts = %d, want 0", recovered.KPIs.ActiveAlerts)
	}
}
