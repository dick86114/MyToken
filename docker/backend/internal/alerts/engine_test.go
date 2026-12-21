package alerts

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const testWorkspaceID = "ws-alerts-test"

type alertClock struct {
	mu  sync.Mutex
	now time.Time
}

func (c *alertClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *alertClock) Advance(duration time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(duration)
}

type fakeETA struct {
	days int
}

func (f fakeETA) BalanceETA(context.Context, string, string, string, string, *float64, time.Time) (*analytics.ETAResult, error) {
	days := f.days
	return &analytics.ETAResult{EstimatedRemainingDays: &days}, nil
}

type alertHarness struct {
	t        *testing.T
	store    *storage.Store
	engine   *Engine
	clock    *alertClock
	receiver *httptest.Server

	mu       sync.Mutex
	bodies   [][]byte
	status   int
	requests int
	eta      fakeETA
}

func newAlertHarness(t *testing.T, etaDays int) *alertHarness {
	t.Helper()
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "alerts.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	key := []byte("0123456789abcdef0123456789abcdef")
	cipher, err := mtcrypto.NewCipherWithInfo(key, mtcrypto.AlertConfigKeyInfo)
	if err != nil {
		t.Fatalf("NewCipherWithInfo: %v", err)
	}
	harness := &alertHarness{
		t:      t,
		store:  store,
		clock:  &alertClock{now: time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)},
		status: http.StatusOK,
		eta:    fakeETA{days: etaDays},
	}
	harness.receiver = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		harness.mu.Lock()
		harness.bodies = append(harness.bodies, body)
		harness.requests++
		status := harness.status
		harness.mu.Unlock()
		w.WriteHeader(status)
		_, _ = w.Write([]byte(`{"ok":true}`))
	}))
	t.Cleanup(harness.receiver.Close)
	engine, err := New(Options{
		Store:          store,
		Cipher:         cipher,
		HTTPClient:     harness.receiver.Client(),
		AllowPrivate:   true,
		Now:            harness.clock.Now,
		Location:       time.UTC,
		GlobalCooldown: 30 * time.Minute,
		ETA:            harness.eta,
	})
	if err != nil {
		t.Fatalf("alerts.New: %v", err)
	}
	harness.engine = engine
	return harness
}

func (h *alertHarness) createCredential(id, name string) model.Credential {
	h.t.Helper()
	credentialCipher, err := mtcrypto.NewCipher([]byte("0123456789abcdef0123456789abcdef"))
	if err != nil {
		h.t.Fatalf("NewCipher: %v", err)
	}
	secret, err := credentialCipher.EncryptString("secret")
	if err != nil {
		h.t.Fatalf("encrypt: %v", err)
	}
	now := h.clock.Now().Unix()
	credential := model.Credential{
		ID:                 id,
		WorkspaceID:        testWorkspaceID,
		Name:               name,
		ProviderID:         "glm",
		CredentialKind:     "apiKey",
		EncryptedSecret:    secret,
		SecretMasked:       "sk-****1234",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          now,
		UpdatedAt:          now,
	}
	if err := h.store.CreateCredential(context.Background(), testWorkspaceID, &credential); err != nil {
		h.t.Fatalf("CreateCredential: %v", err)
	}
	return credential
}

func (h *alertHarness) createWebhookChannel() *Channel {
	h.t.Helper()
	channel, err := h.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type: ChannelWebhook,
		Name: "测试 Webhook",
		Config: map[string]any{
			"url":    h.receiver.URL,
			"secret": "top-secret",
		},
	})
	if err != nil {
		h.t.Fatalf("CreateChannel: %v", err)
	}
	return channel
}

func (h *alertHarness) createRule(input RuleInput) *Rule {
	h.t.Helper()
	rule, err := h.engine.CreateRule(context.Background(), testWorkspaceID, input)
	if err != nil {
		h.t.Fatalf("CreateRule: %v", err)
	}
	return rule
}

func floatPointer(value float64) *float64 { return &value }
func intPointer(value int) *int           { return &value }

func quotaRule() RuleInput {
	return RuleInput{
		Type: RuleQuotaPercent,
		Threshold: &Threshold{
			Warning:  floatPointer(80),
			Critical: floatPointer(95),
		},
	}
}

