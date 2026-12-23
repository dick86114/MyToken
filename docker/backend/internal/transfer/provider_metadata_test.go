package transfer

import (
	"errors"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func TestValidateProviderMetadataMinimaxParity(t *testing.T) {
	for _, valid := range []string{"api", "plan"} {
		if err := ValidateProviderMetadata("minimax", map[string]string{"usageKind": valid}); err != nil {
			t.Fatalf("minimax usageKind %q rejected: %v", valid, err)
		}
	}
	err := ValidateProviderMetadata("minimax", map[string]string{"usageKind": "plan2"})
	if err == nil || !strings.Contains(err.Error(), "minimax usageKind must be api|plan") {
		t.Fatalf("minimax usageKind plan2 error = %v", err)
	}
}

func TestBackupImportRejectsMinimaxInvalidUsageKind(t *testing.T) {
	service, _ := newTestService(t)
	data := mutateFixture(t, func(document map[string]any) {
		credential := firstCredential(document, 0)
		credential["providerID"] = "minimax"
		credential["credentialKind"] = "apiKey"
		credential["secret"] = "sk-minimax-valid-secret"
		credential["metadata"] = map[string]any{"usageKind": "plan2"}
	})
	_, err := service.Parse(data)
	var importErr *ImportError
	if !errors.As(err, &importErr) || importErr.Code != "invalid_credential" ||
		!strings.Contains(importErr.Message, "minimax usageKind must be api|plan") {
		t.Fatalf("Parse error = %v", err)
	}
}

func TestLANImportSkipsMinimaxInvalidUsageKind(t *testing.T) {
	const minimaxID = "E1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D"
	pkg := &lanParsedPackage{
		Credentials: []lanParsedCredential{
			{
				ID: strings.ToLower(minimaxID), Name: "MiniMax 无效", ProviderID: "minimax",
				CredentialKind: "apiKey", Enabled: true,
				Metadata: map[string]string{"usageKind": "plan2"},
			},
		},
		Entries: map[string]lanSecretEntry{
			strings.ToLower(minimaxID): {
				CredentialID: strings.ToLower(minimaxID),
				APIKey:       ptr(encodedLANSecret("sk-minimax-secret")),
			},
		},
	}
	candidates := buildLANImportCandidates(pkg, map[string]model.Credential{})
	if len(candidates) != 1 || candidates[0].Action != lanActionSkip || candidates[0].Reason != lanReasonInvalidMetadata {
		t.Fatalf("candidates = %+v, want one invalid_metadata skip", candidates)
	}
}
