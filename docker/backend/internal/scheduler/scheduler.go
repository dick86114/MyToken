// Package scheduler defines the refresh engine boundary. Engine is the real
// implementation (worker pool, jittered collection, singleflight coalescing,
// 429 backoff and 401 circuit breaker); NoopScheduler remains as a test double.
package scheduler

import (
	"context"
	"math"
	"sync"
	"sync/atomic"
	"time"

	"github.com/mytoken/server/internal/model"
)

// RefreshRequest identifies what the caller wants refreshed. An empty
// CredentialID means a full refresh.
type RefreshRequest struct {
	WorkspaceID  string
	CredentialID string
	TriggerType  string // manual | mcp | scheduled | validate
}

// RefreshResult is the exact response contract of POST /api/v1/refresh.
type RefreshResult struct {
	Accepted                 bool   `json:"accepted"`
	Reason                   string `json:"reason"`
	CooldownRemainingSeconds int    `json:"cooldownRemainingSeconds"`
}

// AlertSink receives collection outcomes so the alert engine can evaluate
// rules immediately after a snapshot or a failure. alerts.Engine implements it;
// a nil sink disables evaluation without touching collection.
type AlertSink interface {
	SnapshotEvaluated(ctx context.Context, credential model.Credential, snapshot model.Snapshot)
	RefreshFailed(ctx context.Context, credential model.Credential, kind string, consecutiveRateLimits, httpStatus int)
}

// Scheduler is the only component allowed to call provider adapters.
type Scheduler interface {
	Start(ctx context.Context) error
	Stop(ctx context.Context) error
	TriggerRefresh(ctx context.Context, request RefreshRequest) RefreshResult
	// EnqueueImmediate queues non-blocking background fetches for newly added,
	// re-enabled, or imported credentials without consuming manual cooldown.
	EnqueueImmediate(ctx context.Context, workspaceID string, credentialIDs ...string)
	// SnapshotUpdated returns the SSE event stream. Callers must cancel the
	// subscription when the client disconnects.
	SnapshotUpdated() (<-chan Event, func())
}

// Singleflight is reserved for Phase B per-credential coalescing. Adapters and
// schedulers can depend on this interface now without pulling in the
// implementation.
type Singleflight interface {
	// Do runs fn once per key at a time. The boolean reports whether the
	// caller shared another call's result.
	Do(key string, fn func() error) (shared bool, err error)
}

// NoopScheduler wires the refresh cooldown and SSE hub without ever touching an
// upstream provider. It is what Phase 1 ships.
type NoopScheduler struct {
	hub       *Hub
	cooldown  *Cooldown
	now       func() time.Time
	running   atomic.Bool
	mu        sync.Mutex
	immediate []string
}

// NewNoop builds the Phase 1 scheduler.
func NewNoop(hub *Hub, cooldown time.Duration) *NoopScheduler {
	if hub == nil {
		hub = NewHub()
	}
	return &NoopScheduler{
		hub:      hub,
		cooldown: NewCooldown(cooldown),
		now:      time.Now,
	}
}

// SetClock injects a clock for deterministic tests.
func (n *NoopScheduler) SetClock(now func() time.Time) {
	if now != nil {
		n.now = now
	}
}

// Start marks the scheduler running. It intentionally starts no goroutines.
func (n *NoopScheduler) Start(ctx context.Context) error {
	n.running.Store(true)
	return nil
}

// Stop marks the scheduler stopped.
func (n *NoopScheduler) Stop(ctx context.Context) error {
	n.running.Store(false)
	return nil
}

// TriggerRefresh applies the cooldown gate and emits a sync_status event, but
// performs no upstream request. Phase B swaps this implementation only.
func (n *NoopScheduler) TriggerRefresh(ctx context.Context, request RefreshRequest) RefreshResult {
	remaining, acquired := n.cooldown.AcquireWorkspace(request.WorkspaceID, request.CredentialID, n.now())
	if !acquired {
		n.hub.PublishSyncStatus(request.WorkspaceID, request.CredentialID, "skipped_cooldown", "cooldown_active")
		return RefreshResult{
			Accepted:                 false,
			Reason:                   "cooldown_active",
			CooldownRemainingSeconds: secondsCeil(remaining),
		}
	}
	n.hub.PublishSyncStatus(request.WorkspaceID, request.CredentialID, "accepted", "refresh_accepted")
	return RefreshResult{Accepted: true, Reason: "accepted", CooldownRemainingSeconds: 0}
}

// EnqueueImmediate records requested IDs on NoopScheduler without contacting
// any upstream provider.
func (n *NoopScheduler) EnqueueImmediate(_ context.Context, _ string, credentialIDs ...string) {
	n.mu.Lock()
	defer n.mu.Unlock()
	for _, id := range credentialIDs {
		if id != "" {
			n.immediate = append(n.immediate, id)
		}
	}
}

// EnqueuedImmediate returns a copy of IDs queued via EnqueueImmediate.
func (n *NoopScheduler) EnqueuedImmediate() []string {
	n.mu.Lock()
	defer n.mu.Unlock()
	copied := make([]string, len(n.immediate))
	copy(copied, n.immediate)
	return copied
}

// SnapshotUpdated subscribes to the SSE hub.
func (n *NoopScheduler) SnapshotUpdated() (<-chan Event, func()) {
	return n.hub.Subscribe()
}

func secondsCeil(duration time.Duration) int {
	if duration <= 0 {
		return 0
	}
	return int(math.Ceil(duration.Seconds()))
}
