package api

import (
	"container/list"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"golang.org/x/crypto/bcrypt"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/storage"
)

const (
	sessionCookieName    = "mytoken_session"
	sessionLifetime      = 7 * 24 * time.Hour
	maxLoginFailures     = 5
	loginLockoutDuration = 5 * time.Minute
	minPasswordLength    = 8
	maxPasswordBytes     = 72 // bcrypt limit
	minUsernameLength    = 3
	maxUsernameLength    = 32
	adminPasswordHashKey = "admin_password_hash"
	// maxConcurrentBcrypt bounds simultaneous password hash comparisons so
	// anonymous login attempts (including unknown-username dummy hashes) cannot
	// exhaust CPU.
	maxConcurrentBcrypt     = 4
	revocationPruneInterval = int64(3600) // seconds between opportunistic cleanups
	// sessionRevocationTimeout bounds a logout revocation write independently of
	// the request context so client disconnects cannot skip it.
	sessionRevocationTimeout = 5 * time.Second
	// maxLoginFailureEntries is the hard cap for the in-memory login failure
	// table (keyed by username+IP). Eviction is LRU among inactive entries
	// (unlocked or with an expired lock), so random usernames can never grow the
	// map without bound and active lockouts cannot be displaced by key flooding.
	maxLoginFailureEntries = 4096
	// loginFailurePruneInterval throttles the periodic sweep for stale entries.
	loginFailurePruneInterval = time.Minute
	// unknownLoginBucket merges every unknown username into one bounded key per
	// client IP. Real usernames are limited to [A-Za-z0-9._-], so NUL cannot
	// collide with an account.
	unknownLoginBucket = "\x00unknown"
)

var (
	// ErrInvalidPassword is returned for a wrong password.
	ErrInvalidPassword = errors.New("invalid password")
	// ErrPasswordNotConfigured is returned before first-run setup.
	ErrPasswordNotConfigured = errors.New("admin password is not configured")
	// ErrPasswordTooShort is returned by ValidatePassword below the minimum.
	ErrPasswordTooShort = errors.New("password must be at least 8 characters")
	// ErrPasswordTooLong is returned above bcrypt's 72-byte limit.
	ErrPasswordTooLong = errors.New("password must be at most 72 bytes")
	// ErrInvalidUsername is returned when a username breaks the 3-32 char rule.
	ErrInvalidUsername = errors.New("username must be 3-32 characters of letters, digits, dot, underscore or hyphen")
	// ErrInvalidCredentials covers both unknown users and wrong passwords so
	// login never reveals whether an account exists.
	ErrInvalidCredentials = errors.New("invalid username or password")
	// ErrAccountDisabled is returned when the password matched a disabled account.
	ErrAccountDisabled = errors.New("account is disabled")
	// ErrUsernameRequired is returned when login omits username on an instance
	// with more than one account.
	ErrUsernameRequired = errors.New("username is required")
	// ErrNotInitialized is returned before first-run setup.
	ErrNotInitialized = errors.New("setup is required")
	// ErrInvalidSession is returned for unknown, expired, tampered or revoked sessions.
	ErrInvalidSession = errors.New("invalid session")
	// ErrNoWorkspace is returned when a user has no workspace membership.
	ErrNoWorkspace = errors.New("account has no workspace")
)

var usernamePattern = regexp.MustCompile(`^[A-Za-z0-9._-]{3,32}$`)

// ValidateUsername enforces the account naming policy: 3-32 characters from
// [A-Za-z0-9._-]. Uniqueness is case-insensitive and enforced by SQLite.
func ValidateUsername(username string) error {
	if len(username) < minUsernameLength || len(username) > maxUsernameLength || !usernamePattern.MatchString(username) {
		return ErrInvalidUsername
	}
	return nil
}

// ValidatePassword enforces the shared password policy (8-72 bytes).
func ValidatePassword(password string) error {
	if len(password) < minPasswordLength {
		return ErrPasswordTooShort
	}
	if len(password) > maxPasswordBytes {
		return ErrPasswordTooLong
	}
	return nil
}

// LockedError reports an active brute-force lockout.
type LockedError struct {
	Remaining time.Duration
}

func (e *LockedError) Error() string { return "too many failed login attempts" }

