package storage

import (
	"context"
	"testing"
	"time"
)

func TestCacheHitIncrementAndStats(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	day := time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC).Unix()

	hits, upstreamCalls, err := store.CacheHitStats(ctx, day)
	if err != nil || hits != 0 || upstreamCalls != 0 {
		t.Fatalf("empty stats = %d/%d, %v", hits, upstreamCalls, err)
	}

	for i := 0; i < 2; i++ {
		if err := store.IncrementCacheHit(ctx, "rest", day); err != nil {
			t.Fatalf("increment rest: %v", err)
		}
	}
	if err := store.IncrementCacheHit(ctx, "mcp", day); err != nil {
		t.Fatalf("increment mcp: %v", err)
	}
	// A previous day must not leak into today's ratio.
	if err := store.IncrementCacheHit(ctx, "rest", day-86400); err != nil {
		t.Fatalf("increment yesterday: %v", err)
	}

	credential := sampleCredential("cred-cache", "Cache", "glm", 0)
	if err := store.CreateCredential(ctx, testWorkspaceID, &credential); err != nil {
		t.Fatalf("create credential: %v", err)
	}
	for _, entry := range []SyncAuditLog{
		{CredentialID: "cred-cache", TriggerType: "scheduled", Status: "ok", DurationMS: 5, CreatedAt: day + 60},
		{CredentialID: "cred-cache", TriggerType: "manual", Status: "skipped_cooldown", DurationMS: 0, CreatedAt: day + 120},
	} {
		if _, err := store.AppendSyncAudit(ctx, testWorkspaceID, entry); err != nil {
			t.Fatalf("append audit: %v", err)
		}
	}

	hits, upstreamCalls, err = store.CacheHitStats(ctx, day)
	if err != nil {
		t.Fatalf("stats: %v", err)
	}
	if hits != 3 {
		t.Fatalf("hits = %d, want 3", hits)
	}
	if upstreamCalls != 1 {
		t.Fatalf("upstreamCalls = %d, want 1 (cooldown skips excluded)", upstreamCalls)
	}
}

func TestSyncHealthStatsSince(t *testing.T) {
	store := newTestStore(t)
	ctx := context.Background()
	now := time.Date(2026, 12, 2, 10, 0, 0, 0, time.UTC).Unix()
	since := now - 86400

	empty, err := store.SyncHealthStatsSince(ctx, testWorkspaceID, since)
	if err != nil {
		t.Fatalf("empty SyncHealthStatsSince: %v", err)
	}
	if empty.Total != 0 || empty.Failed != 0 || empty.SuccessRate() != nil {
		t.Fatalf("empty stats = %+v (rate=%v), want 0/0/nil", empty, empty.SuccessRate())
	}

	credential := sampleCredential("cred-sync-health", "Sync Health", "glm", 0)
	if err := store.CreateCredential(ctx, testWorkspaceID, &credential); err != nil {
		t.Fatalf("create credential: %v", err)
	}

	entries := []SyncAuditLog{
		// Outside 24h window -> excluded
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "error", DurationMS: 10, CreatedAt: since - 1},
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "ok", DurationMS: 10, CreatedAt: since - 120},
		// Cooldown skip inside window -> excluded
		{CredentialID: "cred-sync-health", TriggerType: "manual", Status: "skipped_cooldown", DurationMS: 0, CreatedAt: now - 30},
		// Inclusive boundary (exactly 24h ago) + inside window -> counted
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "ok", DurationMS: 15, CreatedAt: since},
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "ok", DurationMS: 18, CreatedAt: now - 3600},
		{CredentialID: "cred-sync-health", TriggerType: "manual", Status: "ok", DurationMS: 22, CreatedAt: now - 120},
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "rate_limited", DurationMS: 30, CreatedAt: now - 90},
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "unauthorized", DurationMS: 25, CreatedAt: now - 60},
		{CredentialID: "cred-sync-health", TriggerType: "scheduled", Status: "error", DurationMS: 40, CreatedAt: now - 15},
	}
	for _, entry := range entries {
		if _, err := store.AppendSyncAudit(ctx, testWorkspaceID, entry); err != nil {
			t.Fatalf("append audit: %v", err)
		}
	}

	stat, err := store.SyncHealthStatsSince(ctx, testWorkspaceID, since)
	if err != nil {
		t.Fatalf("SyncHealthStatsSince: %v", err)
	}
	if stat.Total != 6 {
		t.Fatalf("Total = %d, want 6", stat.Total)
	}
	if stat.Failed != 3 {
		t.Fatalf("Failed = %d, want 3", stat.Failed)
	}
	rate := stat.SuccessRate()
	if rate == nil || *rate != 0.5 {
		t.Fatalf("SuccessRate = %v, want 0.5", rate)
	}
}
