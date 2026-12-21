package scheduler

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"math/rand"
	"sync"
	"sync/atomic"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const (
	defaultWorkers      = 4
	maxWorkers          = 8
	defaultPollInterval = time.Second
	jobBuffer           = 128
)

// Options assembles the real Phase B scheduler. Only Store, Registry and
// Decrypt are required; the rest have production defaults and test hooks.
type Options struct {
	Store        *storage.Store
	Registry     *model.Registry
	Hub          *Hub
	Decrypt      func(encrypted []byte) (string, error)
	Alerts       AlertSink
	Workers      int
	Cooldown     time.Duration
	Now          func() time.Time
	Jitter       func(time.Duration) time.Duration
	PollInterval time.Duration
}

type engineJob struct {
	workspaceID  string
	credentialID string
	triggerType  string
}

// Engine is the real scheduler: a fixed worker pool, per-credential
// singleflight, jittered periodic collection, 429 backoff and 401 circuit
// breaking. Reads never go through it.
type Engine struct {
	store     *storage.Store
	registry  *model.Registry
	hub       *Hub
	decrypt   func([]byte) (string, error)
	workers   int
	cooldown  *Cooldown
	alerts    AlertSink
	now       func() time.Time
	jitter    func(time.Duration) time.Duration
	pollEvery time.Duration

	jobs    chan engineJob
	pending atomic.Int64
	flight  flightGroup

	queuedMu sync.Mutex
	queued   map[string]bool

	nextMu  sync.Mutex
	nextRun map[string]time.Time

	running atomic.Bool
	cancel  context.CancelFunc
	wait    sync.WaitGroup
}

// New validates the dependency set and builds the scheduler. It does not start
// any goroutines until Start is called.
func New(options Options) (*Engine, error) {
	switch {
	case options.Store == nil:
		return nil, errors.New("scheduler: store is required")
	case options.Registry == nil:
		return nil, errors.New("scheduler: provider registry is required")
	case options.Decrypt == nil:
		return nil, errors.New("scheduler: decrypt function is required")
	}
	hub := options.Hub
	if hub == nil {
		hub = NewHub()
	}
	now := options.Now
	if now == nil {
		now = time.Now
	}
	jitter := options.Jitter
	if jitter == nil {
		jitter = defaultJitter
	}
	pollEvery := options.PollInterval
	if pollEvery <= 0 {
		pollEvery = defaultPollInterval
	}
	return &Engine{
		store:     options.Store,
		registry:  options.Registry,
		hub:       hub,
		decrypt:   options.Decrypt,
		alerts:    options.Alerts,
		workers:   clampWorkers(options.Workers),
		cooldown:  NewCooldown(options.Cooldown),
		now:       now,
		jitter:    jitter,
		pollEvery: pollEvery,
		jobs:      make(chan engineJob, jobBuffer),
		queued:    make(map[string]bool),
		nextRun:   make(map[string]time.Time),
	}, nil
}

func clampWorkers(workers int) int {
	switch {
	case workers <= 0:
		return defaultWorkers
	case workers > maxWorkers:
		return maxWorkers
	default:
		return workers
	}
}

func defaultJitter(interval time.Duration) time.Duration {
	if interval <= 0 {
		return interval
	}
	factor := 0.9 + 0.2*rand.Float64()
	return time.Duration(float64(interval) * factor)
}

func backoffFor(consecutive int) time.Duration {
	switch {
	case consecutive <= 1:
		return 2 * time.Minute
	case consecutive == 2:
		return 5 * time.Minute
	case consecutive == 3:
		return 15 * time.Minute
	default:
		return 30 * time.Minute
	}
}

// Start launches the worker pool and the periodic due-check loop.
func (e *Engine) Start(ctx context.Context) error {
	if !e.running.CompareAndSwap(false, true) {
		return nil
	}
	runCtx, cancel := context.WithCancel(ctx)
	e.cancel = cancel
	for index := 0; index < e.workers; index++ {
		e.wait.Add(1)
		go e.worker(runCtx)
	}
	e.wait.Add(1)
	go e.loop(runCtx)
	return nil
}

