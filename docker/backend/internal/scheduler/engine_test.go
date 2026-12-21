package scheduler

import (
	"context"
	"fmt"
	"path/filepath"
	"sync"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

type testClock struct {
	mu  sync.Mutex
	now time.Time
}

func newTestClock() *testClock {
	return &testClock{now: time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)}
}

func (c *testClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *testClock) Advance(duration time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(duration)
}

type fakeSchedulerProvider struct {
	id string

	mu        sync.Mutex
	calls     int
	active    int
	maxActive int
	delay     time.Duration
	behavior  func(call int) (model.Snapshot, error)
}

func (p *fakeSchedulerProvider) ID() string { return p.id }

func (p *fakeSchedulerProvider) Fetch(ctx context.Context, credential model.Credential, secret string) (model.Snapshot, error) {
	p.mu.Lock()
	p.calls++
	call := p.calls
	p.active++
	if p.active > p.maxActive {
		p.maxActive = p.active
	}
	behavior := p.behavior
	delay := p.delay
	p.mu.Unlock()

	if delay > 0 {
		select {
		case <-time.After(delay):
		case <-ctx.Done():
			p.mu.Lock()
			p.active--
			p.mu.Unlock()
			return model.Snapshot{}, ctx.Err()
		}
	}

	snapshot, err := fakeSnapshot(), error(nil)
	if behavior != nil {
		snapshot, err = behavior(call)
	}

	p.mu.Lock()
	p.active--
	p.mu.Unlock()
	return snapshot, err
}

func (p *fakeSchedulerProvider) CallCount() int {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.calls
}

func (p *fakeSchedulerProvider) MaxActive() int {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.maxActive
}

func fakeSnapshot() model.Snapshot {
	percent := 10.0
	return model.Snapshot{
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		PlanName:     "Fake Plan",
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
		}},
	}
}

type schedulerHarness struct {
	t        *testing.T
	store    *storage.Store
	cipher   *mtcrypto.Cipher
	registry *model.Registry
	hub      *Hub
	provider *fakeSchedulerProvider
	clock    *testClock
	engine   *Engine
	sink     *recordingAlertSink
}