type loginFailure struct {
	failures    int
	lockedUntil time.Time
	lastFailure time.Time
	element     *list.Element
}

// Session is the authenticated cookie identity resolved on every request.
type Session struct {
	User       storage.User
	Workspace  storage.Workspace
	Role       string
	SessionVer int64
	// SessionID is the per-login identifier (jti) carried by the cookie; logout
	// revokes this identifier only.
	SessionID string
}

// Auth owns accounts, password verification, brute-force lockout and signed
// sessions. Passwords are bcrypt-only and never logged.
type Auth struct {
	store      *storage.Store
	sessionKey []byte
	bcryptCost int
	forceReset bool
	now        func() time.Time
	dummyHash  []byte

	lockMu            sync.Mutex
	loginFailures     map[string]*loginFailure
	loginFailureOrder *list.List // LRU order, front = most recent failure
	lastLoginPrune    time.Time
	bcryptSem         chan struct{}

	pruneMu             sync.Mutex
	lastRevocationPrune int64

	tokenUseMu sync.Mutex
	tokenUse   map[string]int64
}

const tokenUseTouchInterval = 60 // seconds per token between last_used_at writes

// ErrInvalidAPIToken is returned for unknown, revoked or expired bearer tokens.
var ErrInvalidAPIToken = errors.New("api token is invalid")

// TokenPrincipal is the authenticated identity behind an mt_ bearer token.
// WorkspaceID is the tenant that owns the token; every request using the token
// is restricted to that workspace.
type TokenPrincipal struct {
	ID                   string
	WorkspaceID          string
	Name                 string
	Scopes               []string
	AllowedCredentialIDs []string
}

// HasScope reports whether the token carries scope.
func (p *TokenPrincipal) HasScope(scope string) bool {
	if p == nil {
		return false
	}
	for _, granted := range p.Scopes {
		if granted == scope {
			return true
		}
	}
	return false
}

// AllowsCredential reports whether the token may read or refresh credentialID.
// An empty allowlist grants every credential in the token's workspace.
func (p *TokenPrincipal) AllowsCredential(credentialID string) bool {
	if p == nil || len(p.AllowedCredentialIDs) == 0 {
		return true
	}
	for _, allowed := range p.AllowedCredentialIDs {
		if allowed == credentialID {
			return true
		}
	}
	return false
}

// Restricted reports whether the token is scoped to a credential subset.
func (p *TokenPrincipal) Restricted() bool {
	return p != nil && len(p.AllowedCredentialIDs) > 0
}

// AuthenticateToken resolves a raw mt_ token to its principal. Unknown,
// revoked and expired tokens all return ErrInvalidAPIToken. last_used_at is
// updated at most once per minute per token so high-frequency read loops do not
// serialize on SQLite writes.
func (a *Auth) AuthenticateToken(ctx context.Context, raw string) (*TokenPrincipal, error) {
	// Auth lookups must complete even if the request context was already
	// canceled (e.g. SSE clients that disconnect right after connecting).
	ctx = context.WithoutCancel(ctx)
	if !strings.HasPrefix(raw, "mt_") {
		return nil, ErrInvalidAPIToken
	}
	hash := mtcrypto.TokenHash(raw)
	token, err := a.store.GetAPITokenByHash(ctx, hash)
	if err != nil {
		return nil, err
	}
	if token == nil || token.Revoked {
		return nil, ErrInvalidAPIToken
	}
	now := a.now()
	if token.ExpiresAt != nil && *token.ExpiresAt <= now.Unix() {
		return nil, ErrInvalidAPIToken
	}
	a.markTokenUsed(token.ID, hash, now)
	return &TokenPrincipal{
		ID:                   token.ID,
		WorkspaceID:          token.WorkspaceID,
		Name:                 token.Name,
		Scopes:               token.Scopes,
		AllowedCredentialIDs: token.AllowedCredentialIDs,
	}, nil
}

