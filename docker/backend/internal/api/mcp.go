package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
)

const (
	mcpProtocolVersion = "2025-03-26"
	mcpMaxBodyBytes    = 4 << 20
	mcpMaxSessions     = 256
	mcpSessionIdleTTL  = 30 * time.Minute
)

// JSON-RPC 2.0 error codes used by the MCP endpoint.
const (
	rpcParseError     = -32700
	rpcInvalidRequest = -32600
	rpcMethodNotFound = -32601
	rpcInvalidParams  = -32602
	rpcInternalError  = -32603
	rpcInsufficient   = -32003 // tool-level missing scope
	rpcSessionMissing = -32001
)

type mcpRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params"`
}

type mcpError struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
	Data    any    `json:"data,omitempty"`
}

type mcpResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Result  any             `json:"result,omitempty"`
	Error   *mcpError       `json:"error,omitempty"`
}

type mcpSession struct {
	id              string
	principalID     string
	protocolVersion string
	createdAt       time.Time
	lastActive      atomic.Int64
	closed          chan struct{}
	closeOnce       sync.Once
}

func (s *mcpSession) close() {
	s.closeOnce.Do(func() { close(s.closed) })
}

func (s *mcpSession) touch(now time.Time) {
	s.lastActive.Store(now.UnixNano())
}

func (s *mcpSession) lastActiveTime() time.Time {
	ns := s.lastActive.Load()
	if ns == 0 {
		return s.createdAt
	}
	return time.Unix(0, ns)
}

type mcpSessionStore struct {
	mu       sync.Mutex
	sessions map[string]*mcpSession
	idleTTL  time.Duration
}

func newMCPSessionStore() *mcpSessionStore {
	return &mcpSessionStore{
		sessions: make(map[string]*mcpSession),
		idleTTL:  mcpSessionIdleTTL,
	}
}

func (s *mcpSessionStore) create(principalID, protocolVersion string, now time.Time) *mcpSession {
	s.mu.Lock()
	var toClose []*mcpSession
	for id, existing := range s.sessions {
		select {
		case <-existing.closed:
			delete(s.sessions, id)
			continue
		default:
		}
		if s.idleTTL > 0 && now.Sub(existing.lastActiveTime()) > s.idleTTL {
			delete(s.sessions, id)
			toClose = append(toClose, existing)
		}
	}
	for len(s.sessions) >= mcpMaxSessions {
		var oldestID string
		var oldest *mcpSession
		for id, existing := range s.sessions {
			if oldest == nil || existing.lastActiveTime().Before(oldest.lastActiveTime()) ||
				(existing.lastActiveTime().Equal(oldest.lastActiveTime()) && existing.createdAt.Before(oldest.createdAt)) {
				oldestID = id
				oldest = existing
			}
		}
		if oldest == nil {
			break
		}
		delete(s.sessions, oldestID)
		toClose = append(toClose, oldest)
	}
	session := &mcpSession{
		id:              uuid.NewString(),
		principalID:     principalID,
		protocolVersion: protocolVersion,
		createdAt:       now,
		closed:          make(chan struct{}),
	}
	session.touch(now)
	s.sessions[session.id] = session
	s.mu.Unlock()
	for _, evicted := range toClose {
		evicted.close()
	}
	return session
}

func (s *mcpSessionStore) get(id string, now time.Time) *mcpSession {
	s.mu.Lock()
	session, ok := s.sessions[id]
	if !ok {
		s.mu.Unlock()
		return nil
	}
	if s.idleTTL > 0 && now.Sub(session.lastActiveTime()) > s.idleTTL {
		delete(s.sessions, id)
		s.mu.Unlock()
		session.close()
		return nil
	}
	session.touch(now)
	s.mu.Unlock()
	return session
}

func (s *mcpSessionStore) delete(id string) bool {
	s.mu.Lock()
	session, ok := s.sessions[id]
	if ok {
		delete(s.sessions, id)
	}
	s.mu.Unlock()
	if ok {
		session.close()
	}
	return ok
}

