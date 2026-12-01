package api

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"

	"golang.org/x/crypto/bcrypt"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/storage"
)

const (
	sessionCookieName       = "mytoken_session"
	sessionLifetime         = 7 * 24 * time.Hour
	adminPasswordHashKey    = "admin_password_hash"
	adminPasswordVersionKey = "admin_password_updated_at"
	maxLoginFailures        = 5
	loginLockoutDuration    = 5 * time.Minute
	minPasswordLength       = 8
	maxPasswordBytes        = 72 // bcrypt limit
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
)

// ValidatePassword enforces the shared admin password policy (8–72 bytes).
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

// Auth owns the admin password hash, brute-force lockout and signed sessions.
type Auth struct {
	store      *storage.Store
	sessionKey []byte
	bcryptCost int
	forceReset bool
	now        func() time.Time

	mu                sync.Mutex
	passwordHash      []byte
	passwordUpdatedAt int64
	loaded            bool
	failures          int
	lockedUntil       time.Time

	tokenUseMu sync.Mutex
	tokenUse   map[string]int64
}

const tokenUseTouchInterval = 60 // seconds per token between last_used_at writes

// ErrInvalidAPIToken is returned for unknown, revoked or expired bearer tokens.
var ErrInvalidAPIToken = errors.New("api token is invalid")

// TokenPrincipal is the authenticated identity behind an mt_ bearer token.
type TokenPrincipal struct {
	ID                   string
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
// An empty allowlist grants every credential.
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
// an already-initialized database password hash on startup.
func WithForceResetPassword(force bool) AuthOption {
	return func(auth *Auth) { auth.forceReset = force }
}

// NewAuth loads (or bootstraps) the admin credential. When a password hash is
// already stored in SQLite, envPassword only overwrites it if forceReset is
// enabled; otherwise the database password (such as an online rotation) wins.
func NewAuth(store *storage.Store, masterKey []byte, envPassword string, options ...AuthOption) (*Auth, error) {
	sessionKey, err := mtcrypto.DeriveKey(masterKey, mtcrypto.SessionKeyInfo)
	if err != nil {
		return nil, err
	}
	auth := &Auth{
		store:      store,
		sessionKey: sessionKey,
		bcryptCost: bcrypt.DefaultCost,
		now:        time.Now,
	}
	for _, option := range options {
		option(auth)
	}
	if err := auth.bootstrap(context.Background(), envPassword); err != nil {
		return nil, err
	}
	return auth, nil
}

func (a *Auth) bootstrap(ctx context.Context, envPassword string) error {
	var hash string
	exists, err := a.store.GetJSON(ctx, adminPasswordHashKey, &hash)
	if err != nil {
		return err
	}
	var version int64
	if _, err := a.store.GetJSON(ctx, adminPasswordVersionKey, &version); err != nil {
		return err
	}

	if envPassword != "" {
		if !exists {
			return a.SetPassword(ctx, envPassword)
		}
		if bcrypt.CompareHashAndPassword([]byte(hash), []byte(envPassword)) != nil {
			if a.forceReset {
				slog.Warn("admin password overwritten from MYTOKEN_ADMIN_PASSWORD because MYTOKEN_FORCE_RESET_PASSWORD=true")
				return a.SetPassword(ctx, envPassword)
			}
			slog.Warn("stored admin password differs from MYTOKEN_ADMIN_PASSWORD; keeping database password (set MYTOKEN_FORCE_RESET_PASSWORD=true to override)")
		}
	}

	a.mu.Lock()
	defer a.mu.Unlock()
	if exists {
		a.passwordHash = []byte(hash)
		a.passwordUpdatedAt = version
	}
	a.loaded = true
	return nil
}

// SetPassword hashes and stores a new admin password, invalidating sessions.
func (a *Auth) SetPassword(ctx context.Context, password string) error {
	if err := ValidatePassword(password); err != nil {
		return err
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(password), a.bcryptCost)
	if err != nil {
		return err
	}
	version := a.now().Unix()
	a.mu.Lock()
	// Session payloads carry this version (seconds); force it to advance so two
	// changes in the same second still invalidate every previously issued cookie.
	if version <= a.passwordUpdatedAt {
		version = a.passwordUpdatedAt + 1
	}
	a.mu.Unlock()
	if err := a.store.SetJSON(ctx, adminPasswordHashKey, string(hash)); err != nil {
		return err
	}
	if err := a.store.SetJSON(ctx, adminPasswordVersionKey, version); err != nil {
		return err
	}
	a.mu.Lock()
	a.passwordHash = hash
	a.passwordUpdatedAt = version
	a.loaded = true
	a.failures = 0
	a.lockedUntil = time.Time{}
	a.mu.Unlock()
	return nil
}

// HasPassword reports whether first-run setup is complete.
func (a *Auth) HasPassword() bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	return len(a.passwordHash) > 0
}

// Login verifies the password and applies the 5-failure / 5-minute lockout.
func (a *Auth) Login(password string) error {
	now := a.now()
	a.mu.Lock()
	if len(a.passwordHash) == 0 {
		a.mu.Unlock()
		return ErrPasswordNotConfigured
	}
	if now.Before(a.lockedUntil) {
		remaining := a.lockedUntil.Sub(now)
		a.mu.Unlock()
		return &LockedError{Remaining: remaining}
	}
	hash := append([]byte(nil), a.passwordHash...)
	a.mu.Unlock()

	if bcrypt.CompareHashAndPassword(hash, []byte(password)) != nil {
		a.mu.Lock()
		a.failures++
		if a.failures >= maxLoginFailures {
			a.lockedUntil = now.Add(loginLockoutDuration)
			a.failures = 0
		}
		a.mu.Unlock()
		return ErrInvalidPassword
	}

	a.mu.Lock()
	a.failures = 0
	a.lockedUntil = time.Time{}
	a.mu.Unlock()
	return nil
}

type sessionPayload struct {
	IssuedAt int64 `json:"iat"`
	Expires  int64 `json:"exp"`
	Version  int64 `json:"pv"`
}

// NewSession returns a signed, stateless session cookie value.
func (a *Auth) NewSession() (string, error) {
	a.mu.Lock()
	version := a.passwordUpdatedAt
	hasPassword := len(a.passwordHash) > 0
	a.mu.Unlock()
	if !hasPassword {
		return "", ErrPasswordNotConfigured
	}
	now := a.now()
	payload, err := json.Marshal(sessionPayload{
		IssuedAt: now.Unix(),
		Expires:  now.Add(sessionLifetime).Unix(),
		Version:  version,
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

// ValidateSession checks the signature, expiry and password version.
func (a *Auth) ValidateSession(value string) bool {
	parts := strings.Split(value, ".")
	if len(parts) != 2 {
		return false
	}
	expected := a.sign(parts[0])
	if !hmac.Equal([]byte(expected), []byte(parts[1])) {
		return false
	}
	payloadBytes, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return false
	}
	var payload sessionPayload
	if err := json.Unmarshal(payloadBytes, &payload); err != nil {
		return false
	}
	now := a.now().Unix()
	if payload.Expires <= now || payload.IssuedAt > now+300 {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	if len(a.passwordHash) == 0 || payload.Version != a.passwordUpdatedAt {
		return false
	}
	return true
}

// SessionFromRequest validates the session cookie.
func (a *Auth) SessionFromRequest(r *http.Request) bool {
	cookie, err := r.Cookie(sessionCookieName)
	if err != nil {
		return false
	}
	return a.ValidateSession(cookie.Value)
}

func setSessionCookie(w http.ResponseWriter, auth *Auth, secure bool) error {
	token, err := auth.NewSession()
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
