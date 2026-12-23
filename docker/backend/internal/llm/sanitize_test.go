package llm

import (
	"strings"
	"testing"
	"time"
)

func TestSanitizeWithEmptyAPIKeyLeavesMessageReadable(t *testing.T) {
	cases := []struct {
		name    string
		message string
		want    string
	}{
		{
			name:    "plain provider error",
			message: "Ollama error: model llama3.1 is not available",
			want:    "Ollama error: model llama3.1 is not available",
		},
		{
			name:    "url is still redacted without a key",
			message: "upstream failed at http://host.docker.internal:11434/v1/chat",
			want:    "upstream failed at [url]",
		},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			client := &Client{apiKey: ""}
			got := client.sanitize(testCase.message)
			if got != testCase.want {
				t.Fatalf("sanitize = %q, want %q", got, testCase.want)
			}
			if strings.Contains(got, "[redacted]") {
				t.Fatalf("empty apiKey inserted redaction markers: %q", got)
			}
		})
	}
}

func TestSanitizeStillRedactsNonEmptyAPIKey(t *testing.T) {
	client := &Client{apiKey: "sk-secret-key-1234"}
	got := client.sanitize("upstream rejected sk-secret-key-1234 for model test")
	if got != "upstream rejected [redacted] for model test" {
		t.Fatalf("sanitize = %q", got)
	}
	if strings.Contains(got, "sk-secret-key-1234") {
		t.Fatalf("sanitize leaked the API key: %q", got)
	}
}

func TestKeylessOllamaClientSanitizesErrors(t *testing.T) {
	client, err := NewClient(Config{
		Provider: "ollama",
		BaseURL:  "http://127.0.0.1:11434/v1",
		Model:    "llama3.1",
		Timeout:  time.Second,
	})
	if err != nil {
		t.Fatalf("NewClient keyless ollama: %v", err)
	}
	if client.apiKey != "" {
		t.Fatalf("apiKey = %q, want empty", client.apiKey)
	}
	if got := client.sanitize("Ollama error: model not found"); got != "Ollama error: model not found" {
		t.Fatalf("sanitize = %q", got)
	}
}
