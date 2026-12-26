package api

import (
	"context"
	"errors"
	"math"
	"net/http"
	"strconv"
	"strings"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/storage"
)

// revokeIncomingSession revokes the jti of an existing browser session cookie
// before a fresh cookie is issued (login, setup, workspace switch), so stale
// cookies from the same browser cannot be reused after the transition. Other
// devices are unaffected. Revocation failures are logged and never block the
// transition.
func (s *Server) revokeIncomingSession(r *http.Request) {
	cookie, err := r.Cookie(sessionCookieName)
	if err != nil || cookie.Value == "" {
		return
	}
	if revokeErr := s.auth.RevokeSession(r.Context(), cookie.Value); revokeErr != nil && !errors.Is(revokeErr, ErrInvalidSession) {
		slogError("revoke previous session failed", revokeErr)
	}
}

func (s *Server) isSecureCookie(r *http.Request) bool {
	switch s.cookieSecure {
	case "true":
		return true
	case "false":
		return false
	default:
		return r.TLS != nil || strings.EqualFold(strings.TrimSpace(r.Header.Get("X-Forwarded-Proto")), "https")
	}
}

type sessionUser struct {
	ID              string `json:"id"`
	Username        string `json:"username"`
	DisplayName     string `json:"displayName"`
	IsInstanceAdmin bool   `json:"isInstanceAdmin"`
}

type sessionWorkspace struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	Role string `json:"role"`
}

type sessionResponse struct {
	Authenticated bool               `json:"authenticated"`
	NeedsSetup    bool               `json:"needsSetup"`
	Version       string             `json:"version"`
	User          *sessionUser       `json:"user,omitempty"`
	Workspace     *sessionWorkspace  `json:"workspace,omitempty"`
	Workspaces    []sessionWorkspace `json:"workspaces,omitempty"`
}

func sessionUserDTO(user storage.User) *sessionUser {
	return &sessionUser{
		ID:              user.ID,
		Username:        user.Username,
		DisplayName:     user.DisplayName,
		IsInstanceAdmin: user.IsInstanceAdmin,
	}
}

func (s *Server) workspaceList(ctx context.Context, userID string) ([]sessionWorkspace, error) {
	workspaces, err := s.store.ListUserWorkspaces(ctx, userID)
	if err != nil {
		return nil, err
	}
	result := make([]sessionWorkspace, 0, len(workspaces))
	for _, workspace := range workspaces {
		result = append(result, sessionWorkspace{
			ID:   workspace.ID,
			Name: workspace.Name,
			Role: workspace.Role,
		})
	}
	return result, nil
}

func (s *Server) buildSessionResponse(ctx context.Context, session *Session) (sessionResponse, error) {
	workspaces, err := s.workspaceList(ctx, session.User.ID)
	if err != nil {
		return sessionResponse{}, err
	}
	return sessionResponse{
		Authenticated: true,
		NeedsSetup:    false,
		Version:       s.version,
		User:          sessionUserDTO(session.User),
		Workspace: &sessionWorkspace{
			ID:   session.Workspace.ID,
			Name: session.Workspace.Name,
			Role: session.Role,
		},
		Workspaces: workspaces,
	}, nil
}

func (s *Server) writeSessionResponse(w http.ResponseWriter, ctx context.Context, session *Session) {
	response, err := s.buildSessionResponse(ctx, session)
	if err != nil {
		slogError("build session response failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load session")
		return
	}
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) handleSession(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	needsSetup, err := s.auth.NeedsSetup(ctx)
	if err != nil {
		slogError("read setup state failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read session")
		return
	}
	if needsSetup {
		writeJSON(w, http.StatusOK, sessionResponse{Authenticated: false, NeedsSetup: true, Version: s.version})
		return
	}
	session, err := s.auth.SessionFromRequest(ctx, r)
	if err != nil {
		writeJSON(w, http.StatusOK, sessionResponse{Authenticated: false, NeedsSetup: false, Version: s.version})
		return
	}
	response, err := s.buildSessionResponse(ctx, session)
	if err != nil {
		slogError("build session response failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load session")
		return
	}
	writeJSON(w, http.StatusOK, response)
}

