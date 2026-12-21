package scheduler

import (
	"context"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

func TestSchedulerRefreshAndEventsAreWorkspaceScoped(t *testing.T) {
	harness := newSchedulerHarness(t, 0, 4)
	credentialA := harness.insertCredential("acct-a", 300)
	const wsB = "ws-scheduler-b"
	encryptedB, err := harness.cipher.EncryptString("secret-b")
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	credentialB := model.Credential{
		ID:                 "acct-b",
		WorkspaceID:        wsB,
		Name:               "Account B",
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    encryptedB,
		SecretMasked:       "sk-****bbbb",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          harness.clock.Now().Unix(),
		UpdatedAt:          harness.clock.Now().Unix(),
	}
	if err := harness.store.CreateCredential(context.Background(), wsB, &credentialB); err != nil {
		t.Fatalf("create workspace B credential: %v", err)
	}
	events, cancel := harness.engine.SnapshotUpdated()
	defer cancel()

	// A manual trigger in workspace A cannot touch workspace B's credential.
	cross := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{
		WorkspaceID:  testWorkspaceID,
		CredentialID: credentialB.ID,
		TriggerType:  "manual",
	})
	if cross.Accepted || cross.Reason != "not_found" {
		t.Fatalf("cross-workspace trigger = %+v", cross)
	}
	if calls := harness.provider.CallCount(); calls != 0 {
		t.Fatalf("cross-workspace trigger called provider %d times", calls)
	}

	accepted := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{
		WorkspaceID:  wsB,
		CredentialID: credentialB.ID,
		TriggerType:  "manual",
	})
	if !accepted.Accepted {
		t.Fatalf("workspace B trigger = %+v", accepted)
	}
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 1 {
		t.Fatalf("provider calls = %d", calls)
	}
	snapshotB, err := harness.store.GetLatestSnapshot(context.Background(), wsB, credentialB.ID)
	if err != nil || snapshotB == nil {
		t.Fatalf("workspace B snapshot = %+v, %v", snapshotB, err)
	}
	if snapshotA, err := harness.store.GetLatestSnapshot(context.Background(), testWorkspaceID, credentialB.ID); err != nil || snapshotA != nil {
		t.Fatalf("workspace A gained B snapshot: %+v, %v", snapshotA, err)
	}
	auditsA, err := harness.store.ListSyncAuditLogs(context.Background(), testWorkspaceID, "", 10)
	if err != nil || len(auditsA) != 0 {
		t.Fatalf("workspace A audits = %+v, %v", auditsA, err)
	}
	auditsB, err := harness.store.ListSyncAuditLogs(context.Background(), wsB, "", 10)
	if err != nil || len(auditsB) != 1 {
		t.Fatalf("workspace B audits = %+v, %v", auditsB, err)
	}

	// Events carry the workspace ID of the refreshed credential.
	sawB := false
	for !sawB {
		select {
		case event := <-events:
			if event.Type == "snapshot_updated" {
				data, _ := event.Data.(map[string]any)
				if data["credentialId"] == credentialB.ID {
					if event.WorkspaceID != wsB {
						t.Fatalf("workspace B event workspace = %q", event.WorkspaceID)
					}
					sawB = true
				}
			}
		case <-time.After(2 * time.Second):
			t.Fatal("timed out waiting for workspace B snapshot event")
		}
	}

	// A full manual refresh in workspace A only refreshes workspace A.
	drainDone := make(chan struct{})
	go func() {
		for {
			select {
			case event := <-events:
				if event.Type == "snapshot_updated" {
					data, _ := event.Data.(map[string]any)
					if data["credentialId"] == credentialB.ID {
						t.Errorf("workspace A refresh emitted B snapshot event")
					}
				}
			case <-drainDone:
				return
			}
		}
	}()
	fullA := harness.engine.TriggerRefresh(context.Background(), RefreshRequest{
		WorkspaceID: testWorkspaceID,
		TriggerType: "manual",
	})
	if !fullA.Accepted {
		t.Fatalf("full workspace A trigger = %+v", fullA)
	}
	harness.waitIdle()
	close(drainDone)
	if calls := harness.provider.CallCount(); calls != 2 {
		t.Fatalf("provider calls after workspace A full refresh = %d, want 2", calls)
	}
	snapshotA, err := harness.store.GetLatestSnapshot(context.Background(), testWorkspaceID, credentialA.ID)
	if err != nil || snapshotA == nil {
		t.Fatalf("workspace A snapshot = %+v, %v", snapshotA, err)
	}

	// Scheduled scan fans out both workspaces.
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.clock.Advance(5 * time.Minute)
	harness.engine.runDue(context.Background(), harness.clock.Now())
	harness.waitIdle()
	if calls := harness.provider.CallCount(); calls != 4 {
		t.Fatalf("scheduled runDue provider calls = %d, want 4 (A and B)", calls)
	}
	if auditsB, err := harness.store.ListSyncAuditLogs(context.Background(), wsB, "", 10); err != nil || len(auditsB) != 2 {
		t.Fatalf("workspace B scheduled audits = %+v, %v", auditsB, err)
	}
}
