package scheduler

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

type alertFailureCall struct {
	credentialID string
	kind         string
	consecutive  int
	httpStatus   int
}

type recordingAlertSink struct {
	mu        sync.Mutex
	snapshots []model.Snapshot
	failures  []alertFailureCall
}

func (s *recordingAlertSink) SnapshotEvaluated(_ context.Context, _ model.Credential, snapshot model.Snapshot) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.snapshots = append(s.snapshots, snapshot)
}

func (s *recordingAlertSink) RefreshFailed(_ context.Context, credential model.Credential, kind string, consecutiveRateLimits, httpStatus int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.failures = append(s.failures, alertFailureCall{
		credentialID: credential.ID,
		kind:         kind,
		consecutive:  consecutiveRateLimits,
		httpStatus:   httpStatus,
	})
}

func (s *recordingAlertSink) snapshotCount() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.snapshots)
}

func (s *recordingAlertSink) failureCalls() []alertFailureCall {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]alertFailureCall(nil), s.failures...)
}

func TestSchedulerEvaluatesAlertsAfterEveryRefreshOutcome(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credential := harness.insertCredential("alert-hook", 300)

	if err := harness.engine.fetchAndStore(context.Background(), testWorkspaceID, credential, "scheduled"); err != nil {
		t.Fatalf("fetchAndStore success: %v", err)
	}
	if count := harness.sink.snapshotCount(); count != 1 {
		t.Fatalf("snapshot evaluations = %d, want 1", count)
	}

	harness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, model.Unauthorized("rejected")
	}
	_ = harness.engine.fetchAndStore(context.Background(), testWorkspaceID, credential, "scheduled")
	failures := harness.sink.failureCalls()
	if len(failures) != 1 || failures[0].kind != "unauthorized" || failures[0].httpStatus != 401 {
		t.Fatalf("unauthorized failures = %+v", failures)
	}

	rateHarness := newSchedulerHarness(t, 0, 4)
	rateCredential := rateHarness.insertCredential("alert-rate", 300)
	rateHarness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, model.RateLimited(0, "slow down")
	}
	current := rateCredential
	for index := 0; index < 3; index++ {
		_ = rateHarness.engine.fetchAndStore(context.Background(), testWorkspaceID, current, "scheduled")
		current = rateHarness.loadCredential(rateCredential.ID)
	}
	failures = rateHarness.sink.failureCalls()
	if len(failures) != 3 {
		t.Fatalf("rate limit failures = %d, want 3", len(failures))
	}
	for index, failure := range failures {
		if failure.kind != "rate_limited" || failure.consecutive != index+1 || failure.httpStatus != 429 {
			t.Fatalf("failure %d = %+v", index, failure)
		}
	}

	errorHarness := newSchedulerHarness(t, 0, 4)
	errorCredential := errorHarness.insertCredential("alert-error", 300)
	errorHarness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, errors.New("upstream exploded")
	}
	_ = errorHarness.engine.fetchAndStore(context.Background(), testWorkspaceID, errorCredential, "scheduled")
	failures = errorHarness.sink.failureCalls()
	if len(failures) != 1 || failures[0].kind != "error" {
		t.Fatalf("generic failures = %+v", failures)
	}
}

func TestSchedulerRunsWithoutAlertSink(t *testing.T) {
	// The production default is nil; collection must keep working.
	harness := newSchedulerHarness(t, 0, 1)
	harness.engine.alerts = nil
	credential := harness.insertCredential("no-alerts", 300)
	if err := harness.engine.fetchAndStore(context.Background(), testWorkspaceID, credential, "scheduled"); err != nil {
		t.Fatalf("fetchAndStore without sink: %v", err)
	}
	harness.engine.alerts = nil
	harness.provider.behavior = func(int) (model.Snapshot, error) {
		return model.Snapshot{}, model.Unauthorized("rejected")
	}
	_ = harness.engine.fetchAndStore(context.Background(), testWorkspaceID, harness.loadCredential(credential.ID), "manual")
	time.Sleep(10 * time.Millisecond)
}