func newSchedulerHarness(t *testing.T, cooldown time.Duration, workers int) *schedulerHarness {
	t.Helper()
	ctx := context.Background()
	store, err := storage.Open(ctx, filepath.Join(t.TempDir(), "scheduler-test.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	cipher, err := mtcrypto.NewCipher(make([]byte, 32))
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	registry := model.NewRegistry()
	provider := &fakeSchedulerProvider{id: "deepseek"}
	if err := registry.Register(provider); err != nil {
		t.Fatalf("registry.Register: %v", err)
	}
	hub := NewHub()
	clock := newTestClock()
	sink := &recordingAlertSink{}
	engine, err := New(Options{
		Store:        store,
		Registry:     registry,
		Hub:          hub,
		Decrypt:      cipher.DecryptString,
		Alerts:       sink,
		Workers:      workers,
		Cooldown:     cooldown,
		Now:          clock.Now,
		Jitter:       func(interval time.Duration) time.Duration { return interval },
		PollInterval: time.Hour,
	})
	if err != nil {
		t.Fatalf("scheduler.New: %v", err)
	}
	if err := engine.Start(ctx); err != nil {
		t.Fatalf("engine.Start: %v", err)
	}
	t.Cleanup(func() { _ = engine.Stop(context.Background()) })
	return &schedulerHarness{
		t:        t,
		store:    store,
		cipher:   cipher,
		registry: registry,
		hub:      hub,
		provider: provider,
		clock:    clock,
		engine:   engine,
		sink:     sink,
	}
}

func (h *schedulerHarness) insertCredential(id string, intervalSec int) model.Credential {
	h.t.Helper()
	encrypted, err := h.cipher.EncryptString("secret-" + id)
	if err != nil {
		h.t.Fatalf("encrypt: %v", err)
	}
	credential := model.Credential{
		ID:                 id,
		Name:               "Account " + id,
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    encrypted,
		SecretMasked:       "sk-****" + id,
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: intervalSec,
		CreatedAt:          h.clock.Now().Unix(),
		UpdatedAt:          h.clock.Now().Unix(),
	}
	if err := h.store.CreateCredential(context.Background(), testWorkspaceID, &credential); err != nil {
		h.t.Fatalf("CreateCredential: %v", err)
	}
	return credential
}

func (h *schedulerHarness) waitIdle() {
	h.t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := h.engine.WaitIdle(ctx); err != nil {
		h.t.Fatalf("WaitIdle: %v", err)
	}
}

func (h *schedulerHarness) loadCredential(id string) model.Credential {
	h.t.Helper()
	credential, err := h.store.GetCredential(context.Background(), testWorkspaceID, id)
	if err != nil {
		h.t.Fatalf("GetCredential: %v", err)
	}
	return *credential
}

func TestDefaultJitterStaysWithinTenPercent(t *testing.T) {
	interval := 300 * time.Second
	minimum := time.Duration(float64(interval) * 0.9)
	maximum := time.Duration(float64(interval) * 1.1)
	for index := 0; index < 5000; index++ {
		got := defaultJitter(interval)
		if got < minimum || got > maximum {
			t.Fatalf("jitter = %v, want within [%v, %v]", got, minimum, maximum)
		}
	}
}

func TestWorkerCountClampedAndConfigurable(t *testing.T) {
	if got := clampWorkers(0); got != 4 {
		t.Fatalf("clampWorkers(0) = %d", got)
	}
	if got := clampWorkers(-3); got != 4 {
		t.Fatalf("clampWorkers(-3) = %d", got)
	}
	if got := clampWorkers(99); got != 8 {
		t.Fatalf("clampWorkers(99) = %d", got)
	}
	if got := clampWorkers(3); got != 3 {
		t.Fatalf("clampWorkers(3) = %d", got)
	}
}

func TestBackoffSequenceCapsAtThirtyMinutes(t *testing.T) {
	want := []time.Duration{2 * time.Minute, 5 * time.Minute, 15 * time.Minute, 30 * time.Minute, 30 * time.Minute}
	for index, expected := range want {
		if got := backoffFor(index + 1); got != expected {
			t.Fatalf("backoffFor(%d) = %v, want %v", index+1, got, expected)
		}
	}
	if got := backoffFor(1); got != 2*time.Minute {
		t.Fatalf("backoffFor(1) = %v", got)
	}
}

func TestSingleflightCoalescesConcurrentTriggers(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	harness.provider.delay = 40 * time.Millisecond
	credential := harness.insertCredential("acct-single", 300)

	var waitGroup sync.WaitGroup
	for index := 0; index < 12; index++ {
		waitGroup.Add(1)
		go func() {
			defer waitGroup.Done()
			result := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
				CredentialID: credential.ID,
				TriggerType:  "manual",
			})
			if !result.Accepted {
				t.Errorf("trigger %d was rejected: %+v", index, result)
			}
		}()
	}
	waitGroup.Wait()
	harness.waitIdle()

	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("upstream calls = %d, want 1", calls)
	}
	audits, err := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, credential.ID, 10)
	if err != nil {
		t.Fatalf("ListSyncAuditLogs: %v", err)
	}
	if len(audits) != 1 || audits[0].Status != "ok" {
		t.Fatalf("audits = %+v, want one ok row", audits)
	}
}

func TestManualCooldownBlocksWithoutUpstream(t *testing.T) {
	harness := newSchedulerHarness(t, 30*time.Second, 4)
	credential := harness.insertCredential("acct-cooldown", 300)

	first := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if !first.Accepted {
		t.Fatalf("first refresh = %+v", first)
	}
	harness.waitIdle()

	second := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if second.Accepted || second.Reason != "cooldown_active" || second.CooldownRemainingSeconds != 30 {
		t.Fatalf("second refresh = %+v", second)
	}
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("upstream calls = %d, want 1", calls)
	}
	harness.clock.Advance(31 * time.Second)
	third := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if !third.Accepted {
		t.Fatalf("third refresh = %+v", third)
	}
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 2 {
		t.Fatalf("upstream calls = %d, want 2", calls)
	}
}

func TestFullRefreshCooldownBlocksFullAndAccountTriggers(t *testing.T) {
	harness := newSchedulerHarness(t, 30*time.Second, 4)
	first := harness.insertCredential("acct-full-1", 300)
	harness.insertCredential("acct-full-2", 300)

	accepted := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, TriggerType: "manual"})
	if !accepted.Accepted {
		t.Fatalf("full refresh = %+v", accepted)
	}
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 2 {
		t.Fatalf("full refresh calls = %d, want 2", calls)
	}

	second := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, TriggerType: "manual"})
	if second.Accepted || second.Reason != "cooldown_active" || second.CooldownRemainingSeconds != 30 {
		t.Fatalf("second full refresh = %+v", second)
	}
	account := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: first.ID,
		TriggerType:  "manual",
	})
	if account.Accepted || account.Reason != "cooldown_active" || account.CooldownRemainingSeconds != 30 {
		t.Fatalf("account refresh during global cooldown = %+v", account)
	}
	if calls := harness.provider.CallCount(); calls != 2 {
		t.Fatalf("cooldown pierced to upstream: %d calls", calls)
	}
	harness.clock.Advance(31 * time.Second)
	after := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: first.ID,
		TriggerType:  "manual",
	})
	if !after.Accepted {
		t.Fatalf("post-cooldown account refresh = %+v", after)
	}
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 3 {
		t.Fatalf("post-cooldown calls = %d, want 3", calls)
	}
}

