// Package api exposes the REST surface, session auth and SSE stream.
package api

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"

	"github.com/mytoken/server/internal/alerts"
	"github.com/mytoken/server/internal/analytics"
	"github.com/mytoken/server/internal/config"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llmconfig"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
	"github.com/mytoken/server/internal/updatecheck"
)

// Deps is the assembled server dependency set.
type Deps struct {
	Store     *storage.Store
	Cipher    *mtcrypto.Cipher
	Auth      *Auth
	Registry  *model.Registry
	Scheduler scheduler.Scheduler
	Hub       *scheduler.Hub
	Transfer  *transfer.Service
	Analytics *analytics.Service
	Alerts    *alerts.Engine
	// Insights generates the read-only AI trend analysis. Nil disables the
	// feature and makes GET /api/v1/insights report not_configured.
	Insights *insights.Service
	// LLMConfig resolves the web-configured model settings, falling back to the
	// environment. When set, it takes precedence over Insights' static client.
	LLMConfig *llmconfig.Service
	Static    http.Handler
	StartedAt time.Time
	// LANReceiver implements the mytoken-transfer://v1 pull; when nil, one is
	// built from Store and Cipher with LANAllowLoopback applied.
	LANReceiver *transfer.LANReceiver
	// LANAllowLoopback permits loopback (127.0.0.0/8, ::1, localhost) transfer
	// targets. Default false: production enables it only through
	// MYTOKEN_LAN_ALLOW_LOOPBACK for development/tests.
	LANAllowLoopback bool
	// Now is injectable for deterministic tests; production defaults to time.Now.
	Now func() time.Time
	// MetricsEnabled exposes GET /metrics; MetricsPublic drops its auth check
	// for trusted internal networks. Both default to false.
	MetricsEnabled bool
	MetricsPublic  bool
	// MCPQueryTokenEnabled allows /mcp to authenticate via ?token= when the
	// Authorization Bearer header is absent. Default false rejects any /mcp
	// request carrying a token query parameter with 401 before validation.
	MCPQueryTokenEnabled bool
	// Version identifies the running binary build for diagnostics.
	Version string
	// UpdateChecker queries the published Docker Hub tags. When nil, the version
	// endpoint reports only the running build and no update.
	UpdateChecker *updatecheck.Checker
	// AllowPrivateUpstream records whether outbound private/LAN dialing is enabled.
	AllowPrivateUpstream bool
	// CookieSecure configures session cookie Secure flag: auto | true | false.
	CookieSecure string
	// EmbedPolicy seeds the default public embed/badge security policy when
	// SQLite has no persisted override yet.
	EmbedPolicy *EmbedPolicy
	// AnonymousRateLimit caps anonymous embed/share/badge requests per client
	// (or share token) in a fixed 60s window. Zero selects the default.
	AnonymousRateLimit int
	// LoginRateLimit caps POST /api/auth/login attempts per client IP in a
	// fixed 60s window. Zero selects the default.
	LoginRateLimit int
	// TrustedProxies lists reverse-proxy CIDRs whose X-Forwarded-For chain is
	// trusted. Empty ignores X-Forwarded-For and keys on RemoteAddr.
	TrustedProxies []netip.Prefix
	// ExtensionOrigins lists browser-extension origins allowed past the
	// same-origin write guard. Empty rejects all extension origins.
	ExtensionOrigins []string
}

