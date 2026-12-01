package transfer

import (
	"encoding/base64"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"
)

// LAN transfer protocol constants pinned by shared/transfer-schema/wire-contract.md.
const (
	LANProtocolVersion = 1
	// LANTransferScheme is the QR URI scheme; the authority is the protocol
	// version ("v1").
	LANTransferScheme = "mytoken-transfer"
	// LANMaxURIBytes bounds the pasted URI; real payloads are under 300 bytes.
	LANMaxURIBytes = 4096
	// LANDefaultSessionTTL is the five-minute one-shot session lifetime.
	LANDefaultSessionTTL = 5 * time.Minute
)

var lanURIQueryKeys = map[string]bool{
	"session":   true,
	"host":      true,
	"port":      true,
	"publicKey": true,
	"expiry":    true,
	"code":      true,
}

// LANTransferURI is the validated form of a mytoken-transfer://v1 QR payload.
// SessionID is the uppercase, hyphenated UUID from the Mac; PublicKey is the
// Mac's 32-byte X25519 ephemeral public key decoded from unpadded base64url.
type LANTransferURI struct {
	SessionID      string
	Host           string
	Port           int
	PublicKey      []byte
	ExpiresAt      time.Time
	ConnectionCode string
}

// ParseLANTransferURI validates a pasted macOS transfer URI. Every structural
// failure is reported as invalid_uri; expiry is checked separately by the
// receiver so the API can distinguish expired from malformed.
func ParseLANTransferURI(raw string) (*LANTransferURI, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" || len(trimmed) > LANMaxURIBytes {
		return nil, lanErrorf(LANErrorInvalidURI, "transfer URI is empty or too long")
	}
	parsed, err := url.Parse(trimmed)
	if err != nil ||
		parsed.Scheme != LANTransferScheme ||
		parsed.Host != "v"+strconv.Itoa(LANProtocolVersion) ||
		parsed.User != nil ||
		parsed.Fragment != "" ||
		parsed.RawPath != "" ||
		parsed.Path != "" ||
		parsed.Opaque != "" {
		return nil, lanErrorf(LANErrorInvalidURI, "transfer URI must be mytoken-transfer://v1 with no path, user or fragment")
	}
	query, err := url.ParseQuery(parsed.RawQuery)
	if err != nil || len(query) != len(lanURIQueryKeys) {
		return nil, lanErrorf(LANErrorInvalidURI, "transfer URI must carry exactly six query parameters")
	}
	for key, values := range query {
		if !lanURIQueryKeys[key] || len(values) != 1 {
			return nil, lanErrorf(LANErrorInvalidURI, "transfer URI has a missing, duplicate or unknown query parameter")
		}
	}

	session := query.Get("session")
	sessionID, err := uuid.Parse(session)
	if err != nil || session != strings.ToUpper(sessionID.String()) {
		return nil, lanErrorf(LANErrorInvalidURI, "session must be an uppercase hyphenated UUID")
	}

	host := query.Get("host")
	if !validLANHost(host) {
		return nil, lanErrorf(LANErrorInvalidURI, "host is not an IPv4 address or hostname")
	}

	portValue := query.Get("port")
	if !isDecimalDigits(portValue) {
		return nil, lanErrorf(LANErrorInvalidURI, "port must be a decimal number")
	}
	port, err := strconv.Atoi(portValue)
	if err != nil || port < 1 || port > 65535 {
		return nil, lanErrorf(LANErrorInvalidURI, "port must be between 1 and 65535")
	}

	publicKey, err := decodeLANBase64URL(query.Get("publicKey"))
	if err != nil || len(publicKey) != 32 {
		return nil, lanErrorf(LANErrorInvalidURI, "publicKey must be 32 bytes of unpadded base64url")
	}

	expiryValue := query.Get("expiry")
	if !strings.Contains(expiryValue, ".") {
		return nil, lanErrorf(LANErrorInvalidURI, "expiry must be ISO-8601 with fractional seconds")
	}
	expiresAt, err := time.Parse(time.RFC3339Nano, expiryValue)
	if err != nil {
		return nil, lanErrorf(LANErrorInvalidURI, "expiry must be an ISO-8601 timestamp")
	}

	code := query.Get("code")
	if !isDecimalDigits(code) || len(code) != 6 {
		return nil, lanErrorf(LANErrorInvalidURI, "code must be six digits")
	}
	codeValue, _ := strconv.Atoi(code)
	if codeValue < 100000 || codeValue > 999999 {
		return nil, lanErrorf(LANErrorInvalidURI, "code must be between 100000 and 999999")
	}

	return &LANTransferURI{
		SessionID:      session,
		Host:           host,
		Port:           port,
		PublicKey:      publicKey,
		ExpiresAt:      expiresAt,
		ConnectionCode: code,
	}, nil
}

// Expired reports whether the one-shot session lifetime has elapsed.
func (u *LANTransferURI) Expired(now time.Time) bool {
	return !now.Before(u.ExpiresAt)
}

// validLANHost mirrors the Swift lexical host check: an ASCII hostname or
// dotted IPv4 address, with localhost explicitly allowed.
func validLANHost(value string) bool {
	if value == "" || len(value) > 253 {
		return false
	}
	for i := 0; i < len(value); i++ {
		b := value[i]
		if b < 0x21 || b > 0x7e {
			return false
		}
		switch b {
		case '/', '\\', '?', '#', '@', ':', '[', ']':
			return false
		}
	}
	if value == "localhost" {
		return true
	}
	numeric := true
	for i := 0; i < len(value); i++ {
		b := value[i]
		if (b < '0' || b > '9') && b != '.' {
			numeric = false
			break
		}
	}
	if numeric {
		labels := strings.Split(value, ".")
		if len(labels) != 4 {
			return false
		}
		for _, label := range labels {
			if label == "" || len(label) > 3 {
				return false
			}
			octet, err := strconv.Atoi(label)
			if err != nil || octet < 0 || octet > 255 {
				return false
			}
		}
		return true
	}
	for _, label := range strings.Split(value, ".") {
		if label == "" || len(label) > 63 {
			return false
		}
		if !isASCIIAlnum(label[0]) || !isASCIIAlnum(label[len(label)-1]) {
			return false
		}
		for i := 0; i < len(label); i++ {
			if !isASCIIAlnum(label[i]) && label[i] != '-' {
				return false
			}
		}
	}
	return true
}

func isASCIIAlnum(b byte) bool {
	return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || (b >= '0' && b <= '9')
}

func isDecimalDigits(value string) bool {
	if value == "" {
		return false
	}
	for i := 0; i < len(value); i++ {
		if value[i] < '0' || value[i] > '9' {
			return false
		}
	}
	return true
}

// decodeLANBase64URL decodes the unpadded URL-safe encoding used by the QR URI
// and by secretEnvelope entries. The wire's Data fields use padded standard
// Base64 instead; see decodeLANStdBase64.
func decodeLANBase64URL(value string) ([]byte, error) {
	if value == "" || len(value)%4 == 1 {
		return nil, errInvalidBase64URL
	}
	for i := 0; i < len(value); i++ {
		b := value[i]
		if !isASCIIAlnum(b) && b != '-' && b != '_' {
			return nil, errInvalidBase64URL
		}
	}
	return base64.RawURLEncoding.DecodeString(value)
}

// decodeLANStdBase64 decodes the padded standard Base64 that Swift's
// JSONEncoder emits for Data-typed wire fields.
func decodeLANStdBase64(value string) ([]byte, error) {
	if value == "" {
		return nil, errInvalidBase64
	}
	return base64.StdEncoding.DecodeString(value)
}