// Stop cancels in-flight work and waits for the workers.
func (e *Engine) Stop(ctx context.Context) error {
	if !e.running.CompareAndSwap(true, false) {
		return nil
	}
	if e.cancel != nil {
		e.cancel()
	}
	done := make(chan struct{})
	go func() {
		e.wait.Wait()
		close(done)
	}()
	select {
	case <-done:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

// SnapshotUpdated subscribes to the SSE hub.
func (e *Engine) SnapshotUpdated() (<-chan Event, func()) {
	return e.hub.Subscribe()
}

func (e *Engine) worker(ctx context.Context) {
	defer e.wait.Done()
	for {
		select {
		case <-ctx.Done():
			return
		case job := <-e.jobs:
			_ = e.syncOne(ctx, job.workspaceID, job.credentialID, job.triggerType)
			e.clearQueued(job.credentialID)
			e.pending.Add(-1)
		}
	}
}

func (e *Engine) loop(ctx context.Context) {
	defer e.wait.Done()
	ticker := time.NewTicker(e.pollEvery)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			e.runDue(ctx, e.now())
		}
	}
}

// TriggerRefresh enforces the manual cooldown and queues an asynchronous
// refresh. It never contacts an upstream provider itself.
func (e *Engine) TriggerRefresh(ctx context.Context, request RefreshRequest) RefreshResult {
	now := e.now()
	workspaceID := request.WorkspaceID
	credentialID := request.CredentialID
	triggerType := request.TriggerType
	if triggerType == "" {
		triggerType = "manual"
	}

	if credentialID != "" {
		credential, err := e.store.GetCredential(ctx, workspaceID, credentialID)
		if err != nil {
			if errors.Is(err, model.ErrCredentialNotFound) {
				e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped", "not_found")
				return RefreshResult{Accepted: false, Reason: "not_found"}
			}
			slog.Warn("scheduler credential lookup failed", "error", mtcrypto.Scrub(err.Error()))
			return RefreshResult{Accepted: false, Reason: "error"}
		}
		if credential.AutoPaused {
			e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped_auto_paused", "auto_paused")
			return RefreshResult{Accepted: false, Reason: "auto_paused"}
		}
		if credential.CooldownUntil != nil && now.Unix() < *credential.CooldownUntil {
			remaining := time.Unix(*credential.CooldownUntil, 0).Sub(now)
			e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped_cooldown", "backoff_active")
			return RefreshResult{
				Accepted:                 false,
				Reason:                   "cooldown_active",
				CooldownRemainingSeconds: secondsCeil(remaining),
			}
		}
	}

	remaining, acquired := e.cooldown.AcquireWorkspace(workspaceID, credentialID, now)
	if !acquired {
		e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped_cooldown", "cooldown_active")
		return RefreshResult{
			Accepted:                 false,
			Reason:                   "cooldown_active",
			CooldownRemainingSeconds: secondsCeil(remaining),
		}
	}

	if credentialID == "" {
		credentials, err := e.store.ListCredentials(ctx, workspaceID)
		if err != nil {
			slog.Warn("scheduler list credentials failed", "error", mtcrypto.Scrub(err.Error()))
			return RefreshResult{Accepted: false, Reason: "error"}
		}
		for _, credential := range credentials {
			if !credential.Enabled || credential.AutoPaused {
				continue
			}
			if credential.CooldownUntil != nil && now.Unix() < *credential.CooldownUntil {
				continue
			}
			e.enqueue(ctx, workspaceID, credential.ID, triggerType)
		}
	} else {
		e.enqueue(ctx, workspaceID, credentialID, triggerType)
	}
	e.hub.PublishSyncStatus(workspaceID, credentialID, "accepted", "refresh_accepted")
	return RefreshResult{Accepted: true, Reason: "accepted"}
}

// EnqueueImmediate queues non-blocking background fetches for newly added,
// re-enabled, or imported credentials without touching the manual cooldown.
// It is a safe no-op when the scheduler engine has not been started.
func (e *Engine) EnqueueImmediate(_ context.Context, workspaceID string, credentialIDs ...string) {
	if !e.running.Load() {
		return
	}
	seen := make(map[string]struct{}, len(credentialIDs))
	for _, id := range credentialIDs {
		if id == "" {
			continue
		}
		if _, dup := seen[id]; dup {
			continue
		}
		seen[id] = struct{}{}
		e.enqueueNonBlocking(workspaceID, id, "immediate")
	}
}

func (e *Engine) enqueueNonBlocking(workspaceID, credentialID, triggerType string) bool {
	e.queuedMu.Lock()
	if e.queued[credentialID] {
		e.queuedMu.Unlock()
		e.hub.PublishSyncStatus(workspaceID, credentialID, "coalesced", "singleflight")
		return false
	}
	e.queued[credentialID] = true
	e.queuedMu.Unlock()

	e.pending.Add(1)
	select {
	case e.jobs <- engineJob{workspaceID: workspaceID, credentialID: credentialID, triggerType: triggerType}:
		return true
	default:
		e.clearQueued(credentialID)
		e.pending.Add(-1)
		return false
	}
}

