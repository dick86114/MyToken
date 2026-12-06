package insights

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/llm"
)

// thinkingModelServer simulates a GLM 5.3-style thinking model: the first
// calls answer with reasoning_content and no final content, then (depending on
// the replies slice) a later call returns the analysis JSON.
type thinkingModelServer struct {
	mu        sync.Mutex
	calls     int
	maxTokens []int
	// thinkingCalls is how many leading responses are thinking-only; the rest
	// carry the final analysis JSON.
	thinkingCalls int
}

func (s *thinkingModelServer) start(t *testing.T) *httptest.Server {
	t.Helper()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var request struct {
			MaxTokens int `json:"max_tokens"`
		}
		_ = json.NewDecoder(r.Body).Decode(&request)

		s.mu.Lock()
		s.calls++
		s.maxTokens = append(s.maxTokens, request.MaxTokens)
		thinkingOnly := s.calls <= s.thinkingCalls
		s.mu.Unlock()

		if thinkingOnly {
			_ = json.NewEncoder(w).Encode(map[string]any{
				"choices": []map[string]any{{
					"message":       map[string]string{"content": "", "reasoning_content": "正在分析聚合数据……"},
					"finish_reason": "length",
				}},
			})
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{
				"message":       map[string]string{"content": validAnalysisJSON()},
				"finish_reason": "stop",
			}},
			"usage": map[string]int{"prompt_tokens": 100, "completion_tokens": 200, "total_tokens": 300},
		})
	}))
	t.Cleanup(server.Close)
	return server
}

func newThinkingClient(t *testing.T, baseURL string) *llm.Client {
	t.Helper()
	client, err := llm.NewClient(llm.Config{
		Provider: "glm",
		APIKey:   "sk-test",
		BaseURL:  baseURL,
		Model:    "glm-5.3-flash",
		Timeout:  5 * time.Second,
	})
	if err != nil {
		t.Fatalf("llm.NewClient: %v", err)
	}
	return client
}

func TestAnalyzeWithThinkingModelRetriesWithLargerBudget(t *testing.T) {
	fake := &thinkingModelServer{thinkingCalls: 1}
	server := fake.start(t)
	client := newThinkingClient(t, server.URL)
	service, err := NewService(Options{Timeout: 5 * time.Second})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	result, cached, _, err := service.AnalyzeWith(
		context.Background(), client, "thinking-model", map[string]string{"a": "b"}, true,
	)
	if err != nil {
		t.Fatalf("AnalyzeWith: %v", err)
	}
	if cached {
		t.Fatal("first analysis must not be cached")
	}
	if !strings.Contains(result.Summary, "88%") {
		t.Fatalf("summary = %q", result.Summary)
	}
	if fake.calls != 2 {
		t.Fatalf("calls = %d, want one retry", fake.calls)
	}
	if len(fake.maxTokens) != 2 || fake.maxTokens[0] != llm.DefaultMaxTokens || fake.maxTokens[1] != llm.DefaultMaxTokens*2 {
		t.Fatalf("max_tokens sequence = %v, want [%d %d]", fake.maxTokens, llm.DefaultMaxTokens, llm.DefaultMaxTokens*2)
	}
}

func TestAnalyzeWithThinkingModelExhaustedReportsBudgetError(t *testing.T) {
	fake := &thinkingModelServer{thinkingCalls: 2}
	server := fake.start(t)
	client := newThinkingClient(t, server.URL)
	service, err := NewService(Options{Timeout: 5 * time.Second})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}

	_, _, _, err = service.AnalyzeWith(
		context.Background(), client, "thinking-model", map[string]string{"a": "b"}, true,
	)
	if err == nil {
		t.Fatal("expected a thinking-budget error")
	}
	if kind, ok := llm.KindOf(err); !ok || kind != llm.KindInvalidResponse {
		t.Fatalf("kind = %q (%v), error = %v", kind, ok, err)
	}
	message := llm.UserMessage(err)
	for _, want := range []string{"模型思考占用了输出上限", "max_tokens=8192", "换用非思考模型"} {
		if !strings.Contains(message, want) {
			t.Fatalf("message %q missing %q", message, want)
		}
	}
	if fake.calls != 2 {
		t.Fatalf("calls = %d, want one retry", fake.calls)
	}
}