// requireMCPToken guards /mcp. Bearer mt_ tokens with the mcp scope are the
// primary credential; the admin session cookie is deliberately not valid here
// because MCP clients authenticate with a header. When MYTOKEN_MCP_QUERY_TOKEN
// is enabled, ?token= is accepted as a fallback only when Authorization: Bearer
// is absent or empty; a non-empty Bearer value always wins and an invalid
// header never falls back to the query token.
func (s *Server) requireMCPToken(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Referrer-Policy", "no-referrer")
		var token string
		if !s.mcpQueryTokenEnabled {
			// Detect the token query parameter from the raw query so malformed
			// escapes, semicolon segments, encoded keys and case variants are
			// rejected before any query value is read or validated.
			if mcpQueryHasTokenKey(r.URL.RawQuery) {
				writeMCPUnauthorized(w, "unauthorized", "query token authentication is disabled; use Authorization: Bearer")
				return
			}
			token = bearerToken(r)
		} else {
			rawValue, hasValue, cleanedQuery, queryHasToken := parseMCPRawQueryToken(r.URL.RawQuery)
			token = bearerToken(r)
			if queryHasToken {
				if token == "" && hasValue {
					if decoded, err := url.QueryUnescape(rawValue); err == nil {
						token = strings.TrimSpace(decoded)
					} else {
						// Keep malformed values non-empty so they fail token
						// validation as invalid_token instead of looking absent.
						token = strings.TrimSpace(rawValue)
					}
				}
				// Never pass the query token downstream to handlers or future logs.
				r.URL.RawQuery = cleanedQuery
				r.RequestURI = r.URL.RequestURI()
			}
		}
		if token == "" {
			writeMCPUnauthorized(w, "unauthorized", "bearer token with mcp scope required")
			return
		}
		principal, err := s.auth.AuthenticateToken(r.Context(), token)
		if err != nil {
			slog.Warn("mcp token rejected", "error", mtcrypto.Scrub(err.Error()))
			writeMCPUnauthorized(w, "invalid_token", "token is invalid, revoked or expired")
			return
		}
		if !principal.HasScope(ScopeMCP) {
			writeAPIError(w, http.StatusForbidden, "insufficient_scope", "mcp scope required")
			return
		}
		next.ServeHTTP(w, r.WithContext(withTokenPrincipal(r.Context(), principal)))
	})
}

func writeMCPUnauthorized(w http.ResponseWriter, code, message string) {
	w.Header().Set("WWW-Authenticate", "Bearer")
	writeAPIError(w, http.StatusUnauthorized, code, message)
}

// mcpQuerySegmentToken splits one raw query segment and reports whether its key
// names the token parameter case-insensitively. The key decode is best-effort:
// malformed escapes fall back to the raw key so they cannot hide a token key.
func mcpQuerySegmentToken(part string) (rawValue string, hasValue, ok bool) {
	rawKey, rawValue, hasValue := strings.Cut(part, "=")
	key, err := url.QueryUnescape(rawKey)
	if err != nil {
		key = rawKey
	}
	return rawValue, hasValue, strings.EqualFold(key, "token")
}

// mcpQueryHasTokenKey scans the raw query for any token parameter without
// reading or decoding its value.
func mcpQueryHasTokenKey(rawQuery string) bool {
	if rawQuery == "" {
		return false
	}
	for _, part := range strings.Split(rawQuery, "&") {
		if part == "" {
			continue
		}
		if _, _, ok := mcpQuerySegmentToken(part); ok {
			return true
		}
	}
	return false
}

// parseMCPRawQueryToken finds the first token query segment (fault-tolerant key
// decode, case-insensitive, bare segments allowed) and returns its raw value
// plus the raw query with every token segment removed. Other segments,
// including malformed ones, are preserved verbatim.
func parseMCPRawQueryToken(rawQuery string) (value string, hasValue bool, cleaned string, present bool) {
	if rawQuery == "" {
		return "", false, "", false
	}
	parts := strings.Split(rawQuery, "&")
	kept := make([]string, 0, len(parts))
	for _, part := range parts {
		if part == "" {
			continue
		}
		rawValue, segmentHasValue, ok := mcpQuerySegmentToken(part)
		if ok {
			if !present {
				present = true
				value = rawValue
				hasValue = segmentHasValue
			}
			continue
		}
		kept = append(kept, part)
	}
	return value, hasValue, strings.Join(kept, "&"), present
}

