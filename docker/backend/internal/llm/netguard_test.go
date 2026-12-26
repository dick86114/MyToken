package llm

import (
	"testing"
)

func TestNormalizeRejectsCloudMetadataAndLinkLocalBaseURLs(t *testing.T) {
	cases := []string{
		"http://169.254.169.254/latest",
		"http://169.254.0.1/v1",
		"http://100.100.100.200/v1",
		"http://192.0.0.192/latest",
		"http://192.0.0.1/v1",
		"http://[::ffff:192.0.0.192]/v1",
		"http://[fd00:ec2::254]/v1",
		"http://[fe80::1]/v1",
		"http://[::ffff:169.254.169.254]/v1",
		"http://[0:0:0:0:0:ffff:a9fe:a9fe]/v1",
		"http://metadata.google.internal/computeMetadata/v1",
		"http://metadata.goog/v1",
		"http://instance-data/latest",
		"http://instance-data.ec2.internal/latest",
		"http://metadata.tencentyun.com/latest",
		"http://0.0.0.0/v1",
	}
	for _, baseURL := range cases {
		t.Run(baseURL, func(t *testing.T) {
			if _, err := Normalize(Config{
				Provider: "openai",
				APIKey:   "sk-test",
				Model:    "gpt-test",
				BaseURL:  baseURL,
			}); err == nil {
				t.Fatalf("Normalize(%q) succeeded, want metadata/link-local rejection", baseURL)
			}
			if _, err := NewClient(Config{
				Provider: "openai",
				APIKey:   "sk-test",
				Model:    "gpt-test",
				BaseURL:  baseURL,
			}); err == nil {
				t.Fatalf("NewClient(%q) succeeded, want metadata/link-local rejection", baseURL)
			}
			if _, err := NormalizeModelsTarget("openai", baseURL, "sk-test", 0); err == nil {
				t.Fatalf("NormalizeModelsTarget(%q) succeeded, want metadata/link-local rejection", baseURL)
			}
		})
	}
}

func TestNormalizeAllowsLoopbackPrivateAndHostDockerInternalBaseURLs(t *testing.T) {
	// Owner ruling: self-hosted Ollama (loopback / host.docker.internal) and
	// LAN model servers stay usable while metadata/link-local stay blocked.
	cases := []string{
		"http://127.0.0.1:11434/v1",
		"http://localhost:11434/v1",
		"http://host.docker.internal:11434/v1",
		"http://10.0.0.5:8000/v1",
		"http://172.16.10.20:8080/v1",
		"http://192.168.1.20:8080/v1",
		"http://[::1]:11434/v1",
	}
	for _, baseURL := range cases {
		t.Run(baseURL, func(t *testing.T) {
			config, err := Normalize(Config{
				Provider: "custom",
				APIKey:   "sk-test",
				Model:    "my-model",
				BaseURL:  baseURL,
			})
			if err != nil {
				t.Fatalf("Normalize(%q): %v", baseURL, err)
			}
			if config.BaseURL != baseURL {
				t.Fatalf("BaseURL = %q, want %q", config.BaseURL, baseURL)
			}
			if _, err := NormalizeModelsTarget("custom", baseURL, "sk-test", 0); err != nil {
				t.Fatalf("NormalizeModelsTarget(%q): %v", baseURL, err)
			}
			if _, err := NewClient(config); err != nil {
				t.Fatalf("NewClient(%q): %v", baseURL, err)
			}
		})
	}
}
