package crypto

import (
	"bytes"
	"strings"
	"testing"
)

func testMasterKey() []byte { return bytes.Repeat([]byte{0x2a}, 32) }

func TestCipherRoundTrip(t *testing.T) {
	cipher, err := NewCipher(testMasterKey())
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	secret := "sk-fake-secret-value-9f2a"
	first, err := cipher.EncryptString(secret)
	if err != nil {
		t.Fatalf("EncryptString: %v", err)
	}
	second, err := cipher.EncryptString(secret)
	if err != nil {
		t.Fatalf("EncryptString: %v", err)
	}
	if bytes.Contains(first, []byte(secret)) {
		t.Fatal("ciphertext contains the plaintext")
	}
	if bytes.Equal(first, second) {
		t.Fatal("two encryptions reused the same nonce")
	}
	decrypted, err := cipher.DecryptString(first)
	if err != nil || decrypted != secret {
		t.Fatalf("DecryptString = %q, %v", decrypted, err)
	}
}

func TestCipherRejectsTamperingAndWrongKey(t *testing.T) {
	cipher, err := NewCipher(testMasterKey())
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	envelope, err := cipher.EncryptString("sk-fake-secret-value")
	if err != nil {
		t.Fatalf("EncryptString: %v", err)
	}
	tampered := append([]byte(nil), envelope...)
	tampered[len(tampered)-1] ^= 0xff
	if _, err := cipher.Decrypt(tampered); err == nil {
		t.Fatal("tampered envelope decrypted")
	}
	if _, err := cipher.Decrypt(envelope[:5]); err == nil {
		t.Fatal("truncated envelope decrypted")
	}

	other, err := NewCipher(bytes.Repeat([]byte{0x11}, 32))
	if err != nil {
		t.Fatalf("NewCipher other: %v", err)
	}
	if _, err := other.Decrypt(envelope); err == nil {
		t.Fatal("wrong master key decrypted")
	}
}

func TestDeriveKeyPurposeSeparation(t *testing.T) {
	first, err := DeriveKey(testMasterKey(), CredentialKeyInfo)
	if err != nil {
		t.Fatalf("DeriveKey: %v", err)
	}
	second, err := DeriveKey(testMasterKey(), SessionKeyInfo)
	if err != nil {
		t.Fatalf("DeriveKey: %v", err)
	}
	if len(first) != 32 || len(second) != 32 {
		t.Fatalf("unexpected key lengths %d/%d", len(first), len(second))
	}
	if bytes.Equal(first, second) {
		t.Fatal("HKDF info did not separate the keys")
	}
}

func TestMaskSecretAndSuffix(t *testing.T) {
	cases := map[string]string{
		"sk-abcdefgh9f2a":   "sk-****9f2a",
		"tp-123456784c81":   "tp-****4c81",
		"mt_abcdefghijkl":   "mt_****ijkl",
		"plan-123456784c81": "plan-****4c81",
		"abcdefghijkl":      "****ijkl",
		"short":             "****",
		"":                  "",
	}
	for secret, expected := range cases {
		if got := MaskSecret(secret); got != expected {
			t.Fatalf("MaskSecret(%q) = %q, want %q", secret, got, expected)
		}
	}
	if got := KeySuffix("sk-fake-9f2a"); got != "9f2a" {
		t.Fatalf("KeySuffix = %q", got)
	}
}

func TestTokenHash(t *testing.T) {
	// SHA-256("abc")
	const expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
	if got := TokenHash("abc"); got != expected {
		t.Fatalf("TokenHash = %q", got)
	}
	if strings.Contains(TokenHash("mt_supersecret"), "mt_supersecret") {
		t.Fatal("token hash leaked the raw token")
	}
}

func TestScrubberRemovesCredentials(t *testing.T) {
	input := `Authorization: Bearer sk-abcdefgh1234 Authorization: Bearer opaque.jwt.secret99 Cookie: sid=secretcookie; theme=dark ` +
		`X-Api-Key: tp-12345678 SecretAccessKey=verysecret ` +
		`https://example.invalid/x?token=topsecret&foo=1 ` +
		`body sk-abcdefgh1234 mt_12345678 plan-12345678`
	output := Scrub(input)
	for _, secret := range []string{"sk-abcdefgh1234", "opaque.jwt.secret99", "secretcookie", "tp-12345678", "verysecret", "topsecret", "mt_12345678", "plan-12345678"} {
		if strings.Contains(output, secret) {
			t.Fatalf("scrubbed output still contains %q: %s", secret, output)
		}
	}
	if !strings.Contains(output, redacted) {
		t.Fatalf("expected redaction marker in %q", output)
	}
}

func TestScrubWriter(t *testing.T) {
	var buffer bytes.Buffer
	writer := NewScrubWriter(&buffer)
	if _, err := writer.Write([]byte("token=sk-abcdefgh1234\n")); err != nil {
		t.Fatalf("Write: %v", err)
	}
	if strings.Contains(buffer.String(), "sk-abcdefgh1234") {
		t.Fatalf("scrub writer leaked: %s", buffer.String())
	}
}

func TestScrubberRemovesMCPQueryToken(t *testing.T) {
	const token = "mt_mcpSecret1234567890"
	output := Scrub("GET /mcp?token=" + token + "&a=1 failed")
	if strings.Contains(output, token) {
		t.Fatalf("scrubbed output still contains the MCP token: %s", output)
	}
	if !strings.Contains(output, "?token=[REDACTED]&a=1") {
		t.Fatalf("query token was not redacted: %s", output)
	}
	masked := Scrub("mcp query " + token)
	if strings.Contains(masked, token) || !strings.Contains(masked, "mt_****7890") {
		t.Fatalf("standalone MCP token was not masked: %s", masked)
	}
}