// Server holds the dependency set and route handlers.
type Server struct {
	store                *storage.Store
	cipher               *mtcrypto.Cipher
	auth                 *Auth
	registry             *model.Registry
	scheduler            scheduler.Scheduler
	hub                  *scheduler.Hub
	transfer             *transfer.Service
	lanReceiver          *transfer.LANReceiver
	analytics            *analytics.Service
	alerts               *alerts.Engine
	insights             *insights.Service
	llmConfig            *llmconfig.Service
	static               http.Handler
	startedAt            time.Time
	now                  func() time.Time
	metricsEnabled       bool
	metricsPublic        bool
	mcpQueryTokenEnabled bool
	version              string
	updateChecker        *updatecheck.Checker
	allowPrivateUpstream bool
	cookieSecure         string
	embedDefaults        EmbedPolicy
	mcpSessions          *mcpSessionStore
	indexHTML            []byte
	anonymous            *anonymousRateLimiter
	loginLimiter         *anonymousRateLimiter
	trustedProxies       []netip.Prefix
	extensionOrigins     map[string]struct{}
	// selectionCache keeps validated AI selection advice per hashed request
	// and provider fingerprint; it shares the insights cache TTL settings.
	selectionCache *selectionCache
	// llmAdmission bounds paid AI model calls per workspace (frequency and
	// concurrency) for insights and selection advice cache misses.
	llmAdmission *llmCallAdmission
}

// indexHTMLProvider lets the API reuse the built SPA shell for the injected
// /embed and /share pages instead of maintaining a second template.
type indexHTMLProvider interface {
	IndexHTML() ([]byte, error)
}

type principalContextKey struct{}

func withTokenPrincipal(ctx context.Context, principal *TokenPrincipal) context.Context {
	return context.WithValue(ctx, principalContextKey{}, principal)
}

func tokenPrincipalFrom(ctx context.Context) *TokenPrincipal {
	principal, _ := ctx.Value(principalContextKey{}).(*TokenPrincipal)
	return principal
}

type sessionContextKey struct{}

func withSession(ctx context.Context, session *Session) context.Context {
	return context.WithValue(ctx, sessionContextKey{}, session)
}

func sessionFromContext(ctx context.Context) *Session {
	session, _ := ctx.Value(sessionContextKey{}).(*Session)
	return session
}

// workspaceIDFromContext returns the tenant that owns the current request:
// the session's active workspace or the bearer token's workspace.
func workspaceIDFromContext(ctx context.Context) string {
	if session := sessionFromContext(ctx); session != nil {
		return session.Workspace.ID
	}
	if principal := tokenPrincipalFrom(ctx); principal != nil {
		return principal.WorkspaceID
	}
	return ""
}

