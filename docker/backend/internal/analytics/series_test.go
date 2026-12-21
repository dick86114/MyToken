package analytics

import (
	"context"
	"path/filepath"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

func TestTruncateToBucketUsesLocalBoundaries(t *testing.T) {
	loc, err := time.LoadLocation("Asia/Shanghai")
	if err != nil {
		t.Skipf("timezone unavailable: %v", err)
	}
	at := time.Date(2026, 12, 1, 10, 42, 0, 0, loc)
	unix := at.Unix()

	hour := time.Unix(TruncateToBucket(unix, 3600, loc), 0).In(loc)
	if hour.Hour() != 10 || hour.Minute() != 0 {
		t.Fatalf("hour bucket = %v, want 10:00", hour)
	}
	sixHours := time.Unix(TruncateToBucket(unix, 6*3600, loc), 0).In(loc)
	if sixHours.Hour() != 6 || sixHours.Minute() != 0 {
		t.Fatalf("6h bucket = %v, want 06:00", sixHours)
	}
	day := time.Unix(TruncateToBucket(unix, 86400, loc), 0).In(loc)
	if day.Hour() != 0 || day.Day() != 1 || day.Month() != time.December {
		t.Fatalf("day bucket = %v, want local midnight", day)
	}
}

func TestBucketRawSamples(t *testing.T) {
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	samples := []storage.UsageSample{
		{SampledAt: base.Unix(), UsedPercent: floatPointer(20), BalanceValue: floatPointer(100)},
		{SampledAt: base.Add(2 * time.Minute).Unix(), UsedPercent: floatPointer(40), BalanceValue: floatPointer(90)},
		{SampledAt: base.Add(7 * time.Minute).Unix(), UsedPercent: floatPointer(30), BalanceValue: floatPointer(95)},
	}
	points := bucketRawSamples(samples, base.Unix(), base.Add(time.Hour).Unix(), 300, time.UTC)
	if len(points) != 2 {
		t.Fatalf("points = %d, want 2", len(points))
	}
	first := points[0]
	if first.Percent == nil || *first.Percent != 30 {
		t.Fatalf("first percent = %v, want 30 (average)", first.Percent)
	}
	if first.MinPercent == nil || *first.MinPercent != 20 || first.MaxPercent == nil || *first.MaxPercent != 40 {
		t.Fatalf("first min/max = %v/%v, want 20/40", first.MinPercent, first.MaxPercent)
	}
	if first.Balance == nil || *first.Balance != 90 {
		t.Fatalf("first close balance = %v, want 90", first.Balance)
	}
	if first.Count != 2 {
		t.Fatalf("first count = %d, want 2", first.Count)
	}
	second := points[1]
	if second.Percent == nil || *second.Percent != 30 || second.Count != 1 {
		t.Fatalf("second point = %+v, want percent 30 count 1", second)
	}
}

func TestBucketHourlyRollupsWeightsAveragesBySampleCount(t *testing.T) {
	base := time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC)
	rollups := []storage.HourlyRollup{
		{BucketStart: base.Unix(), AvgPercent: floatPointer(20), MinPercent: floatPointer(10), MaxPercent: floatPointer(30), CloseBalance: floatPointer(80), SampleCount: 10},
		{BucketStart: base.Add(time.Hour).Unix(), AvgPercent: floatPointer(40), MinPercent: floatPointer(30), MaxPercent: floatPointer(50), CloseBalance: floatPointer(70), SampleCount: 30},
	}
	points := bucketHourlyRollups(rollups, base.Unix(), base.Add(6*time.Hour).Unix(), 6*3600, time.UTC)
	if len(points) != 1 {
		t.Fatalf("points = %d, want 1", len(points))
	}
	point := points[0]
	wantAverage := (20.0*10 + 40.0*30) / 40
	if point.Percent == nil || *point.Percent != wantAverage {
		t.Fatalf("weighted average = %v, want %v", point.Percent, wantAverage)
	}
	if point.MinPercent == nil || *point.MinPercent != 10 || point.MaxPercent == nil || *point.MaxPercent != 50 {
		t.Fatalf("min/max = %v/%v, want 10/50", point.MinPercent, point.MaxPercent)
	}
	if point.Balance == nil || *point.Balance != 70 {
		t.Fatalf("close balance = %v, want 70", point.Balance)
	}
}

