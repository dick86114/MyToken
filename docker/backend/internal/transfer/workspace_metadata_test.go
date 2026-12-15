package transfer

import "testing"

func TestWorkspaceIDMetadataSurvivesBackupAndLANAllowlists(t *testing.T) {
	filtered, dropped := filterMetadata(map[string]string{
		"workspaceId": "ws-123",
		"evil":        "drop-me",
	})
	if filtered["workspaceId"] != "ws-123" {
		t.Fatalf("filterMetadata workspaceId = %q, want ws-123", filtered["workspaceId"])
	}
	if len(dropped) != 1 || dropped[0] != "evil" {
		t.Fatalf("dropped = %v, want [evil]", dropped)
	}
	if !lanMetadataAllowlist["workspaceId"] {
		t.Fatal("lanMetadataAllowlist is missing workspaceId")
	}
	if err := validateProviderMetadata("opendesign", map[string]string{"workspaceId": "ws-123"}); err != nil {
		t.Fatalf("validateProviderMetadata opendesign workspaceId: %v", err)
	}
	// usageKind is not validated for opendesign (single credential mode).
	if err := validateProviderMetadata("opendesign", map[string]string{"workspaceId": "ws-123", "usageKind": "plan"}); err != nil {
		t.Fatalf("opendesign metadata validation must not enforce usageKind: %v", err)
	}
}