// New validates and stores dependencies.
func New(deps Deps) (*Server, error) {
	switch {
	case deps.Store == nil:
		return nil, errors.New("api: store is required")
	case deps.Cipher == nil:
		return nil, errors.New("api: cipher is required")
	case deps.Auth == nil:
		return nil, errors.New("api: auth is required")
	case deps.Scheduler == nil:
		return nil, errors.New("api: scheduler is required")
	case deps.Transfer == nil:
		return nil, errors.New("api: transfer service is required")
	}
	if deps.Registry == nil {
		deps.Registry = model.NewRegistry()
	}
	if deps.Hub == nil {
		deps.Hub = scheduler.NewHub()
	}
	if deps.StartedAt.IsZero() {
		deps.StartedAt = time.Now()
	}
	if deps.Now == nil {
		deps.Now = time.Now
	}
	if deps.Analytics == nil {
		service, err := analytics.New(analytics.Options{Store: deps.Store})
		if err != nil {
			return nil, err
		}
		deps.Analytics = service
	}
	if deps.LANReceiver == nil {
		deps.LANReceiver = transfer.NewLANReceiver(deps.Store, deps.Cipher)
		deps.LANReceiver.SetAllowLoopback(deps.LANAllowLoopback)
	}
	cookieSecure, err := config.NormalizeCookieSecure(deps.CookieSecure)
	if err != nil {
		return nil, err
	}
	extensionOrigins := make(map[string]struct{}, len(deps.ExtensionOrigins))
	for _, origin := range deps.ExtensionOrigins {
		normalized, normalizeErr := config.NormalizeExtensionOrigin(origin)
		if normalizeErr != nil {
			return nil, fmt.Errorf("extension origin %q: %w", origin, normalizeErr)
		}
		extensionOrigins[normalized] = struct{}{}
	}
	embedDefaults := defaultEmbedPolicy()
	if deps.EmbedPolicy != nil {
		embedDefaults = *deps.EmbedPolicy
		normalizedAncestors, err := config.ValidateFrameAncestors(firstNonEmptyString(embedDefaults.FrameAncestors, config.DefaultEmbedFrameAncestors))
		if err != nil {
			return nil, err
		}
		embedDefaults.FrameAncestors = normalizedAncestors
	}
	version := strings.TrimSpace(deps.Version)
	if version == "" {
		version = "dev"
	}
	llmAdmission := newLLMCallAdmission(deps.Now)
	if deps.Insights != nil {
		deps.Insights.SetCallAdmission(llmAdmission)
	}

	server := &Server{
		store:                deps.Store,
		cipher:               deps.Cipher,
		auth:                 deps.Auth,
		registry:             deps.Registry,
		scheduler:            deps.Scheduler,
		hub:                  deps.Hub,
		transfer:             deps.Transfer,
		lanReceiver:          deps.LANReceiver,
		analytics:            deps.Analytics,
		alerts:               deps.Alerts,
		insights:             deps.Insights,
		llmConfig:            deps.LLMConfig,
		selectionCache:       newSelectionCache(),
		llmAdmission:         llmAdmission,
		static:               deps.Static,
		startedAt:            deps.StartedAt,
		now:                  deps.Now,
		metricsEnabled:       deps.MetricsEnabled,
		metricsPublic:        deps.MetricsPublic,
		mcpQueryTokenEnabled: deps.MCPQueryTokenEnabled,
		version:              version,
		updateChecker:        deps.UpdateChecker,
		allowPrivateUpstream: deps.AllowPrivateUpstream,
		cookieSecure:         cookieSecure,
		embedDefaults:        embedDefaults,
		mcpSessions:          newMCPSessionStore(),
		anonymous:            newAnonymousRateLimiter(deps.AnonymousRateLimit, deps.Now),
		loginLimiter:         newAnonymousRateLimiter(loginRateLimit(deps.LoginRateLimit), deps.Now),
		trustedProxies:       append([]netip.Prefix(nil), deps.TrustedProxies...),
		extensionOrigins:     extensionOrigins,
	}
	if provider, ok := deps.Static.(indexHTMLProvider); ok {
		if index, err := provider.IndexHTML(); err == nil {
			server.indexHTML = index
		}
	}
	return server, nil
}

