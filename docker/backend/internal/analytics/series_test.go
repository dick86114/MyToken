package analytics

import (
	"testing"
	"time"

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
