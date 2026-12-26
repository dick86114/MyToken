package transfer

import (
	"bufio"
	"bytes"
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"sync"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const (
	// lanMaxPendingPulls caps held plaintext payloads per workspace bucket.
	// Eviction only ever removes an entry from the same workspace, so one
	// tenant cannot displace another tenant's pending transfer.
	lanMaxPendingPulls = 8
	// lanConnectionDeadline bounds one handshake including the Mac building
	// and sealing the package.
	lanConnectionDeadline = 20 * time.Second
	// lanMaxPullsPerWindow bounds preview attempts per workspace and fixed
	// lanPullWindow-second window before any DNS lookup or dial happens.
	lanMaxPullsPerWindow = 10
	lanPullWindowSeconds = 60
	// lanMaxConcurrentPullsPerWorkspace bounds simultaneous outbound handshakes
	// for a single workspace so one tenant cannot occupy every process slot.
	lanMaxConcurrentPullsPerWorkspace = 1
	// lanMaxConcurrentPulls bounds simultaneous outbound handshakes per process.
	lanMaxConcurrentPulls = 4
)

// LANReceiver is the Docker-side receiver for mytoken-transfer://v1. The
// first Pull performs the full four-step handshake, decrypts the package and
// holds it in memory; Confirm imports it after the user compares the code.
// No plaintext is ever written to disk before confirmation.
type LANReceiver struct {
	store  *storage.Store
	cipher *mtcrypto.Cipher
	now    func() time.Time

	allowLoopback bool

	mu      sync.Mutex
	pending map[string]map[string]*lanPendingPull

	pullMu      sync.Mutex
	pullWindows map[string]lanPullWindowState
	pullActive  map[string]int
	pullSlots   chan struct{}
}

type lanPullWindowState struct {
	windowStart int64
	count       int
}

type lanPendingPull struct {
	workspaceID string
	uri         *LANTransferURI
	candidates  []lanImportCandidate
	createdAt   time.Time
	expiresAt   time.Time
}

// NewLANReceiver wires the LAN receiver to storage and the credential cipher.
// Loopback targets are denied by default; production enables them only through
// MYTOKEN_LAN_ALLOW_LOOPBACK (tests use SetAllowLoopback explicitly).
func NewLANReceiver(store *storage.Store, cipher *mtcrypto.Cipher) *LANReceiver {
	return &LANReceiver{
		store:       store,
		cipher:      cipher,
		now:         time.Now,
		pending:     make(map[string]map[string]*lanPendingPull),
		pullWindows: make(map[string]lanPullWindowState),
		pullActive:  make(map[string]int),
		pullSlots:   make(chan struct{}, lanMaxConcurrentPulls),
	}
}

// SetAllowLoopback enables or disables loopback (127.0.0.0/8, ::1, localhost)
// as a transfer target. It must be set before concurrent use.
func (r *LANReceiver) SetAllowLoopback(allow bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.allowLoopback = allow
}

func (r *LANReceiver) loopbackAllowed() bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.allowLoopback
}

// SetClock injects a clock for deterministic tests.
func (r *LANReceiver) SetClock(now func() time.Time) {
	if now != nil {
		r.now = now
	}
}

// admitPull enforces the per-workspace fixed-window pull budget, the
// per-workspace concurrency slot, and the process-wide handshake semaphore.
// The returned release function must be called when the pull finishes.
func (r *LANReceiver) admitPull(workspaceID string) (func(), *LANError) {
	now := r.now()
	windowStart := now.Unix() / lanPullWindowSeconds * lanPullWindowSeconds
	r.pullMu.Lock()
	if r.pullWindows == nil {
		r.pullWindows = make(map[string]lanPullWindowState)
	}
	if r.pullActive == nil {
		r.pullActive = make(map[string]int)
	}
	entry := r.pullWindows[workspaceID]
	if entry.windowStart != windowStart {
		entry = lanPullWindowState{windowStart: windowStart}
	}
	if entry.count >= lanMaxPullsPerWindow {
		r.pullMu.Unlock()
		return nil, lanErrorf(LANErrorRateLimited, "too many transfer pull attempts; try again later")
	}
	entry.count++
	r.pullWindows[workspaceID] = entry
	if len(r.pullWindows) > 4096 {
		for key, window := range r.pullWindows {
			if window.windowStart < windowStart {
				delete(r.pullWindows, key)
			}
		}
	}
	if r.pullActive[workspaceID] >= lanMaxConcurrentPullsPerWorkspace {
		r.pullMu.Unlock()
		return nil, lanErrorf(LANErrorRateLimited, "a transfer pull is already in progress for this workspace; try again later")
	}
	select {
	case r.pullSlots <- struct{}{}:
		r.pullActive[workspaceID]++
		r.pullMu.Unlock()
		var once sync.Once
		return func() {
			once.Do(func() {
				r.pullMu.Lock()
				<-r.pullSlots
				r.pullActive[workspaceID]--
				if r.pullActive[workspaceID] <= 0 {
					delete(r.pullActive, workspaceID)
				}
				r.pullMu.Unlock()
			})
		}, nil
	default:
		r.pullMu.Unlock()
		return nil, lanErrorf(LANErrorRateLimited, "too many concurrent transfer pulls; try again later")
	}
}