// Router builds the chi router.
func (s *Server) Router() http.Handler {
	router := chi.NewRouter()
	router.Use(middleware.Recoverer)
	router.Use(securityHeadersMiddleware)
	router.Use(sameOriginWriteGuard(s.extensionOrigins))

	router.Get("/healthz", s.handleHealthz)
	router.Get("/metrics", s.handleMetrics)

	// Anonymous, cache-only public surfaces: chrome-less embed board, read-only
	// share page and README badge. Each handler applies its own rate limit and
	// resolves its workspace from the share link or embed token.
	router.Get("/embed", s.handleEmbedPage)
	router.Get("/share/{token}", s.handleSharePage)
	router.Get("/badge/{name}", s.handleBadge)

	router.Group(func(router chi.Router) {
		router.Use(s.requireMCPToken)
		router.Post("/mcp", s.handleMCPPost)
		router.Get("/mcp", s.handleMCPGet)
		router.Delete("/mcp", s.handleMCPDelete)
	})

	router.Route("/api/auth", func(router chi.Router) {
		router.Get("/session", s.handleSession)
		router.Post("/setup", s.handleSetup)
		router.Post("/login", s.handleLogin)
		router.Post("/workspace", s.handleSwitchWorkspace)
		router.Post("/logout", s.handleLogout)
	})

	router.Route("/api/v1", func(router chi.Router) {
		// Public/token-resolved data surfaces.
		router.Get("/embed/summary", s.handleEmbedSummary)
		router.Get("/share/{token}/summary", s.handleShareSummary)

		// Read tier: session cookie (any workspace role) or bearer token with read scope.
		router.Group(func(router chi.Router) {
			router.Use(s.requireAccess(ScopeRead, storage.RoleViewer))
			router.Get("/summary", s.handleSummary)
			router.Get("/accounts", s.handleAccounts)
			router.Get("/accounts/{id}", s.handleAccount)
			router.Get("/trends", s.handleTrends)
			router.Get("/trends/export.csv", s.handleTrendsExportCSV)
			router.Get("/insights", s.handleInsights)
			router.Post("/selection/advice", s.handleSelectionAdvice)
			router.Get("/events", s.handleEvents)
		})
		// Refresh tier: session member+ or bearer token with refresh scope.
		router.Group(func(router chi.Router) {
			router.Use(s.requireAccess(ScopeRefresh, storage.RoleMember))
			router.Post("/refresh", s.handleRefresh)
		})
		// Session-only reads available to every workspace role (viewer+).
		router.Group(func(router chi.Router) {
			router.Use(s.requireSessionRole(storage.RoleViewer))
			router.Post("/auth/password", s.handleChangePassword)
			router.Get("/credentials", s.handleListCredentials)
			router.Get("/credentials/{id}", s.handleGetCredential)
			router.Get("/settings", s.handleGetSettings)
			router.Get("/settings/llm", s.handleGetLLMSettings)
			router.Get("/version", s.handleVersion)
			router.Get("/embed/policy", s.handleGetEmbedPolicy)
			router.Get("/tokens", s.handleListTokens)
			router.Get("/shares", s.handleListShares)
			router.Get("/workspace/members", s.handleListWorkspaceMembers)
			if s.alerts != nil {
				router.Get("/alerts/channels", s.handleListAlertChannels)
				router.Get("/alerts/channels/{id}", s.handleGetAlertChannel)
				router.Get("/alerts/rules", s.handleListAlertRules)
				router.Get("/alerts/history", s.handleAlertHistory)
			}
		})
		// Session-only business writes: member+.
		router.Group(func(router chi.Router) {
			router.Use(s.requireSessionRole(storage.RoleMember))
			router.Post("/credentials", s.handleCreateCredential)
			router.Put("/credentials/reorder", s.handleReorderCredentials)
			router.Put("/credentials/{id}", s.handleUpdateCredential)
			router.Delete("/credentials/{id}", s.handleDeleteCredential)
			router.Post("/credentials/{id}/test", s.handleTestCredential)
			router.Put("/settings", s.handleUpdateSettings)
			router.Put("/embed/policy", s.handlePutEmbedPolicy)
			router.Get("/diagnostics/export", s.handleDiagnosticsExport)
			router.Post("/backup/import", s.handleBackupImport)
			router.Get("/backup/export", s.handleBackupExport)
			router.Post("/transfer/pull", s.handleTransferPull)
			router.Post("/tokens", s.handleCreateToken)
			router.Delete("/tokens/revoked", s.handleClearRevokedTokens)
			router.Delete("/tokens/{id}", s.handleDeleteToken)
			router.Post("/shares", s.handleCreateShare)
			router.Put("/shares/{id}", s.handleUpdateShare)
			router.Delete("/shares/{id}", s.handleRevokeShare)
			if s.alerts != nil {
				router.Post("/alerts/channels", s.handleCreateAlertChannel)
				router.Put("/alerts/channels/{id}", s.handleUpdateAlertChannel)
				router.Delete("/alerts/channels/{id}", s.handleDeleteAlertChannel)
				router.Post("/alerts/channels/{id}/test", s.handleTestAlertChannel)
				router.Post("/alerts/rules", s.handleCreateAlertRule)
				router.Put("/alerts/rules/{id}", s.handleUpdateAlertRule)
				router.Delete("/alerts/rules/{id}", s.handleDeleteAlertRule)
			}
		})
		// Workspace admin tier: member management and rename.
		router.Group(func(router chi.Router) {
			router.Use(s.requireSessionRole(storage.RoleAdmin))
			router.Patch("/workspace", s.handleRenameWorkspace)
			router.Post("/workspace/members", s.handleAddWorkspaceMember)
			router.Patch("/workspace/members/{userId}", s.handleUpdateWorkspaceMember)
			router.Delete("/workspace/members/{userId}", s.handleRemoveWorkspaceMember)
		})
		// Instance admin tier: account management and instance-level LLM
		// configuration; no implicit access to other workspaces' data.
		router.Group(func(router chi.Router) {
			router.Use(s.requireInstanceAdmin)
			router.Get("/admin/users", s.handleListAdminUsers)
			router.Post("/admin/users", s.handleCreateAdminUser)
			router.Patch("/admin/users/{id}", s.handleUpdateAdminUser)
			router.Post("/admin/users/{id}/reset-password", s.handleResetAdminUserPassword)
			router.Put("/settings/llm", s.handlePutLLMSettings)
			router.Post("/settings/llm/test", s.handleTestLLMSettings)
			router.Post("/settings/llm/models", s.handleListLLMModels)
		})
	})

	router.NotFound(s.handleStatic)
	router.MethodNotAllowed(func(w http.ResponseWriter, r *http.Request) {
		writeAPIError(w, http.StatusMethodNotAllowed, "method_not_allowed", "method not allowed")
	})
	return router
}