type setupRequest struct {
	Username    string `json:"username"`
	Password    string `json:"password"`
	DisplayName string `json:"displayName"`
}

func (s *Server) handleSetup(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	needsSetup, err := s.auth.NeedsSetup(ctx)
	if err != nil {
		slogError("read setup state failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read setup state")
		return
	}
	if !needsSetup {
		writeAPIError(w, http.StatusConflict, "already_initialized", "admin password is already configured")
		return
	}
	var request setupRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"password":"..."}`)
		return
	}
	username := strings.TrimSpace(request.Username)
	if username == "" {
		username = storage.DefaultAdminUsername
	}
	if err := ValidateUsername(username); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_username", err.Error())
		return
	}
	hash, err := s.auth.HashPassword(request.Password)
	if err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_password", err.Error())
		return
	}
	now := s.now().Unix()
	user := storage.User{
		ID:              uuid.NewString(),
		Username:        username,
		DisplayName:     strings.TrimSpace(request.DisplayName),
		PasswordHash:    hash,
		IsInstanceAdmin: true,
		SessionVersion:  1,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	workspace := storage.Workspace{
		ID:          uuid.NewString(),
		Name:        username + " 的空间",
		OwnerUserID: user.ID,
		CreatedAt:   now,
		UpdatedAt:   now,
	}
	if err := s.store.BootstrapFirstAdmin(ctx, &user, &workspace, now); err != nil {
		if errors.Is(err, storage.ErrAlreadyInitialized) {
			writeAPIError(w, http.StatusConflict, "already_initialized", "admin password is already configured")
			return
		}
		slogError("create initial admin failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not initialize instance")
		return
	}
	s.revokeIncomingSession(r)
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r), user.ID, workspace.ID, user.SessionVersion); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	session := &Session{User: user, Workspace: workspace, Role: storage.RoleOwner, SessionVer: user.SessionVersion}
	s.writeSessionResponse(w, ctx, session)
}

type loginRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	needsSetup, err := s.auth.NeedsSetup(ctx)
	if err != nil {
		slogError("read setup state failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read setup state")
		return
	}
	if needsSetup {
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	}
	ip := s.clientIP(r)
	if retryAfter, allowed := s.loginLimiter.allow("login:ip:" + ip); !allowed {
		w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
		writeAPIError(w, http.StatusTooManyRequests, "rate_limited", "too many login attempts; try again later")
		return
	}
	var request loginRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"username":"...","password":"..."}`)
		return
	}
	session, err := s.auth.Login(ctx, request.Username, request.Password, ip)
	var locked *LockedError
	switch {
	case err == nil:
	case errors.As(err, &locked):
		writeLockedError(w, locked)
		return
	case errors.Is(err, ErrNotInitialized):
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	case errors.Is(err, ErrUsernameRequired):
		writeAPIError(w, http.StatusBadRequest, "username_required", "username is required on multi-account installs")
		return
	case errors.Is(err, ErrInvalidCredentials):
		writeAPIError(w, http.StatusUnauthorized, "invalid_credentials", "invalid username or password")
		return
	case errors.Is(err, ErrAccountDisabled):
		writeAPIError(w, http.StatusForbidden, "account_disabled", "account is disabled")
		return
	case errors.Is(err, ErrNoWorkspace):
		writeAPIError(w, http.StatusInternalServerError, "login_failed", "account has no workspace")
		return
	default:
		slogError("login failed", err)
		writeAPIError(w, http.StatusInternalServerError, "login_failed", "login failed")
		return
	}
	s.revokeIncomingSession(r)
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r), session.User.ID, session.Workspace.ID, session.SessionVer); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	s.writeSessionResponse(w, ctx, session)
}

func writeLockedError(w http.ResponseWriter, locked *LockedError) {
	retryAfter := int(math.Ceil(locked.Remaining.Seconds()))
	if retryAfter < 1 {
		retryAfter = 1
	}
	w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
	writeAPIError(w, http.StatusTooManyRequests, "locked", "too many failed login attempts")
}

