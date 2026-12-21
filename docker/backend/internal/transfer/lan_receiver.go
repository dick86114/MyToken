package transfer

import (
	"bufio"
	"bytes"
	"context"
	"crypto/subtle"
	"encoding/json"
	"fmt"
	"net"
	"sync"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const (
	// lanMaxPendingPulls caps held plaintext payloads per process.
	lanMaxPendingPulls = 8
	// lanConnectionDeadline bounds one handshake including the Mac building
	// and sealing the package.
	lanConnectionDeadline = 20 * time.Second
)

// LANReceiver is the Docker-side receiver for mytoken-transfer://v1. The
// first Pull performs the full four-step handshake, decrypts the package and
// holds it in memory; Confirm imports it after the user compares the code.
// No plaintext is ever written to disk before confirmation.
type LANReceiver struct {
	store  *storage.Store
	cipher *mtcrypto.Cipher
	now    func() time.Time

	mu      sync.Mutex
	pending map[string]*lanPendingPull
}

type lanPendingPull struct {
	workspaceID string
	uri         *LANTransferURI
	candidates  []lanImportCandidate
	createdAt   time.Time
	expiresAt   time.Time
}

// NewLANReceiver wires the LAN receiver to storage and the credential cipher.
func NewLANReceiver(store *storage.Store, cipher *mtcrypto.Cipher) *LANReceiver {
	return &LANReceiver{
		store:   store,
		cipher:  cipher,
		now:     time.Now,
		pending: make(map[string]*lanPendingPull),
	}
}

// SetClock injects a clock for deterministic tests.
func (r *LANReceiver) SetClock(now func() time.Time) {
	if now != nil {
		r.now = now
	}
}

// Pull validates the pasted URI, connects to the Mac exactly once, performs
// hello → ack → handshake → encrypted payload, and returns the six-digit code
// plus a preview. It never writes credentials.
func (r *LANReceiver) Pull(ctx context.Context, workspaceID, rawURI string) (*LANPullPreview, error) {
	uri, err := ParseLANTransferURI(rawURI)
	if err != nil {
		return nil, err
	}
	now := r.now()
	if uri.Expired(now) {
		return nil, lanErrorf(LANErrorExpired, "transfer session has expired; generate a new code on the Mac")
	}
	ips, addressErr := resolveLANTransferIPs(ctx, uri.Host)
	if addressErr != nil {
		return nil, addressErr
	}
	pkg, err := r.receivePackage(ctx, uri, ips)
	if err != nil {
		return nil, err
	}

	existingCredentials, err := r.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list credentials for preview: %w", err)
	}
	existing := make(map[string]model.Credential, len(existingCredentials))
	for _, credential := range existingCredentials {
		existing[credential.ID] = credential
	}
	candidates := buildLANImportCandidates(pkg, existing)
	summary := summarizeLANCandidates(candidates)

	expiresAt := uri.ExpiresAt
	if cap := now.Add(LANDefaultSessionTTL); expiresAt.After(cap) {
		expiresAt = cap
	}
	r.storePending(&lanPendingPull{
		workspaceID: workspaceID,
		uri:         uri,
		candidates:  candidates,
		createdAt:   now,
		expiresAt:   expiresAt,
	})
	return &LANPullPreview{
		SessionID:   uri.SessionID,
		ConfirmCode: uri.ConnectionCode,
		ExpiresAt:   expiresAt.UTC().Format(time.RFC3339),
		Summary:     summary,
	}, nil
}

// Confirm checks the user-entered code and imports the held package once.
func (r *LANReceiver) Confirm(ctx context.Context, workspaceID, rawURI string, confirmCode string) (*LANPullResult, error) {
	uri, err := ParseLANTransferURI(rawURI)
	if err != nil {
		return nil, err
	}
	now := r.now()
	if uri.Expired(now) {
		return nil, lanErrorf(LANErrorExpired, "transfer session has expired; generate a new code on the Mac")
	}
	if subtle.ConstantTimeCompare([]byte(confirmCode), []byte(uri.ConnectionCode)) != 1 {
		return nil, lanErrorf(LANErrorCodeMismatch, "confirmation code does not match the transfer URI")
	}
	pending, ok := r.takePending(uri.SessionID, now)
	if !ok {
		return nil, lanErrorf(LANErrorExpired, "the pending transfer expired; connect to the Mac again")
	}
	if pending.uri.Host != uri.Host || pending.uri.Port != uri.Port || !bytes.Equal(pending.uri.PublicKey, uri.PublicKey) {
		return nil, lanErrorf(LANErrorInvalidURI, "transfer URI does not match the pending session")
	}
	if pending.workspaceID != workspaceID {
		return nil, lanErrorf(LANErrorInvalidURI, "transfer URI does not belong to this workspace")
	}
	return r.importLANCandidates(ctx, pending.workspaceID, pending.candidates)
}

