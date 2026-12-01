package api

import (
	"net"
	"net/http"
	"strconv"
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
	keys := []string{scope + ":ip:" + clientIP(r)}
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

// clientIP keys the limiter by the direct peer address. X-Forwarded-For is
// intentionally ignored: the server has no trusted-proxy configuration, so
// honouring it would let any client choose its own bucket. Behind a reverse
// proxy every client shares the proxy's budget; raise the limit if that matters.
func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err == nil && host != "" {
		return host
	}
	if r.RemoteAddr == "" {
		return "unknown"
	}
	return r.RemoteAddr
}