func (s *Server) handleMCPPost(w http.ResponseWriter, r *http.Request) {
	clearDeadline := armBodyReadDeadline(w, bodyReadTimeout)
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, mcpMaxBodyBytes))
	clearDeadline()
	if err != nil {
		s.writeMCPResponse(w, r, nil, mcpProtocolVersion, mcpErrorResponse(nil, rpcParseError, "request body is too large or unreadable", nil))
		return
	}
	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 {
		s.writeMCPResponse(w, r, nil, mcpProtocolVersion, mcpErrorResponse(nil, rpcInvalidRequest, "empty request body", nil))
		return
	}
	if trimmed[0] == '[' {
		s.writeMCPResponse(w, r, nil, mcpProtocolVersion, mcpErrorResponse(nil, rpcInvalidRequest, "batch requests are not supported", nil))
		return
	}
	var request mcpRequest
	if err := json.Unmarshal(trimmed, &request); err != nil {
		s.writeMCPResponse(w, r, nil, mcpProtocolVersion, mcpErrorResponse(nil, rpcParseError, "request is not valid JSON", nil))
		return
	}
	if request.JSONRPC != "2.0" || strings.TrimSpace(request.Method) == "" {
		s.writeMCPResponse(w, r, nil, mcpProtocolVersion, mcpErrorResponse(request.ID, rpcInvalidRequest, "jsonrpc 2.0 and method are required", nil))
		return
	}

	principal := tokenPrincipalFrom(r.Context())
	session, ok := s.resolveMCPSession(w, r, principal)
	if !ok {
		return
	}
	protocolVersion := mcpProtocolVersion
	if session != nil {
		protocolVersion = session.protocolVersion
	}

	if len(request.ID) == 0 {
		// Notifications never receive a JSON-RPC body.
		sessionID := ""
		if session != nil {
			sessionID = session.id
		}
		if sessionID != "" {
			w.Header().Set("Mcp-Session-Id", sessionID)
		}
		w.Header().Set("MCP-Protocol-Version", protocolVersion)
		w.WriteHeader(http.StatusAccepted)
		return
	}

	if request.Method == "initialize" {
		session = s.mcpSessions.create(principal.ID, negotiatedProtocolVersion(request.Params), s.now())
		protocolVersion = session.protocolVersion
	}

	var result any
	var rpcErr *mcpError
	if request.Method == "initialize" {
		result = map[string]any{
			"protocolVersion": session.protocolVersion,
			"capabilities": map[string]any{
				"tools":     map[string]any{"listChanged": false},
				"resources": map[string]any{"subscribe": false, "listChanged": false},
			},
			"serverInfo": map[string]any{
				"name":    "mytoken",
				"title":   "MyToken",
				"version": mcpServerVersion,
			},
			"instructions": "Read-only quota, balance and trend data from the MyToken Docker cache. Tools never contact provider APIs; trigger_refresh is the only mutating tool and honors the 30s cooldown.",
		}
	} else {
		result, rpcErr = s.dispatchMCP(r.Context(), principal, &request)
	}

	if session != nil {
		w.Header().Set("Mcp-Session-Id", session.id)
	}
	response := mcpResponse{JSONRPC: "2.0", ID: request.ID, Result: result, Error: rpcErr}
	s.writeMCPResponse(w, r, session, protocolVersion, response)
}

func negotiatedProtocolVersion(params json.RawMessage) string {
	var payload struct {
		ProtocolVersion string `json:"protocolVersion"`
	}
	if len(params) > 0 && json.Unmarshal(params, &payload) == nil {
		switch payload.ProtocolVersion {
		case "2024-11-05", "2025-03-26", "2025-06-18":
			return payload.ProtocolVersion
		}
	}
	return mcpProtocolVersion
}

func (s *Server) dispatchMCP(ctx context.Context, principal *TokenPrincipal, request *mcpRequest) (any, *mcpError) {
	switch request.Method {
	case "ping":
		return map[string]any{}, nil
	case "tools/list":
		return map[string]any{"tools": mcpTools()}, nil
	case "tools/call":
		return s.handleMCPToolCall(ctx, principal, request.Params)
	case "resources/list":
		return map[string]any{"resources": mcpResources()}, nil
	case "resources/read":
		return s.handleMCPResourceRead(ctx, principal, request.Params)
	case "notifications/initialized":
		return map[string]any{}, nil
	default:
		return nil, &mcpError{Code: rpcMethodNotFound, Message: "method not found: " + request.Method}
	}
}