func quotaSnapshot(id string, entries map[string]float64, resetAt int64) model.Snapshot {
	metrics := make([]model.NormalizedUsageMetric, 0, len(entries))
	for _, metricID := range []string{"fiveHour", "weekly"} {
		percent, ok := entries[metricID]
		if !ok {
			continue
		}
		value := percent
		reset := resetAt
		metrics = append(metrics, model.NormalizedUsageMetric{
			ID:          metricID,
			Label:       map[string]string{"fiveHour": "5 小时", "weekly": "周额度"}[metricID],
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &value,
			ResetAt:     &reset,
		})
	}
	return model.Snapshot{
		CredentialID: id,
		HealthStatus: model.HealthWarning,
		Kind:         model.KindPeriodic,
		Metrics:      metrics,
		FetchedAt:    time.Now().Unix(),
	}
}

func (h *alertHarness) evaluate(credential model.Credential, snapshot model.Snapshot) {
	h.t.Helper()
	h.engine.SnapshotEvaluated(context.Background(), credential, snapshot)
}

func (h *alertHarness) history() []storage.AlertHistoryRecord {
	h.t.Helper()
	records, err := h.store.ListAlertHistory(context.Background(), testWorkspaceID, 200)
	if err != nil {
		h.t.Fatalf("ListAlertHistory: %v", err)
	}
	return records
}

func (h *alertHarness) deliveryCount() int {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.requests
}

func (h *alertHarness) lastBody() string {
	h.mu.Lock()
	defer h.mu.Unlock()
	if len(h.bodies) == 0 {
		return ""
	}
	return string(h.bodies[len(h.bodies)-1])
}

func TestQuotaWarningDeduplicatesAndCriticalUpgrades(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "GLM 主号")
	harness.createWebhookChannel()
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(4 * time.Hour).Unix()

	for index := 0; index < 5; index++ {
		harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 86}, resetAt))
	}
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("deliveries after five 86%% samples = %d, want 1", deliveries)
	}
	history := harness.history()
	if len(history) != 1 {
		t.Fatalf("history rows = %d, want 1: %+v", len(history), history)
	}
	if history[0].Severity != string(SeverityWarning) || history[0].Status != StatusSent {
		t.Fatalf("first history row = %+v", history[0])
	}
	if !strings.Contains(harness.lastBody(), "用量 86%") {
		t.Fatalf("message missing percentage: %s", harness.lastBody())
	}

	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 96}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("deliveries after critical = %d, want 2", deliveries)
	}
	history = harness.history()
	if len(history) != 2 || history[0].Severity != string(SeverityCritical) {
		t.Fatalf("critical upgrade history = %+v", history)
	}

	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 97}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("critical repeated within cycle delivered again: %d", deliveries)
	}
}

func TestNewResetCycleAllowsNewAlert(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "GLM 主号")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{Type: RuleQuotaPercent, CooldownSec: intPointer(0)})
	firstReset := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 86}, firstReset))
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("first cycle deliveries = %d", deliveries)
	}
	harness.clock.Advance(5 * time.Minute)
	secondReset := firstReset + 5*3600
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 86}, secondReset))
	history := harness.history()
	if len(history) != 2 {
		t.Fatalf("new cycle was not recorded: %+v", history)
	}
	if history[0].Status != StatusSuppressed {
		t.Fatalf("new cycle warning status = %q, want suppressed by global cooldown", history[0].Status)
	}
	if !strings.Contains(history[0].DeliveredChannelsJSON, "global_cooldown") {
		t.Fatalf("suppression reason = %s", history[0].DeliveredChannelsJSON)
	}
}

func TestQuietHoursSuppressWarningsButAllowCritical(t *testing.T) {
	harness := newAlertHarness(t, 0)
	harness.clock.now = time.Date(2026, 12, 1, 23, 30, 0, 0, time.UTC)
	credential := harness.createCredential(uuid.NewString(), "夜间账号")
	harness.createWebhookChannel()
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(2 * time.Hour).Unix()

	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 86}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 0 {
		t.Fatalf("warning was delivered during quiet hours: %d", deliveries)
	}
	history := harness.history()
	if len(history) != 1 || history[0].Status != StatusSuppressed {
		t.Fatalf("quiet hours history = %+v", history)
	}
	if !strings.Contains(history[0].DeliveredChannelsJSON, "quiet_hours") {
		t.Fatalf("quiet reason = %s", history[0].DeliveredChannelsJSON)
	}

	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 96}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("critical did not break quiet hours: %d", deliveries)
	}
}