func TestRateLimitHonorsRetryAfterAndKeepsSnapshot(t *testing.T) {
	harness := newSchedulerHarness(t, 30*time.Second, 4)
	credential := harness.insertCredential("acct-429", 300)
	percent := 42.0
	previous := model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		PlanName:     "Previous Plan",
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
		}},
		FetchedAt: harness.clock.Now().Add(-time.Minute).Unix(),
	}
	if err := harness.store.UpsertLatestSnapshot(context.Background(), testWorkspaceID, previous); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}
	harness.provider.behavior = func(call int) (model.Snapshot, error) {
		if call == 1 {
			return model.Snapshot{}, model.RateLimited(45*time.Second, "slow down")
		}
		return fakeSnapshot(), nil
	}

	result := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if !result.Accepted {
		t.Fatalf("refresh = %+v", result)
	}
	harness.waitIdle()

	stored := harness.loadCredential(credential.ID)
	if stored.ConsecutiveRateLimits != 1 {
		t.Fatalf("consecutiveRateLimits = %d", stored.ConsecutiveRateLimits)
	}
	if stored.CooldownUntil == nil {
		t.Fatal("cooldownUntil was not persisted")
	}
	remaining := time.Unix(*stored.CooldownUntil, 0).Sub(harness.clock.Now())
	if remaining < 44*time.Second || remaining > 45*time.Second {
		t.Fatalf("cooldown remaining = %v, want ~45s", remaining)
	}
	snapshot, err := harness.store.GetLatestSnapshot(context.Background(), testWorkspaceID, credential.ID)
	if err != nil || snapshot == nil {
		t.Fatalf("GetLatestSnapshot: %v", err)
	}
	if snapshot.HealthStatus != model.HealthStale {
		t.Fatalf("health = %q, want stale", snapshot.HealthStatus)
	}
	if len(snapshot.Metrics) != 1 || snapshot.FetchedAt != previous.FetchedAt {
		t.Fatalf("last successful snapshot was replaced: %+v", snapshot)
	}
	if snapshot.LastError == "" {
		t.Fatal("lastError was not recorded")
	}
	audits, err := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, credential.ID, 10)
	if err != nil || len(audits) == 0 {
		t.Fatalf("audits: %v %+v", err, audits)
	}
	if audits[0].Status != "rate_limited" {
		t.Fatalf("audit status = %q", audits[0].Status)
	}

	blocked := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if blocked.Accepted || blocked.Reason != "cooldown_active" || blocked.CooldownRemainingSeconds < 40 {
		t.Fatalf("refresh during 429 backoff = %+v", blocked)
	}
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("upstream calls during backoff = %d, want 1", calls)
	}

	harness.clock.Advance(46 * time.Second)
	recovered := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if !recovered.Accepted {
		t.Fatalf("recovery refresh = %+v", recovered)
	}
	harness.waitIdle()
	stored = harness.loadCredential(credential.ID)
	if stored.CooldownUntil != nil || stored.ConsecutiveRateLimits != 0 {
		t.Fatalf("backoff was not cleared: %+v", stored)
	}
}

func TestRateLimitWithoutRetryAfterUsesExponentialBackoff(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("acct-backoff", 300)
	harness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, model.RateLimited(0, "slow down")
	}
	want := []time.Duration{2 * time.Minute, 5 * time.Minute, 15 * time.Minute, 30 * time.Minute, 30 * time.Minute}
	for index, expected := range want {
		stored := harness.loadCredential(credential.ID)
		err := harness.engine.fetchAndStore(context.Background(), testWorkspaceID, stored, "scheduled")
		if err == nil {
			t.Fatalf("attempt %d succeeded", index+1)
		}
		stored = harness.loadCredential(credential.ID)
		if stored.ConsecutiveRateLimits != index+1 {
			t.Fatalf("attempt %d consecutive = %d", index+1, stored.ConsecutiveRateLimits)
		}
		if stored.CooldownUntil == nil {
			t.Fatalf("attempt %d has no cooldown", index+1)
		}
		remaining := time.Unix(*stored.CooldownUntil, 0).Sub(harness.clock.Now())
		if remaining != expected {
			t.Fatalf("attempt %d backoff = %v, want %v", index+1, remaining, expected)
		}
		harness.clock.Advance(expected)
	}
}