// resolveMCPSession validates the Mcp-Session-Id header. Sessions are bound to
// the API token that created them: a known session addressed with a different
// token is treated as unknown so one token cannot ride another token's session.
func (s *Server) resolveMCPSession(w http.ResponseWriter, r *http.Request, principal *TokenPrincipal) (*mcpSession, bool) {
	id := strings.TrimSpace(r.Header.Get("Mcp-Session-Id"))
	if id == "" {
		return nil, true
	}
	session := s.mcpSessions.get(id, s.now())
	if session == nil || principal == nil || session.principalID != principal.ID {
		writeAPIError(w, http.StatusNotFound, "session_not_found", "MCP session is unknown or expired")
		return nil, false
	}
	return session, true
}

func (s *Server) writeMCPResponse(w http.ResponseWriter, r *http.Request, session *mcpSession, protocolVersion string, response any) {
	w.Header().Set("MCP-Protocol-Version", protocolVersion)
	if strings.Contains(r.Header.Get("Accept"), "text/event-stream") {
		payload, err := json.Marshal(response)
		if err != nil {
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not encode response")
			return
		}
		w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
		w.Header().Set("Cache-Control", "no-cache, no-transform")
		w.Header().Set("Connection", "keep-alive")
		w.WriteHeader(http.StatusOK)
		_, _ = fmt.Fprintf(w, "event: message\ndata: %s\n\n", payload)
		return
	}
	writeJSON(w, http.StatusOK, response)
}

func mcpErrorResponse(id json.RawMessage, code int, message string, data any) mcpResponse {
	return mcpResponse{
		JSONRPC: "2.0",
		ID:      id,
		Error:   &mcpError{Code: code, Message: message, Data: data},
	}
}

// handleMCPGet opens the optional server-to-client SSE stream. It forwards
// scheduler events as notifications/message and keeps the connection alive with
// comments so proxies do not time it out.
func (s *Server) handleMCPGet(w http.ResponseWriter, r *http.Request) {
	principal := tokenPrincipalFrom(r.Context())
	session, ok := s.resolveMCPSession(w, r, principal)
	if !ok {
		return
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeAPIError(w, http.StatusInternalServerError, "stream_unsupported", "streaming is not supported")
		return
	}
	events, cancel := s.scheduler.SnapshotUpdated()
	defer cancel()

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache, no-transform")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")
	protocolVersion := mcpProtocolVersion
	if session != nil {
		protocolVersion = session.protocolVersion
	}
	w.Header().Set("MCP-Protocol-Version", protocolVersion)
	if session != nil {
		w.Header().Set("Mcp-Session-Id", session.id)
	}
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, "retry: 3000\n\n: connected\n\n")
	flusher.Flush()

	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()
	var closed <-chan struct{}
	if session != nil {
		closed = session.closed
	}
	for {
		select {
		case <-r.Context().Done():
			return
		case <-closed:
			return
		case event, open := <-events:
			if !open {
				return
			}
			if !eventVisibleTo(principal, principal.WorkspaceID, event) {
				continue
			}
			notification := map[string]any{
				"jsonrpc": "2.0",
				"method":  "notifications/message",
				"params": map[string]any{
					"level":  "info",
					"logger": "mytoken",
					"data":   event,
				},
			}
			payload, err := json.Marshal(notification)
			if err != nil {
				continue
			}
			if _, err := fmt.Fprintf(w, "event: message\ndata: %s\n\n", payload); err != nil {
				return
			}
			flusher.Flush()
		case <-heartbeat.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

func (s *Server) handleMCPDelete(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.Header.Get("Mcp-Session-Id"))
	if id == "" {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	principal := tokenPrincipalFrom(r.Context())
	session := s.mcpSessions.get(id, s.now())
	if session == nil || principal == nil || session.principalID != principal.ID {
		writeAPIError(w, http.StatusNotFound, "session_not_found", "MCP session is unknown or expired")
		return
	}
	s.mcpSessions.delete(id)
	w.WriteHeader(http.StatusNoContent)
}
