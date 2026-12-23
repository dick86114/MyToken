package providers

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestProviderFixturesCoverEveryCapabilityProvider(t *testing.T) {
	capabilitiesPath := filepath.Join("..", "..", "..", "..", "shared", "provider-contracts", "provider-capabilities.json")
	raw, err := os.ReadFile(capabilitiesPath)
	if err != nil {
		t.Fatalf("read provider capabilities: %v", err)
	}
	var capabilities struct {
		Providers []struct {
			ProviderID string `json:"providerId"`
		} `json:"providers"`
	}
	if err := json.Unmarshal(raw, &capabilities); err != nil {
		t.Fatalf("decode provider capabilities: %v", err)
	}
	files := loadFixtureFiles(t)
	if len(capabilities.Providers) != 12 {
		t.Fatalf("expected 12 capability providers, got %d", len(capabilities.Providers))
	}
	if len(files) != len(capabilities.Providers) {
		t.Fatalf("expected %d provider response fixtures, got %d", len(capabilities.Providers), len(files))
	}
	for _, provider := range capabilities.Providers {
		fixture, ok := files[provider.ProviderID]
		if !ok {
			t.Fatalf("missing canonical provider response fixture for %s", provider.ProviderID)
		}
		if len(fixture.Cases) == 0 {
			t.Fatalf("provider response fixture %s has no cases", provider.ProviderID)
		}
	}
}
