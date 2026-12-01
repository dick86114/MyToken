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
	if err := store.CreateCredential(ctx, &credential); err != nil {
		t.Fatalf("create credential: %v", err)
	}
	for _, entry := range []SyncAuditLog{
		{CredentialID: "cred-cache", TriggerType: "scheduled", Status: "ok", DurationMS: 5, CreatedAt: day + 60},
		{CredentialID: "cred-cache", TriggerType: "manual", Status: "skipped_cooldown", DurationMS: 0, CreatedAt: day + 120},
	} {
		if _, err := store.AppendSyncAudit(ctx, entry); err != nil {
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
