package insights

import (
	"context"
	"errors"
	"testing"
	"time"
)

func TestInsightsCacheLRUCapacityEvictionAndExpiry(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	service, err := NewService(Options{Now: func() time.Time { return now }})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	future := now.Add(10 * time.Minute)
	for index := 0; index < maxCacheEntries; index++ {
		service.store(cacheKeyForTest(index), cacheEntry{
			result:      Result{Summary: cacheKeyForTest(index)},
			generatedAt: now.Unix(),
			expiresAt:   future,
		})
	}
	if got := len(service.cache); got != maxCacheEntries {
		t.Fatalf("cache size = %d, want %d", got, maxCacheEntries)
	}

	// A cache hit refreshes the LRU position of that entry.
	if _, ok := service.lookup(cacheKeyForTest(1), now); !ok {
		t.Fatal("first entry missing before eviction")
	}
	service.store("key-new", cacheEntry{
		result:      Result{Summary: "new"},
		generatedAt: now.Unix(),
		expiresAt:   future,
	})
	if got := len(service.cache); got != maxCacheEntries {
		t.Fatalf("cache size after insert = %d, want %d", got, maxCacheEntries)
	}
	if _, ok := service.lookup(cacheKeyForTest(0), now); ok {
		t.Fatal("least recently used entry was not evicted")
	}
	if _, ok := service.lookup(cacheKeyForTest(1), now); !ok {
		t.Fatal("recently accessed entry was evicted instead of the LRU victim")
	}
	if _, ok := service.lookup("key-new", now); !ok {
		t.Fatal("newly stored entry missing")
	}

	// Expired entries are misses and are removed; zero expiry is not eternal.
	service.store("expired", cacheEntry{
		result:    Result{Summary: "old"},
		expiresAt: now.Add(time.Minute),
	})
	if _, ok := service.lookup("expired", now.Add(2*time.Minute)); ok {
		t.Fatal("expired cache entry was returned")
	}
	if _, exists := service.cache["expired"]; exists {
		t.Fatal("expired cache entry was not deleted on lookup")
	}
	service.store("zero-expiry", cacheEntry{result: Result{Summary: "legacy"}})
	if _, ok := service.lookup("zero-expiry", now); ok {
		t.Fatal("zero-expiry cache entry must not live forever")
	}
}

func cacheKeyForTest(index int) string {
	return "key-" + string(rune('a'+index%26)) + "-" + time.Duration(index).String()
}

func TestAnalyzeRequestManualTTLHasMaximumRetention(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	client := &fakeCompleter{replies: []string{
		validAnalysisJSON(), validAnalysisJSON(),
	}}
	service, err := NewService(Options{
		Client: client,
		Now:    func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	request := Request{Key: "manual-bounded", Payload: map[string]string{"a": "b"}, CacheTTL: -1}
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("first: %v", err)
	}
	now = now.Add(ManualCacheRetention - time.Minute)
	cached, err := service.AnalyzeRequest(context.Background(), request)
	if err != nil {
		t.Fatalf("cached: %v", err)
	}
	if !cached.Stats.Cached || client.calls != 1 {
		t.Fatalf("manual cache expired before the retention cap: cached=%v calls=%d", cached.Stats.Cached, client.calls)
	}
	now = now.Add(2 * time.Minute)
	expired, err := service.AnalyzeRequest(context.Background(), request)
	if err != nil {
		t.Fatalf("expired: %v", err)
	}
	if expired.Stats.Cached || client.calls != 2 {
		t.Fatalf("manual cache did not expire at the maximum retention: cached=%v calls=%d", expired.Stats.Cached, client.calls)
	}
}

type fakeAdmission struct {
	admits   int
	releases int
	err      error
}

func (f *fakeAdmission) Admit(_ context.Context, _ string) (func(), error) {
	if f.err != nil {
		return nil, f.err
	}
	f.admits++
	return func() { f.releases++ }, nil
}

func TestAnalyzeRequestAdmissionOnlyOnCacheMiss(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	client := &fakeCompleter{replies: []string{validAnalysisJSON(), validAnalysisJSON()}}
	service, err := NewService(Options{
		Client: client,
		Now:    func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	admission := &fakeAdmission{}
	service.SetCallAdmission(admission)
	request := Request{Key: "admission", WorkspaceID: "ws-1", Payload: map[string]string{"a": "b"}, CacheTTL: 5 * time.Minute}

	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("first: %v", err)
	}
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("cached: %v", err)
	}
	if admission.admits != 1 || admission.releases != 1 {
		t.Fatalf("admission after generation + cache hit = %d/%d, want 1/1", admission.admits, admission.releases)
	}
	now = now.Add(6 * time.Minute)
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("expired: %v", err)
	}
	if admission.admits != 2 || admission.releases != 2 {
		t.Fatalf("admission after expiry = %d/%d, want 2/2", admission.admits, admission.releases)
	}

	// A rejected admission must not call the model.
	denied := &fakeAdmission{err: &RateLimitError{RetryAfter: time.Minute}}
	service.SetCallAdmission(denied)
	before := client.calls
	request.Key = "denied"
	_, err = service.AnalyzeRequest(context.Background(), request)
	if !errors.Is(err, ErrRateLimited) {
		t.Fatalf("denied error = %v, want ErrRateLimited", err)
	}
	if client.calls != before {
		t.Fatalf("model called after admission rejection: calls %d -> %d", before, client.calls)
	}
}