// requireSessionRole authenticates the session cookie and enforces a minimum
// workspace role (viewer < member < admin < owner). Missing/invalid sessions
// are 401; authenticated roles below the minimum are 403 forbidden.
func (s *Server) requireSessionRole(minRole string) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			session, err := s.auth.SessionFromRequest(r.Context(), r)
			if err != nil {
				writeAPIError(w, http.StatusUnauthorized, "unauthorized", "admin session required")
				return
			}
			if storage.RoleRank(session.Role) < storage.RoleRank(minRole) {
				writeAPIError(w, http.StatusForbidden, "forbidden", "forbidden")
				return
			}
			next.ServeHTTP(w, r.WithContext(withSession(r.Context(), session)))
		})
	}
}

// requireInstanceAdmin only accepts a signed-in instance administrator.
func (s *Server) requireInstanceAdmin(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		session, err := s.auth.SessionFromRequest(r.Context(), r)
		if err != nil {
			writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login required")
			return
		}
		if !session.User.IsInstanceAdmin {
			writeAPIError(w, http.StatusForbidden, "forbidden", "forbidden")
			return
		}
		next.ServeHTTP(w, r.WithContext(withSession(r.Context(), session)))
	})
}

// requireAccess accepts a session cookie with at least minSessionRole OR a
// bearer token carrying scope. Missing/invalid credentials are 401; a valid
// token without the scope is 403 insufficient_scope; a session role below the
// minimum is 403 forbidden.
func (s *Server) requireAccess(scope, minSessionRole string) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			ctx := r.Context()
			if cookie, err := r.Cookie(sessionCookieName); err == nil && cookie.Value != "" {
				if session, sessionErr := s.auth.AuthenticateSession(ctx, cookie.Value); sessionErr == nil {
					if storage.RoleRank(session.Role) < storage.RoleRank(minSessionRole) {
						writeAPIError(w, http.StatusForbidden, "forbidden", "forbidden")
						return
					}
					next.ServeHTTP(w, r.WithContext(withSession(ctx, session)))
					return
				}
			}
			token := bearerToken(r)
			if token == "" && r.URL.Path == "/api/v1/events" {
				// EventSource cannot set headers; the SSE endpoint accepts ?token=.
				token = r.URL.Query().Get("token")
			}
			if token == "" {
				writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login or bearer token required")
				return
			}
			principal, err := s.auth.AuthenticateToken(ctx, token)
			if err != nil {
				slog.Warn("api token rejected", "error", mtcrypto.Scrub(err.Error()))
				writeAPIError(w, http.StatusUnauthorized, "invalid_token", "token is invalid, revoked or expired")
				return
			}
			if !principal.HasScope(scope) {
				writeAPIError(w, http.StatusForbidden, "insufficient_scope", scope+" scope required")
				return
			}
			next.ServeHTTP(w, r.WithContext(withTokenPrincipal(ctx, principal)))
		})
	}
}

