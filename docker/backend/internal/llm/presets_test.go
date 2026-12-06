package llm

import (
	"strings"
	"testing"
)

func TestMyTokenProviderPresets(t *testing.T) {
	cases := []struct {
		provider string
		baseURL  string
	}{
		{provider: "xiaomi", baseURL: "https://api.xiaomimimo.com/v1"},
		{provider: "volcengine", baseURL: "https://ark.cn-beijing.volces.com/api/v3"},
	}
	for _, tc := range cases {
		t.Run(tc.provider, func(t *testing.T) {
			// These providers have no safe default model: the plan or Ark
			// endpoint id is account-specific, so an empty model must fail.
			if _, err := Normalize(Config{Provider: tc.provider, APIKey: "sk-test"}); err == nil {
				t.Fatalf("%s without a model should fail", tc.provider)
			} else if !strings.Contains(err.Error(), "请填写或获取模型") {
				t.Fatalf("error = %q", err)
			}

			config, err := Normalize(Config{
				Provider: tc.provider,
				APIKey:   "sk-test",
				Model:    "model-from-list",
			})
			if err != nil {
				t.Fatalf("Normalize: %v", err)
			}
			if config.BaseURL != tc.baseURL || config.Model != "model-from-list" {
				t.Fatalf("config = %+v", config)
			}
		})
	}
}

func TestNewAPIRequiresExplicitBaseURL(t *testing.T) {
	if _, err := Normalize(Config{Provider: "newapi", APIKey: "sk-test", Model: "gpt-4o-mini"}); err == nil {
		t.Fatal("newapi without a base URL should fail")
	} else if !strings.Contains(err.Error(), "baseUrl is required when provider=newapi") {
		t.Fatalf("error = %q", err)
	}

	config, err := Normalize(Config{
		Provider: "newapi",
		APIKey:   "sk-test",
		BaseURL:  "https://gateway.example.com/v1",
		Model:    "gpt-4o-mini",
	})
	if err != nil {
		t.Fatalf("Normalize: %v", err)
	}
	if config.BaseURL != "https://gateway.example.com/v1" || config.Model != "gpt-4o-mini" {
		t.Fatalf("config = %+v", config)
	}

	if _, err := NormalizeModelsTarget("newapi", "", "", 0); err == nil {
		t.Fatal("listing models for newapi without a base URL should fail")
	}
}

func TestSupportedProvidersAreStableAndComplete(t *testing.T) {
	want := []Provider{
		ProviderDeepSeek, ProviderGLM, ProviderXiaomi, ProviderVolcengine,
		ProviderNewAPI, ProviderOpenAI, ProviderAnthropic, ProviderGemini,
		ProviderMoonshot, ProviderQwen, ProviderOllama, ProviderCustom,
	}
	if len(SupportedProviders) != len(want) {
		t.Fatalf("providers = %v", SupportedProviders)
	}
	seen := map[Provider]bool{}
	for index, provider := range want {
		if SupportedProviders[index] != provider {
			t.Fatalf("provider[%d] = %q, want %q", index, SupportedProviders[index], provider)
		}
		if seen[provider] {
			t.Fatalf("duplicate provider %q", provider)
		}
		seen[provider] = true
		if _, ok := presets[provider]; !ok {
			t.Fatalf("provider %q has no preset entry", provider)
		}
	}
}