func TestQuietHoursCanBlockCriticalWhenDisabled(t *testing.T) {
	harness := newAlertHarness(t, 0)
	harness.clock.now = time.Date(2026, 12, 1, 2, 0, 0, 0, time.UTC)
	credential := harness.createCredential(uuid.NewString(), "夜间账号")
	harness.createWebhookChannel()
	allow := false
	harness.createRule(RuleInput{
		Type: RuleQuotaPercent,
		QuietHours: &QuietHours{
			Enabled:       true,
			Start:         "23:00",
			End:           "08:00",
			AllowCritical: &allow,
		},
	})
	resetAt := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 99}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 0 {
		t.Fatalf("critical delivered despite quiet block: %d", deliveries)
	}
	history := harness.history()
	if len(history) != 1 || history[0].Status != StatusSuppressed {
		t.Fatalf("history = %+v", history)
	}
}

func TestMultipleMetricsMergeIntoOneMessage(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "GLM 主号")
	harness.createWebhookChannel()
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 86, "weekly": 96}, resetAt))

	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("merged delivery count = %d, want 1", deliveries)
	}
	body := harness.lastBody()
	if !strings.Contains(body, "5 小时") || !strings.Contains(body, "周额度") {
		t.Fatalf("merged message missing metrics: %s", body)
	}
	history := harness.history()
	if len(history) != 2 {
		t.Fatalf("history rows = %d, want 2 (one per metric)", len(history))
	}
	severities := map[string]bool{}
	for _, record := range history {
		severities[record.Severity] = true
	}
	if !severities[string(SeverityWarning)] || !severities[string(SeverityCritical)] {
		t.Fatalf("severities = %+v", severities)
	}
}

func TestBalanceThresholdAndETARules(t *testing.T) {
	harness := newAlertHarness(t, 2)
	credential := harness.createCredential(uuid.NewString(), "DeepSeek 余额")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{
		Type:      RuleBalanceBelow,
		Threshold: &Threshold{MinBalance: floatPointer(10), Currency: "CNY"},
	})
	balance := 8.5
	currency := "CNY"
	harness.evaluate(credential, model.Snapshot{
		CredentialID: credential.ID,
		Metrics: []model.NormalizedUsageMetric{{
			ID:           "balance",
			Label:        "余额",
			Semantic:     model.SemanticBalance,
			BalanceValue: &balance,
			Currency:     currency,
		}},
	})
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("balance delivery = %d", deliveries)
	}

	etaHarness := newAlertHarness(t, 2)
	etaCredential := etaHarness.createCredential(uuid.NewString(), "DeepSeek ETA")
	etaHarness.createWebhookChannel()
	etaHarness.createRule(RuleInput{
		Type:      RuleBalanceBelow,
		Threshold: &Threshold{ETADays: intPointer(3)},
	})
	etaHarness.evaluate(etaCredential, model.Snapshot{
		CredentialID: etaCredential.ID,
		Metrics: []model.NormalizedUsageMetric{{
			ID:           "balance",
			Label:        "余额",
			Semantic:     model.SemanticBalance,
			BalanceValue: &balance,
			Currency:     currency,
		}},
	})
	if deliveries := etaHarness.deliveryCount(); deliveries != 1 {
		t.Fatalf("eta delivery = %d", deliveries)
	}
	if !strings.Contains(etaHarness.lastBody(), "预计 2 天耗尽") {
		t.Fatalf("eta message = %s", etaHarness.lastBody())
	}
}

func TestPlanExpiryWarnsThenCriticals(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "套餐账号")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{Type: RulePlanExpiry})
	end := harness.clock.Now().Add(2 * 24 * time.Hour).Unix()
	harness.evaluate(credential, model.Snapshot{CredentialID: credential.ID, SubscriptionEndAt: &end})
	history := harness.history()
	if len(history) != 1 || history[0].Severity != string(SeverityWarning) {
		t.Fatalf("plan warning = %+v", history)
	}

	harness.clock.Advance(25 * time.Hour)
	harness.evaluate(credential, model.Snapshot{CredentialID: credential.ID, SubscriptionEndAt: &end})
	history = harness.history()
	if len(history) != 2 || history[0].Severity != string(SeverityCritical) {
		t.Fatalf("plan critical = %+v", history)
	}
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("plan deliveries = %d", deliveries)
	}
}