func (a *Auth) markTokenUsed(tokenID, hash string, now time.Time) {
	nowUnix := now.Unix()
	a.tokenUseMu.Lock()
	if a.tokenUse == nil {
		a.tokenUse = make(map[string]int64)
	}
	last, seen := a.tokenUse[tokenID]
	if seen && nowUnix-last < tokenUseTouchInterval {
		a.tokenUseMu.Unlock()
		return
	}
	a.tokenUse[tokenID] = nowUnix
	if len(a.tokenUse) > 4096 {
		for id, at := range a.tokenUse {
			if nowUnix-at > 600 {
				delete(a.tokenUse, id)
			}
		}
	}
	a.tokenUseMu.Unlock()
	if err := a.store.TouchAPITokenLastUsed(context.Background(), hash, nowUnix); err != nil {
		// A missed last-used update must never fail authentication.
		return
	}
}

// AuthOption customizes Auth for tests.
type AuthOption func(*Auth)

// WithClock injects a clock (tests advance the lockout window).
func WithClock(now func() time.Time) AuthOption {
	return func(auth *Auth) {
		if now != nil {
			auth.now = now
		}
	}
}

// WithBcryptCost lowers the hashing cost in tests.
func WithBcryptCost(cost int) AuthOption {
	return func(auth *Auth) { auth.bcryptCost = cost }
}

// WithForceResetPassword controls whether MYTOKEN_ADMIN_PASSWORD overwrites
// an already-initialized database password on startup.
func WithForceResetPassword(force bool) AuthOption {
	return func(auth *Auth) { auth.forceReset = force }
}

// NewAuth derives the session key and applies the optional environment admin
// password bootstrap. It never stores plaintext passwords.
func NewAuth(store *storage.Store, masterKey []byte, envPassword string, options ...AuthOption) (*Auth, error) {
	sessionKey, err := mtcrypto.DeriveKey(masterKey, mtcrypto.SessionKeyInfo)
	if err != nil {
		return nil, err
	}
	auth := &Auth{
		store:         store,
		sessionKey:    sessionKey,
		bcryptCost:    bcrypt.DefaultCost,
		now:           time.Now,
		loginFailures: make(map[string]*loginFailure),
		bcryptSem:     make(chan struct{}, maxConcurrentBcrypt),
	}
	for _, option := range options {
		option(auth)
	}
	dummy, err := bcrypt.GenerateFromPassword([]byte("mytoken-dummy-password-value"), auth.bcryptCost)
	if err != nil {
		return nil, err
	}
	auth.dummyHash = dummy
	if err := auth.bootstrap(context.Background(), envPassword); err != nil {
		return nil, err
	}
	return auth, nil
}

func (a *Auth) bootstrap(ctx context.Context, envPassword string) error {
	if envPassword == "" {
		return nil
	}
	count, err := a.store.CountUsers(ctx)
	if err != nil {
		return err
	}
	if count == 0 {
		if err := ValidatePassword(envPassword); err != nil {
			return err
		}
		hash, err := bcrypt.GenerateFromPassword([]byte(envPassword), a.bcryptCost)
		if err != nil {
			return err
		}
		now := a.now().Unix()
		user := &storage.User{
			ID:              uuid.NewString(),
			Username:        storage.DefaultAdminUsername,
			PasswordHash:    hash,
			IsInstanceAdmin: true,
			SessionVersion:  1,
			CreatedAt:       now,
			UpdatedAt:       now,
		}
		workspace := &storage.Workspace{
			ID:          uuid.NewString(),
			Name:        user.Username + " 的空间",
			OwnerUserID: user.ID,
			CreatedAt:   now,
			UpdatedAt:   now,
		}
		return a.store.BootstrapFirstAdmin(ctx, user, workspace, now)
	}

	admin, err := a.store.GetUserByUsername(ctx, storage.DefaultAdminUsername)
	if err != nil {
		return err
	}
	if admin == nil && count == 1 {
		users, listErr := a.store.ListUsers(ctx)
		if listErr != nil {
			return listErr
		}
		if len(users) == 1 {
			admin = &users[0]
		}
	}
	if admin == nil {
		slog.Warn("MYTOKEN_ADMIN_PASSWORD ignored: no admin account to apply it to")
		return nil
	}
	if bcrypt.CompareHashAndPassword(admin.PasswordHash, []byte(envPassword)) == nil {
		return nil
	}
	if !a.forceReset {
		slog.Warn("stored admin password differs from MYTOKEN_ADMIN_PASSWORD; keeping database password (set MYTOKEN_FORCE_RESET_PASSWORD=true to override)")
		return nil
	}
	if err := ValidatePassword(envPassword); err != nil {
		return fmt.Errorf("MYTOKEN_ADMIN_PASSWORD cannot be applied with MYTOKEN_FORCE_RESET_PASSWORD=true: %w", err)
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(envPassword), a.bcryptCost)
	if err != nil {
		return err
	}
	admin.PasswordHash = hash
	admin.SessionVersion++
	admin.UpdatedAt = a.now().Unix()
	if err := a.store.UpdateUser(ctx, admin); err != nil {
		return err
	}
	slog.Warn("admin password overwritten from MYTOKEN_ADMIN_PASSWORD because MYTOKEN_FORCE_RESET_PASSWORD=true")
	return nil
}

