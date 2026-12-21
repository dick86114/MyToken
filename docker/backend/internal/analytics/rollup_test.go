package analytics

import (
	"context"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

func percentMetric(id string, percent float64, resetAt int64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:          id,
		Label:       id,
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: &percent,
		ResetAt:     &resetAt,
		Currency:    "",
	}
}

func insertSamples(t *testing.T, store *storage.Store, credentialID string, at int64, metrics ...model.NormalizedUsageMetric) {
	t.Helper()
	if err := store.InsertUsageSamples(context.Background(), testWorkspaceID, credentialID, metrics, at); err != nil {
		t.Fatalf("InsertUsageSamples: %v", err)
	}
}

func TestRunMaintenanceAggregatesAndIsIdempotent(t *testing.T) {
	now := time.Date(2026, 12, 3, 0, 15, 0, 0, time.UTC)
	service, store := newTestService(t, now)
	credential := createTestCredential(t, store, "rollup-cred")

	dayOne := time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC)
	dayTwo := time.Date(2026, 12, 2, 0, 0, 0, 0, time.UTC)

	insertSamples(t, store, credential.ID, dayOne.Add(10*time.Hour).Unix(),
		percentMetric("fiveHour", 50, 1000))
	insertSamples(t, store, credential.ID, dayOne.Add(10*time.Hour+5*time.Minute).Unix(),
		percentMetric("fiveHour", 94, 1000))
	insertSamples(t, store, credential.ID, dayOne.Add(10*time.Hour+10*time.Minute).Unix(),
		percentMetric("fiveHour", 96, 1000))
	insertSamples(t, store, credential.ID, dayOne.Add(10*time.Hour+15*time.Minute).Unix(),
		percentMetric("fiveHour", 97, 1000))
	insertSamples(t, store, credential.ID, dayOne.Add(11*time.Hour).Unix(),
		percentMetric("fiveHour", 30, 2000))
	insertSamples(t, store, credential.ID, dayTwo.Add(9*time.Hour).Unix(),
		percentMetric("fiveHour", 94, 2000))
	insertSamples(t, store, credential.ID, dayTwo.Add(9*time.Hour+5*time.Minute).Unix(),
		percentMetric("fiveHour", 96, 2000))

	insertSamples(t, store, credential.ID, dayOne.Unix(), balanceMetric(100))
	insertSamples(t, store, credential.ID, dayOne.Add(12*time.Hour).Unix(), balanceMetric(90))
	insertSamples(t, store, credential.ID, dayOne.Add(23*time.Hour).Unix(), balanceMetric(88))
	insertSamples(t, store, credential.ID, dayTwo.Unix(), balanceMetric(88))
	insertSamples(t, store, credential.ID, dayTwo.Add(12*time.Hour).Unix(), balanceMetric(80))
	insertSamples(t, store, credential.ID, dayTwo.Add(23*time.Hour).Unix(), balanceMetric(78))

	result, err := service.RunMaintenance(context.Background(), now)
	if err != nil {
		t.Fatalf("RunMaintenance: %v", err)
	}
	if result.HourlyRollups == 0 || result.DailyRollups == 0 {
		t.Fatalf("maintenance produced no rollups: %+v", result)
	}

	hours, err := store.ListHourlyRollups(context.Background(), testWorkspaceID, credential.ID, "fiveHour",
		dayOne.Unix(), dayTwo.Add(24*time.Hour).Unix())
	if err != nil {
		t.Fatalf("ListHourlyRollups: %v", err)
	}
	byHour := make(map[int64]storage.HourlyRollup)
	for _, hour := range hours {
		byHour[hour.BucketStart] = hour
	}
	hitHour := byHour[dayOne.Add(10*time.Hour).Unix()]
	if hitHour.SampleCount != 4 || hitHour.HitCount != 1 {
		t.Fatalf("hit hour = %+v, want 4 samples and 1 hit", hitHour)
	}
	if hitHour.MinPercent == nil || *hitHour.MinPercent != 50 ||
		hitHour.MaxPercent == nil || *hitHour.MaxPercent != 97 ||
		hitHour.AvgPercent == nil || *hitHour.AvgPercent != 84.25 {
		t.Fatalf("hit hour percent stats = %+v", hitHour)
	}
	secondDayHour := byHour[dayTwo.Add(9*time.Hour).Unix()]
	if secondDayHour.HitCount != 1 || secondDayHour.SampleCount != 2 {
		t.Fatalf("second hit hour = %+v, want 1 hit from 2 samples", secondDayHour)
	}

	days, err := store.ListDailyRollups(context.Background(), testWorkspaceID, credential.ID, "fiveHour",
		dayOne.Unix(), dayTwo.Unix())
	if err != nil {
		t.Fatalf("ListDailyRollups: %v", err)
	}
	daily := make(map[int64]storage.DailyRollup)
	for _, day := range days {
		daily[day.DayStart] = day
	}
	firstDay := daily[dayOne.Unix()]
	if firstDay.HitCount != 1 {
		t.Fatalf("day one hitCount = %d, want 1", firstDay.HitCount)
	}
	if firstDay.AvgPercent == nil || *firstDay.AvgPercent != 73.4 {
		t.Fatalf("day one avg = %v, want 73.4", firstDay.AvgPercent)
	}

	balanceDays, err := store.ListDailyRollups(context.Background(), testWorkspaceID, credential.ID, "balance",
		dayOne.Unix(), dayTwo.Unix())
	if err != nil {
		t.Fatalf("ListDailyRollups(balance): %v", err)
	}
	balanceDaily := make(map[int64]storage.DailyRollup)
	for _, day := range balanceDays {
		balanceDaily[day.DayStart] = day
	}
	if got := balanceDaily[dayOne.Unix()]; got.OpenBalance == nil || *got.OpenBalance != 100 ||
		got.CloseBalance == nil || *got.CloseBalance != 88 || got.ConsumedAmount != 12 || got.RechargeDelta != 0 {
		t.Fatalf("day one balance = %+v, want open 100 close 88 consumed 12", got)
	}
	if got := balanceDaily[dayTwo.Unix()]; got.OpenBalance == nil || *got.OpenBalance != 88 ||
		got.CloseBalance == nil || *got.CloseBalance != 78 || got.ConsumedAmount != 10 {
		t.Fatalf("day two balance = %+v, want open 88 close 78 consumed 10", got)
	}

	// Running again must not duplicate buckets or change values.
	if _, err := service.RunMaintenance(context.Background(), now); err != nil {
		t.Fatalf("second RunMaintenance: %v", err)
	}
	hoursAgain, err := store.ListHourlyRollups(context.Background(), testWorkspaceID, credential.ID, "fiveHour",
		dayOne.Unix(), dayTwo.Add(24*time.Hour).Unix())
	if err != nil {
		t.Fatalf("ListHourlyRollups again: %v", err)
	}
	if len(hoursAgain) != len(hours) {
		t.Fatalf("hourly rows = %d after rerun, want %d", len(hoursAgain), len(hours))
	}
	daysAgain, err := store.ListDailyRollups(context.Background(), testWorkspaceID, credential.ID, "fiveHour",
		dayOne.Unix(), dayTwo.Unix())
	if err != nil {
		t.Fatalf("ListDailyRollups again: %v", err)
	}
	if len(daysAgain) != len(days) {
		t.Fatalf("daily rows = %d after rerun, want %d", len(daysAgain), len(days))
	}
}

