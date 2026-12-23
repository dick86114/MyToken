package alerts

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
)

type concurrencyProbeNotifier struct {
	delay time.Duration

	mu        sync.Mutex
	active    int
	maxActive int
	calls     int
}

func (p *concurrencyProbeNotifier) Type() string { return ChannelWebhook }

func (p *concurrencyProbeNotifier) Send(_ context.Context, _ map[string]any, _ Message) error {
	p.mu.Lock()
	p.active++
	p.calls++
	if p.active > p.maxActive {
		p.maxActive = p.active
	}
	p.mu.Unlock()
	time.Sleep(p.delay)
	p.mu.Lock()
	p.active--
	p.mu.Unlock()
	return nil
}

func (p *concurrencyProbeNotifier) stats() (calls, maxActive int) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.calls, p.maxActive
}

func createProbeChannels(t *testing.T, engine *Engine, workspaceID string, count int) {
	t.Helper()
	for index := 0; index < count; index++ {
		if _, err := engine.CreateChannel(context.Background(), workspaceID, ChannelInput{
			Type: ChannelWebhook,
			Name: fmt.Sprintf("channel-%d", index),
			Config: map[string]any{
				"url": fmt.Sprintf("https://hooks.example.com/services/T000/B000/ch%d", index),
			},
		}); err != nil {
			t.Fatalf("CreateChannel %d: %v", index, err)
		}
	}
}

func TestAlertChannelAndRuleQuotasPerWorkspace(t *testing.T) {
	harness := newAlertHarness(t, 0)
	engine := harness.engine
	engine.maxChannelsPerWorkspace = 2
	engine.maxRulesPerWorkspace = 2
	ctx := context.Background()

	createProbeChannels(t, engine, testWorkspaceID, 2)
	_, err := engine.CreateChannel(ctx, testWorkspaceID, ChannelInput{
		Type:   ChannelWebhook,
		Name:   "overflow",
		Config: map[string]any{"url": "https://hooks.example.com/services/T000/B000/overflow"},
	})
	var channelLimit *LimitError
	if !errors.As(err, &channelLimit) || channelLimit.Limit != 2 || channelLimit.Resource != "channels" || !IsLimitError(err) {
		t.Fatalf("over-quota channel error = %v", err)
	}
	if !strings.Contains(err.Error(), "limit of 2 alert channels") {
		t.Fatalf("channel limit error message = %q", err.Error())
	}
	channels, err := harness.store.ListAlertChannels(ctx, testWorkspaceID)
	if err != nil || len(channels) != 2 {
		t.Fatalf("stored channels = %d (%v), want 2", len(channels), err)
	}
	// Another workspace has its own independent quota.
	if _, err := engine.CreateChannel(ctx, "ws-alerts-other", ChannelInput{
		Type:   ChannelWebhook,
		Name:   "other-workspace",
		Config: map[string]any{"url": "https://hooks.example.com/services/T000/B000/other"},
	}); err != nil {
		t.Fatalf("other workspace channel rejected: %v", err)
	}

	for index := 0; index < 2; index++ {
		if _, err := engine.CreateRule(ctx, testWorkspaceID, quotaRule()); err != nil {
			t.Fatalf("CreateRule %d: %v", index, err)
		}
	}
	_, err = engine.CreateRule(ctx, testWorkspaceID, quotaRule())
	var ruleLimit *LimitError
	if !errors.As(err, &ruleLimit) || ruleLimit.Limit != 2 || ruleLimit.Resource != "rules" || !IsLimitError(err) {
		t.Fatalf("over-quota rule error = %v", err)
	}
	if !strings.Contains(err.Error(), "limit of 2 alert rules") {
		t.Fatalf("rule limit error message = %q", err.Error())
	}
	rules, err := harness.store.ListAlertRules(ctx, testWorkspaceID)
	if err != nil || len(rules) != 2 {
		t.Fatalf("stored rules = %d (%v), want 2", len(rules), err)
	}
	if _, err := engine.CreateRule(ctx, "ws-alerts-other", quotaRule()); err != nil {
		t.Fatalf("other workspace rule rejected: %v", err)
	}
}