// NeedsSetup reports whether the instance has no users yet.
func (a *Auth) NeedsSetup(ctx context.Context) (bool, error) {
	count, err := a.store.CountUsers(ctx)
	if err != nil {
		return false, err
	}
	return count == 0, nil
}

// HashPassword validates the policy and returns a bcrypt digest.
func (a *Auth) HashPassword(password string) ([]byte, error) {
	if err := ValidatePassword(password); err != nil {
		return nil, err
	}
	return bcrypt.GenerateFromPassword([]byte(password), a.bcryptCost)
}

// ComparePassword checks a plaintext password against a bcrypt digest.
func ComparePassword(hash []byte, password string) bool {
	return bcrypt.CompareHashAndPassword(hash, []byte(password)) == nil
}

// acquireBcrypt waits for a bcrypt comparison slot or the request context.
func (a *Auth) acquireBcrypt(ctx context.Context) error {
	select {
	case a.bcryptSem <- struct{}{}:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (a *Auth) releaseBcrypt() {
	<-a.bcryptSem
}

func loginLockKey(username, ip string) string {
	return strings.ToLower(strings.TrimSpace(username)) + "|" + ip
}

func (a *Auth) ensureLoginFailureTablesLocked() {
	if a.loginFailures == nil {
		a.loginFailures = make(map[string]*loginFailure)
	}
	if a.loginFailureOrder == nil {
		a.loginFailureOrder = list.New()
	}
}

// maybePruneLoginFailuresLocked sweeps stale entries at most once per
// loginFailurePruneInterval. It runs under lockMu and uses the injectable clock.
func (a *Auth) maybePruneLoginFailuresLocked(now time.Time) {
	if !a.lastLoginPrune.IsZero() && now.Sub(a.lastLoginPrune) < loginFailurePruneInterval {
		return
	}
	a.lastLoginPrune = now
	for id, existing := range a.loginFailures {
		lockedExpired := existing.lockedUntil.IsZero() || now.After(existing.lockedUntil)
		stale := now.Sub(existing.lastFailure) > loginLockoutDuration
		if lockedExpired && stale {
			a.removeLoginFailureLocked(id, existing)
		}
	}
}

func (a *Auth) removeLoginFailureLocked(key string, entry *loginFailure) {
	if entry != nil && entry.element != nil && a.loginFailureOrder != nil {
		a.loginFailureOrder.Remove(entry.element)
		entry.element = nil
	}
	delete(a.loginFailures, key)
}

// evictOldestInactiveLoginFailureLocked drops the least recently failed entry
// that is not actively locked, scanning from the oldest LRU position. Active
// lockouts are skipped so high-cardinality key flooding cannot displace a real
// account's lock before it expires. It returns false when every entry is
// actively locked; callers must then refuse to record the new key. The map is
// already at maxLoginFailureEntries when this is called.
func (a *Auth) evictOldestInactiveLoginFailureLocked(now time.Time) bool {
	if a.loginFailureOrder != nil {
		for element := a.loginFailureOrder.Back(); element != nil; element = element.Prev() {
			key, _ := element.Value.(string)
			entry := a.loginFailures[key]
			if entry != nil && now.Before(entry.lockedUntil) {
				continue
			}
			a.loginFailureOrder.Remove(element)
			if entry != nil {
				entry.element = nil
			}
			delete(a.loginFailures, key)
			return true
		}
	}
	// Defensive fallback if the order list is empty: evict any inactive entry.
	for key, entry := range a.loginFailures {
		if entry != nil && now.Before(entry.lockedUntil) {
			continue
		}
		a.removeLoginFailureLocked(key, entry)
		return true
	}
	return false
}

func (a *Auth) checkLoginLock(key string, now time.Time) error {
	a.lockMu.Lock()
	defer a.lockMu.Unlock()
	a.ensureLoginFailureTablesLocked()
	a.maybePruneLoginFailuresLocked(now)
	entry := a.loginFailures[key]
	if entry == nil {
		return nil
	}
	if now.Before(entry.lockedUntil) {
		return &LockedError{Remaining: entry.lockedUntil.Sub(now)}
	}
	return nil
}

func (a *Auth) recordLoginFailure(key string, now time.Time) {
	a.lockMu.Lock()
	defer a.lockMu.Unlock()
	a.ensureLoginFailureTablesLocked()
	a.maybePruneLoginFailuresLocked(now)
	entry := a.loginFailures[key]
	if entry == nil {
		if len(a.loginFailures) >= maxLoginFailureEntries && !a.evictOldestInactiveLoginFailureLocked(now) {
			// Every slot holds an active lockout: refuse the new key rather than
			// evicting a lock that is still enforcing a real user's cooldown.
			return
		}
		entry = &loginFailure{}
		a.loginFailures[key] = entry
	}
	if !entry.lockedUntil.IsZero() && !now.Before(entry.lockedUntil) {
		// Previous lockout expired; start a fresh window.
		entry.failures = 0
		entry.lockedUntil = time.Time{}
	}
	entry.failures++
	if entry.failures >= maxLoginFailures {
		entry.lockedUntil = now.Add(loginLockoutDuration)
		entry.failures = 0
	}
	entry.lastFailure = now
	if entry.element == nil {
		entry.element = a.loginFailureOrder.PushFront(key)
	} else {
		a.loginFailureOrder.MoveToFront(entry.element)
	}
}

func (a *Auth) clearLoginFailures(key string) {
	a.lockMu.Lock()
	defer a.lockMu.Unlock()
	if entry := a.loginFailures[key]; entry != nil {
		a.removeLoginFailureLocked(key, entry)
	}
}

// Login verifies username/password and applies the per-username+IP lockout.
// When username is empty it maps to the sole account on a single-user instance
// (legacy client compatibility) and returns ErrUsernameRequired on multi-user
// instances. Unknown users and wrong passwords share ErrInvalidCredentials.
func (a *Auth) Login(ctx context.Context, username, password, ip string) (*Session, error) {
	count, err := a.store.CountUsers(ctx)
	if err != nil {
		return nil, err
	}
	if count == 0 {
		return nil, ErrNotInitialized
	}
	trimmed := strings.TrimSpace(username)
	var user *storage.User
	if trimmed == "" {
		if count != 1 {
			return nil, ErrUsernameRequired
		}
		users, listErr := a.store.ListUsers(ctx)
		if listErr != nil {
			return nil, listErr
		}
		if len(users) != 1 {
			return nil, ErrUsernameRequired
		}
		user = &users[0]
	} else {
		found, lookupErr := a.store.GetUserByUsername(ctx, trimmed)
		if lookupErr != nil {
			return nil, lookupErr
		}
		user = found
	}

	keyUsername := unknownLoginBucket
	if user != nil {
		keyUsername = user.Username
	}
	key := loginLockKey(keyUsername, ip)
	now := a.now()
	if err := a.checkLoginLock(key, now); err != nil {
		return nil, err
	}
	// Both the unknown-username dummy comparison and the real password check
	// run under the same concurrency semaphore.
	if err := a.acquireBcrypt(ctx); err != nil {
		return nil, err
	}
	if user == nil {
		// Equalize timing so unknown usernames are indistinguishable from wrong
		// passwords.
		_ = bcrypt.CompareHashAndPassword(a.dummyHash, []byte(password))
		a.releaseBcrypt()
		a.recordLoginFailure(key, now)
		return nil, ErrInvalidCredentials
	}
	matched := ComparePassword(user.PasswordHash, password)
	a.releaseBcrypt()
	if !matched {
		a.recordLoginFailure(key, now)
		return nil, ErrInvalidCredentials
	}
	a.clearLoginFailures(key)
	if user.IsDisabled {
		return nil, ErrAccountDisabled
	}
	workspaces, err := a.store.ListUserWorkspaces(ctx, user.ID)
	if err != nil {
		return nil, err
	}
	if len(workspaces) == 0 {
		return nil, ErrNoWorkspace
	}
	workspace := workspaces[0]
	loginAt := now.Unix()
	if err := a.store.TouchUserLastLogin(ctx, user.ID, loginAt); err != nil {
		slog.Warn("record user last login failed", "error", mtcrypto.Scrub(err.Error()))
	}
	user.LastLoginAt = &loginAt
	return &Session{
		User:       *user,
		Workspace:  workspace.Workspace,
		Role:       workspace.Role,
		SessionVer: user.SessionVersion,
	}, nil
}

// VerifyPassword checks the current password of an already signed-in user
// (password change) with the same per-username+IP lockout as login.
func (a *Auth) VerifyPassword(ctx context.Context, user *storage.User, password, ip string) error {
	key := loginLockKey(user.Username, ip)
	now := a.now()
	if err := a.checkLoginLock(key, now); err != nil {
		return err
	}
	if err := a.acquireBcrypt(ctx); err != nil {
		return err
	}
	matched := ComparePassword(user.PasswordHash, password)
	a.releaseBcrypt()
	if !matched {
		a.recordLoginFailure(key, now)
		return ErrInvalidCredentials
	}
	a.clearLoginFailures(key)
	return nil
}

type sessionPayload struct {
	Subject   string `json:"sub"`
	Workspace string `json:"ws"`
	Version   int64  `json:"sv"`
	IssuedAt  int64  `json:"iat"`
	Expires   int64  `json:"exp"`
	// SessionID is a random per-login identifier used for single-session logout
	// revocation. Cookies issued before the migration have no jti and remain
	// valid until they expire.
	SessionID string `json:"jti,omitempty"`
}

// NewSession returns a signed session cookie value binding userID, workspaceID,
// the user's current session_version and a fresh per-login session identifier.
func (a *Auth) NewSession(userID, workspaceID string, version int64) (string, error) {
	if userID == "" || workspaceID == "" {
		return "", ErrInvalidSession
	}
	now := a.now()
	sessionID := uuid.NewString()
	payload, err := json.Marshal(sessionPayload{
		Subject:   userID,
		Workspace: workspaceID,
		Version:   version,
		IssuedAt:  now.Unix(),
		Expires:   now.Add(sessionLifetime).Unix(),
		SessionID: sessionID,
	})
	if err != nil {
		return "", err
	}
	encoded := base64.RawURLEncoding.EncodeToString(payload)
	return encoded + "." + a.sign(encoded), nil
}

func (a *Auth) sign(payload string) string {
	mac := hmac.New(sha256.New, a.sessionKey)
	mac.Write([]byte(payload))
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
}

// parseSession validates the HMAC signature, encoding and payload timestamps of
// a session cookie value without touching the database.
func (a *Auth) parseSession(value string) (sessionPayload, error) {
	parts := strings.Split(value, ".")
	if len(parts) != 2 {
		return sessionPayload{}, ErrInvalidSession
	}
	expected := a.sign(parts[0])
	if !hmac.Equal([]byte(expected), []byte(parts[1])) {
		return sessionPayload{}, ErrInvalidSession
	}
	payloadBytes, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return sessionPayload{}, ErrInvalidSession
	}
	var payload sessionPayload
	if err := json.Unmarshal(payloadBytes, &payload); err != nil {
		return sessionPayload{}, ErrInvalidSession
	}
	now := a.now().Unix()
	if payload.Expires <= now || payload.IssuedAt > now+300 || payload.Subject == "" || payload.Workspace == "" {
		return sessionPayload{}, ErrInvalidSession
	}
	return payload, nil
}

func sessionRevocationHash(sessionID string) string {
	return mtcrypto.TokenHash(sessionID)
}

// RevokeSession records the signed session cookie value as revoked until its
// expiry. Only this session identifier is revoked; other devices keep their
// own cookies. Legacy cookies without a jti cannot be individually revoked.
func (a *Auth) RevokeSession(ctx context.Context, value string) error {
	payload, err := a.parseSession(value)
	if err != nil {
		return err
	}
	if payload.SessionID == "" {
		return nil
	}
	// Logout revocation must complete even if the browser disconnected before
	// the response, so detach from request cancellation and bound the write.
	ctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), sessionRevocationTimeout)
	defer cancel()
	now := a.now()
	if err := a.store.RevokeSession(ctx, sessionRevocationHash(payload.SessionID), payload.Expires); err != nil {
		return err
	}
	if _, err := a.store.DeleteExpiredRevokedSessions(ctx, now.Unix()); err != nil {
		slog.Warn("prune revoked sessions failed", "error", mtcrypto.Scrub(err.Error()))
	}
	return nil
}

