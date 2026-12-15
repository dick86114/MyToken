package api

import "testing"

func TestRedactedMetadataKeepsWorkspaceIDForOpenDesign(t *testing.T) {
	redacted := redactedMetadata(map[string]string{
		"workspaceId": "ws-123",
		"accessKeyID": "secret-id",
		"evil":        "drop-me",
	})
	if redacted["workspaceId"] != "ws-123" {
		t.Fatalf("redacted workspaceId = %q, want ws-123", redacted["workspaceId"])
	}
	if _, leaked := redacted["accessKeyID"]; leaked {
		t.Fatal("accessKeyID must stay out of redacted metadata")
	}
	if _, leaked := redacted["evil"]; leaked {
		t.Fatal("unknown metadata keys must stay out of redacted metadata")
	}
}
