// Package crypto derives encryption keys from the master key and implements
// AES-256-GCM credential envelopes, token hashing and log scrubbing.
package crypto

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"

	"golang.org/x/crypto/hkdf"
)

const (
	// CredentialKeyInfo is the HKDF info string for the credentials cipher.
	CredentialKeyInfo = "mytoken-credentials-v1"
	// SessionKeyInfo is the HKDF info string for session cookie signatures.
	SessionKeyInfo = "mytoken-session-v1"
	// APIKeyInfo is reserved for API token helpers.
	APIKeyInfo = "mytoken-api-v1"
	// AlertConfigKeyInfo is the HKDF info string for notification channel
	// configuration (webhook URLs, bot tokens and SMTP passwords).
	AlertConfigKeyInfo = "mytoken-alerts-v1"
	// LLMConfigKeyInfo is the HKDF info string for the web-configured AI
	// insights model API key.
	LLMConfigKeyInfo = "mytoken-llm-config-v1"

	keyBytes = 32
)

// DeriveKey expands the master key into a 32-byte purpose-bound key.
func DeriveKey(masterKey []byte, info string) ([]byte, error) {
	if len(masterKey) == 0 {
		return nil, errors.New("master key is empty")
	}
	reader := hkdf.New(sha256.New, masterKey, nil, []byte(info))
	key := make([]byte, keyBytes)
	if _, err := io.ReadFull(reader, key); err != nil {
		return nil, fmt.Errorf("derive key: %w", err)
	}
	return key, nil
}

// Cipher seals and opens credential secrets with AES-256-GCM. The envelope is
// nonce || ciphertext || tag, so a single BLOB column is sufficient.
type Cipher struct {
	aead cipher.AEAD
}

// NewCipher builds the credential cipher from the 32-byte master key.
func NewCipher(masterKey []byte) (*Cipher, error) {
	return NewCipherWithInfo(masterKey, CredentialKeyInfo)
}

// NewCipherWithInfo builds a purpose-bound AES-256-GCM cipher. Distinct HKDF
// info strings keep credential secrets and alert channel configuration under
// separate keys.
func NewCipherWithInfo(masterKey []byte, info string) (*Cipher, error) {
	key, err := DeriveKey(masterKey, info)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, fmt.Errorf("create AES cipher: %w", err)
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, fmt.Errorf("create GCM: %w", err)
	}
	return &Cipher{aead: aead}, nil
}

// Encrypt seals plaintext with a fresh random nonce.
func (c *Cipher) Encrypt(plaintext []byte) ([]byte, error) {
	nonce := make([]byte, c.aead.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return nil, fmt.Errorf("generate nonce: %w", err)
	}
	return c.aead.Seal(nonce, nonce, plaintext, nil), nil
}

// Decrypt opens an envelope produced by Encrypt.
func (c *Cipher) Decrypt(envelope []byte) ([]byte, error) {
	nonceSize := c.aead.NonceSize()
	if len(envelope) < nonceSize+c.aead.Overhead() {
		return nil, errors.New("encrypted payload is truncated")
	}
	nonce, ciphertext := envelope[:nonceSize], envelope[nonceSize:]
	plaintext, err := c.aead.Open(nil, nonce, ciphertext, nil)
	if err != nil {
		return nil, errors.New("decrypt failed: wrong key or corrupted payload")
	}
	return plaintext, nil
}

// EncryptString is a convenience wrapper for credential secrets.
func (c *Cipher) EncryptString(secret string) ([]byte, error) { return c.Encrypt([]byte(secret)) }

// DecryptString is a convenience wrapper for credential secrets.
func (c *Cipher) DecryptString(envelope []byte) (string, error) {
	plaintext, err := c.Decrypt(envelope)
	if err != nil {
		return "", err
	}
	return string(plaintext), nil
}

// TokenHash returns the lowercase hex SHA-256 of an API token. Raw tokens are
// never persisted.
func TokenHash(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return fmt.Sprintf("%x", sum[:])
}
