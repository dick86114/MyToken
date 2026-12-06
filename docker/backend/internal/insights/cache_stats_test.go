package insights

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/mytoken/server/internal/llm"
)

// cancelAwareCompleter fails when the context it receives is canceled, which
// is how the old implementation behaved when a browser left the page.
type cancelAwareCompleter struct {
	replies []string
	calls   int
}

func (f *cancelAwareCompleter) Complete(ctx context.Context, _, _ string) (string, error) {
	if err := ctx.Err(); err != nil {
		return "", err
	}
	f.calls++
	if len(f.replies) == 0 {
		return "", errors.New("no reply")
	}
	reply := f.replies[0]
	if len(f.replies) > 1 {
		f.replies = f.replies[1:]
	}
	return reply, nil
}

type meteredCompleter struct {
	replies  []string
	usage    llm.Usage
	duration time.Duration
	calls    int
	provider string
	model    string
}

func (f *meteredCompleter) Complete(_ context.Context, _, _ string) (string, error) {
	completion, err := f.CompleteWithStats(context.Background(), "", "")
	return completion.Text, err
}

func (f *meteredCompleter) CompleteWithStats(_ context.Context, _, _ string) (llm.Completion, error) {
	f.calls++
	reply := ""
	if len(f.replies) > 0 {
		reply = f.replies[0]
		if len(f.replies) > 1 {
			f.replies = f.replies[1:]
		}
	}
	return llm.Completion{Text: reply, Usage: f.usage, Duration: f.duration}, nil
}

func (f *meteredCompleter) Provider() string { return f.provider }
func (f *meteredCompleter) Model() string    { return f.model }

func TestAnalyzeRequestFinishesAfterCallerCanceled(t *testing.T) {
	client := &cancelAwareCompleter{replies: []string{validAnalysisJSON()}}
	service, err := NewService(Options{Client: client, Provider: "deepseek", Model: "deepseek-chat"})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	result, err := service.AnalyzeRequest(ctx, Request{
		Key:     "detached",
		Payload: map[string]string{"a": "b"},
		Refresh: true,
	})
	if err != nil {
		t.Fatalf("AnalyzeRequest after cancel: %v", err)
	}
	if result.Summary == "" || client.calls != 1 {
		t.Fatalf("summary=%q calls=%d", result.Summary, client.calls)
	}

	cached, err := service.AnalyzeRequest(context.Background(), Request{
		Key:     "detached",
		Payload: map[string]string{"a": "b"},
	})
	if err != nil {
		t.Fatalf("cached AnalyzeRequest: %v", err)
	}
	if !cached.Stats.Cached || cached.Summary != result.Summary || client.calls != 1 {
		t.Fatalf("cache miss: cached=%v calls=%d", cached.Stats.Cached, client.calls)
	}
}

func TestAnalyzeRequestUsesRequestTTL(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	client := &fakeCompleter{replies: []string{
		validAnalysisJSON(), validAnalysisJSON(), validAnalysisJSON(), validAnalysisJSON(),
	}}
	service, err := NewService(Options{
		Client: client,
		Now:    func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	payload := map[string]string{"a": "b"}
	request := Request{Key: "k", Payload: payload, CacheTTL: 5 * time.Minute}

	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("first: %v", err)
	}
	now = now.Add(4 * time.Minute)
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("cached: %v", err)
	}
	if client.calls != 1 {
		t.Fatalf("5-minute cache expired early: calls=%d", client.calls)
	}
	now = now.Add(2 * time.Minute)
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("expired: %v", err)
	}
	if client.calls != 2 {
		t.Fatalf("5-minute cache did not expire: calls=%d", client.calls)
	}
}

func TestAnalyzeRequestManualTTLNeverExpiresAutomatically(t *testing.T) {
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
	request := Request{Key: "manual", Payload: map[string]string{"a": "b"}, CacheTTL: -1}

	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("first: %v", err)
	}
	now = now.Add(48 * time.Hour)
	result, err := service.AnalyzeRequest(context.Background(), request)
	if err != nil {
		t.Fatalf("manual cached: %v", err)
	}
	if !result.Stats.Cached || client.calls != 1 {
		t.Fatalf("manual mode regenerated: cached=%v calls=%d", result.Stats.Cached, client.calls)
	}

	request.Refresh = true
	if _, err := service.AnalyzeRequest(context.Background(), request); err != nil {
		t.Fatalf("refresh: %v", err)
	}
	if client.calls != 2 {
		t.Fatalf("manual refresh did not regenerate: calls=%d", client.calls)
	}
}

func TestAnalyzeRequestReportsStatsAndKeepsThemOnCacheHit(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	client := &meteredCompleter{
		replies:  []string{validAnalysisJSON()},
		usage:    llm.Usage{InputTokens: 900, OutputTokens: 300, TotalTokens: 1200},
		duration: 2500 * time.Millisecond,
		provider: "deepseek",
		model:    "deepseek-chat",
	}
	service, err := NewService(Options{
		Client: client,
		Now:    func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	result, err := service.AnalyzeRequest(context.Background(), Request{
		Key:     "stats",
		Payload: map[string]string{"a": "b"},
		Refresh: true,
	})
	if err != nil {
		t.Fatalf("AnalyzeRequest: %v", err)
	}
	stats := result.Stats
	if stats.DurationMs != 2500 || stats.InputTokens != 900 || stats.OutputTokens != 300 ||
		stats.TotalTokens != 1200 || stats.Provider != "deepseek" || stats.Model != "deepseek-chat" ||
		stats.Cached || stats.GeneratedAt != now.Unix() {
		t.Fatalf("stats = %+v", stats)
	}

	cached, err := service.AnalyzeRequest(context.Background(), Request{
		Key:     "stats",
		Payload: map[string]string{"a": "b"},
	})
	if err != nil {
		t.Fatalf("cached: %v", err)
	}
	want := stats
	want.Cached = true
	if cached.Stats != want {
		t.Fatalf("cached stats = %+v, want %+v", cached.Stats, want)
	}
}

func TestAnalyzeRequestAddsStatsAcrossCorrectiveRetry(t *testing.T) {
	client := &meteredCompleter{
		replies:  []string{"not json", validAnalysisJSON()},
		usage:    llm.Usage{InputTokens: 100, OutputTokens: 20, TotalTokens: 120},
		duration: time.Second,
	}
	service, err := NewService(Options{Client: client})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	result, err := service.AnalyzeRequest(context.Background(), Request{
		Key:     "retry",
		Payload: map[string]string{"a": "b"},
		Refresh: true,
	})
	if err != nil {
		t.Fatalf("AnalyzeRequest: %v", err)
	}
	if client.calls != 2 {
		t.Fatalf("calls = %d", client.calls)
	}
	want := Stats{
		DurationMs:   2000,
		InputTokens:  200,
		OutputTokens: 40,
		TotalTokens:  240,
		GeneratedAt:  result.Stats.GeneratedAt,
	}
	if result.Stats != want {
		t.Fatalf("stats = %+v, want %+v", result.Stats, want)
	}
}