type switchWorkspaceRequest struct {
	WorkspaceID string `json:"workspaceId"`
}

func (s *Server) handleSwitchWorkspace(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	session, err := s.auth.SessionFromRequest(ctx, r)
	if err != nil {
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login required")
		return
	}
	var request switchWorkspaceRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"workspaceId":"..."}`)
		return
	}
	workspaceID := strings.TrimSpace(request.WorkspaceID)
	if workspaceID == "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "workspaceId is required")
		return
	}
	member, err := s.store.GetWorkspaceMember(ctx, workspaceID, session.User.ID)
	if err != nil {
		slogError("load workspace membership failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not switch workspace")
		return
	}
	if member == nil {
		// Non-members and unknown workspaces are indistinguishable (404).
		writeAPIError(w, http.StatusNotFound, "not_found", "workspace not found")
		return
	}
	workspace, err := s.store.GetWorkspace(ctx, workspaceID)
	if err != nil {
		slogError("load workspace failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not switch workspace")
		return
	}
	if workspace == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "workspace not found")
		return
	}
	s.revokeIncomingSession(r)
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r), session.User.ID, workspace.ID, session.SessionVer); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	next := &Session{User: session.User, Workspace: *workspace, Role: member.Role, SessionVer: session.SessionVer}
	s.writeSessionResponse(w, ctx, next)
}

type changePasswordRequest struct {
	CurrentPassword string `json:"currentPassword"`
	NewPassword     string `json:"newPassword"`
}

// handleChangePassword rotates the signed-in user's password. The current
// password is verified with the same username+IP lockout as login; on success
// session_version+1 invalidates every other session and a fresh cookie keeps
// this browser signed in.
func (s *Server) handleChangePassword(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	session := sessionFromContext(ctx)
	if session == nil {
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login required")
		return
	}
	var request changePasswordRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"currentPassword":"...","newPassword":"..."}`)
		return
	}

	err := s.auth.VerifyPassword(ctx, &session.User, request.CurrentPassword, s.clientIP(r))
	var locked *LockedError
	switch {
	case err == nil:
	case errors.As(err, &locked):
		writeLockedError(w, locked)
		return
	case errors.Is(err, ErrInvalidCredentials):
		writeAPIError(w, http.StatusUnauthorized, "invalid_credentials", "invalid password")
		return
	default:
		slogError("password verification failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "password change failed")
		return
	}

	if err := ValidatePassword(request.NewPassword); err != nil {
		writeAPIError(w, http.StatusBadRequest, "weak_password", err.Error())
		return
	}
	if request.NewPassword == request.CurrentPassword {
		writeAPIError(w, http.StatusBadRequest, "weak_password", "new password must be different from the current password")
		return
	}
	hash, err := s.auth.HashPassword(request.NewPassword)
	if err != nil {
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "password change failed")
		return
	}
	fresh, err := s.store.GetUserByID(ctx, session.User.ID)
	if err != nil {
		slogError("reload user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "password change failed")
		return
	}
	if fresh == nil {
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login required")
		return
	}
	fresh.PasswordHash = hash
	fresh.SessionVersion++
	fresh.UpdatedAt = s.now().Unix()
	if err := s.store.UpdateUser(ctx, fresh); err != nil {
		slogError("update password failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "password change failed")
		return
	}
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r), fresh.ID, session.Workspace.ID, fresh.SessionVersion); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	updated := &Session{User: *fresh, Workspace: session.Workspace, Role: session.Role, SessionVer: fresh.SessionVersion}
	s.writeSessionResponse(w, ctx, updated)
}

// handleLogout revokes only the current session identified by the cookie, then
// clears the cookie. Sessions on other devices remain signed in.
func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	if cookie, err := r.Cookie(sessionCookieName); err == nil && cookie.Value != "" {
		if revokeErr := s.auth.RevokeSession(r.Context(), cookie.Value); revokeErr != nil && !errors.Is(revokeErr, ErrInvalidSession) {
			slogError("revoke session failed", revokeErr)
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not revoke session")
			return
		}
	}
	clearSessionCookie(w, s.isSecureCookie(r))
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}