func TestSeriesIncludesUnrolledYesterdayBeforeDailyMaintenance(t *testing.T) {
	loc := time.FixedZone("Asia/Shanghai", 8*3600)
	// Simulate 2026-12-03 00:05 local time (before 00:15 daily rollup runs).
	now := time.Date(2026, 12, 3, 0, 5, 0, 0, loc)
	day1 := time.Date(2026, 12, 1, 0, 0, 0, 0, loc)
	day2 := time.Date(2026, 12, 2, 0, 0, 0, 0, loc)
	day3 := time.Date(2026, 12, 3, 0, 0, 0, 0, loc)

	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "series-gap.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })

	cred := model.Credential{
		ID: "cred-gap", Name: "Gap", ProviderID: "glm", CredentialKind: "apiKey",
		EncryptedSecret: []byte("sec"), SecretMasked: "sk-****", Enabled: true, RefreshIntervalSec: 300,
	}
	if err := store.CreateCredential(context.Background(), testWorkspaceID, &cred); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	// Day 1 is in daily rollup; Day 2 (yesterday) is ONLY in raw samples; Day 3 (today 00:02) has a raw sample.
	avg1 := 35.0
	if err := store.UpsertDailyRollups(context.Background(), testWorkspaceID, []storage.DailyRollup{{
		CredentialID: cred.ID,
		MetricID:     "fiveHour",
		DayStart:     day1.Unix(),
		AvgPercent:   &avg1,
	}}); err != nil {
		t.Fatalf("UpsertDailyRollups: %v", err)
	}
	p2 := 55.0
	p3 := 10.0
	if err := store.InsertUsageSamples(context.Background(), testWorkspaceID, cred.ID, []model.NormalizedUsageMetric{{
		ID: "fiveHour", Semantic: model.SemanticUsedQuota, UsedPercent: &p2,
	}}, day2.Add(14*time.Hour).Unix()); err != nil {
		t.Fatalf("InsertUsageSamples day2: %v", err)
	}
	if err := store.InsertUsageSamples(context.Background(), testWorkspaceID, cred.ID, []model.NormalizedUsageMetric{{
		ID: "fiveHour", Semantic: model.SemanticUsedQuota, UsedPercent: &p3,
	}}, day3.Add(2*time.Minute).Unix()); err != nil {
		t.Fatalf("InsertUsageSamples day3: %v", err)
	}

	svc, err := New(Options{Store: store, Location: loc, Now: func() time.Time { return now }})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}
	res, err := svc.Series(context.Background(), testWorkspaceID, cred.ID, "fiveHour", day1.Unix(), now.Unix(), 86400)
	if err != nil {
		t.Fatalf("Series: %v", err)
	}
	if len(res.Points) != 3 {
		t.Fatalf("expected all 3 days (day1 rollup + unrolled day2 raw + day3 raw), got %d: %+v", len(res.Points), res.Points)
	}
	if res.Points[0].T != day1.Unix() || res.Points[1].T != day2.Unix() || res.Points[2].T != day3.Unix() {
		t.Fatalf("unexpected bucket timestamps: %+v", res.Points)
	}
}