// receivePackage performs the wire handshake and returns the decrypted,
// schema-validated package.
func (r *LANReceiver) receivePackage(ctx context.Context, uri *LANTransferURI, ips []net.IP) (*lanParsedPackage, error) {
	keyPair, err := generateLANEphemeralKey()
	if err != nil {
		return nil, err
	}
	conn, err := dialLANTransfer(ctx, ips, uri.Port)
	if err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "could not connect to the Mac transfer service")
	}
	defer conn.Close()
	if err := conn.SetDeadline(time.Now().Add(lanConnectionDeadline)); err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "could not prepare the transfer connection")
	}
	reader := bufio.NewReaderSize(conn, lanMaxLineBytes)

	request := lanConnectionRequest{
		SessionID:             uri.SessionID,
		ConnectionCode:        uri.ConnectionCode,
		MacEphemeralPublicKey: encodeLANStdBase64(uri.PublicKey),
	}
	if err := writeLANLine(conn, request); err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "could not send the transfer hello")
	}
	ackLine, err := readLANLine(reader)
	if err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "the Mac closed the connection before acknowledging")
	}
	var ack lanAck
	if err := json.Unmarshal(ackLine, &ack); err != nil || !ack.OK || ack.ProtocolVersion != LANProtocolVersion {
		return nil, lanErrorf(LANErrorHandshakeRejected, "the Mac rejected the transfer hello")
	}

	handshake := lanHandshake{
		SessionID:                 uri.SessionID,
		AndroidEphemeralPublicKey: encodeLANStdBase64(keyPair.public),
	}
	if err := writeLANLine(conn, handshake); err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "could not send the transfer handshake")
	}
	payloadLine, err := readLANLine(reader)
	if err != nil {
		return nil, lanErrorf(LANErrorUnreachable, "the Mac did not deliver the transfer payload")
	}
	var message lanEncryptedMessage
	if err := json.Unmarshal(payloadLine, &message); err != nil {
		return nil, lanErrorf(LANErrorHandshakeRejected, "the Mac sent a malformed transfer payload")
	}

	sharedSecret, err := deriveLANSharedSecret(keyPair.private, uri.PublicKey)
	if err != nil {
		return nil, lanErrorf(LANErrorDecryptFailed, "could not derive the transfer session key")
	}
	sessionKey, err := deriveLANSessionKey(sharedSecret, uri.SessionID)
	if err != nil {
		return nil, lanErrorf(LANErrorDecryptFailed, "could not derive the transfer session key")
	}
	plaintext, openErr := openLANMessage(message, sessionKey, uri.SessionID)
	if openErr != nil {
		// Compatibility retry for peers built from the Docker spec text rather
		// than the wire contract. AEAD still authenticates either way.
		if specKey, keyErr := deriveLANSessionKeyWithInfo(sharedSecret, uri.SessionID, lanSpecHKDFInfo); keyErr == nil {
			plaintext, openErr = openLANMessage(message, specKey, uri.SessionID)
		}
	}
	if openErr != nil {
		return nil, lanErrorf(LANErrorDecryptFailed, "could not decrypt the transfer payload")
	}
	return parseLANTransferPackage(plaintext)
}

func (r *LANReceiver) storePending(pending *lanPendingPull) {
	r.mu.Lock()
	defer r.mu.Unlock()
	now := r.now()
	for sessionID, entry := range r.pending {
		if !now.Before(entry.expiresAt) {
			delete(r.pending, sessionID)
		}
	}
	if len(r.pending) >= lanMaxPendingPulls {
		oldestID := ""
		var oldest time.Time
		for sessionID, entry := range r.pending {
			if oldestID == "" || entry.createdAt.Before(oldest) {
				oldestID, oldest = sessionID, entry.createdAt
			}
		}
		if oldestID != "" {
			delete(r.pending, oldestID)
		}
	}
	r.pending[pending.uri.SessionID] = pending
}

func (r *LANReceiver) takePending(sessionID string, now time.Time) (*lanPendingPull, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	for id, entry := range r.pending {
		if !now.Before(entry.expiresAt) {
			delete(r.pending, id)
		}
	}
	pending, exists := r.pending[sessionID]
	if !exists {
		return nil, false
	}
	delete(r.pending, sessionID)
	return pending, true
}

// PendingSessions reports the number of held previews (tests and diagnostics).
func (r *LANReceiver) PendingSessions() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return len(r.pending)
}