func (e *Engine) enqueue(ctx context.Context, workspaceID, credentialID, triggerType string) bool {
	e.queuedMu.Lock()
	if e.queued[credentialID] {
		e.queuedMu.Unlock()
		e.hub.PublishSyncStatus(workspaceID, credentialID, "coalesced", "singleflight")
		return false
	}
	e.queued[credentialID] = true
	e.queuedMu.Unlock()

	e.pending.Add(1)
	select {
	case e.jobs <- engineJob{workspaceID: workspaceID, credentialID: credentialID, triggerType: triggerType}:
		return true
	case <-ctx.Done():
		e.clearQueued(credentialID)
		e.pending.Add(-1)
		return false
	}
}

func (e *Engine) clearQueued(credentialID string) {
	e.queuedMu.Lock()
	delete(e.queued, credentialID)
	e.queuedMu.Unlock()
}

// WaitIdle blocks until queued and in-flight refresh jobs finish. Tests use it;
// production code does not need it.
func (e *Engine) WaitIdle(ctx context.Context) error {
	for {
		if e.pending.Load() == 0 {
			return nil
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(2 * time.Millisecond):
		}
	}
}

func (e *Engine) syncOne(ctx context.Context, workspaceID, credentialID, triggerType string) error {
	credential, err := e.store.GetCredential(ctx, workspaceID, credentialID)
	if err != nil {
		return err
	}
	if !credential.Enabled {
		return nil
	}
	if credential.AutoPaused {
		e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped_auto_paused", "auto_paused")
		return nil
	}
	if credential.CooldownUntil != nil && e.now().Unix() < *credential.CooldownUntil {
		e.hub.PublishSyncStatus(workspaceID, credentialID, "skipped_cooldown", "backoff_active")
		return nil
	}

	shared, err := e.flight.Do(credentialID, func() error {
		return e.fetchAndStore(ctx, workspaceID, *credential, triggerType)
	})
	if shared {
		e.hub.PublishSyncStatus(workspaceID, credentialID, "coalesced", "singleflight")
	}
	return err
}

func (e *Engine) fetchAndStore(ctx context.Context, workspaceID string, credential model.Credential, triggerType string) error {
	if triggerType == "" {
		triggerType = "scheduled"
	}
	e.hub.PublishSyncStatus(workspaceID, credential.ID, "running", triggerType)

	started := time.Now()
	secret, err := e.decrypt(credential.EncryptedSecret)
	if err != nil {
		e.recordFailure(ctx, workspaceID, credential, triggerType, 0, errors.New("stored credential could not be decrypted"))
		return err
	}
	adapter, ok := e.registry.Get(credential.ProviderID)
	if !ok {
		unavailable := fmt.Errorf("provider adapter %q is not registered", credential.ProviderID)
		e.recordFailure(ctx, workspaceID, credential, triggerType, 0, unavailable)
		return unavailable
	}

	snapshot, fetchErr := adapter.Fetch(ctx, credential, secret)
	duration := time.Since(started).Milliseconds()
	if fetchErr != nil {
		e.recordFailure(ctx, workspaceID, credential, triggerType, duration, fetchErr)
		return fetchErr
	}

	snapshot.CredentialID = credential.ID
	snapshot.Normalize()
	if snapshot.FetchedAt == 0 {
		snapshot.FetchedAt = e.now().Unix()
	}
	if snapshot.Kind == "" {
		snapshot.Kind = model.KindPeriodic
	}
	if !snapshot.HealthStatus.Valid() {
		snapshot.HealthStatus = healthFromMetrics(snapshot.Metrics)
	}
	if err := e.store.UpsertLatestSnapshot(ctx, workspaceID, snapshot); err != nil {
		e.appendAudit(workspaceID, storage.SyncAuditLog{
			CredentialID: credential.ID,
			TriggerType:  triggerType,
			Status:       "error",
			DurationMS:   duration,
			CreatedAt:    e.now().Unix(),
		})
		e.hub.PublishSyncStatus(workspaceID, credential.ID, "error", "snapshot_store_failed")
		return err
	}
	if err := e.store.InsertUsageSamples(ctx, workspaceID, credential.ID, snapshot.Metrics, snapshot.FetchedAt); err != nil {
		slog.Warn("scheduler persist usage samples failed", "error", mtcrypto.Scrub(err.Error()))
	}
	if err := e.store.ClearCredentialCooldown(ctx, workspaceID, credential.ID, e.now().Unix()); err != nil && !errors.Is(err, model.ErrCredentialNotFound) {
		slog.Warn("scheduler clear cooldown failed", "error", mtcrypto.Scrub(err.Error()))
	}
	e.appendAudit(workspaceID, storage.SyncAuditLog{
		CredentialID: credential.ID,
		TriggerType:  triggerType,
		Status:       "ok",
		DurationMS:   duration,
		CreatedAt:    e.now().Unix(),
	})
	e.hub.PublishSnapshotUpdated(workspaceID, snapshot)
	e.hub.PublishSyncStatus(workspaceID, credential.ID, "ok", "refresh_completed")
	e.notifySnapshot(ctx, credential, snapshot)
	return nil
}

