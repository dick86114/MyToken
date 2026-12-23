package api

import (
	"context"
	"sync"
	"time"

	"github.com/mytoken/server/internal/insights"
)

// Per-workspace admission limits for paid AI model calls (insights and
// selection advice). They are applied only on cache misses, after the cache
// lookup, so cached polling never consumes the budget. Viewer read access is
// preserved but bounded by these limits.
const (
	defaultLLMCallsPerWindowPerWorkspace = 10
	defaultLLMConcurrentPerWorkspace     = 2
	llmAdmissionWindowSeconds            = 60
	llmAdmissionMaxBuckets               = 4096
)

// llmCallAdmission implements insights.CallAdmission with a fixed-window
// per-workspace call counter and a per-workspace in-flight semaphore.
type llmCallAdmission struct {
	now               func() time.Time
	maxCallsPerWindow int
	maxConcurrent     int

	mu      sync.Mutex
	buckets map[string]*llmAdmissionBucket
}

type llmAdmissionBucket struct {
	windowStart int64
	calls       int
	inFlight    int
}

func newLLMCallAdmission(now func() time.Time) *llmCallAdmission {
	if now == nil {
		now = time.Now
	}
	return &llmCallAdmission{
		now:               now,
		maxCallsPerWindow: defaultLLMCallsPerWindowPerWorkspace,
		maxConcurrent:     defaultLLMConcurrentPerWorkspace,
		buckets:           make(map[string]*llmAdmissionBucket),
	}
}

// Admit reserves one model call for workspaceID. It is non-blocking: when the
// workspace is at its concurrency or frequency limit it returns a
// *insights.RateLimitError so callers get 429 instead of queued goroutines.
func (a *llmCallAdmission) Admit(_ context.Context, workspaceID string) (func(), error) {
	now := a.now()
	windowStart := now.Unix() / llmAdmissionWindowSeconds * llmAdmissionWindowSeconds

	a.mu.Lock()
	if a.buckets == nil {
		a.buckets = make(map[string]*llmAdmissionBucket)
	}
	bucket := a.buckets[workspaceID]
	if bucket == nil {
		bucket = &llmAdmissionBucket{}
		a.buckets[workspaceID] = bucket
	}
	if bucket.windowStart != windowStart {
		bucket.windowStart = windowStart
		bucket.calls = 0
	}
	if bucket.inFlight >= a.maxConcurrent {
		a.mu.Unlock()
		return nil, &insights.RateLimitError{RetryAfter: time.Second}
	}
	if bucket.calls >= a.maxCallsPerWindow {
		retryAfter := time.Duration(windowStart+llmAdmissionWindowSeconds-now.Unix()) * time.Second
		if retryAfter <= 0 {
			retryAfter = time.Second
		}
		a.mu.Unlock()
		return nil, &insights.RateLimitError{RetryAfter: retryAfter}
	}
	bucket.calls++
	bucket.inFlight++
	if len(a.buckets) > llmAdmissionMaxBuckets {
		for key, entry := range a.buckets {
			if entry.inFlight == 0 && entry.windowStart < windowStart {
				delete(a.buckets, key)
			}
		}
	}
	a.mu.Unlock()

	var once sync.Once
	release := func() {
		once.Do(func() {
			a.mu.Lock()
			if current := a.buckets[workspaceID]; current != nil && current.inFlight > 0 {
				current.inFlight--
			}
			a.mu.Unlock()
		})
	}
	return release, nil
}