func TestRunMaintenanceAppliesRetentionAndCheckpoints(t *testing.T) {
	now := time.Date(2026, 12, 3, 0, 15, 0, 0, time.UTC)
	service, store := newTestService(t, now)
	credential := createTestCredential(t, store, "retention-cred")
	ctx := context.Background()

	insertSamples(t, store, credential.ID, now.Add(-10*24*time.Hour).Unix(), percentMetric("old", 50, 1000))
	insertSamples(t, store, credential.ID, now.Add(-time.Hour).Unix(), percentMetric("recent", 60, 2000))

	if _, err := store.AppendSyncAudit(ctx, testWorkspaceID, storage.SyncAuditLog{
		CredentialID: credential.ID,
		TriggerType:  "scheduled",
		Status:       "ok",
		CreatedAt:    now.Add(-20 * 24 * time.Hour).Unix(),
	}); err != nil {
		t.Fatalf("AppendSyncAudit old: %v", err)
	}
	if _, err := store.AppendSyncAudit(ctx, testWorkspaceID, storage.SyncAuditLog{
		CredentialID: credential.ID,
		TriggerType:  "scheduled",
		Status:       "ok",
		CreatedAt:    now.Add(-time.Hour).Unix(),
	}); err != nil {
		t.Fatalf("AppendSyncAudit recent: %v", err)
	}

	oldHourly := now.Add(-100 * 24 * time.Hour).Unix()
	oldDaily := now.Add(-400 * 24 * time.Hour).Unix()
	if err := store.UpsertHourlyRollups(ctx, testWorkspaceID, []storage.HourlyRollup{{
		CredentialID: credential.ID, MetricID: "old", BucketStart: oldHourly, SampleCount: 1,
	}}); err != nil {
		t.Fatalf("UpsertHourlyRollups: %v", err)
	}
	if err := store.UpsertDailyRollups(ctx, testWorkspaceID, []storage.DailyRollup{{
		CredentialID: credential.ID, MetricID: "old", DayStart: oldDaily,
	}}); err != nil {
		t.Fatalf("UpsertDailyRollups: %v", err)
	}

	result, err := service.RunMaintenance(ctx, now)
	if err != nil {
		t.Fatalf("RunMaintenance: %v", err)
	}
	if result.Retention.RawSamples == 0 {
		t.Fatalf("raw retention deleted nothing")
	}
	if result.Retention.HourlyRollups == 0 || result.Retention.DailyRollups == 0 {
		t.Fatalf("rollup retention = %+v, want deletions", result.Retention)
	}
	if result.Retention.SyncAuditLogs == 0 {
		t.Fatalf("audit retention deleted nothing")
	}

	oldSamples, err := store.ListRawSamples(ctx, testWorkspaceID, credential.ID, "old", 0, now.Unix())
	if err != nil {
		t.Fatalf("ListRawSamples old: %v", err)
	}
	if len(oldSamples) != 0 {
		t.Fatalf("old raw samples = %d, want 0", len(oldSamples))
	}
	recentSamples, err := store.ListRawSamples(ctx, testWorkspaceID, credential.ID, "recent", 0, now.Unix())
	if err != nil {
		t.Fatalf("ListRawSamples recent: %v", err)
	}
	if len(recentSamples) != 1 {
		t.Fatalf("recent raw samples = %d, want 1", len(recentSamples))
	}
	oldHours, err := store.ListHourlyRollups(ctx, testWorkspaceID, credential.ID, "old", oldHourly, oldHourly)
	if err != nil {
		t.Fatalf("ListHourlyRollups old: %v", err)
	}
	if len(oldHours) != 0 {
		t.Fatalf("old hourly rollups = %d, want 0", len(oldHours))
	}
}

func TestShouldRunMaintenanceUsesLocationTimezone(t *testing.T) {
	shanghai := time.FixedZone("Asia/Shanghai", 8*3600)
	// 16:15 UTC == 00:15 +08:00 next day in Shanghai -> must trigger in Shanghai!
	utcTime := time.Date(2026, 12, 1, 16, 15, 0, 0, time.UTC)
	day, ok := shouldRunMaintenance(utcTime, shanghai, 0)
	if !ok {
		t.Fatal("expected maintenance trigger at 16:15Z (00:15+08:00)")
	}
	wantDay := time.Date(2026, 12, 2, 0, 0, 0, 0, shanghai).Unix()
	if day != wantDay {
		t.Fatalf("day = %d, want %d", day, wantDay)
	}
	if _, again := shouldRunMaintenance(utcTime.Add(5*time.Minute), shanghai, day); again {
		t.Fatal("same local day must not trigger twice")
	}
	// 00:15 UTC == 08:15 +08:00 -> must NOT trigger when location is Shanghai.
	if _, wrongHour := shouldRunMaintenance(time.Date(2026, 12, 2, 0, 15, 0, 0, time.UTC), shanghai, 0); wrongHour {
		t.Fatal("08:15 local must not trigger daily maintenance")
	}
}
