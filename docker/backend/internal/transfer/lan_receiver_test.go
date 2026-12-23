package transfer

import (
	"bufio"
	"bytes"
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"net"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const (
	stubDeepSeekID = "A1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D"
	stubGLMID      = "B1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D"
	stubVolcID     = "C1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D"
	stubNoSecretID = "D1B2C3D4-E5F6-4A7B-8C9D-0E1F2A3B4C5D"
)

func ptr[T any](value T) *T { return &value }

func encodedLANSecret(value string) string {
	return base64.RawURLEncoding.EncodeToString([]byte(value))
}

func newLANTestEnv(t *testing.T) (*LANReceiver, *storage.Store, *mtcrypto.Cipher) {
	t.Helper()
	ctx := context.Background()
	store, err := storage.Open(ctx, filepath.Join(t.TempDir(), "lan-transfer.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	cipher, err := mtcrypto.NewCipher(bytes.Repeat([]byte{0x51}, 32))
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	receiver := NewLANReceiver(store, cipher)
	// The stub Mac listens on 127.0.0.1; production denies loopback by default
	// and requires MYTOKEN_LAN_ALLOW_LOOPBACK, so tests opt in explicitly.
	receiver.SetAllowLoopback(true)
	return receiver, store, cipher
}

func buildStubLANPackage(t *testing.T) []byte {
	t.Helper()
	enabled := true
	sortOrder := 0
	pkg := lanTransferPackage{
		SchemaVersion: 1,
		Credentials: []lanTransferCredential{
			{
				SchemaVersion: 1, CredentialID: stubDeepSeekID, ProviderID: "deepseek",
				CredentialKind: "bearerAPIKey", Name: "DeepSeek 主号",
				IsEnabled: &enabled, SortOrder: &sortOrder, Metadata: map[string]string{},
			},
			{
				SchemaVersion: 1, CredentialID: stubGLMID, ProviderID: "glm",
				CredentialKind: "apiKey", Name: "GLM 编码",
				IsEnabled: &enabled, SortOrder: ptr(1), Metadata: map[string]string{},
			},
			{
				SchemaVersion: 1, CredentialID: stubVolcID, ProviderID: "volcengine",
				CredentialKind: "accessKeyPair", Name: "火山方舟",
				IsEnabled: &enabled, SortOrder: ptr(2),
				Metadata: map[string]string{"region": "cn-beijing", "planType": "coding"},
			},
			{
				SchemaVersion: 1, CredentialID: stubNoSecretID, ProviderID: "xiaomi",
				CredentialKind: "apiKey", Name: "小米无密钥",
				IsEnabled: &enabled, SortOrder: ptr(3),
				Metadata: map[string]string{"usageKind": "api"},
			},
		},
		Preferences: lanTransferPreferences{
			RefreshIntervalMinutes: ptr(15),
			WifiOnly:               ptr(false),
			OpenAppRefresh:         ptr(true),
			NotificationsEnabled:   ptr(true),
			AlertThresholds:        &[]int{50, 80},
			PinnedCredentialIDs:    &[]string{},
		},
		SecretEnvelope: lanSecretEnvelope{
			Algorithm:          "AES-256-GCM",
			KeyAgreement:       "X25519-HKDF-SHA256",
			Nonce:              "AA",
			Ciphertext:         "AA",
			Tag:                "AA",
			EphemeralPublicKey: "AA",
			Entries: []lanSecretEntry{
				{CredentialID: stubDeepSeekID, BearerToken: ptr(encodedLANSecret("sk-deepseek-1234"))},
				{CredentialID: stubGLMID, APIKey: ptr(encodedLANSecret("glm-api-key-5678"))},
				{
					CredentialID:    stubVolcID,
					AccessKeyID:     ptr(encodedLANSecret("AKLTtestaccesskey0001")),
					SecretAccessKey: ptr(encodedLANSecret("volc-secret-9012")),
				},
			},
		},
		ExportedAt: "2026-12-01T10:00:00Z",
	}
	data, err := json.Marshal(pkg)
	if err != nil {
		t.Fatalf("marshal stub package: %v", err)
	}
	return data
}

// stubMacServer is a minimal macOS TransferServer: it accepts exactly one
// connection and pins every wire detail from the shared contract.
type stubMacServer struct {
	t           *testing.T
	listener    net.Listener
	sessionID   string
	code        string
	private     *ecdh.PrivateKey
	public      []byte
	packageData []byte
	expiresAt   time.Time
	tamper      bool
	legacyHKDF  bool
	results     chan error
}

func newStubMacServer(t *testing.T, packageData []byte, mutate func(*stubMacServer)) *stubMacServer {
	t.Helper()
	private, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		t.Fatalf("generate Mac key: %v", err)
	}
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	server := &stubMacServer{
		t:           t,
		listener:    listener,
		sessionID:   "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30",
		code:        "482193",
		private:     private,
		public:      private.PublicKey().Bytes(),
		packageData: packageData,
		expiresAt:   time.Now().Add(5 * time.Minute),
		results:     make(chan error, 1),
	}
	if mutate != nil {
		mutate(server)
	}
	t.Cleanup(func() { _ = listener.Close() })
	go server.serve()
	return server
}

func (s *stubMacServer) uri() string {
	values := url.Values{}
	values.Set("session", s.sessionID)
	values.Set("host", "127.0.0.1")
	values.Set("port", strings.Split(s.listener.Addr().String(), ":")[1])
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(s.public))
	values.Set("expiry", s.expiresAt.UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", s.code)
	return "mytoken-transfer://v1?" + values.Encode()
}

func (s *stubMacServer) serve() {
	conn, err := s.listener.Accept()
	if err != nil {
		s.results <- err
		return
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	reader := bufio.NewReader(conn)

	helloLine, err := readLANLine(reader)
	if err != nil {
		s.results <- err
		return
	}
	var hello lanConnectionRequest
	if err := json.Unmarshal(helloLine, &hello); err != nil {
		s.results <- err
		return
	}
	if hello.SessionID != s.sessionID || hello.ConnectionCode != s.code {
		s.results <- errStubRejected
		return
	}
	macKey, err := decodeLANStdBase64(hello.MacEphemeralPublicKey)
	if err != nil || !bytes.Equal(macKey, s.public) {
		s.results <- errStubRejected
		return
	}
	if err := writeLANLine(conn, lanAck{OK: true, ProtocolVersion: LANProtocolVersion}); err != nil {
		s.results <- err
		return
	}

	handshakeLine, err := readLANLine(reader)
	if err != nil {
		s.results <- err
		return
	}
	var handshake lanHandshake
	if err := json.Unmarshal(handshakeLine, &handshake); err != nil {
		s.results <- err
		return
	}
	if handshake.SessionID != s.sessionID {
		s.results <- errStubRejected
		return
	}
	androidPublic, err := decodeLANStdBase64(handshake.AndroidEphemeralPublicKey)
	if err != nil {
		s.results <- err
		return
	}
	androidKey, err := ecdh.X25519().NewPublicKey(androidPublic)
	if err != nil {
		s.results <- err
		return
	}
	shared, err := s.private.ECDH(androidKey)
	if err != nil {
		s.results <- err
		return
	}
	key, err := deriveLANSessionKey(shared, s.sessionID)
	if s.legacyHKDF {
		key, err = deriveLANSessionKeyWithInfo(shared, s.sessionID, lanSpecHKDFInfo)
	}
	if err != nil {
		s.results <- err
		return
	}
	nonce := []byte{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11}
	message, err := sealLANMessage(s.packageData, key, s.sessionID, nonce)
	if err != nil {
		s.results <- err
		return
	}
	if s.tamper {
		ciphertext, err := decodeLANStdBase64(message.Ciphertext)
		if err != nil {
			s.results <- err
			return
		}
		ciphertext[0] ^= 0xff
		message.Ciphertext = encodeLANStdBase64(ciphertext)
	}
	if err := writeLANLine(conn, message); err != nil {
		s.results <- err
		return
	}
	s.results <- nil
}

var errStubRejected = &LANError{Code: "stub_rejected", Message: "stub rejected the hello"}

func (s *stubMacServer) wait(t *testing.T) {
	t.Helper()
	select {
	case err := <-s.results:
		if err != nil {
			t.Fatalf("stub Mac server: %v", err)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("stub Mac server did not finish")
	}
}

func TestLANPullPreviewThenConfirmImports(t *testing.T) {
	receiver, store, cipher := newLANTestEnv(t)
	stub := newStubMacServer(t, buildStubLANPackage(t), nil)
	ctx := context.Background()
	uri := stub.uri()

	preview, err := receiver.Pull(ctx, testWorkspaceID, uri)
	if err != nil {
		t.Fatalf("Pull: %v", err)
	}
	stub.wait(t)
	if preview.ConfirmCode != "482193" {
		t.Fatalf("confirmCode = %q", preview.ConfirmCode)
	}
	if preview.SessionID != stub.sessionID {
		t.Fatalf("sessionId = %q", preview.SessionID)
	}
	if preview.Summary.Total != 4 || preview.Summary.Importable != 3 ||
		preview.Summary.Added != 3 || preview.Summary.Skipped != 1 ||
		preview.Summary.SkippedWithoutSecret != 1 || preview.Summary.Conflicts != 0 {
		t.Fatalf("unexpected preview summary: %+v", preview.Summary)
	}
	if credentials, err := store.ListCredentials(ctx, testWorkspaceID); err != nil || len(credentials) != 0 {
		t.Fatalf("preview must not write credentials: %d %v", len(credentials), err)
	}
	if receiver.PendingSessions() != 1 {
		t.Fatalf("pending sessions = %d, want 1", receiver.PendingSessions())
	}

	if _, err := receiver.Confirm(ctx, testWorkspaceID, uri, "000000"); LANErrorCode(err) != LANErrorCodeMismatch {
		t.Fatalf("wrong code error = %v, want %s", err, LANErrorCodeMismatch)
	}
	if receiver.PendingSessions() != 1 {
		t.Fatal("a wrong confirmation code must keep the pending preview")
	}

	result, err := receiver.Confirm(ctx, testWorkspaceID, uri, "482193")
	if err != nil {
		t.Fatalf("Confirm: %v", err)
	}
	if result.Imported != 3 || result.Added != 3 || result.Updated != 0 ||
		result.Conflicts != 0 || result.Skipped != 1 || result.SkippedWithoutSecret != 1 {
		t.Fatalf("unexpected import result: %+v", result)
	}
	if receiver.PendingSessions() != 0 {
		t.Fatal("confirm must consume the pending preview")
	}

	credentials, err := store.ListCredentials(ctx, testWorkspaceID)
	if err != nil {
		t.Fatalf("list credentials: %v", err)
	}
	if len(credentials) != 3 {
		t.Fatalf("stored credentials = %d, want 3", len(credentials))
	}
	byID := make(map[string]model.Credential, len(credentials))
	for _, credential := range credentials {
		byID[credential.ID] = credential
	}
	deepseek := byID[strings.ToLower(stubDeepSeekID)]
	if secret, err := cipher.DecryptString(deepseek.EncryptedSecret); err != nil || secret != "sk-deepseek-1234" {
		t.Fatalf("deepseek secret = %q, %v", secret, err)
	}
	volc := byID[strings.ToLower(stubVolcID)]
	if secret, err := cipher.DecryptString(volc.EncryptedSecret); err != nil || secret != "volc-secret-9012" {
		t.Fatalf("volcengine secret = %q, %v", secret, err)
	}
	if volc.Metadata["accessKeyID"] != "AKLTtestaccesskey0001" {
		t.Fatalf("volcengine metadata accessKeyID = %q", volc.Metadata["accessKeyID"])
	}
	if volc.CredentialKind != "accessKeyPair" || volc.ProviderID != "volcengine" {
		t.Fatalf("volcengine record = %+v", volc)
	}
	if _, exists := byID[strings.ToLower(stubNoSecretID)]; exists {
		t.Fatal("a credential without a secret must not be written")
	}
}

func TestLANPullMarksUpdatesAndConflicts(t *testing.T) {
	receiver, store, cipher := newLANTestEnv(t)
	ctx := context.Background()
	now := time.Now().Unix()
	for _, existing := range []model.Credential{
		{
			ID: strings.ToLower(stubDeepSeekID), Name: "Existing DeepSeek", ProviderID: "deepseek",
			CredentialKind: "bearerAPIKey", EncryptedSecret: mustEncrypt(t, cipher, "old-secret"),
			SecretMasked: "****cret", Metadata: map[string]string{}, SortOrder: 0,
			Enabled: true, RefreshIntervalSec: 300, CreatedAt: now, UpdatedAt: now,
		},
		{
			ID: strings.ToLower(stubGLMID), Name: "Existing GLM", ProviderID: "routin",
			CredentialKind: "bearerAPIKey", EncryptedSecret: mustEncrypt(t, cipher, "plan-abcdef"),
			SecretMasked: "plan-****cdef", Metadata: map[string]string{}, SortOrder: 1,
			Enabled: true, RefreshIntervalSec: 300, CreatedAt: now, UpdatedAt: now,
		},
	} {
		if err := store.CreateCredential(ctx, testWorkspaceID, &existing); err != nil {
			t.Fatalf("seed credential: %v", err)
		}
	}

	stub := newStubMacServer(t, buildStubLANPackage(t), nil)
	preview, err := receiver.Pull(ctx, testWorkspaceID, stub.uri())
	if err != nil {
		t.Fatalf("Pull: %v", err)
	}
	stub.wait(t)
	if preview.Summary.Added != 1 || preview.Summary.Updated != 1 || preview.Summary.Conflicts != 1 || preview.Summary.Skipped != 1 {
		t.Fatalf("unexpected preview: %+v", preview.Summary)
	}
	result, err := receiver.Confirm(ctx, testWorkspaceID, stub.uri(), stub.code)
	if err != nil {
		t.Fatalf("Confirm: %v", err)
	}
	if result.Added != 1 || result.Updated != 1 || result.Conflicts != 1 || result.Skipped != 1 || result.Imported != 2 {
		t.Fatalf("unexpected result: %+v", result)
	}
	glm, err := store.GetCredential(ctx, testWorkspaceID, strings.ToLower(stubGLMID))
	if err != nil {
		t.Fatalf("load conflicted credential: %v", err)
	}
	if glm.ProviderID != "routin" {
		t.Fatalf("conflicting credential provider = %q, want routin", glm.ProviderID)
	}
}

func TestLANPullExpiredURI(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", "127.0.0.1")
	values.Set("port", "1")
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", time.Now().Add(-time.Minute).UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", "482193")
	uri := "mytoken-transfer://v1?" + values.Encode()
	if _, err := receiver.Pull(context.Background(), testWorkspaceID, uri); LANErrorCode(err) != LANErrorExpired {
		t.Fatalf("expired URI error = %v", err)
	}
}

func TestLANPullRejectsPublicAddressBeforeDialing(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", "169.254.169.254")
	values.Set("port", "80")
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", time.Now().Add(time.Minute).UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", "482193")
	uri := "mytoken-transfer://v1?" + values.Encode()
	if _, err := receiver.Pull(context.Background(), testWorkspaceID, uri); LANErrorCode(err) != LANErrorPublicAddressRejected {
		t.Fatalf("public address error = %v", err)
	}
}

func TestLANPullUnreachable(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	port := strings.Split(listener.Addr().String(), ":")[1]
	_ = listener.Close()
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", "127.0.0.1")
	values.Set("port", port)
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", time.Now().Add(time.Minute).UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", "482193")
	uri := "mytoken-transfer://v1?" + values.Encode()
	if _, err := receiver.Pull(context.Background(), testWorkspaceID, uri); LANErrorCode(err) != LANErrorUnreachable {
		t.Fatalf("unreachable error = %v", err)
	}
}

func TestLANPullTamperedCiphertextFails(t *testing.T) {
	receiver, store, _ := newLANTestEnv(t)
	stub := newStubMacServer(t, buildStubLANPackage(t), func(server *stubMacServer) { server.tamper = true })
	ctx := context.Background()
	if _, err := receiver.Pull(ctx, testWorkspaceID, stub.uri()); LANErrorCode(err) != LANErrorDecryptFailed {
		t.Fatalf("tampered ciphertext error = %v", err)
	}
	stub.wait(t)
	if receiver.PendingSessions() != 0 {
		t.Fatal("a failed decrypt must not create a pending preview")
	}
	if credentials, err := store.ListCredentials(ctx, testWorkspaceID); err != nil || len(credentials) != 0 {
		t.Fatalf("tampered payload must not write credentials: %d %v", len(credentials), err)
	}
}

func TestLANPullPendingExpiry(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	receiver.SetClock(func() time.Time { return base })
	stub := newStubMacServer(t, buildStubLANPackage(t), func(server *stubMacServer) {
		server.expiresAt = base.Add(10 * time.Minute)
	})
	ctx := context.Background()
	if _, err := receiver.Pull(ctx, testWorkspaceID, stub.uri()); err != nil {
		t.Fatalf("Pull: %v", err)
	}
	stub.wait(t)
	receiver.SetClock(func() time.Time { return base.Add(6 * time.Minute) })
	if _, err := receiver.Confirm(ctx, testWorkspaceID, stub.uri(), stub.code); LANErrorCode(err) != LANErrorExpired {
		t.Fatalf("expired pending error = %v", err)
	}
}

func mustEncrypt(t *testing.T, cipher *mtcrypto.Cipher, secret string) []byte {
	t.Helper()
	encrypted, err := cipher.EncryptString(secret)
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	return encrypted
}

func TestBuildLANImportCandidatesSkipsInvalidEntries(t *testing.T) {
	pkg := &lanParsedPackage{
		Credentials: []lanParsedCredential{
			{
				ID: strings.ToLower(stubDeepSeekID), Name: "plan-legacy", ProviderID: "deepseek",
				CredentialKind: "bearerAPIKey", Enabled: true, Metadata: map[string]string{},
			},
			{
				ID: strings.ToLower(stubVolcID), Name: "火山个人版", ProviderID: "volcengine",
				CredentialKind: "accessKeyPair", Enabled: true,
				Metadata: map[string]string{"region": "cn-beijing", "planType": "personal"},
			},
			{
				ID: strings.ToLower(stubGLMID), Name: "GLM", ProviderID: "glm",
				CredentialKind: "apiKey", Enabled: true, Metadata: map[string]string{},
			},
		},
		Entries: map[string]lanSecretEntry{
			strings.ToLower(stubDeepSeekID): {CredentialID: strings.ToLower(stubDeepSeekID), BearerToken: ptr(encodedLANSecret("sk-x"))},
			strings.ToLower(stubVolcID): {
				CredentialID:    strings.ToLower(stubVolcID),
				AccessKeyID:     ptr(encodedLANSecret("AK")),
				SecretAccessKey: ptr(encodedLANSecret("SK")),
			},
			strings.ToLower(stubGLMID): {CredentialID: strings.ToLower(stubGLMID), APIKey: ptr(encodedLANSecret("glm-key"))},
		},
	}
	candidates := buildLANImportCandidates(pkg, map[string]model.Credential{})
	if len(candidates) != 3 {
		t.Fatalf("candidates = %d, want 3", len(candidates))
	}
	if candidates[0].Action != lanActionSkip || candidates[0].Reason != lanReasonInvalidName {
		t.Fatalf("plan- name candidate = %+v", candidates[0])
	}
	if candidates[1].Action != lanActionSkip || candidates[1].Reason != lanReasonInvalidMetadata {
		t.Fatalf("personal volcengine candidate = %+v", candidates[1])
	}
	if candidates[2].Action != lanActionAdd || candidates[2].Secret != "glm-key" {
		t.Fatalf("valid candidate = %+v", candidates[2])
	}
	summary := summarizeLANCandidates(candidates)
	if summary.Added != 1 || summary.Skipped != 2 || summary.Importable != 1 {
		t.Fatalf("summary = %+v", summary)
	}
}

func TestLANPullAcceptsSpecHKDFInfoVariant(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	stub := newStubMacServer(t, buildStubLANPackage(t), func(server *stubMacServer) {
		server.legacyHKDF = true
	})
	preview, err := receiver.Pull(context.Background(), testWorkspaceID, stub.uri())
	if err != nil {
		t.Fatalf("Pull with spec HKDF info: %v", err)
	}
	stub.wait(t)
	if preview.ConfirmCode != stub.code || preview.Summary.Added == 0 {
		t.Fatalf("unexpected preview: %+v", preview)
	}
}
