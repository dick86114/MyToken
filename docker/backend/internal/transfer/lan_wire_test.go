package transfer

import (
	"encoding/json"
	"fmt"
	"testing"

	"github.com/mytoken/server/internal/model"
)

// buildSingleProviderPackage builds a minimal schema-valid TransferPackageV1
// containing one credential for providerID.
func buildSingleProviderPackage(t *testing.T, providerID string) []byte {
	t.Helper()
	enabled := true
	sortOrder := 0
	pkg := lanTransferPackage{
		SchemaVersion: 1,
		Credentials: []lanTransferCredential{{
			SchemaVersion:  1,
			CredentialID:   "A1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D",
			ProviderID:     providerID,
			CredentialKind: "apiKey",
			Name:           "Provider " + providerID,
			IsEnabled:      &enabled,
			SortOrder:      &sortOrder,
			Metadata:       map[string]string{},
		}},
		Preferences: lanTransferPreferences{
			RefreshIntervalMinutes: ptr(15),
			WifiOnly:               ptr(false),
			OpenAppRefresh:         ptr(true),
			NotificationsEnabled:   ptr(true),
			AlertThresholds:        &[]int{50, 80},
			PinnedCredentialIDs:    &[]string{},
		},
		SecretEnvelope: lanSecretEnvelope{
			Algorithm:          "AES-256-GCM",
			KeyAgreement:       "X25519-HKDF-SHA256",
			Nonce:              "AA",
			Ciphertext:         "AA",
			Tag:                "AA",
			EphemeralPublicKey: "AA",
			Entries:            []lanSecretEntry{},
		},
		ExportedAt: "2026-12-01T10:00:00Z",
	}
	data, err := json.Marshal(pkg)
	if err != nil {
		t.Fatalf("marshal package: %v", err)
	}
	return data
}

func TestParseLANTransferPackageAcceptsEverySupportedProviderID(t *testing.T) {
	// The shared wire contract lists the same twelve providers as the desktop
	// and mobile clients; keep the allowlist derived from model.SupportedProviderIDs.
	if len(model.SupportedProviderIDs) != 12 {
		t.Fatalf("model.SupportedProviderIDs = %v, want the 12 shared providers", model.SupportedProviderIDs)
	}
	for index, providerID := range model.SupportedProviderIDs {
		t.Run(fmt.Sprintf("%02d_%s", index, providerID), func(t *testing.T) {
			if !validLANProviderID(providerID) {
				t.Fatalf("validLANProviderID(%q) = false, want true", providerID)
			}
			parsed, err := parseLANTransferPackage(buildSingleProviderPackage(t, providerID))
			if err != nil {
				t.Fatalf("parseLANTransferPackage(%q): %v", providerID, err)
			}
			if len(parsed.Credentials) != 1 || parsed.Credentials[0].ProviderID != providerID {
				t.Fatalf("parsed credentials = %+v", parsed.Credentials)
			}
		})
	}
}

func TestParseLANTransferPackageRejectsUnknownProviderID(t *testing.T) {
	for _, providerID := range []string{"unknown", "gemini", "MiniMax", ""} {
		if validLANProviderID(providerID) {
			t.Fatalf("validLANProviderID(%q) = true, want false", providerID)
		}
		_, err := parseLANTransferPackage(buildSingleProviderPackage(t, providerID))
		if err == nil {
			t.Fatalf("parseLANTransferPackage(%q) succeeded, want invalid_payload", providerID)
		}
		if code := LANErrorCode(err); code != LANErrorInvalidPayload {
			t.Fatalf("parseLANTransferPackage(%q) code = %q, want %q (%v)", providerID, code, LANErrorInvalidPayload, err)
		}
	}
}
