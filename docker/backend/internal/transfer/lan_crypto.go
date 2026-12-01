package transfer

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"strings"

	"golang.org/x/crypto/hkdf"
)

// LAN session crypto constants pinned by the shared wire contract and the
// Swift implementation (RoutinUsage/Transfer/TransferSession.swift).
const (
	lanHKDFInfo = "mytoken-transfer/v1/hkdf-sha256"
	// lanSpecHKDFInfo is the info string written in the Docker spec §8.2.
	// Swift/Android/the wire contract use lanHKDFInfo; see
	// deriveLANSessionKeyWithInfo for the compatibility retry.
	lanSpecHKDFInfo = "mytoken-transfer-v1"
	lanAADPrefix    = "mytoken-transfer/v1|"
	lanKeyBytes     = 32
	lanNonceBytes   = 12
	lanTagBytes     = 16
)

// lanEphemeralKey is one X25519 key pair. The private key never leaves memory.
type lanEphemeralKey struct {
	private *ecdh.PrivateKey
	public  []byte
}

// generateLANEphemeralKey creates the receiver's one-shot X25519 key pair.
func generateLANEphemeralKey() (*lanEphemeralKey, error) {
	private, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return nil, fmt.Errorf("generate X25519 key: %w", err)
	}
	return &lanEphemeralKey{private: private, public: private.PublicKey().Bytes()}, nil
}

// deriveLANSharedSecret computes X25519(our private, Mac public).
func deriveLANSharedSecret(private *ecdh.PrivateKey, macPublic []byte) ([]byte, error) {
	remote, err := ecdh.X25519().NewPublicKey(macPublic)
	if err != nil {
		return nil, fmt.Errorf("invalid Mac ephemeral public key: %w", err)
	}
	shared, err := private.ECDH(remote)
	if err != nil {
		return nil, fmt.Errorf("X25519 key agreement failed: %w", err)
	}
	return shared, nil
}

// deriveLANSessionKey is HKDF-SHA256(shared, salt = uppercase session UUID,
// info = "mytoken-transfer/v1/hkdf-sha256") producing a 32-byte AES-256 key.
func deriveLANSessionKey(sharedSecret []byte, sessionID string) ([]byte, error) {
	return deriveLANSessionKeyWithInfo(sharedSecret, sessionID, lanHKDFInfo)
}

// deriveLANSessionKeyWithInfo allows the receiver to retry with the info
// string written in the Docker spec ("mytoken-transfer-v1"). Swift, Android
// and the shared wire contract all use lanHKDFInfo; the fallback only exists
// for peers built from that spec text and does not weaken AEAD authentication.
func deriveLANSessionKeyWithInfo(sharedSecret []byte, sessionID, info string) ([]byte, error) {
	if len(sharedSecret) == 0 {
		return nil, errors.New("empty X25519 shared secret")
	}
	reader := hkdf.New(sha256.New, sharedSecret, []byte(sessionID), []byte(info))
	key := make([]byte, lanKeyBytes)
	if _, err := io.ReadFull(reader, key); err != nil {
		return nil, fmt.Errorf("derive transfer session key: %w", err)
	}
	return key, nil
}

func lanAssociatedData(sessionID string) []byte {
	return []byte(lanAADPrefix + sessionID)
}

// openLANMessage authenticates and decrypts a TransferEncryptedMessage. The
// wire carries nonce, ciphertext and authenticationTag separately.
func openLANMessage(message lanEncryptedMessage, key []byte, sessionID string) ([]byte, error) {
	if message.ProtocolVersion != LANProtocolVersion {
		return nil, fmt.Errorf("unsupported protocol version %d", message.ProtocolVersion)
	}
	if !strings.EqualFold(message.SessionID, sessionID) {
		return nil, errors.New("encrypted message belongs to another session")
	}
	nonce, err := decodeLANStdBase64(message.Nonce)
	if err != nil || len(nonce) != lanNonceBytes {
		return nil, errors.New("invalid transfer nonce")
	}
	ciphertext, err := decodeLANStdBase64(message.Ciphertext)
	if err != nil {
		return nil, errors.New("invalid transfer ciphertext")
	}
	tag, err := decodeLANStdBase64(message.AuthenticationTag)
	if err != nil || len(tag) != lanTagBytes {
		return nil, errors.New("invalid transfer authentication tag")
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, fmt.Errorf("create AES cipher: %w", err)
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, fmt.Errorf("create AES-GCM: %w", err)
	}
	sealed := make([]byte, 0, len(ciphertext)+len(tag))
	sealed = append(sealed, ciphertext...)
	sealed = append(sealed, tag...)
	plaintext, err := aead.Open(nil, nonce, sealed, lanAssociatedData(sessionID))
	if err != nil {
		return nil, errAuthenticationFailed
	}
	return plaintext, nil
}

// sealLANMessage is the counterpart used by the Go test stub that stands in
// for the macOS TransferServer.
func sealLANMessage(plaintext []byte, key []byte, sessionID string, nonce []byte) (lanEncryptedMessage, error) {
	if len(nonce) != lanNonceBytes {
		return lanEncryptedMessage{}, errors.New("nonce must be 12 bytes")
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return lanEncryptedMessage{}, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return lanEncryptedMessage{}, err
	}
	sealed := aead.Seal(nil, nonce, plaintext, lanAssociatedData(sessionID))
	ciphertext := sealed[:len(sealed)-lanTagBytes]
	tag := sealed[len(sealed)-lanTagBytes:]
	return lanEncryptedMessage{
		ProtocolVersion:   LANProtocolVersion,
		SessionID:         sessionID,
		Nonce:             encodeLANStdBase64(nonce),
		Ciphertext:        encodeLANStdBase64(ciphertext),
		AuthenticationTag: encodeLANStdBase64(tag),
	}, nil
}

var errAuthenticationFailed = errors.New("transfer payload authentication failed")
