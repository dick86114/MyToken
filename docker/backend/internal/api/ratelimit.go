package api

import (
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
)

// defaultAnonymousRateLimit is the per-key request budget for every anonymous
// embed/share/badge route in one fixed 60-second window. It is deliberately
// generous: one embed page load plus its 30s data poll stays far below it, while
// a scraper or accidental reload loop is stopped.
const defaultAnonymousRateLimit = 120

const anonymousRateWindow = 60 // seconds

// defaultLoginRateLimit bounds POST /api/auth/login attempts per client IP and
// fixed 60-second window before any password hashing work is scheduled.
const defaultLoginRateLimit = 30

func loginRateLimit(configured int) int {
	if configured <= 0 {
		return defaultLoginRateLimit
	}
	return configured
}

// anonymousRateLimiter is a fixed-window counter keyed by client IP and, for
// share routes, by the hashed share token. It is in-memory by design: the
// Docker deployment is a single process and no persistent quota is promised.
type anonymousRateLimiter struct {
	mu      sync.Mutex
	limit   int
	window  int64
	now     func() time.Time
	entries map[string]anonymousRateEntry
}

type anonymousRateEntry struct {
	windowStart int64
	count       int
}

func newAnonymousRateLimiter(limit int, now func() time.Time) *anonymousRateLimiter {
	if limit <= 0 {
		limit = defaultAnonymousRateLimit
	}
	return &anonymousRateLimiter{
		limit:   limit,
		window:  anonymousRateWindow,
		now:     now,
		entries: make(map[string]anonymousRateEntry),
	}
}

// allow consumes one request from every key. It returns a Retry-After hint in
// seconds when any key is over budget. All keys share the same fixed window,
// and counters are only incremented when every key still has budget, so a
// rejected share request cannot drain its IP budget.
func (l *anonymousRateLimiter) allow(keys ...string) (int, bool) {
	now := l.now()
	windowStart := now.Unix() / l.window * l.window
	retryAfter := int(windowStart + l.window - now.Unix())
	if retryAfter < 1 {
		retryAfter = 1
	}

	l.mu.Lock()
	defer l.mu.Unlock()
	for _, key := range keys {
		entry, ok := l.entries[key]
		if ok && entry.windowStart == windowStart && entry.count >= l.limit {
			return retryAfter, false
		}
	}
	for _, key := range keys {
		entry := l.entries[key]
		if entry.windowStart != windowStart {
			entry = anonymousRateEntry{windowStart: windowStart}
		}
		entry.count++
		l.entries[key] = entry
	}
	l.pruneLocked(windowStart)
	return retryAfter, true
}

func (l *anonymousRateLimiter) pruneLocked(windowStart int64) {
	if len(l.entries) <= 4096 {
		return
	}
	for key, entry := range l.entries {
		if entry.windowStart < windowStart {
			delete(l.entries, key)
		}
	}
}

// checkAnonymousLimit enforces the anonymous budget and writes a 429 response
// when it is exhausted. token is empty for routes without a share token.
func (s *Server) checkAnonymousLimit(w http.ResponseWriter, r *http.Request, scope, token string) bool {
	keys := []string{scope + ":ip:" + s.clientIP(r)}
	if token != "" {
		// Never keep a raw share token as a map key.
		keys = append(keys, scope+":token:"+mtcrypto.TokenHash(token))
	}
	retryAfter, ok := s.anonymous.allow(keys...)
	if ok {
		return true
	}
	w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
	writeAPIError(w, http.StatusTooManyRequests, "rate_limited", "too many anonymous requests")
	return false
}

// embedRequestToken returns the embed/badge token supplied via Authorization
// or the ?token= query parameter. It is used for access resolution and for the
// anonymous limiter's token-hash dimension.
func embedRequestToken(r *http.Request) string {
	if token := bearerToken(r); token != "" {
		return token
	}
	return strings.TrimSpace(r.URL.Query().Get("token"))
}

// clientIP resolves the caller address for rate limiting and login lockout.
// X-Forwarded-For is honoured only when the direct peer matches one of the
// configured MYTOKEN_TRUSTED_PROXIES CIDRs. The header is walked right to left,
// skipping trusted proxy hops, so a client cannot spoof an arbitrary address by
// prepending entries. Without trusted proxies the direct peer address is used.
func (s *Server) clientIP(r *http.Request) string {
	return resolveClientIP(r, s.trustedProxies)
}

func resolveClientIP(r *http.Request, trusted []netip.Prefix) string {
	peer, peerValue := peerClientIP(r.RemoteAddr)
	if !ipTrusted(peer, trusted) {
		return peerValue
	}
	headers := r.Header.Values("X-Forwarded-For")
	if len(headers) == 0 {
		return peerValue
	}
	chain := make([]netip.Addr, 0, len(headers))
	for _, header := range headers {
		for _, part := range strings.Split(header, ",") {
			value := strings.TrimSpace(part)
			if value == "" {
				continue
			}
			addr, ok := parseForwardedIP(value)
			if !ok {
				// Never guess from a malformed header; fall back to the peer.
				return peerValue
			}
			chain = append(chain, addr)
		}
	}
	if len(chain) == 0 {
		return peerValue
	}
	for index := len(chain) - 1; index >= 0; index-- {
		if ipTrusted(chain[index], trusted) {
			continue
		}
		return chain[index].String()
	}
	return chain[0].String()
}

func peerClientIP(remoteAddr string) (netip.Addr, string) {
	if remoteAddr == "" {
		return netip.Addr{}, "unknown"
	}
	if addr, ok := parseForwardedIP(remoteAddr); ok {
		return addr, addr.String()
	}
	host, _, err := net.SplitHostPort(remoteAddr)
	if err == nil && host != "" {
		return netip.Addr{}, host
	}
	return netip.Addr{}, remoteAddr
}

func parseForwardedIP(value string) (netip.Addr, bool) {
	trimmed := strings.TrimSpace(value)
	if trimmed == "" {
		return netip.Addr{}, false
	}
	if host, _, err := net.SplitHostPort(trimmed); err == nil {
		trimmed = host
	}
	trimmed = strings.TrimPrefix(strings.TrimSuffix(trimmed, "]"), "[")
	addr, err := netip.ParseAddr(trimmed)
	if err != nil {
		return netip.Addr{}, false
	}
	return addr.WithZone("").Unmap(), true
}

func ipTrusted(addr netip.Addr, trusted []netip.Prefix) bool {
	if !addr.IsValid() || len(trusted) == 0 {
		return false
	}
	for _, prefix := range trusted {
		if prefix.Contains(addr) {
			return true
		}
	}
	return false
}
