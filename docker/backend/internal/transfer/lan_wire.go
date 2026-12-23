package transfer

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"strings"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/model"
)

// lanMaxLineBytes is the wire framing cap shared with the Swift server and the
// Android client. Every message is one JSON line terminated by '\n'.
const lanMaxLineBytes = 64 * 1024

// ---- Wire messages (field names are pinned by the wire contract) ----

type lanConnectionRequest struct {
	SessionID             string `json:"sessionID"`
	ConnectionCode        string `json:"connectionCode"`
	MacEphemeralPublicKey string `json:"macEphemeralPublicKey"`
}

type lanAck struct {
	OK              bool `json:"ok"`
	ProtocolVersion int  `json:"protocolVersion"`
}

type lanHandshake struct {
	SessionID                 string `json:"sessionID"`
	AndroidEphemeralPublicKey string `json:"androidEphemeralPublicKey"`
}

type lanEncryptedMessage struct {
	ProtocolVersion   int    `json:"protocolVersion"`
	SessionID         string `json:"sessionID"`
	Nonce             string `json:"nonce"`
	Ciphertext        string `json:"ciphertext"`
	AuthenticationTag string `json:"authenticationTag"`
}

// ---- TransferPackageV1 wire schema ----

type lanTransferCredential struct {
	SchemaVersion  int               `json:"schemaVersion"`
	CredentialID   string            `json:"credentialId"`
	ProviderID     string            `json:"providerId"`
	CredentialKind string            `json:"credentialKind"`
	Name           string            `json:"name"`
	IsEnabled      *bool             `json:"isEnabled"`
	SortOrder      *int              `json:"sortOrder"`
	Metadata       map[string]string `json:"metadata"`
}

type lanTransferPreferences struct {
	RefreshIntervalMinutes *int      `json:"refreshIntervalMinutes"`
	WifiOnly               *bool     `json:"wifiOnly"`
	OpenAppRefresh         *bool     `json:"openAppRefresh"`
	NotificationsEnabled   *bool     `json:"notificationsEnabled"`
	AlertThresholds        *[]int    `json:"alertThresholds"`
	PinnedCredentialIDs    *[]string `json:"pinnedCredentialIds"`
}

type lanSecretEntry struct {
	CredentialID    string  `json:"credentialId"`
	BearerToken     *string `json:"bearerToken"`
	APIKey          *string `json:"apiKey"`
	AccessKeyID     *string `json:"accessKeyID"`
	SecretAccessKey *string `json:"secretAccessKey"`
}

type lanSecretEnvelope struct {
	Algorithm          string           `json:"algorithm"`
	KeyAgreement       string           `json:"keyAgreement"`
	Nonce              string           `json:"nonce"`
	Ciphertext         string           `json:"ciphertext"`
	Tag                string           `json:"tag"`
	EphemeralPublicKey string           `json:"ephemeralPublicKey"`
	AssociatedData     *string          `json:"associatedData"`
	Entries            []lanSecretEntry `json:"entries"`
}

type lanTransferPackage struct {
	SchemaVersion  int                     `json:"schemaVersion"`
	Credentials    []lanTransferCredential `json:"credentials"`
	Preferences    lanTransferPreferences  `json:"preferences"`
	SecretEnvelope lanSecretEnvelope       `json:"secretEnvelope"`
	ExportedAt     string                  `json:"exportedAt"`
}

// lanMetadataAllowlist mirrors TransferCredential.metadataAllowlist in Swift.
// accessKeyID is intentionally absent: it travels in the secret envelope entry
// for accessKeyPair credentials. Every other key is derived from the single
// authoritative provider metadata allowlist in model.
var lanMetadataAllowlist = func() map[string]bool {
	allowed := make(map[string]bool, len(model.ProviderMetadataAllowlist))
	for _, key := range model.ProviderMetadataAllowlist {
		if key == "accessKeyID" {
			continue
		}
		allowed[key] = true
	}
	return allowed
}()

// lanParsedCredential is a schema-validated credential plus its decoded uuid.
type lanParsedCredential struct {
	ID             string // lowercase canonical UUID
	ProviderID     string
	CredentialKind string
	Name           string
	Enabled        bool
	SortOrder      int
	Metadata       map[string]string
}

