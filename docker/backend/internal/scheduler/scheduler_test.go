package scheduler

import (
	"context"
	"testing"
	"time"
)

const testWorkspaceID = "ws-scheduler-test"

func TestCooldownAcquireAndRemaining(t *testing.T) {
	now := time.Date(2026, 12, 1, 8, 0, 0, 0, time.UTC)
	cooldown := NewCooldown(30 * time.Second)

	remaining, acquired := cooldown.Acquire("", now)
	if !acquired || remaining != 30*time.Second {
		t.Fatalf("first Acquire = %v, %v", remaining, acquired)
	}
	if got := cooldown.Remaining("acct", now.Add(10*time.Second)); got != 20*time.Second {
		t.Fatalf("Remaining = %v, want 20s", got)
	}
	if got, ok := cooldown.Acquire("acct", now.Add(10*time.Second)); ok || got != 20*time.Second {
		t.Fatalf("cooldown Acquire = %v, %v", got, ok)
	}
	if _, ok := cooldown.Acquire("acct", now.Add(31*time.Second)); !ok {
		t.Fatal("cooldown did not expire")
	}

	disabled := NewCooldown(0)
	if remaining, ok := disabled.Acquire("acct", now); !ok || remaining != 0 {
		t.Fatalf("disabled cooldown = %v, %v", remaining, ok)
	}
}

func TestNoopSchedulerCooldownAndEvents(t *testing.T) {
	now := time.Date(2026, 12, 1, 8, 0, 0, 0, time.UTC)
	hub := NewHub()
	scheduler := NewNoop(hub, 30*time.Second)
	scheduler.SetClock(func() time.Time { return now })

	events, cancel := scheduler.SnapshotUpdated()
	defer cancel()

	first := scheduler.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, TriggerType: "manual"})
	if !first.Accepted || first.Reason != "accepted" || first.CooldownRemainingSeconds != 0 {
		t.Fatalf("first refresh = %+v", first)
	}
	event := <-events
	if event.Type != "sync_status" {
		t.Fatalf("event type = %q", event.Type)
	}

	second := scheduler.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, CredentialID: "acct", TriggerType: "manual"})
	if second.Accepted || second.Reason != "cooldown_active" || second.CooldownRemainingSeconds != 30 {
		t.Fatalf("second refresh = %+v", second)
	}
	event = <-events
	data, ok := event.Data.(map[string]any)
	if !ok || data["status"] != "skipped_cooldown" || data["reason"] != "cooldown_active" {
		t.Fatalf("cooldown event = %+v", event.Data)
	}

	now = now.Add(31 * time.Second)
	third := scheduler.TriggerRefresh(context.Background(), RefreshRequest{WorkspaceID: testWorkspaceID, CredentialID: "acct", TriggerType: "manual"})
	if !third.Accepted {
		t.Fatalf("post-cooldown refresh = %+v", third)
	}
	if err := scheduler.Start(context.Background()); err != nil {
		t.Fatalf("Start: %v", err)
	}
	if err := scheduler.Stop(context.Background()); err != nil {
		t.Fatalf("Stop: %v", err)
	}

	scheduler.EnqueueImmediate(context.Background(), testWorkspaceID, "cred-a", "", "cred-b")
	got := scheduler.EnqueuedImmediate()
	if len(got) != 2 || got[0] != "cred-a" || got[1] != "cred-b" {
		t.Fatalf("EnqueuedImmediate = %v, want [cred-a cred-b]", got)
	}
}
