// Package api exposes the REST surface, admin session auth and SSE stream.
package api

import (
	"errors"
	"net/http"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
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
	Static    http.Handler
	StartedAt time.Time
}

// Server holds the dependency set and route handlers.
type Server struct {
	store     *storage.Store
	cipher    *mtcrypto.Cipher
	auth      *Auth
	registry  *model.Registry
	scheduler scheduler.Scheduler
	hub       *scheduler.Hub
	transfer  *transfer.Service
	analytics *analytics.Service
	static    http.Handler
	startedAt time.Time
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
	if deps.Analytics == nil {
		service, err := analytics.New(analytics.Options{Store: deps.Store})
		if err != nil {
			return nil, err
		}
		deps.Analytics = service
	}
	return &Server{
		store:     deps.Store,
		cipher:    deps.Cipher,
		auth:      deps.Auth,
		registry:  deps.Registry,
		scheduler: deps.Scheduler,
		hub:       deps.Hub,
		transfer:  deps.Transfer,
		analytics: deps.Analytics,
		static:    deps.Static,
		startedAt: deps.StartedAt,
	}, nil
}

// Router builds the chi router.
func (s *Server) Router() http.Handler {
	router := chi.NewRouter()
	router.Use(middleware.Recoverer)

	router.Get("/healthz", s.handleHealthz)

	router.Route("/api/auth", func(router chi.Router) {
		router.Get("/session", s.handleSession)
		router.Post("/setup", s.handleSetup)
		router.Post("/login", s.handleLogin)
		router.Post("/logout", s.handleLogout)
	})

	router.Route("/api/v1", func(router chi.Router) {
		router.Group(func(router chi.Router) {
			router.Use(s.requireRead)
			router.Get("/summary", s.handleSummary)
			router.Get("/accounts", s.handleAccounts)
			router.Get("/accounts/{id}", s.handleAccount)
			router.Get("/trends", s.handleTrends)
			router.Get("/trends/export.csv", s.handleTrendsExportCSV)
			router.Get("/events", s.handleEvents)
		})
		router.Group(func(router chi.Router) {
			router.Use(s.requireRefresh)
			router.Post("/refresh", s.handleRefresh)
		})
		router.Group(func(router chi.Router) {
			router.Use(s.requireAdmin)
			router.Get("/credentials", s.handleListCredentials)
			router.Post("/credentials", s.handleCreateCredential)
			router.Get("/credentials/{id}", s.handleGetCredential)
			router.Put("/credentials/{id}", s.handleUpdateCredential)
			router.Delete("/credentials/{id}", s.handleDeleteCredential)
			router.Post("/credentials/{id}/test", s.handleTestCredential)
			router.Get("/settings", s.handleGetSettings)
			router.Put("/settings", s.handleUpdateSettings)
			router.Post("/backup/import", s.handleBackupImport)
			router.Get("/backup/export", s.handleBackupExport)
		})
	})

	router.NotFound(s.handleStatic)
	router.MethodNotAllowed(func(w http.ResponseWriter, r *http.Request) {
		writeAPIError(w, http.StatusMethodNotAllowed, "method_not_allowed", "method not allowed")
	})
	return router
}

func (s *Server) requireAdmin(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if s.auth.SessionFromRequest(r) {
			next.ServeHTTP(w, r)
			return
		}
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "admin session required")
	})
}

func (s *Server) requireRead(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if s.auth.SessionFromRequest(r) {
			next.ServeHTTP(w, r)
			return
		}
		token := bearerToken(r)
		if token == "" && r.URL.Path == "/api/v1/events" {
			// EventSource cannot set headers; the SSE endpoint accepts ?token=.
			token = r.URL.Query().Get("token")
		}
		if token != "" && s.auth.ValidateAPIToken(r.Context(), token, "read") {
			next.ServeHTTP(w, r)
			return
		}
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login or read token required")
	})
}

func (s *Server) requireRefresh(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if s.auth.SessionFromRequest(r) {
			next.ServeHTTP(w, r)
			return
		}
		token := bearerToken(r)
		if token != "" && s.auth.ValidateAPIToken(r.Context(), token, "refresh") {
			next.ServeHTTP(w, r)
			return
		}
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login or refresh token required")
	})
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
