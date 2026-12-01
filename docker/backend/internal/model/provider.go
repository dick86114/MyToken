package model

import (
	"context"
	"errors"
	"fmt"
	"sort"
	"sync"
	"time"
)

// Provider is the single extension point for the eight vendor adapters added in
// Phase B. An adapter receives the persisted credential metadata and the
// decrypted secret, and returns one normalized snapshot.
//
// Implementations must:
//   - never log or persist the plaintext secret;
//   - map HTTP 401/403 to ErrorUnauthorized, 429 to ErrorRateLimited and 5xx /
//     transport failures to ErrorProviderUnavailable.
type Provider interface {
	ID() string
	Fetch(ctx context.Context, cred Credential, secret string) (Snapshot, error)
}

// ErrorKind is the typed provider failure taxonomy used by the scheduler and
// the connection-test endpoint.
type ErrorKind string

const (
	ErrorUnauthorized        ErrorKind = "unauthorized"
	ErrorRateLimited         ErrorKind = "rate_limited"
	ErrorProviderUnavailable ErrorKind = "provider_unavailable"
	ErrorInvalidCredential   ErrorKind = "invalid_credential"
)

// ProviderError carries a normalized upstream failure. Message must already be
// safe to display; do not put credentials in it.
type ProviderError struct {
	Kind       ErrorKind
	StatusCode int
	RetryAfter time.Duration
	Message    string
}

func (e *ProviderError) Error() string {
	if e.Message != "" {
		return fmt.Sprintf("%s: %s", e.Kind, e.Message)
	}
	return string(e.Kind)
}

// Unauthorized builds a typed 401/403 failure.
func Unauthorized(message string) *ProviderError {
	return &ProviderError{Kind: ErrorUnauthorized, StatusCode: 401, Message: message}
}

// RateLimited builds a typed 429 failure, preserving Retry-After when known.
func RateLimited(retryAfter time.Duration, message string) *ProviderError {
	return &ProviderError{Kind: ErrorRateLimited, StatusCode: 429, RetryAfter: retryAfter, Message: message}
}

// Unavailable builds a typed 5xx / transport failure.
func Unavailable(statusCode int, message string) *ProviderError {
	return &ProviderError{Kind: ErrorProviderUnavailable, StatusCode: statusCode, Message: message}
}

// InvalidCredential builds a typed local-configuration failure. It means the
// stored metadata cannot address the provider; no upstream request was made.
func InvalidCredential(message string) *ProviderError {
	return &ProviderError{Kind: ErrorInvalidCredential, Message: message}
}

// KindOf extracts the normalized kind from an error chain.
func KindOf(err error) (ErrorKind, bool) {
	var providerErr *ProviderError
	if errors.As(err, &providerErr) {
		return providerErr.Kind, true
	}
	return "", false
}

// Registry maps provider IDs to adapters. It is safe for concurrent use. The
// eight Phase B adapters register at startup; an unknown ID still reports
// not_configured instead of fabricating data.
type Registry struct {
	mu        sync.RWMutex
	providers map[string]Provider
}

// NewRegistry returns an empty registry.
func NewRegistry() *Registry {
	return &Registry{providers: make(map[string]Provider)}
}

// Register adds an adapter. A duplicate or unknown provider ID is an error.
func (r *Registry) Register(provider Provider) error {
	if provider == nil {
		return errors.New("provider is nil")
	}
	id := provider.ID()
	if !IsSupportedProviderID(id) {
		return fmt.Errorf("unsupported provider id %q", id)
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.providers[id]; exists {
		return fmt.Errorf("provider %q already registered", id)
	}
	r.providers[id] = provider
	return nil
}

// Get looks up an adapter by provider ID.
func (r *Registry) Get(providerID string) (Provider, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	provider, ok := r.providers[providerID]
	return provider, ok
}

// IDs returns the registered provider IDs in stable order.
func (r *Registry) IDs() []string {
	r.mu.RLock()
	defer r.mu.RUnlock()
	ids := make([]string, 0, len(r.providers))
	for id := range r.providers {
		ids = append(ids, id)
	}
	sort.Strings(ids)
	return ids
}