// lanParsedPackage holds everything needed to preview and import a package.
// Preference values are validated but not applied (Phase 3 imports credentials
// only; settings stay a ConfigurationBackupV1 concern).
type lanParsedPackage struct {
	Credentials []lanParsedCredential
	Entries     map[string]lanSecretEntry // key: lowercase canonical UUID
	ExportedAt  time.Time
}

// parseLANTransferPackage strictly validates a decrypted TransferPackageV1.
func parseLANTransferPackage(data []byte) (*lanParsedPackage, error) {
	if len(bytes.TrimSpace(data)) == 0 {
		return nil, lanErrorf(LANErrorInvalidPayload, "transfer package is empty")
	}
	var wire lanTransferPackage
	if err := json.Unmarshal(data, &wire); err != nil {
		return nil, lanErrorf(LANErrorInvalidPayload, "transfer package is not valid JSON")
	}
	if wire.SchemaVersion != 1 {
		return nil, lanErrorf(LANErrorInvalidPayload, "unsupported transfer schemaVersion %d", wire.SchemaVersion)
	}
	exportedAt, err := time.Parse(time.RFC3339Nano, wire.ExportedAt)
	if err != nil {
		return nil, lanErrorf(LANErrorInvalidPayload, "exportedAt is not an ISO-8601 timestamp")
	}
	if err := validateLANPreferences(wire.Preferences); err != nil {
		return nil, err
	}

	parsed := &lanParsedPackage{
		Credentials: make([]lanParsedCredential, 0, len(wire.Credentials)),
		Entries:     make(map[string]lanSecretEntry, len(wire.SecretEnvelope.Entries)),
		ExportedAt:  exportedAt,
	}
	seen := make(map[string]bool, len(wire.Credentials))
	for _, credential := range wire.Credentials {
		if credential.SchemaVersion != 1 {
			return nil, lanErrorf(LANErrorInvalidPayload, "credential schemaVersion must be 1")
		}
		id, err := canonicalLANUUID(credential.CredentialID)
		if err != nil {
			return nil, lanErrorf(LANErrorInvalidPayload, "credentialId must be a UUID")
		}
		if seen[id] {
			return nil, lanErrorf(LANErrorInvalidPayload, "transfer package contains duplicate credentialId")
		}
		seen[id] = true
		if !validLANProviderID(credential.ProviderID) {
			return nil, lanErrorf(LANErrorInvalidPayload, "unsupported providerId in transfer package")
		}
		if !validLANCredentialKind(credential.CredentialKind) {
			return nil, lanErrorf(LANErrorInvalidPayload, "unsupported credentialKind in transfer package")
		}
		if len(credential.Metadata) > 0 {
			metadata := make(map[string]string, len(credential.Metadata))
			for key, value := range credential.Metadata {
				if !lanMetadataAllowlist[key] {
					return nil, lanErrorf(LANErrorInvalidPayload, "unsupported metadata key in transfer package")
				}
				metadata[key] = value
			}
			credential.Metadata = metadata
		}
		if credential.Metadata == nil {
			credential.Metadata = map[string]string{}
		}
		enabled := true
		if credential.IsEnabled != nil {
			enabled = *credential.IsEnabled
		}
		sortOrder := 0
		if credential.SortOrder != nil {
			sortOrder = *credential.SortOrder
		}
		parsed.Credentials = append(parsed.Credentials, lanParsedCredential{
			ID:             id,
			ProviderID:     credential.ProviderID,
			CredentialKind: credential.CredentialKind,
			Name:           strings.TrimSpace(credential.Name),
			Enabled:        enabled,
			SortOrder:      sortOrder,
			Metadata:       credential.Metadata,
		})
	}

	if err := validateLANEnvelope(wire.SecretEnvelope); err != nil {
		return nil, err
	}
	for index, entry := range wire.SecretEnvelope.Entries {
		id, err := canonicalLANUUID(entry.CredentialID)
		if err != nil {
			return nil, lanErrorf(LANErrorInvalidPayload, "secret entry credentialId must be a UUID")
		}
		if !seen[id] {
			return nil, lanErrorf(LANErrorInvalidPayload, "secret entry references an unknown credential")
		}
		entry.CredentialID = id
		wire.SecretEnvelope.Entries[index] = entry
	}
	for _, entry := range wire.SecretEnvelope.Entries {
		if _, exists := parsed.Entries[entry.CredentialID]; exists {
			return nil, lanErrorf(LANErrorInvalidPayload, "transfer package contains duplicate secret entries")
		}
		parsed.Entries[entry.CredentialID] = entry
	}
	return parsed, nil
}

