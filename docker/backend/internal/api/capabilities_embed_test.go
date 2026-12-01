package api

import (
	"bytes"
	"errors"
	"os"
	"path/filepath"
	"testing"
)

// The MCP capability tool must never read the repository at runtime. This test
// keeps the embedded copy honest against the shared cross-platform contract.
func TestEmbeddedProviderCapabilitiesMatchSharedContract(t *testing.T) {
	path := filepath.Join("..", "..", "..", "..", "shared", "provider-contracts", "provider-capabilities.json")
	shared, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		t.Skipf("shared contract not present at %s", path)
	}
	if err != nil {
		t.Fatalf("read shared contract: %v", err)
	}
	if !bytes.Equal(shared, providerCapabilitiesJSON) {
		t.Fatal("embedded provider_capabilities.json drifted from shared/provider-contracts/provider-capabilities.json")
	}
}