// Pull validates the pasted URI, connects to the Mac exactly once, performs
// hello → ack → handshake → encrypted payload, and returns the six-digit code
// plus a preview. It never writes credentials.
func (r *LANReceiver) Pull(ctx context.Context, workspaceID, rawURI string) (*LANPullPreview, error) {
	release, limitErr := r.admitPull(workspaceID)
	if limitErr != nil {
		return nil, limitErr
	}
	defer release()
	uri, err := ParseLANTransferURI(rawURI)
	if err != nil {
		return nil, err
	}
	now := r.now()
	if uri.Expired(now) {
		return nil, lanErrorf(LANErrorExpired, "transfer session has expired; generate a new code on the Mac")
	}
	ips, addressErr := resolveLANTransferIPs(ctx, uri.Host, r.loopbackAllowed())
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
	pending, ok := r.takePending(workspaceID, uri.SessionID, now)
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
		return nil, lanTransferIOError(err, "could not connect to the Mac transfer service")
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
		return nil, lanTransferIOError(err, "could not send the transfer hello")
	}
	ackLine, err := readLANLine(reader)
	if err != nil {
		return nil, lanTransferIOError(err, "the Mac closed the connection before acknowledging")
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
		return nil, lanTransferIOError(err, "could not send the transfer handshake")
	}
	payloadLine, err := readLANLine(reader)
	if err != nil {
		return nil, lanTransferIOError(err, "the Mac did not deliver the transfer payload")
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

// lanTransferIOError maps every timeout (dial, handshake deadline, context
// deadline) to the single timeout code and other transport failures to
// unreachable, so callers cannot distinguish port states through differing
// timeout responses.
func lanTransferIOError(err error, fallback string) *LANError {
	if isLANTimeout(err) {
		return lanErrorf(LANErrorTimeout, "timed out waiting for the Mac transfer service")
	}
	return lanErrorf(LANErrorUnreachable, fallback)
}

func isLANTimeout(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	var netErr net.Error
	return errors.As(err, &netErr) && netErr.Timeout()
}

func (r *LANReceiver) storePending(pending *lanPendingPull) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.pending == nil {
		r.pending = make(map[string]map[string]*lanPendingPull)
	}
	now := r.now()
	bucket := r.pending[pending.workspaceID]
	if bucket == nil {
		bucket = make(map[string]*lanPendingPull)
		r.pending[pending.workspaceID] = bucket
	}
	for sessionID, entry := range bucket {
		if !now.Before(entry.expiresAt) {
			delete(bucket, sessionID)
		}
	}
	if len(bucket) >= lanMaxPendingPulls {
		oldestID := ""
		var oldest time.Time
		for sessionID, entry := range bucket {
			if oldestID == "" || entry.createdAt.Before(oldest) {
				oldestID, oldest = sessionID, entry.createdAt
			}
		}
		if oldestID != "" {
			delete(bucket, oldestID)
		}
	}
	bucket[pending.uri.SessionID] = pending
}

func (r *LANReceiver) takePending(workspaceID, sessionID string, now time.Time) (*lanPendingPull, bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	bucket := r.pending[workspaceID]
	if bucket == nil {
		return nil, false
	}
	for id, entry := range bucket {
		if !now.Before(entry.expiresAt) {
			delete(bucket, id)
		}
	}
	pending, exists := bucket[sessionID]
	if !exists {
		if len(bucket) == 0 {
			delete(r.pending, workspaceID)
		}
		return nil, false
	}
	delete(bucket, sessionID)
	if len(bucket) == 0 {
		delete(r.pending, workspaceID)
	}
	return pending, true
}

// PendingSessions reports the number of held previews across all workspaces
// (tests and diagnostics).
func (r *LANReceiver) PendingSessions() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	total := 0
	for _, bucket := range r.pending {
		total += len(bucket)
	}
	return total
}