// maybePruneRevokedSessions clears expired logout records at most hourly so the
// revoked_sessions table does not grow without bound.
func (a *Auth) maybePruneRevokedSessions(ctx context.Context, now time.Time) {
	nowUnix := now.Unix()
	a.pruneMu.Lock()
	if a.lastRevocationPrune != 0 && nowUnix-a.lastRevocationPrune < revocationPruneInterval {
		a.pruneMu.Unlock()
		return
	}
	a.lastRevocationPrune = nowUnix
	a.pruneMu.Unlock()
	if _, err := a.store.DeleteExpiredRevokedSessions(ctx, nowUnix); err != nil {
		slog.Warn("prune revoked sessions failed", "error", mtcrypto.Scrub(err.Error()))
	}
}

// AuthenticateSession validates the HMAC signature, expiry, revocation list,
// user disabled flag, session_version and workspace membership on every request.
func (a *Auth) AuthenticateSession(ctx context.Context, value string) (*Session, error) {
	ctx = context.WithoutCancel(ctx)
	payload, err := a.parseSession(value)
	if err != nil {
		return nil, err
	}
	now := a.now()
	a.maybePruneRevokedSessions(ctx, now)
	if payload.SessionID != "" {
		revoked, err := a.store.IsSessionRevoked(ctx, sessionRevocationHash(payload.SessionID))
		if err != nil {
			return nil, err
		}
		if revoked {
			return nil, ErrInvalidSession
		}
	}
	user, err := a.store.GetUserByID(ctx, payload.Subject)
	if err != nil {
		return nil, err
	}
	if user == nil || user.IsDisabled || user.SessionVersion != payload.Version {
		return nil, ErrInvalidSession
	}
	workspace, err := a.store.GetWorkspace(ctx, payload.Workspace)
	if err != nil {
		return nil, err
	}
	if workspace == nil {
		return nil, ErrInvalidSession
	}
	member, err := a.store.GetWorkspaceMember(ctx, payload.Workspace, user.ID)
	if err != nil {
		return nil, err
	}
	if member == nil || storage.RoleRank(member.Role) == 0 {
		return nil, ErrInvalidSession
	}
	return &Session{
		User:       *user,
		Workspace:  *workspace,
		Role:       member.Role,
		SessionVer: payload.Version,
		SessionID:  payload.SessionID,
	}, nil
}

// SessionFromRequest validates the session cookie and resolves the full session.
func (a *Auth) SessionFromRequest(ctx context.Context, r *http.Request) (*Session, error) {
	cookie, err := r.Cookie(sessionCookieName)
	if err != nil {
		return nil, ErrInvalidSession
	}
	return a.AuthenticateSession(ctx, cookie.Value)
}

func setSessionCookie(w http.ResponseWriter, auth *Auth, secure bool, userID, workspaceID string, version int64) error {
	token, err := auth.NewSession(userID, workspaceID, version)
	if err != nil {
		return err
	}
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    token,
		Path:     "/",
		HttpOnly: true,
		Secure:   secure,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   int(sessionLifetime / time.Second),
		Expires:  auth.now().Add(sessionLifetime),
	})
	return nil
}

func clearSessionCookie(w http.ResponseWriter, secure bool) {
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		Secure:   secure,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   -1,
		Expires:  time.Unix(0, 0),
	})
}
