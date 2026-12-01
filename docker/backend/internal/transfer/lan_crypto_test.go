package transfer

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"os"
	"testing"

	"golang.org/x/crypto/hkdf"
)

// cryptoKitVector is a synthetic macOS CryptoKit vector shared with the
// Android interop test. It contains no credential material.
type cryptoKitVector struct {
	SessionID         string `json:"sessionID"`
	MacPrivateKey     string `json:"macPrivateKey"`
	AndroidPrivateKey string `json:"androidPrivateKey"`
	MacPublicKey      string `json:"macPublicKey"`
	AndroidPublicKey  string `json:"androidPublicKey"`
	SessionKey        string `json:"sessionKey"`
	Nonce             string `json:"nonce"`
	Tag               string `json:"tag"`
	Ciphertext        string `json:"ciphertext"`
	Plaintext         string `json:"plaintext"`
}

func loadCryptoKitVector(t *testing.T) cryptoKitVector {
	t.Helper()
	data, err := os.ReadFile("testdata/cryptokit-transfer-vector.json")
	if err != nil {
		t.Fatalf("read vector: %v", err)
	}
	var vector cryptoKitVector
	if err := json.Unmarshal(data, &vector); err != nil {
		t.Fatalf("decode vector: %v", err)
	}
	return vector
}

func mustHex(t *testing.T, value string) []byte {
	t.Helper()
	decoded, err := hex.DecodeString(value)
	if err != nil {
		t.Fatalf("decode hex: %v", err)
	}
	return decoded
}

// TestCryptoKitInteropVector proves the Go receiver derives the exact session
// key produced by Apple CryptoKit and opens a CryptoKit-sealed message.
func TestCryptoKitInteropVector(t *testing.T) {
	vector := loadCryptoKitVector(t)
	macPrivate, err := ecdh.X25519().NewPrivateKey(mustHex(t, vector.MacPrivateKey))
	if err != nil {
		t.Fatalf("mac private key: %v", err)
	}
	if got := hex.EncodeToString(macPrivate.PublicKey().Bytes()); got != vector.MacPublicKey {
		t.Fatalf("mac public key = %s, want %s", got, vector.MacPublicKey)
	}
	androidPrivate, err := ecdh.X25519().NewPrivateKey(mustHex(t, vector.AndroidPrivateKey))
	if err != nil {
		t.Fatalf("android private key: %v", err)
	}
	if got := hex.EncodeToString(androidPrivate.PublicKey().Bytes()); got != vector.AndroidPublicKey {
		t.Fatalf("android public key = %s, want %s", got, vector.AndroidPublicKey)
	}

	shared, err := deriveLANSharedSecret(androidPrivate, mustHex(t, vector.MacPublicKey))
	if err != nil {
		t.Fatalf("derive shared secret: %v", err)
	}
	sessionKey, err := deriveLANSessionKey(shared, vector.SessionID)
	if err != nil {
		t.Fatalf("derive session key: %v", err)
	}
	if got := hex.EncodeToString(sessionKey); got != vector.SessionKey {
		t.Fatalf("session key = %s, want %s", got, vector.SessionKey)
	}

	message := lanEncryptedMessage{
		ProtocolVersion:   LANProtocolVersion,
		SessionID:         vector.SessionID,
		Nonce:             encodeLANStdBase64(mustHex(t, vector.Nonce)),
		Ciphertext:        encodeLANStdBase64(mustHex(t, vector.Ciphertext)),
		AuthenticationTag: encodeLANStdBase64(mustHex(t, vector.Tag)),
	}
	plaintext, err := openLANMessage(message, sessionKey, vector.SessionID)
	if err != nil {
		t.Fatalf("open CryptoKit message: %v", err)
	}
	if string(plaintext) != vector.Plaintext {
		t.Fatalf("plaintext mismatch:\n got %s\nwant %s", plaintext, vector.Plaintext)
	}
	if _, err := parseLANTransferPackage(plaintext); err != nil {
		t.Fatalf("decrypted package failed schema validation: %v", err)
	}
}

// TestHKDFRFC5869Case1 pins the HKDF-SHA256 primitive to RFC 5869 A.1.
func TestHKDFRFC5869Case1(t *testing.T) {
	ikm := make([]byte, 22)
	for i := range ikm {
		ikm[i] = 0x0b
	}
	salt := mustHex(t, "000102030405060708090a0b0c")
	info := mustHex(t, "f0f1f2f3f4f5f6f7f8f9")
	reader := hkdf.New(sha256.New, ikm, salt, info)
	output := make([]byte, 42)
	if _, err := io.ReadFull(reader, output); err != nil {
		t.Fatalf("hkdf: %v", err)
	}
	const want = "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"
	if got := hex.EncodeToString(output); got != want {
		t.Fatalf("HKDF output = %s, want %s", got, want)
	}
}

// TestAES256GCMZeroVector pins AES-256-GCM to the classic all-zero vector.
func TestAES256GCMZeroVector(t *testing.T) {
	block, err := aes.NewCipher(make([]byte, 32))
	if err != nil {
		t.Fatalf("aes: %v", err)
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		t.Fatalf("gcm: %v", err)
	}
	sealed := aead.Seal(nil, make([]byte, 12), make([]byte, 16), nil)
	const want = "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919"
	if got := hex.EncodeToString(sealed); got != want {
		t.Fatalf("AES-256-GCM output = %s, want %s", got, want)
	}
}

func TestSealOpenRoundTrip(t *testing.T) {
	sessionID := "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30"
	key := make([]byte, lanKeyBytes)
	for i := range key {
		key[i] = byte(i)
	}
	nonce := make([]byte, lanNonceBytes)
	for i := range nonce {
		nonce[i] = byte(0xa0 + i)
	}
	plaintext := []byte(`{"schemaVersion":1}`)
	message, err := sealLANMessage(plaintext, key, sessionID, nonce)
	if err != nil {
		t.Fatalf("seal: %v", err)
	}
	opened, err := openLANMessage(message, key, sessionID)
	if err != nil {
		t.Fatalf("open: %v", err)
	}
	if string(opened) != string(plaintext) {
		t.Fatalf("round trip = %q, want %q", opened, plaintext)
	}
	if _, err := openLANMessage(message, key, "00000000-0000-0000-0000-000000000000"); err == nil {
		t.Fatal("open with another session ID must fail authentication")
	}
	tampered := message
	ciphertext := mustDecodeStd(t, message.Ciphertext)
	ciphertext[0] ^= 0xff
	tampered.Ciphertext = encodeLANStdBase64(ciphertext)
	if _, err := openLANMessage(tampered, key, sessionID); err == nil {
		t.Fatal("tampered ciphertext must fail authentication")
	}
}

func mustDecodeStd(t *testing.T, value string) []byte {
	t.Helper()
	decoded, err := decodeLANStdBase64(value)
	if err != nil {
		t.Fatalf("decode base64: %v", err)
	}
	return decoded
}