func TestAuthFailedAndRateLimitStreakRules(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "异常账号")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{Type: RuleAuthFailed})
	harness.createRule(RuleInput{Type: RuleRateLimitStreak, Threshold: &Threshold{Streak: intPointer(3)}})

	harness.engine.RefreshFailed(context.Background(), credential, "unauthorized", 0, 401)
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("auth failed delivery = %d", deliveries)
	}
	harness.engine.RefreshFailed(context.Background(), credential, "unauthorized", 0, 403)
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("duplicate auth failure delivered: %d", deliveries)
	}

	// Let the auth-failure message leave the global cooldown window.
	harness.clock.Advance(31 * time.Minute)
	harness.engine.RefreshFailed(context.Background(), credential, "rate_limited", 2, 429)
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("rate limit below streak delivered: %d", deliveries)
	}
	harness.engine.RefreshFailed(context.Background(), credential, "rate_limited", 3, 429)
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("rate limit streak delivery = %d", deliveries)
	}
	harness.engine.RefreshFailed(context.Background(), credential, "rate_limited", 4, 429)
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("rate limit repeat delivered: %d", deliveries)
	}
}

func TestRecoveryNotificationOptIn(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "恢复账号")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{
		Type: RuleQuotaPercent,
		Threshold: &Threshold{
			Warning:        floatPointer(80),
			Critical:       floatPointer(95),
			NotifyRecovery: true,
		},
	})
	resetAt := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 96}, resetAt))
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 65}, resetAt))
	history := harness.history()
	if len(history) != 2 || history[0].Severity != string(SeverityInfo) {
		t.Fatalf("recovery history = %+v", history)
	}
	if !strings.Contains(history[0].Message, "已恢复") {
		t.Fatalf("recovery message = %q", history[0].Message)
	}
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 64}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("duplicate recovery delivered: %d", deliveries)
	}

	quietHarness := newAlertHarness(t, 0)
	quietCredential := quietHarness.createCredential(uuid.NewString(), "未开启恢复")
	quietHarness.createWebhookChannel()
	quietHarness.createRule(quotaRule())
	quietHarness.evaluate(quietCredential, quotaSnapshot(quietCredential.ID, map[string]float64{"fiveHour": 96}, resetAt))
	quietHarness.evaluate(quietCredential, quotaSnapshot(quietCredential.ID, map[string]float64{"fiveHour": 40}, resetAt))
	if deliveries := quietHarness.deliveryCount(); deliveries != 1 {
		t.Fatalf("recovery sent while disabled: %d", deliveries)
	}
}

func TestNoChannelsOrRulesNeverFailsCollection(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "无渠道")
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 99}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 0 {
		t.Fatalf("delivered without channels: %d", deliveries)
	}
	if history := harness.history(); len(history) != 0 {
		t.Fatalf("history written without channels: %+v", history)
	}

	channelHarness := newAlertHarness(t, 0)
	channelCredential := channelHarness.createCredential(uuid.NewString(), "无规则")
	channelHarness.createWebhookChannel()
	channelHarness.evaluate(channelCredential, quotaSnapshot(channelCredential.ID, map[string]float64{"fiveHour": 99}, resetAt))
	if history := channelHarness.history(); len(history) != 0 {
		t.Fatalf("history written without rules: %+v", history)
	}
}

func TestDisabledChannelIsNotUsed(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "停用渠道")
	disabled := false
	if _, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type:    ChannelWebhook,
		Name:    "停用",
		Enabled: &disabled,
		Config:  map[string]any{"url": harness.receiver.URL},
	}); err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 99}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 0 {
		t.Fatalf("disabled channel delivered: %d", deliveries)
	}
}

