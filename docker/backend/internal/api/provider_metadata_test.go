package api

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestCreateAndUpdateCredentialValidatesMinimaxUsageKind(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()

	invalid := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"MiniMax Invalid",
		"providerId":"minimax",
		"credentialKind":"apiKey",
		"secret":"sk-minimax-test-secret",
		"metadata":{"usageKind":"plan2"}
	}`), cookie)
	if invalid.Code != http.StatusBadRequest {
		t.Fatalf("invalid minimax create = %d, body = %s", invalid.Code, invalid.Body.String())
	}
	payload := decodeResponse[errorPayload](t, invalid)
	if payload.Error.Code != "invalid_credential" || !strings.Contains(payload.Error.Message, "minimax usageKind must be api|plan") {
		t.Fatalf("invalid minimax error = %+v", payload.Error)
	}

	created := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"MiniMax Plan",
		"providerId":"minimax",
		"credentialKind":"apiKey",
		"secret":"sk-minimax-test-secret",
		"metadata":{"usageKind":"plan"}
	}`), cookie)
	if created.Code != http.StatusCreated {
		t.Fatalf("valid minimax create = %d, body = %s", created.Code, created.Body.String())
	}
	credential := decodeResponse[CredentialDTO](t, created)
	if credential.Metadata["usageKind"] != "plan" {
		t.Fatalf("credential metadata = %+v", credential.Metadata)
	}

	updated := env.do(http.MethodPut, "/api/v1/credentials/"+credential.ID,
		[]byte(`{"metadata":{"usageKind":"foo"}}`), cookie)
	if updated.Code != http.StatusBadRequest {
		t.Fatalf("invalid minimax update = %d, body = %s", updated.Code, updated.Body.String())
	}
	if code := decodeResponse[errorPayload](t, updated).Error.Code; code != "invalid_credential" {
		t.Fatalf("invalid minimax update code = %q", code)
	}
}

func TestBackupImportValidatesMinimaxUsageKind(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	raw, err := os.ReadFile(filepath.Join("..", "transfer", "testdata", "configuration-backup-v1.fixture.json"))
	if err != nil {
		t.Fatalf("read backup fixture: %v", err)
	}
	var document map[string]any
	if err := json.Unmarshal(raw, &document); err != nil {
		t.Fatalf("decode backup fixture: %v", err)
	}
	credentials := document["credentials"].([]any)
	first := credentials[0].(map[string]any)
	first["providerID"] = "minimax"
	first["credentialKind"] = "apiKey"
	first["secret"] = "sk-minimax-import-secret"
	first["metadata"] = map[string]any{"usageKind": "plan2"}
	mutated, err := json.Marshal(document)
	if err != nil {
		t.Fatalf("encode mutated backup: %v", err)
	}

	rejected := env.do(http.MethodPost, "/api/v1/backup/import?dryRun=true&mode=merge", mutated, cookie)
	if rejected.Code != http.StatusBadRequest {
		t.Fatalf("invalid minimax import = %d, body = %s", rejected.Code, rejected.Body.String())
	}
	payload := decodeResponse[errorPayload](t, rejected)
	if payload.Error.Code != "invalid_credential" || !strings.Contains(payload.Error.Message, "minimax usageKind must be api|plan") {
		t.Fatalf("invalid minimax import error = %+v", payload.Error)
	}

	first["metadata"] = map[string]any{"usageKind": "api"}
	mutated, _ = json.Marshal(document)
	accepted := env.do(http.MethodPost, "/api/v1/backup/import?dryRun=true&mode=merge", mutated, cookie)
	if accepted.Code != http.StatusOK {
		t.Fatalf("valid minimax import = %d, body = %s", accepted.Code, accepted.Body.String())
	}
}