func TestAlertDeliveryConcurrencySemaphore(t *testing.T) {
	harness := newAlertHarness(t, 0)
	engine := harness.engine
	engine.deliverySem = make(chan struct{}, 2)
	engine.maxDeliveriesPerWindow = 100
	probe := &concurrencyProbeNotifier{delay: 40 * time.Millisecond}
	engine.notifiers[ChannelWebhook] = probe
	createProbeChannels(t, engine, testWorkspaceID, 6)
	credential := harness.createCredential(uuid.NewString(), "并发账号")
	if _, err := engine.CreateRule(context.Background(), testWorkspaceID, quotaRule()); err != nil {
		t.Fatalf("CreateRule: %v", err)
	}
	snapshot := quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 90}, harness.clock.Now().Add(time.Hour).Unix())
	harness.evaluate(credential, snapshot)

	calls, maxActive := probe.stats()
	if calls != 6 {
		t.Fatalf("notifier calls = %d, want 6", calls)
	}
	if maxActive > 2 {
		t.Fatalf("max concurrent deliveries = %d, semaphore cap is 2", maxActive)
	}
	if maxActive < 2 {
		t.Fatalf("max concurrent deliveries = %d, expected the semaphore to reach 2", maxActive)
	}
	history := harness.history()
	if len(history) == 0 || history[0].Status != StatusSent {
		t.Fatalf("history = %+v, want a sent record", history)
	}
}

func TestAlertDeliveryRateLimitPerWorkspaceAndTestChannel(t *testing.T) {
	harness := newAlertHarness(t, 0)
	engine := harness.engine
	engine.maxDeliveriesPerWindow = 2
	probe := &concurrencyProbeNotifier{}
	engine.notifiers[ChannelWebhook] = probe
	createProbeChannels(t, engine, testWorkspaceID, 3)
	credential := harness.createCredential(uuid.NewString(), "限流账号")
	if _, err := engine.CreateRule(context.Background(), testWorkspaceID, quotaRule()); err != nil {
		t.Fatalf("CreateRule: %v", err)
	}
	snapshot := quotaSnapshot(credential.ID, map[string]float64{"fiveHour": 90}, harness.clock.Now().Add(time.Hour).Unix())
	harness.evaluate(credential, snapshot)

	calls, _ := probe.stats()
	if calls != 2 {
		t.Fatalf("notifier calls = %d, want 2 (per-workspace budget)", calls)
	}
	history := harness.history()
	if len(history) != 1 {
		t.Fatalf("history records = %d, want 1", len(history))
	}
	var deliveries []ChannelDelivery
	if err := json.Unmarshal([]byte(history[0].DeliveredChannelsJSON), &deliveries); err != nil {
		t.Fatalf("decode deliveries: %v", err)
	}
	suppressed := 0
	for _, delivery := range deliveries {
		if delivery.Status == StatusSuppressed && delivery.Error == "delivery_rate_limited" {
			suppressed++
		}
	}
	if len(deliveries) != 3 || suppressed != 1 {
		t.Fatalf("deliveries = %+v, want 2 sent and 1 rate-limited", deliveries)
	}

	// The budget is per workspace and per fixed window.
	now := harness.clock.Now()
	if engine.allowDelivery(testWorkspaceID, now) {
		t.Fatal("workspace delivery budget should be exhausted")
	}
	if !engine.allowDelivery("ws-alerts-other", now) {
		t.Fatal("another workspace must keep its own delivery budget")
	}

	// TestChannel consumes the same budget and reports a clear rate-limit error.
	channels, err := engine.ListChannels(context.Background(), testWorkspaceID)
	if err != nil || len(channels) == 0 {
		t.Fatalf("ListChannels: %v %+v", err, channels)
	}
	if err := engine.TestChannel(context.Background(), testWorkspaceID, channels[0].ID); !errors.Is(err, ErrDeliveryRateLimited) {
		t.Fatalf("TestChannel over budget error = %v, want ErrDeliveryRateLimited", err)
	}
	calls, _ = probe.stats()
	if calls != 2 {
		t.Fatalf("rate-limited TestChannel called notifier: calls = %d", calls)
	}
	harness.clock.Advance(time.Minute)
	if err := engine.TestChannel(context.Background(), testWorkspaceID, channels[0].ID); err != nil {
		t.Fatalf("TestChannel after window reset: %v", err)
	}
	calls, _ = probe.stats()
	if calls != 3 {
		t.Fatalf("TestChannel after reset calls = %d, want 3", calls)
	}
}
