package transfer

import (
	"errors"
	"fmt"
)

// Stable LAN pull error codes surfaced by POST /api/v1/transfer/pull.
const (
	LANErrorInvalidURI            = "invalid_uri"
	LANErrorExpired               = "expired"
	LANErrorUnreachable           = "unreachable"
	LANErrorTimeout               = "timeout"
	LANErrorRateLimited           = "rate_limited"
	LANErrorPublicAddressRejected = "public_address_rejected"
	LANErrorHandshakeRejected     = "handshake_rejected"
	LANErrorDecryptFailed         = "decrypt_failed"
	LANErrorInvalidPayload        = "invalid_payload"
	LANErrorCodeMismatch          = "code_mismatch"
)

var (
	errInvalidBase64URL = errors.New("invalid unpadded base64url")
	errInvalidBase64    = errors.New("invalid padded base64")
)

// LANError is a stable, user-facing LAN pull failure. Messages never contain
// URI query values, keys, ciphertext or credential secrets.
type LANError struct {
	Code    string
	Message string
}

func (e *LANError) Error() string { return e.Message }

func lanErrorf(code string, format string, args ...any) *LANError {
	return &LANError{Code: code, Message: fmt.Sprintf(format, args...)}
}

// LANErrorCode returns the stable code of a LAN error, or "" for other errors.
func LANErrorCode(err error) string {
	var lanErr *LANError
	if errors.As(err, &lanErr) {
		return lanErr.Code
	}
	return ""
}

// errLineTooLong is an internal wire framing failure.
var errLineTooLong = errors.New("transfer wire line exceeds 64 KiB")