// notifySnapshot runs alert evaluation synchronously so a notification always
// reflects the snapshot just stored. A panic in a notifier must never kill the
// collection worker.
func (e *Engine) notifySnapshot(ctx context.Context, credential model.Credential, snapshot model.Snapshot) {
	if e.alerts == nil {
		return
	}
	defer func() {
		if recovered := recover(); recovered != nil {
			slog.Error("scheduler alert evaluation panicked", "panic", fmt.Sprint(recovered))
		}
	}()
	e.alerts.SnapshotEvaluated(ctx, credential, snapshot)
}

// notifyFailure mirrors notifySnapshot for 401/429/generic failures.
func (e *Engine) notifyFailure(ctx context.Context, credential model.Credential, kind string, consecutiveRateLimits, httpStatus int) {
	if e.alerts == nil {
		return
	}
	defer func() {
		if recovered := recover(); recovered != nil {
			slog.Error("scheduler alert failure evaluation panicked", "panic", fmt.Sprint(recovered))
		}
	}()
	e.alerts.RefreshFailed(ctx, credential, kind, consecutiveRateLimits, httpStatus)
}

func (e *Engine) recordFailure(
	ctx context.Context,
	workspaceID string,
	credential model.Credential,
	triggerType string,
	durationMS int64,
	fetchErr error,
) {
	kind, typed := model.KindOf(fetchErr)
	var providerErr *model.ProviderError
	_ = errors.As(fetchErr, &providerErr)

	audit := storage.SyncAuditLog{
		CredentialID: credential.ID,
		TriggerType:  triggerType,
		Status:       "error",
		DurationMS:   durationMS,
		CreatedAt:    e.now().Unix(),
	}
	if providerErr != nil && providerErr.StatusCode > 0 {
		statusCode := providerErr.StatusCode
		audit.HTTPStatus = &statusCode
	}
	message := safeErrorMessage(fetchErr)

	switch {
	case typed && kind == model.ErrorUnauthorized:
		audit.Status = "unauthorized"
		e.appendAudit(workspaceID, audit)
		if err := e.store.SetCredentialPaused(ctx, workspaceID, credential.ID, true, "provider rejected the credential (401/403)", e.now().Unix()); err != nil {
			slog.Warn("scheduler pause credential failed", "error", mtcrypto.Scrub(err.Error()))
		}
		e.markSnapshot(ctx, workspaceID, credential.ID, model.HealthAuthFailed, message)
		e.hub.PublishSyncStatus(workspaceID, credential.ID, "unauthorized", "credential_rejected")
		e.notifyFailure(ctx, credential, "unauthorized", 0, auditHTTPStatus(audit))
	case typed && kind == model.ErrorRateLimited:
		audit.Status = "rate_limited"
		e.appendAudit(workspaceID, audit)
		consecutive := credential.ConsecutiveRateLimits + 1
		delay := backoffFor(consecutive)
		if providerErr != nil && providerErr.RetryAfter > 0 {
			delay = providerErr.RetryAfter
		}
		until := e.now().Add(delay).Unix()
		if err := e.store.SetCredentialCooldown(ctx, workspaceID, credential.ID, until, consecutive, e.now().Unix()); err != nil {
			slog.Warn("scheduler persist backoff failed", "error", mtcrypto.Scrub(err.Error()))
		}
		e.markSnapshot(ctx, workspaceID, credential.ID, model.HealthStale, message)
		e.hub.PublishSyncStatus(workspaceID, credential.ID, "rate_limited", "backoff")
		e.notifyFailure(ctx, credential, "rate_limited", consecutive, auditHTTPStatus(audit))
	default:
		e.appendAudit(workspaceID, audit)
		e.markSnapshot(ctx, workspaceID, credential.ID, model.HealthStale, message)
		e.hub.PublishSyncStatus(workspaceID, credential.ID, "error", "refresh_failed")
		e.notifyFailure(ctx, credential, "error", 0, auditHTTPStatus(audit))
	}
}

func auditHTTPStatus(entry storage.SyncAuditLog) int {
	if entry.HTTPStatus == nil {
		return 0
	}
	return *entry.HTTPStatus
}