func TestFailedDeliveryRecordsFailure(t *testing.T) {
	harness := newAlertHarness(t, 0)
	harness.mu.Lock()
	harness.status = http.StatusInternalServerError
	harness.mu.Unlock()
	credential := harness.createCredential(uuid.NewString(), "失败渠道")
	harness.createWebhookChannel()
	harness.createRule(quotaRule())
	resetAt := harness.clock.Now().Add(time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 99}, resetAt))
	history := harness.history()
	if len(history) != 1 || history[0].Status != StatusFailed {
		t.Fatalf("failed delivery history = %+v", history)
	}
	if !strings.Contains(history[0].DeliveredChannelsJSON, "HTTP 500") {
		t.Fatalf("failure reason = %s", history[0].DeliveredChannelsJSON)
	}
}

func TestRecoveryFiresAcrossCycleResetWithoutDuplicate(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "跨周期恢复账号")
	harness.createWebhookChannel()
	harness.createRule(RuleInput{
		Type: RuleQuotaPercent,
		Threshold: &Threshold{
			Warning:        floatPointer(80),
			Critical:       floatPointer(95),
			NotifyRecovery: true,
		},
	})
	reset1 := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 97}, reset1))
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("initial critical deliveries = %d, want 1", deliveries)
	}

	// Step down through 75% (<80 warning but >70 recovery threshold) first: must NOT swallow the 65% recovery notice!
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 75}, reset1))
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("75%% intermediate step should not send or clear recovery: deliveries = %d", deliveries)
	}

	// Cycle resets before recovery check: resetAt moves forward and usage drops to 0%.
	harness.clock.Advance(3 * time.Hour)
	reset2 := reset1 + 5*3600
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 0}, reset2))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("cross-cycle recovery did not fire: deliveries = %d, want 2", deliveries)
	}
	history := harness.history()
	if history[0].Severity != string(SeverityInfo) || !strings.Contains(history[0].Message, "已恢复至 0%") {
		t.Fatalf("recovery history = %+v", history[0])
	}

	// Repeated checks in the new cycle must not send a second recovery.
	harness.evaluate(credential, quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 2}, reset2))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("duplicate cross-cycle recovery fired: deliveries = %d", deliveries)
	}
}

func TestQuietHoursRespectsLocationTimezone(t *testing.T) {
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "tz-alerts.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	key := []byte("0123456789abcdef0123456789abcdef")
	cipher, err := mtcrypto.NewCipherWithInfo(key, mtcrypto.AlertConfigKeyInfo)
	if err != nil {
		t.Fatalf("NewCipherWithInfo: %v", err)
	}
	shanghai := time.FixedZone("Asia/Shanghai", 8*3600)
	// Store clock in UTC at 15:30Z -> 23:30 in +08:00 (inside 23:00-08:00 quiet window!).
	clock := &alertClock{now: time.Date(2026, 12, 1, 15, 30, 0, 0, time.UTC)}
	capture := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	t.Cleanup(capture.Close)

	engine, err := New(Options{
		Store:        store,
		Cipher:       cipher,
		HTTPClient:   capture.Client(),
		AllowPrivate: true,
		Now:          clock.Now,
		Location:     shanghai,
	})
	if err != nil {
		t.Fatalf("alerts.New: %v", err)
	}
	if _, err := engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type:   ChannelWebhook,
		Name:   "tz",
		Config: map[string]any{"url": capture.URL},
	}); err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}
	if _, err := engine.CreateRule(context.Background(), testWorkspaceID, quotaRule()); err != nil {
		t.Fatalf("CreateRule: %v", err)
	}
	credCipher, _ := mtcrypto.NewCipher(key)
	secret, _ := credCipher.EncryptString("sec")
	cred := model.Credential{
		ID: uuid.NewString(), Name: "时区账号", ProviderID: "glm", CredentialKind: "apiKey",
		EncryptedSecret: secret, SecretMasked: "sk-****1234", Enabled: true, RefreshIntervalSec: 300,
	}
	_ = store.CreateCredential(context.Background(), testWorkspaceID, &cred)
	resetAt := clock.Now().Add(2 * time.Hour).Unix()
	engine.SnapshotEvaluated(context.Background(), cred, quotaSnapshot(cred.ID, map[string]float64{"fiveHour": 85}, resetAt))

	history, _ := store.ListAlertHistory(context.Background(), testWorkspaceID, 10)
	if len(history) != 1 || history[0].Status != StatusSuppressed {
		t.Fatalf("expected quiet_hours suppression at 15:30Z (+08:00 = 23:30), got %+v", history)
	}
}