func bearerToken(r *http.Request) string {
	header := r.Header.Get("Authorization")
	if len(header) < 7 || !strings.EqualFold(header[:7], "bearer ") {
		return ""
	}
	return strings.TrimSpace(header[7:])
}

func (s *Server) handleStatic(w http.ResponseWriter, r *http.Request) {
	if strings.HasPrefix(r.URL.Path, "/api/") || r.URL.Path == "/mcp" || strings.HasPrefix(r.URL.Path, "/mcp/") {
		writeAPIError(w, http.StatusNotFound, "not_found", "endpoint not found")
		return
	}
	if s.static == nil {
		http.NotFound(w, r)
		return
	}
	s.static.ServeHTTP(w, r)
}

// Store exposes the dependency for integration tests.
func (s *Server) Store() *storage.Store { return s.store }

func securityHeadersMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		next.ServeHTTP(w, r)
	})
}

// sameOriginWriteGuard is defense in depth for state-changing requests on top
// of the SameSite=Lax session cookie. It rejects browser requests whose
// Sec-Fetch-Site is cross-site/same-site, and requests carrying an Origin that
// neither matches the request Host nor is accompanied by Sec-Fetch-Site:
// same-origin (the latter covers local Vite dev proxies that rewrite Host).
// Browser-extension origins (chrome-extension://, moz-extension://,
// safari-web-extension://) are only exempt when explicitly listed in
// extensionOrigins (MYTOKEN_EXTENSION_ORIGINS); any other extension origin is
// rejected regardless of Sec-Fetch-Site (including same-origin/none). Non-browser
// clients (CLI, API tokens, MCP) that send neither header are unaffected.
func sameOriginWriteGuard(extensionOrigins map[string]struct{}) func(http.Handler) http.Handler {
	return func(next http.Handler) http.Handler {
		return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			switch r.Method {
			case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
				origin := strings.TrimSpace(r.Header.Get("Origin"))
				if origin != "" && config.HasExtensionOriginScheme(origin) {
					// Extension origins are governed solely by the explicit
					// whitelist: neither Sec-Fetch-Site same-origin/none nor a
					// syntactically invalid extension origin may fall through to
					// the same-origin/dev-proxy heuristic.
					normalized, err := config.NormalizeExtensionOrigin(origin)
					if err == nil {
						if _, allowed := extensionOrigins[normalized]; allowed {
							next.ServeHTTP(w, r)
							return
						}
					}
					writeAPIError(w, http.StatusForbidden, "forbidden", "extension origin rejected")
					return
				}
				site := strings.ToLower(strings.TrimSpace(r.Header.Get("Sec-Fetch-Site")))
				if site != "" && site != "same-origin" && site != "none" {
					writeAPIError(w, http.StatusForbidden, "forbidden", "cross-site request rejected")
					return
				}
				sameOriginSignal := site == "same-origin" || site == "none"
				if origin != "" && !originMatchesHost(origin, r.Host) && !sameOriginSignal {
					writeAPIError(w, http.StatusForbidden, "forbidden", "cross-origin request rejected")
					return
				}
			}
			next.ServeHTTP(w, r)
		})
	}
}

func originMatchesHost(origin, host string) bool {
	parsed, err := url.Parse(origin)
	if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.Host == "" {
		return false
	}
	return strings.EqualFold(parsed.Host, host)
}

func firstNonEmptyString(values ...string) string {
	for _, value := range values {
		if trimmed := strings.TrimSpace(value); trimmed != "" {
			return trimmed
		}
	}
	return ""
}

func slogError(message string, err error) {
	if err == nil {
		return
	}
	slog.Error(message, "error", mtcrypto.Scrub(err.Error()))
}
