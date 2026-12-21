package analytics

import (
	"context"
	"time"

	"github.com/mytoken/server/internal/storage"
)

// HitThreshold is the utilization level that counts as a cycle limit hit
// (shared/provider-contracts criticalUsedPercent).
const HitThreshold = 95.0

// CountHits counts first crossings from below the critical threshold to at or
// above it. Samples are deduplicated by (credential, metric, reset_at): a cycle
// that produces many 5-minute samples above 95% counts once.
func CountHits(samples []storage.UsageSample) int {
	return len(hitTimestamps(samples))
}

// hitTimestamps returns the timestamp of every counted crossing, oldest first,
// so the rollup job can assign each hit to its hour/day bucket.
func hitTimestamps(samples []storage.UsageSample) []int64 {
	hits := make([]int64, 0)
	counted := make(map[int64]bool)
	var activeReset int64
	var previous *float64

	for _, sample := range samples {
		if sample.UsedPercent == nil || sample.ResetAt == nil || *sample.ResetAt <= 0 {
			continue
		}
		reset := *sample.ResetAt
		if reset != activeReset {
			activeReset = reset
			previous = nil
		}
		percent := *sample.UsedPercent
		if !counted[reset] && previous != nil && *previous < HitThreshold && percent >= HitThreshold {
			counted[reset] = true
			hits = append(hits, sample.SampledAt)
		}
		previous = floatPointer(percent)
	}
	return hits
}

// Last7DayHits returns the deduplicated cycle-limit hits of the trailing seven
// days for one credential metric.
func (s *Service) Last7DayHits(ctx context.Context, workspaceID, credentialID, metricID string, now time.Time) (int, error) {
	samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID,
		now.Add(-7*24*time.Hour).Unix(), now.Unix())
	if err != nil {
		return 0, err
	}
	return CountHits(samples), nil
}
