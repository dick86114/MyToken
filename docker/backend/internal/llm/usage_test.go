package llm

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestCompleteWithStatsParsesUsagePerProtocol(t *testing.T) {
	cases := []struct {
		name     string
		provider string
		model    string
		response map[string]any
		want     Usage
	}{
		{
			name:     "openai compatible",
			provider: "deepseek",
			model:    "deepseek-chat",
			response: map[string]any{
				"choices": []map[string]any{{"message": map[string]string{"content": "ok"}}},
				"usage": map[string]int{
					"prompt_tokens": 120, "completion_tokens": 30, "total_tokens": 150,
				},
			},
			want: Usage{InputTokens: 120, OutputTokens: 30, TotalTokens: 150},
		},
		{
			name:     "anthropic",
			provider: "anthropic",
			model:    "claude-test",
			response: map[string]any{
				"content": []map[string]string{{"type": "text", "text": "ok"}},
				"usage":   map[string]int{"input_tokens": 80, "output_tokens": 20},
			},
			want: Usage{InputTokens: 80, OutputTokens: 20, TotalTokens: 100},
		},
		{
			name:     "gemini",
			provider: "gemini",
			model:    "gemini-test",
			response: map[string]any{
				"candidates": []map[string]any{{
					"content": map[string]any{"parts": []map[string]string{{"text": "ok"}}},
				}},
				"usageMetadata": map[string]int{
					"promptTokenCount": 40, "candidatesTokenCount": 10, "totalTokenCount": 50,
				},
			},
			want: Usage{InputTokens: 40, OutputTokens: 10, TotalTokens: 50},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
				_ = json.NewEncoder(w).Encode(tc.response)
			}))
			defer server.Close()

			client, err := NewClient(Config{
				Provider: tc.provider,
				APIKey:   "sk-test",
				BaseURL:  server.URL,
				Model:    tc.model,
			})
			if err != nil {
				t.Fatalf("NewClient: %v", err)
			}
			completion, err := client.CompleteWithStats(context.Background(), "sys", "usr")
			if err != nil {
				t.Fatalf("CompleteWithStats: %v", err)
			}
			if completion.Text != "ok" {
				t.Fatalf("text = %q", completion.Text)
			}
			if completion.Usage != tc.want {
				t.Fatalf("usage = %+v, want %+v", completion.Usage, tc.want)
			}
			if completion.Duration <= 0 {
				t.Fatalf("duration = %v", completion.Duration)
			}
		})
	}
}

func TestCompleteWithStatsAccumulatesThinkingRetry(t *testing.T) {
	calls := 0
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		calls++
		if calls == 1 {
			_ = json.NewEncoder(w).Encode(map[string]any{
				"choices": []map[string]any{{
					"message":       map[string]string{"content": "", "reasoning_content": "thinking..."},
					"finish_reason": "length",
				}},
				"usage": map[string]int{"prompt_tokens": 100, "completion_tokens": 50, "total_tokens": 150},
			})
			return
		}
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{
				"message":       map[string]string{"content": "final"},
				"finish_reason": "stop",
			}},
			"usage": map[string]int{"prompt_tokens": 120, "completion_tokens": 80, "total_tokens": 200},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "glm", APIKey: "sk-test", BaseURL: server.URL, Model: "glm-5.3-flash"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	completion, err := client.CompleteWithStats(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("CompleteWithStats: %v", err)
	}
	if completion.Text != "final" || calls != 2 {
		t.Fatalf("text = %q calls = %d", completion.Text, calls)
	}
	want := Usage{InputTokens: 220, OutputTokens: 130, TotalTokens: 350}
	if completion.Usage != want {
		t.Fatalf("accumulated usage = %+v, want %+v", completion.Usage, want)
	}
}

func TestCompleteWithStatsWithoutUsageIsZero(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []map[string]any{{"message": map[string]string{"content": "ok"}}},
		})
	}))
	defer server.Close()

	client, err := NewClient(Config{Provider: "openai", APIKey: "sk-test", BaseURL: server.URL, Model: "gpt-test"})
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	completion, err := client.CompleteWithStats(context.Background(), "sys", "usr")
	if err != nil {
		t.Fatalf("CompleteWithStats: %v", err)
	}
	if completion.Usage != (Usage{}) {
		t.Fatalf("usage = %+v", completion.Usage)
	}
}