func TestDownsampleSeriesPointsPreservesResetsAndExtrema(t *testing.T) {
	points := make([]SeriesPoint, 0, 120)
	for i := 0; i < 120; i++ {
		pct := float64((i % 50) * 2) // resets from 98 -> 0 at i=50 and i=100
		if i == 25 {
			pct = 99.5
		}
		points = append(points, SeriesPoint{
			T:          int64(1000 + i*60),
			Percent:    &pct,
			MinPercent: &pct,
			MaxPercent: &pct,
			Count:      1,
		})
	}

	sampled := DownsampleSeriesPoints(points, 30)
	if len(sampled) > 30 {
		t.Fatalf("downsampled length = %d, want <= 30", len(sampled))
	}
	if sampled[0].T != points[0].T || sampled[len(sampled)-1].T != points[len(points)-1].T {
		t.Fatalf("endpoints not preserved: first=%d last=%d", sampled[0].T, sampled[len(sampled)-1].T)
	}

	hasResetBoundary := false
	for i := 1; i < len(sampled); i++ {
		if sampled[i-1].Percent != nil && sampled[i].Percent != nil &&
			*sampled[i-1].Percent >= 95 && *sampled[i].Percent <= 5 {
			hasResetBoundary = true
			break
		}
	}
	if !hasResetBoundary {
		t.Fatalf("expected cycle reset peak->trough boundary to be preserved")
	}

	hasPeak := false
	for _, pt := range sampled {
		if pt.Percent != nil && *pt.Percent == 99.5 {
			hasPeak = true
			break
		}
	}
	if !hasPeak {
		t.Fatalf("expected interior peak 99.5 to be preserved")
	}
}

func TestSeriesForWindowShortRawAndLongStitched(t *testing.T) {
	loc := time.UTC
	now := time.Date(2026, 12, 31, 12, 0, 0, 0, loc)
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "window.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })

	cred := model.Credential{
		ID: "cred-win", Name: "Win", ProviderID: "glm", CredentialKind: "apiKey",
		EncryptedSecret: []byte("sec"), SecretMasked: "sk-****", Enabled: true, RefreshIntervalSec: 300,
	}
	if err := store.CreateCredential(context.Background(), testWorkspaceID, &cred); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}

	// Short 30m fine raw samples (every 1m)
	for i := 0; i < 15; i++ {
		p := float64(10 + i*2)
		at := now.Add(-time.Duration(28-i*2) * time.Minute).Unix()
		if err := store.InsertUsageSamples(context.Background(), testWorkspaceID, cred.ID, []model.NormalizedUsageMetric{{
			ID: "fiveHour", Semantic: model.SemanticUsedQuota, UsedPercent: &p,
		}}, at); err != nil {
			t.Fatalf("InsertUsageSamples: %v", err)
		}
	}

	// Older daily rollup (-25d), recent hourly rollup (-3d), plus today raw
	dayOld := time.Date(2026, 12, 6, 0, 0, 0, 0, loc).Unix()
	avgOld := 40.0
	if err := store.UpsertDailyRollups(context.Background(), testWorkspaceID, []storage.DailyRollup{{
		CredentialID: cred.ID, MetricID: "fiveHour", DayStart: dayOld, AvgPercent: &avgOld,
	}}); err != nil {
		t.Fatalf("UpsertDailyRollups: %v", err)
	}
	hourMid := time.Date(2026, 12, 28, 10, 0, 0, 0, loc).Unix()
	avgMid := 65.0
	if err := store.UpsertHourlyRollups(context.Background(), testWorkspaceID, []storage.HourlyRollup{{
		CredentialID: cred.ID, MetricID: "fiveHour", BucketStart: hourMid, AvgPercent: &avgMid, SampleCount: 12,
	}}); err != nil {
		t.Fatalf("UpsertHourlyRollups: %v", err)
	}

	svc, err := New(Options{Store: store, Location: loc, Now: func() time.Time { return now }})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}

	shortRes, err := svc.SeriesForWindow(context.Background(), testWorkspaceID, cred.ID, "fiveHour", now.Add(-30*time.Minute).Unix(), now.Unix(), 30, 180)
	if err != nil {
		t.Fatalf("SeriesForWindow 30m: %v", err)
	}
	if shortRes.Source != "raw" || len(shortRes.Points) != 15 {
		t.Fatalf("30m series = source=%q len=%d, want raw/15", shortRes.Source, len(shortRes.Points))
	}

	longRes, err := svc.SeriesForWindow(context.Background(), testWorkspaceID, cred.ID, "fiveHour", now.Add(-30*24*time.Hour).Unix(), now.Unix(), 43200, 180)
	if err != nil {
		t.Fatalf("SeriesForWindow 30d: %v", err)
	}
	if longRes.Source != "mixed" || len(longRes.Points) < 3 {
		t.Fatalf("30d stitched series = source=%q len=%d, want mixed/>=3", longRes.Source, len(longRes.Points))
	}
}