func TestUnauthorizedPausesAndStopsScheduling(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("acct-401", 300)
	percent := 12.0
	if err := harness.store.UpsertLatestSnapshot(context.Background(), testWorkspaceID, model.Snapshot{
		CredentialID: credential.ID,
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		Metrics: []model.NormalizedUsageMetric{{
			ID:          "fiveHour",
			Label:       "5 小时",
			Semantic:    model.SemanticUsedQuota,
			UsedPercent: &percent,
		}},
		FetchedAt: harness.clock.Now().Unix(),
	}); err != nil {
		t.Fatalf("seed snapshot: %v", err)
	}
	harness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, model.Unauthorized("credential rejected")
	}

	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.clock.Advance(300 * time.Second)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()

	stored := harness.loadCredential(credential.ID)
	if !stored.AutoPaused || stored.PauseReason == "" {
		t.Fatalf("credential was not auto-paused: %+v", stored)
	}
	snapshot, _ := harness.store.GetLatestSnapshot(context.Background(), testWorkspaceID, credential.ID)
	if snapshot == nil || snapshot.HealthStatus != model.HealthAuthFailed {
		t.Fatalf("snapshot health = %+v", snapshot)
	}
	if len(snapshot.Metrics) != 1 {
		t.Fatalf("last snapshot metrics were lost: %+v", snapshot)
	}

	harness.clock.Advance(300 * time.Second)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("paused credential was scheduled: %d calls", calls)
	}
	manual := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if manual.Accepted || manual.Reason != "auto_paused" {
		t.Fatalf("manual refresh on paused credential = %+v", manual)
	}
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("manual refresh reached upstream while paused: %d", calls)
	}
}

func TestScheduledRefreshHonorsPerCredentialInterval(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	short := harness.insertCredential("acct-short", 60)
	long := harness.insertCredential("acct-long", 300)

	start := harness.clock.Now()
	harness.engine.runDue(context.Background(), start)
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 0 {
		t.Fatalf("first runDue fetched %d accounts, want 0", calls)
	}

	harness.clock.Advance(59 * time.Second)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 0 {
		t.Fatalf("59s runDue fetched %d accounts", calls)
	}

	harness.clock.Advance(time.Second)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("60s runDue fetched %d accounts, want 1", calls)
	}
	audits, err := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, short.ID, 10)
	if err != nil || len(audits) != 1 || audits[0].TriggerType != "scheduled" {
		t.Fatalf("short audit = %+v (%v)", audits, err)
	}
	if audits, _ := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, long.ID, 10); len(audits) != 0 {
		t.Fatalf("long account fetched early: %+v", audits)
	}

	harness.clock.Advance(240 * time.Second)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 3 {
		t.Fatalf("300s runDue fetched total %d, want 3", calls)
	}
}

func TestFullRefreshUsesGlobalWorkerLimit(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	harness.provider.delay = 40 * time.Millisecond
	for index := 0; index < 8; index++ {
		harness.insertCredential(fmt.Sprintf("acct-worker-%d", index), 300)
	}
	result := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, TriggerType: "manual"})
	if !result.Accepted {
		t.Fatalf("full refresh = %+v", result)
	}
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 8 {
		t.Fatalf("calls = %d, want 8", calls)
	}
	if maximum := harness.provider.MaxActive(); maximum > 4 || maximum < 2 {
		t.Fatalf("max concurrency = %d, want 2..4", maximum)
	}
}

func TestSchedulerPublishesSnapshotAndSyncEvents(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("acct-events", 300)
	events, cancel := harness.engine.SnapshotUpdated()
	defer cancel()

	result := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	})
	if !result.Accepted {
		t.Fatalf("refresh = %+v", result)
	}
	harness.waitIdle()

	var sawSnapshot, sawOK bool
	timeout := time.After(2 * time.Second)
	for !sawSnapshot || !sawOK {
		select {
		case event := <-events:
			switch event.Type {
			case "snapshot_updated":
				sawSnapshot = true
				data, ok := event.Data.(map[string]any)
				if !ok || data["credentialId"] != credential.ID {
					t.Fatalf("snapshot event data = %+v", event.Data)
				}
			case "sync_status":
				data, ok := event.Data.(map[string]any)
				if ok && data["status"] == "ok" {
					sawOK = true
				}
			}
		case <-timeout:
			t.Fatalf("timed out; snapshot=%v ok=%v", sawSnapshot, sawOK)
		}
	}
}

