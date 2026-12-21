package transfer

import (
	"context"
	"errors"
	"fmt"
	"strings"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// Import action and skip reason values returned by the two-phase pull API.
const (
	lanActionAdd      = "add"
	lanActionUpdate   = "update"
	lanActionConflict = "conflict"
	lanActionSkip     = "skip"

	lanReasonNoSecret         = "no_secret"
	lanReasonSecretKind       = "secret_kind_mismatch"
	lanReasonInvalidSecret    = "invalid_secret"
	lanReasonInvalidName      = "invalid_name"
	lanReasonInvalidMetadata  = "invalid_metadata"
	lanReasonProviderConflict = "provider_conflict"
)

// lanImportCandidate is one credential with its decoded secret, kept in memory
// between the preview and confirmation phases. It is never persisted raw.
type lanImportCandidate struct {
	ID             string
	Name           string
	ProviderID     string
	CredentialKind string
	Metadata       map[string]string
	SortOrder      int
	Enabled        bool
	Secret         string
	Action         string
	Reason         string
}

// LANPullCredentialPreview is one row of the import preview.
type LANPullCredentialPreview struct {
	CredentialID   string `json:"credentialId"`
	Name           string `json:"name"`
	ProviderID     string `json:"providerId"`
	CredentialKind string `json:"credentialKind"`
	Action         string `json:"action"`
	Reason         string `json:"reason,omitempty"`
}

// LANPullSummary is the pending-import summary returned before confirmation.
type LANPullSummary struct {
	Total                int                        `json:"total"`
	Importable           int                        `json:"importable"`
	Added                int                        `json:"added"`
	Updated              int                        `json:"updated"`
	Conflicts            int                        `json:"conflicts"`
	Skipped              int                        `json:"skipped"`
	SkippedWithoutSecret int                        `json:"skippedWithoutSecret"`
	Credentials          []LANPullCredentialPreview `json:"credentials"`
}

// LANPullPreview is the first-phase response: the six-digit code to compare
// with the Mac screen plus a preview computed without writing anything.
type LANPullPreview struct {
	SessionID   string         `json:"sessionId"`
	ConfirmCode string         `json:"confirmCode"`
	ExpiresAt   string         `json:"expiresAt"`
	Summary     LANPullSummary `json:"summary"`
}

// LANPullResult is the second-phase response after credentials are stored.
type LANPullResult struct {
	Imported             int      `json:"imported"`
	Added                int      `json:"added"`
	Updated              int      `json:"updated"`
	Conflicts            int      `json:"conflicts"`
	Skipped              int      `json:"skipped"`
	SkippedWithoutSecret int      `json:"skippedWithoutSecret"`
	ImportedIDs          []string `json:"-"`
}

// buildLANImportCandidates decodes secrets by credential kind and validates
// provider metadata. Credentials whose secret cannot be read or matches
// another provider are reported instead of aborting the whole migration.
func buildLANImportCandidates(pkg *lanParsedPackage, existing map[string]model.Credential) []lanImportCandidate {
	candidates := make([]lanImportCandidate, 0, len(pkg.Credentials))
	for _, credential := range pkg.Credentials {
		metadata := make(map[string]string, len(credential.Metadata)+1)
		for key, value := range credential.Metadata {
			metadata[key] = value
		}
		candidate := lanImportCandidate{
			ID:             credential.ID,
			Name:           credential.Name,
			ProviderID:     credential.ProviderID,
			CredentialKind: credential.CredentialKind,
			Metadata:       metadata,
			SortOrder:      credential.SortOrder,
			Enabled:        credential.Enabled,
		}
		secret, reason := secretForLANCredential(credential, pkg.Entries[credential.ID], metadata)
		if reason != "" {
			candidate.Action = lanActionSkip
			candidate.Reason = reason
			candidates = append(candidates, candidate)
			continue
		}
		if candidate.Name == "" || strings.HasPrefix(strings.ToLower(candidate.Name), "plan-") {
			candidate.Action = lanActionSkip
			candidate.Reason = lanReasonInvalidName
			candidates = append(candidates, candidate)
			continue
		}
		if strings.TrimSpace(secret) == "" {
			candidate.Action = lanActionSkip
			candidate.Reason = lanReasonInvalidSecret
			candidates = append(candidates, candidate)
			continue
		}
		if credential.ProviderID == "routin" &&
			(!strings.HasPrefix(secret, "plan-") || len(secret)-len("plan-") < 4) {
			candidate.Action = lanActionSkip
			candidate.Reason = lanReasonInvalidSecret
			candidates = append(candidates, candidate)
			continue
		}
		if err := validateProviderMetadata(credential.ProviderID, metadata); err != nil {
			candidate.Action = lanActionSkip
			candidate.Reason = lanReasonInvalidMetadata
			candidates = append(candidates, candidate)
			continue
		}
		candidate.Secret = secret
		if current, exists := existing[credential.ID]; exists {
			if current.ProviderID != credential.ProviderID {
				candidate.Action = lanActionConflict
				candidate.Reason = lanReasonProviderConflict
			} else {
				candidate.Action = lanActionUpdate
			}
		} else {
			candidate.Action = lanActionAdd
		}
		candidates = append(candidates, candidate)
	}
	return candidates
}

// secretForLANCredential maps a secret envelope entry to the plaintext secret
// stored for the credential kind. accessKeyPair stores only the secret access
// key; its access key ID moves back into metadata, where the Docker providers
// read it.
func secretForLANCredential(credential lanParsedCredential, entry lanSecretEntry, metadata map[string]string) (string, string) {
	if entry.CredentialID == "" {
		return "", lanReasonNoSecret
	}
	decode := func(value *string) (string, bool) {
		if value == nil {
			return "", false
		}
		decoded, err := decodeLANBase64URL(*value)
		if err != nil {
			return "", false
		}
		return string(decoded), true
	}
	switch credential.CredentialKind {
	case "bearerAPIKey":
		if secret, ok := decode(entry.BearerToken); ok {
			return secret, ""
		}
		return "", lanReasonSecretKind
	case "apiKey":
		if secret, ok := decode(entry.APIKey); ok {
			return secret, ""
		}
		return "", lanReasonSecretKind
	case "accessKeyPair":
		accessKeyID, akOK := decode(entry.AccessKeyID)
		secretAccessKey, skOK := decode(entry.SecretAccessKey)
		if !akOK || !skOK {
			return "", lanReasonSecretKind
		}
		metadata["accessKeyID"] = accessKeyID
		return secretAccessKey, ""
	default:
		return "", lanReasonSecretKind
	}
}

func summarizeLANCandidates(candidates []lanImportCandidate) LANPullSummary {
	summary := LANPullSummary{
		Total:       len(candidates),
		Credentials: make([]LANPullCredentialPreview, 0, len(candidates)),
	}
	for _, candidate := range candidates {
		switch candidate.Action {
		case lanActionAdd:
			summary.Added++
		case lanActionUpdate:
			summary.Updated++
		case lanActionConflict:
			summary.Conflicts++
		case lanActionSkip:
			summary.Skipped++
			if candidate.Reason == lanReasonNoSecret {
				summary.SkippedWithoutSecret++
			}
		}
		summary.Credentials = append(summary.Credentials, LANPullCredentialPreview{
			CredentialID:   candidate.ID,
			Name:           candidate.Name,
			ProviderID:     candidate.ProviderID,
			CredentialKind: candidate.CredentialKind,
			Action:         candidate.Action,
			Reason:         candidate.Reason,
		})
	}
	summary.Importable = summary.Added + summary.Updated
	return summary
}

// importLANCandidates encrypts each secret and upserts by credential UUID in a
// single transaction. Conflicts with an existing different-provider ID are
// reported, never overwritten.
func (r *LANReceiver) importLANCandidates(ctx context.Context, workspaceID string, candidates []lanImportCandidate) (*LANPullResult, error) {
	result := &LANPullResult{}
	now := r.now().Unix()
	err := r.store.WithTx(ctx, func(tx *storage.Tx) error {
		for _, candidate := range candidates {
			switch candidate.Action {
			case lanActionConflict:
				result.Conflicts++
				continue
			case lanActionSkip:
				result.Skipped++
				if candidate.Reason == lanReasonNoSecret {
					result.SkippedWithoutSecret++
				}
				continue
			}
			encrypted, err := r.cipher.EncryptString(candidate.Secret)
			if err != nil {
				return fmt.Errorf("encrypt transferred credential: %w", err)
			}
			record := model.Credential{
				ID:                 candidate.ID,
				Name:               candidate.Name,
				ProviderID:         candidate.ProviderID,
				CredentialKind:     candidate.CredentialKind,
				EncryptedSecret:    encrypted,
				SecretMasked:       mtcrypto.MaskSecret(candidate.Secret),
				Metadata:           candidate.Metadata,
				SortOrder:          candidate.SortOrder,
				Enabled:            candidate.Enabled,
				AutoPaused:         false,
				PauseReason:        "",
				RefreshIntervalSec: defaultRefreshInterval(candidate.ProviderID),
				CreatedAt:          now,
				UpdatedAt:          now,
			}
			created, err := tx.UpsertCredential(ctx, workspaceID, &record)
			if errors.Is(err, storage.ErrProviderConflict) {
				result.Conflicts++
				continue
			}
			if err != nil {
				return fmt.Errorf("import transferred credential: %w", err)
			}
			if created {
				result.Added++
			} else {
				result.Updated++
			}
			if record.Enabled {
				result.ImportedIDs = append(result.ImportedIDs, record.ID)
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	result.Imported = result.Added + result.Updated
	return result, nil
}
