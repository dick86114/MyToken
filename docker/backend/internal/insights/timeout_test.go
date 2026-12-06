package insights

import (
	"context"
	"errors"
	"testing"
	"time"
)

// blockingCompleter never answers on its own: it observes the deadline of the
// context it is given and waits for it. Timeout makes it look like an
// llm.Client so the service derives its budget from the client.
type blockingCompleter struct {
	timeout time.Duration
	// observed is the time remaining when Complete was entered.
	observed time.Duration
}

func (c *blockingCompleter) Timeout() time.Duration { return c.timeout }

func (c *blockingCompleter) Complete(ctx context.Context, system, user string) (string, error) {
	if deadline, ok := ctx.Deadline(); ok {
		c.observed = time.Until(deadline)
	}
	<-ctx.Done()
	return "", ctx.Err()
}

// retryingCompleter answers the first call with invalid JSON after a delay and
// records the time remaining for the corrective retry.
type retryingCompleter struct {
	timeout  time.Duration
	delay    time.Duration
	calls    int
	retryGap time.Duration
}

func (c *retryingCompleter) Timeout() time.Duration { return c.timeout }

func (c *retryingCompleter) Complete(ctx context.Context, system, user string) (string, error) {
	c.calls++
	if c.calls == 1 {
		time.Sleep(c.delay)
		return "not json", nil
	}
	if deadline, ok := ctx.Deadline(); ok {
		c.retryGap = time.Until(deadline)
	}
	return validAnalysisJSON(), nil
}

func TestNewServiceDefaultTimeoutIs120Seconds(t *testing.T) {
	service, err := NewService(Options{})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	if service.timeout != 120*time.Second {
		t.Fatalf("default timeout = %v, want 120s", service.timeout)
	}
}

func TestAnalyzeWithOverallCapUsesClientTimeout(t *testing.T) {
	client := &blockingCompleter{timeout: 40 * time.Millisecond}
	// The service option is deliberately smaller than the client timeout: the
	// db-configured 120s request must win so a low env fallback cannot cut it.
	service, err := NewService(Options{Timeout: 5 * time.Millisecond})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	start := time.Now()
	_, _, _, err = service.AnalyzeWith(
		context.Background(), client, "timeout", map[string]string{"a": "b"}, true,
	)
	elapsed := time.Since(start)
	if err == nil {
		t.Fatal("expected the overall deadline to fire")
	}
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("error = %v, want deadline exceeded", err)
	}
	// The overall cap is two attempts of the client's 40ms, not the service's
	// 5ms and not a fixed 30s.
	if elapsed < 60*time.Millisecond || elapsed > 500*time.Millisecond {
		t.Fatalf("elapsed = %v, want about 80ms", elapsed)
	}
	if client.observed < 50*time.Millisecond || client.observed > 120*time.Millisecond {
		t.Fatalf("observed budget = %v, want about 80ms", client.observed)
	}
}

func TestAnalyzeWithCorrectiveRetrySharesOverallCap(t *testing.T) {
	client := &retryingCompleter{timeout: 100 * time.Millisecond, delay: 60 * time.Millisecond}
	service, err := NewService(Options{})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	result, _, _, err := service.AnalyzeWith(
		context.Background(), client, "retry", map[string]string{"a": "b"}, true,
	)
	if err != nil {
		t.Fatalf("AnalyzeWith: %v", err)
	}
	if result.Summary == "" {
		t.Fatal("expected a parsed analysis")
	}
	if client.calls != 2 {
		t.Fatalf("calls = %d, want one corrective retry", client.calls)
	}
	// The overall budget is 2x100ms; after a 60ms first attempt the retry still
	// sees most of it (the retry does not get a second independent 200ms).
	if client.retryGap > 200*time.Millisecond {
		t.Fatalf("retry budget = %v, must stay inside the overall 200ms cap", client.retryGap)
	}
	if client.retryGap < 100*time.Millisecond {
		t.Fatalf("retry budget = %v, expected roughly the remaining overall time", client.retryGap)
	}
}
