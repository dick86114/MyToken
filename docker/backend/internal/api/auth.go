package api

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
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
)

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
	now        func() time.Time

	mu                sync.Mutex
	passwordHash      []byte
	passwordUpdatedAt int64
	loaded            bool
	failures          int
	lockedUntil       time.Time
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

// NewAuth loads (or bootstraps) the admin credential. When envPassword is
// non-empty it becomes authoritative and is re-hashed if it changed.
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
		if !exists || bcrypt.CompareHashAndPassword([]byte(hash), []byte(envPassword)) != nil {
			return a.SetPassword(ctx, envPassword)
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
	if len(password) < minPasswordLength {
		return errors.New("password must be at least 8 characters")
	}
	if len(password) > maxPasswordBytes {
		return errors.New("password must be at most 72 bytes")
	}
	hash, err := bcrypt.GenerateFromPassword([]byte(password), a.bcryptCost)
	if err != nil {
		return err
	}
	version := a.now().Unix()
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

func clearSessionCookie(w http.ResponseWriter) {
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   -1,
		Expires:  time.Unix(0, 0),
	})
}

// ValidateAPIToken checks an mt_ token hash, revocation, expiry and scope.
func (a *Auth) ValidateAPIToken(ctx context.Context, raw, requiredScope string) bool {
	if !strings.HasPrefix(raw, "mt_") {
		return false
	}
	hash := mtcrypto.TokenHash(raw)
	var scopesJSON string
	var revoked int
	var expires sql.NullInt64
	err := a.store.DB().QueryRowContext(ctx,
		`SELECT scopes_json, is_revoked, expires_at FROM api_tokens WHERE token_hash = ?`, hash,
	).Scan(&scopesJSON, &revoked, &expires)
	if err != nil {
		return false
	}
	if revoked != 0 {
		return false
	}
	now := a.now().Unix()
	if expires.Valid && expires.Int64 <= now {
		return false
	}
	var scopes []string
	if err := json.Unmarshal([]byte(scopesJSON), &scopes); err != nil {
		return false
	}
	allowed := false
	for _, scope := range scopes {
		if scope == requiredScope {
			allowed = true
			break
		}
	}
	if !allowed {
		return false
	}
	_, _ = a.store.DB().ExecContext(ctx,
		`UPDATE api_tokens SET last_used_at = ? WHERE token_hash = ?`, now, hash)
	return true
}
