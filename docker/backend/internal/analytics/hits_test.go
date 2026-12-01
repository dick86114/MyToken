package analytics

import (
	"testing"

	"github.com/mytoken/server/internal/storage"
)

func sample(percent float64, resetAt int64, at int64) storage.UsageSample {
	return storage.UsageSample{
		CredentialID: "cred",
		MetricID:     "fiveHour",
		Semantic:     "usedQuota",
		UsedPercent:  floatPointer(percent),
		ResetAt:      &resetAt,
		SampledAt:    at,
	}
}

func TestCountHitsDeduplicatesWithinCycle(t *testing.T) {
	samples := []storage.UsageSample{
		sample(50, 1000, 10),
		sample(94, 1000, 20),
		sample(95.2, 1000, 30), // first crossing -> 1
		sample(97, 1000, 40),   // same cycle -> still 1
		sample(99, 1000, 50),
		sample(30, 2000, 60), // new cycle, no crossing yet
		sample(96, 2000, 70), // second cycle crossing -> 1
		sample(97, 2000, 80), // duplicate -> ignored
	}
	if got := CountHits(samples); got != 2 {
		t.Fatalf("CountHits = %d, want 2", got)
	}
}

func TestCountHitsIgnoresCyclesWithoutObservedCrossing(t *testing.T) {
	samples := []storage.UsageSample{
		sample(96, 3000, 10), // cycle starts already above the line
		sample(97, 3000, 20),
	}
	if got := CountHits(samples); got != 0 {
		t.Fatalf("CountHits = %d, want 0", got)
	}
}

func TestCountHitsIgnoresSamplesWithoutReset(t *testing.T) {
	samples := []storage.UsageSample{
		{CredentialID: "cred", MetricID: "fiveHour", UsedPercent: floatPointer(90), SampledAt: 10},
		{CredentialID: "cred", MetricID: "fiveHour", UsedPercent: floatPointer(97), SampledAt: 20},
	}
	if got := CountHits(samples); got != 0 {
		t.Fatalf("CountHits = %d, want 0", got)
	}
}

func TestHitTimestampsReturnsCrossingSampleTime(t *testing.T) {
	samples := []storage.UsageSample{
		sample(80, 1000, 10),
		sample(95, 1000, 20),
		sample(30, 2000, 30),
		sample(99, 2000, 40),
	}
	hits := hitTimestamps(samples)
	if len(hits) != 2 {
		t.Fatalf("hitTimestamps = %v, want 2 entries", hits)
	}
	if hits[0] != 20 || hits[1] != 40 {
		t.Fatalf("hit timestamps = %v, want [20 40]", hits)
	}
}