func TestSchedulerWritesAuditAndLatestSnapshot(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("acct-persist", 300)
	if result := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID,
		CredentialID: credential.ID,
		TriggerType:  "manual",
	}); !result.Accepted {
		t.Fatalf("refresh = %+v", result)
	}
	harness.waitIdle()

	snapshot, err := harness.store.GetLatestSnapshot(context.Background(), testWorkspaceID, credential.ID)
	if err != nil || snapshot == nil {
		t.Fatalf("GetLatestSnapshot: %v %+v", err, snapshot)
	}
	if snapshot.CredentialID != credential.ID || snapshot.PlanName != "Fake Plan" || len(snapshot.Metrics) != 1 {
		t.Fatalf("snapshot = %+v", snapshot)
	}
	if snapshot.FetchedAt == 0 {
		t.Fatal("fetchedAt was not set")
	}
	audits, err := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, credential.ID, 10)
	if err != nil || len(audits) != 1 {
		t.Fatalf("audits = %+v (%v)", audits, err)
	}
	if audits[0].Status != "ok" || audits[0].TriggerType != "manual" {
		t.Fatalf("audit = %+v", audits[0])
	}
}

func TestScheduledSkipsCredentialDuringBackoff(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("acct-backoff-skip", 60)
	until := harness.clock.Now().Add(10 * time.Minute).Unix()
	if err := harness.store.SetCredentialCooldown(context.Background(), testWorkspaceID, credential.ID, until, 1, harness.clock.Now().Unix()); err != nil {
		t.Fatalf("SetCredentialCooldown: %v", err)
	}

	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.clock.Advance(5 * time.Minute)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 0 {
		t.Fatalf("credential in backoff was fetched %d times", calls)
	}
	harness.clock.Advance(6 * time.Minute)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("credential after backoff fetched %d times, want 1", calls)
	}
}

func TestSuccessfulRefreshPersistsUsageSamples(t *testing.T) {
	harness := newSchedulerHarness(t, time.Minute, 1)
	credential := harness.insertCredential("acct-samples-ok", 300)
	ctx := context.Background()

	result := harness.engine.TriggerRefresh(ctx, RefreshRequest{WorkspaceID: testWorkspaceID, CredentialID: credential.ID, TriggerType: "manual"})
	if !result.Accepted {
		t.Fatalf("TriggerRefresh = %+v, want accepted", result)
	}
	harness.waitIdle()

	samples, err := harness.store.ListRawSamples(ctx, testWorkspaceID, credential.ID, "fiveHour", 0, harness.clock.Now().Unix()+60)
	if err != nil {
		t.Fatalf("ListRawSamples: %v", err)
	}
	if len(samples) != 1 {
		t.Fatalf("samples = %d, want 1", len(samples))
	}
	sample := samples[0]
	if sample.Semantic != string(model.SemanticUsedQuota) || sample.UsedPercent == nil || *sample.UsedPercent != 10 {
		t.Fatalf("sample = %+v, want usedQuota 10%%", sample)
	}
	if sample.SampledAt != harness.clock.Now().Unix() {
		t.Fatalf("sampledAt = %d, want %d", sample.SampledAt, harness.clock.Now().Unix())
	}
}

func TestFailedRefreshDoesNotPersistUsageSamples(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 1)
	credential := harness.insertCredential("acct-samples-fail", 300)
	harness.provider.behavior = func(call int) (model.Snapshot, error) {
		return model.Snapshot{}, model.Unavailable(500, "boom")
	}
	ctx := context.Background()

	result := harness.engine.TriggerRefresh(ctx, RefreshRequest{WorkspaceID: testWorkspaceID, CredentialID: credential.ID, TriggerType: "manual"})
	if !result.Accepted {
		t.Fatalf("TriggerRefresh = %+v, want accepted", result)
	}
	harness.waitIdle()

	samples, err := harness.store.ListRawSamples(ctx, testWorkspaceID, credential.ID, "fiveHour", 0, harness.clock.Now().Unix()+60)
	if err != nil {
		t.Fatalf("ListRawSamples: %v", err)
	}
	if len(samples) != 0 {
		t.Fatalf("samples = %d, want 0 after a failed refresh", len(samples))
	}
}
