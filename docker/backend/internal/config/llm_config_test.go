package config

import (
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/llm"
)

func baseLLMEnv(t *testing.T) map[string]string {
	t.Helper()
	return map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
}

func TestLoadLLMConfigNormalizesDefaults(t *testing.T) {
	values := baseLLMEnv(t)
	values["MYTOKEN_LLM_PROVIDER"] = "deepseek"
	values["MYTOKEN_LLM_API_KEY"] = "sk-secret-value"
	values["MYTOKEN_LLM_TIMEOUT_SECONDS"] = "45"
	values["MYTOKEN_LLM_MAX_TOKENS"] = "2000"

	cfg, err := LoadFrom(envMap(values))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if !cfg.LLM.Enabled() {
		t.Fatal("LLM should be enabled")
	}
	if cfg.LLM.Provider != "deepseek" || cfg.LLM.Model != "deepseek-chat" {
		t.Fatalf("provider/model = %q/%q", cfg.LLM.Provider, cfg.LLM.Model)
	}
	if cfg.LLM.BaseURL != "https://api.deepseek.com/v1" {
		t.Fatalf("base URL = %q", cfg.LLM.BaseURL)
	}
	if cfg.LLM.Timeout != 45*time.Second || cfg.LLM.MaxTokens != 2000 {
		t.Fatalf("timeout/tokens = %v/%d", cfg.LLM.Timeout, cfg.LLM.MaxTokens)
	}
}

func TestLoadLLMDisabledWithoutKey(t *testing.T) {
	values := baseLLMEnv(t)
	values["MYTOKEN_LLM_PROVIDER"] = "openai"
	values["MYTOKEN_LLM_API_KEY"] = ""

	cfg, err := LoadFrom(envMap(values))
	if err != nil {
		t.Fatalf("LoadFrom should not fail without a key: %v", err)
	}
	if cfg.LLM.Enabled() {
		t.Fatal("LLM without a key must be disabled")
	}
	if cfg.LLM.Provider != "openai" {
		t.Fatalf("provider = %q", cfg.LLM.Provider)
	}
}

func TestLoadLLMOllamaWithoutKey(t *testing.T) {
	values := baseLLMEnv(t)
	values["MYTOKEN_LLM_PROVIDER"] = "ollama"

	cfg, err := LoadFrom(envMap(values))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if !cfg.LLM.Enabled() {
		t.Fatal("ollama should be enabled without a key")
	}
	if cfg.LLM.BaseURL != "http://host.docker.internal:11434/v1" {
		t.Fatalf("base URL = %q", cfg.LLM.BaseURL)
	}
}

func TestLoadLLMRejectsInvalidConfig(t *testing.T) {
	cases := []map[string]string{
		{"MYTOKEN_LLM_PROVIDER": "not-a-provider", "MYTOKEN_LLM_API_KEY": "sk-secret-value"},
		{"MYTOKEN_LLM_PROVIDER": "custom", "MYTOKEN_LLM_API_KEY": "sk-secret-value", "MYTOKEN_LLM_MODEL": "my-model"},
		{"MYTOKEN_LLM_PROVIDER": "openai", "MYTOKEN_LLM_API_KEY": "sk-secret-value", "MYTOKEN_LLM_BASE_URL": "ftp://example.com"},
		{"MYTOKEN_LLM_PROVIDER": "openai", "MYTOKEN_LLM_API_KEY": "sk-secret-value", "MYTOKEN_LLM_TIMEOUT_SECONDS": "999"},
		{"MYTOKEN_LLM_PROVIDER": "openai", "MYTOKEN_LLM_API_KEY": "sk-secret-value", "MYTOKEN_LLM_MAX_TOKENS": "8"},
	}
	for _, extra := range cases {
		values := baseLLMEnv(t)
		for key, value := range extra {
			values[key] = value
		}
		_, err := LoadFrom(envMap(values))
		if err == nil {
			t.Fatalf("LoadFrom(%v) should fail", extra)
		}
		if strings.Contains(err.Error(), "sk-secret-value") {
			t.Fatalf("config error leaked the API key: %v", err)
		}
		if !strings.Contains(err.Error(), "MYTOKEN_LLM") {
			t.Fatalf("config error lost the env variable context: %v", err)
		}
	}
}

func TestLoadLLMCustomGateway(t *testing.T) {
	values := baseLLMEnv(t)
	values["MYTOKEN_LLM_PROVIDER"] = "custom"
	values["MYTOKEN_LLM_API_KEY"] = "sk-newapi"
	values["MYTOKEN_LLM_BASE_URL"] = "https://gateway.example.com/v1/"
	values["MYTOKEN_LLM_MODEL"] = "gpt-4o-mini"

	cfg, err := LoadFrom(envMap(values))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if cfg.LLM.BaseURL != "https://gateway.example.com/v1" {
		t.Fatalf("base URL = %q", cfg.LLM.BaseURL)
	}
	if !cfg.LLM.Enabled() || cfg.LLM.Model != "gpt-4o-mini" {
		t.Fatalf("config = %+v", cfg.LLM)
	}
	if cfg.LLM.Timeout != llm.DefaultTimeoutSeconds*time.Second {
		t.Fatalf("default timeout = %v", cfg.LLM.Timeout)
	}
}