func validateLANPreferences(preferences lanTransferPreferences) error {
	if preferences.RefreshIntervalMinutes == nil ||
		preferences.WifiOnly == nil ||
		preferences.OpenAppRefresh == nil ||
		preferences.NotificationsEnabled == nil ||
		preferences.AlertThresholds == nil ||
		preferences.PinnedCredentialIDs == nil {
		return lanErrorf(LANErrorInvalidPayload, "transfer preferences are incomplete")
	}
	switch *preferences.RefreshIntervalMinutes {
	case 1, 5, 15, 30:
	default:
		return lanErrorf(LANErrorInvalidPayload, "invalid refreshIntervalMinutes")
	}
	for _, threshold := range *preferences.AlertThresholds {
		if threshold < 0 || threshold > 100 {
			return lanErrorf(LANErrorInvalidPayload, "invalid alertThresholds")
		}
	}
	for _, pin := range *preferences.PinnedCredentialIDs {
		if _, err := canonicalLANUUID(pin); err != nil {
			return lanErrorf(LANErrorInvalidPayload, "invalid pinnedCredentialIds")
		}
	}
	return nil
}

func validateLANEnvelope(envelope lanSecretEnvelope) error {
	if envelope.Algorithm != "AES-256-GCM" && envelope.Algorithm != "ChaCha20-Poly1305" {
		return lanErrorf(LANErrorInvalidPayload, "invalid secretEnvelope algorithm")
	}
	if envelope.KeyAgreement != "X25519-HKDF-SHA256" {
		return lanErrorf(LANErrorInvalidPayload, "invalid secretEnvelope keyAgreement")
	}
	for _, field := range []string{envelope.Nonce, envelope.Ciphertext, envelope.Tag, envelope.EphemeralPublicKey} {
		if _, err := decodeLANBase64URL(field); err != nil {
			return lanErrorf(LANErrorInvalidPayload, "invalid base64url field in secretEnvelope")
		}
	}
	for _, entry := range envelope.Entries {
		values := []*string{entry.BearerToken, entry.APIKey, entry.AccessKeyID, entry.SecretAccessKey}
		present := 0
		for _, value := range values {
			if value == nil {
				continue
			}
			present++
			if _, err := decodeLANBase64URL(*value); err != nil {
				return lanErrorf(LANErrorInvalidPayload, "invalid base64url secret in secretEnvelope")
			}
		}
		if present == 0 {
			return lanErrorf(LANErrorInvalidPayload, "secretEnvelope entry has no secret fields")
		}
		if (entry.AccessKeyID == nil) != (entry.SecretAccessKey == nil) {
			return lanErrorf(LANErrorInvalidPayload, "secretEnvelope access key pair is incomplete")
		}
	}
	return nil
}

func canonicalLANUUID(value string) (string, error) {
	parsed, err := uuid.Parse(strings.TrimSpace(value))
	if err != nil {
		return "", err
	}
	return parsed.String(), nil
}

// validLANProviderID derives the accepted LAN provider ids from the single
// authoritative list in model.SupportedProviderIDs, which mirrors
// shared/transfer-schema/wire-contract.md and the desktop/mobile clients.
func validLANProviderID(value string) bool {
	return model.IsSupportedProviderID(value)
}

func validLANCredentialKind(value string) bool {
	switch value {
	case "bearerAPIKey", "apiKey", "accessKeyPair":
		return true
	}
	return false
}

func encodeLANStdBase64(value []byte) string {
	return base64.StdEncoding.EncodeToString(value)
}

// writeLANLine marshals one newline-terminated JSON line.
func writeLANLine(writer io.Writer, value any) error {
	encoded, err := json.Marshal(value)
	if err != nil {
		return err
	}
	encoded = append(encoded, '\n')
	_, err = writer.Write(encoded)
	return err
}

// readLANLine reads one newline-terminated line with the shared 64 KiB cap.
func readLANLine(reader *bufio.Reader) ([]byte, error) {
	line := make([]byte, 0, 512)
	for {
		fragment, err := reader.ReadSlice('\n')
		if len(line)+len(fragment) > lanMaxLineBytes+1 {
			return nil, errLineTooLong
		}
		line = append(line, fragment...)
		switch {
		case err == nil:
			return line[:len(line)-1], nil
		case errors.Is(err, bufio.ErrBufferFull):
			continue
		default:
			return nil, err
		}
	}
}