func (e *Engine) markSnapshot(ctx context.Context, workspaceID, credentialID string, health model.HealthStatus, message string) {
	if err := e.store.MarkSnapshotHealth(ctx, workspaceID, credentialID, health, message); err != nil {
		slog.Warn("scheduler mark snapshot failed", "error", mtcrypto.Scrub(err.Error()))
	}
	snapshot, err := e.store.GetLatestSnapshot(ctx, workspaceID, credentialID)
	if err == nil && snapshot != nil {
		e.hub.PublishSnapshotUpdated(workspaceID, *snapshot)
	}
}

func (e *Engine) appendAudit(workspaceID string, entry storage.SyncAuditLog) {
	if _, err := e.store.AppendSyncAudit(context.Background(), workspaceID, entry); err != nil {
		slog.Warn("scheduler append audit failed", "error", mtcrypto.Scrub(err.Error()))
	}
}

// runDue enqueues every enabled credential across all workspaces whose jittered
// interval elapsed. Each workspace is scanned with workspace-scoped queries.
func (e *Engine) runDue(ctx context.Context, now time.Time) {
	workspaces, err := e.store.ListCredentialWorkspaceIDs(ctx)
	if err != nil {
		slog.Warn("scheduler scheduled scan failed", "error", mtcrypto.Scrub(err.Error()))
		return
	}
	e.nextMu.Lock()
	defer e.nextMu.Unlock()
	current := make(map[string]bool)
	for _, workspaceID := range workspaces {
		credentials, err := e.store.ListCredentials(ctx, workspaceID)
		if err != nil {
			slog.Warn("scheduler scheduled scan failed", "workspace", workspaceID, "error", mtcrypto.Scrub(err.Error()))
			continue
		}
		for _, credential := range credentials {
			current[credential.ID] = true
			if !credential.Enabled || credential.AutoPaused {
				delete(e.nextRun, credential.ID)
				continue
			}
			if credential.CooldownUntil != nil && now.Unix() < *credential.CooldownUntil {
				e.nextRun[credential.ID] = time.Unix(*credential.CooldownUntil, 0)
				continue
			}
			next, scheduled := e.nextRun[credential.ID]
			if !scheduled {
				e.nextRun[credential.ID] = now.Add(e.jitter(intervalFor(credential)))
				continue
			}
			if now.Before(next) {
				continue
			}
			e.nextRun[credential.ID] = now.Add(e.jitter(intervalFor(credential)))
			e.enqueue(ctx, workspaceID, credential.ID, "scheduled")
		}
	}
	for id := range e.nextRun {
		if !current[id] {
			delete(e.nextRun, id)
		}
	}
}

func intervalFor(credential model.Credential) time.Duration {
	if credential.RefreshIntervalSec > 0 {
		return time.Duration(credential.RefreshIntervalSec) * time.Second
	}
	switch credential.ProviderID {
	case "deepseek", "xiaomi", "commandCode":
		return 15 * time.Minute
	default:
		return 5 * time.Minute
	}
}

func healthFromMetrics(metrics []model.NormalizedUsageMetric) model.HealthStatus {
	worst := model.HealthNormal
	for _, metric := range metrics {
		if metric.Semantic != model.SemanticUsedQuota || metric.UsedPercent == nil {
			continue
		}
		health := model.HealthForUsedPercent(*metric.UsedPercent)
		if healthSeverity(health) > healthSeverity(worst) {
			worst = health
		}
	}
	return worst
}

func healthSeverity(status model.HealthStatus) int {
	switch status {
	case model.HealthCritical:
		return 2
	case model.HealthWarning:
		return 1
	default:
		return 0
	}
}

func safeErrorMessage(err error) string {
	if err == nil {
		return ""
	}
	message := mtcrypto.Scrub(err.Error())
	if len(message) > 500 {
		message = message[:500]
	}
	return message
}

type flightCall struct {
	done chan struct{}
	err  error
}

type flightGroup struct {
	mu    sync.Mutex
	calls map[string]*flightCall
}

func (g *flightGroup) Do(key string, fn func() error) (bool, error) {
	g.mu.Lock()
	if g.calls == nil {
		g.calls = make(map[string]*flightCall)
	}
	if existing, ok := g.calls[key]; ok {
		g.mu.Unlock()
		<-existing.done
		return true, existing.err
	}
	call := &flightCall{done: make(chan struct{})}
	g.calls[key] = call
	g.mu.Unlock()

	func() {
		defer func() {
			close(call.done)
			g.mu.Lock()
			delete(g.calls, key)
			g.mu.Unlock()
		}()
		call.err = fn()
	}()
	return false, call.err
}
