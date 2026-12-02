package api

import (
	"errors"
	"math"
	"net/http"
	"strconv"
	"strings"
)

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

type sessionResponse struct {
	Authenticated bool   `json:"authenticated"`
	NeedsSetup    bool   `json:"needsSetup"`
	Version       string `json:"version"`
}

func (s *Server) handleSession(w http.ResponseWriter, r *http.Request) {
	if !s.auth.HasPassword() {
		writeJSON(w, http.StatusOK, sessionResponse{Authenticated: false, NeedsSetup: true, Version: s.version})
		return
	}
	writeJSON(w, http.StatusOK, sessionResponse{
		Authenticated: s.auth.SessionFromRequest(r),
		NeedsSetup:    false,
		Version:       s.version,
	})
}

type passwordRequest struct {
	Password string `json:"password"`
}

func (s *Server) handleSetup(w http.ResponseWriter, r *http.Request) {
	if s.auth.HasPassword() {
		writeAPIError(w, http.StatusConflict, "already_initialized", "admin password is already configured")
		return
	}
	var request passwordRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body must be {\"password\":\"...\"}")
		return
	}
	if err := s.auth.SetPassword(r.Context(), request.Password); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_password", err.Error())
		return
	}
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r)); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	writeJSON(w, http.StatusOK, sessionResponse{Authenticated: true, NeedsSetup: false, Version: s.version})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	if !s.auth.HasPassword() {
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	}
	var request passwordRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body must be {\"password\":\"...\"}")
		return
	}
	err := s.auth.Login(request.Password)
	var locked *LockedError
	switch {
	case err == nil:
	case errors.As(err, &locked):
		retryAfter := int(math.Ceil(locked.Remaining.Seconds()))
		if retryAfter < 1 {
			retryAfter = 1
		}
		w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
		writeAPIError(w, http.StatusTooManyRequests, "locked", "too many failed login attempts")
		return
	case errors.Is(err, ErrPasswordNotConfigured):
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	case errors.Is(err, ErrInvalidPassword):
		writeAPIError(w, http.StatusUnauthorized, "invalid_credentials", "invalid password")
		return
	default:
		writeAPIError(w, http.StatusInternalServerError, "login_failed", "login failed")
		return
	}
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r)); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	writeJSON(w, http.StatusOK, sessionResponse{Authenticated: true, NeedsSetup: false, Version: s.version})
}

type changePasswordRequest struct {
	CurrentPassword string `json:"currentPassword"`
	NewPassword     string `json:"newPassword"`
}

// handleChangePassword rotates the admin password for a signed-in session.
// The current password is verified through Login, so the brute-force lockout
// applies; on success every previously issued session cookie is invalidated
// and a fresh one is returned to keep this session signed in.
func (s *Server) handleChangePassword(w http.ResponseWriter, r *http.Request) {
	if !s.auth.HasPassword() {
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	}
	var request changePasswordRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"currentPassword":"...","newPassword":"..."}`)
		return
	}

	err := s.auth.Login(request.CurrentPassword)
	var locked *LockedError
	switch {
	case err == nil:
	case errors.As(err, &locked):
		retryAfter := int(math.Ceil(locked.Remaining.Seconds()))
		if retryAfter < 1 {
			retryAfter = 1
		}
		w.Header().Set("Retry-After", strconv.Itoa(retryAfter))
		writeAPIError(w, http.StatusTooManyRequests, "locked", "too many failed login attempts")
		return
	case errors.Is(err, ErrPasswordNotConfigured):
		writeAPIError(w, http.StatusConflict, "setup_required", "admin password has not been initialized")
		return
	case errors.Is(err, ErrInvalidPassword):
		writeAPIError(w, http.StatusUnauthorized, "invalid_credentials", "invalid password")
		return
	default:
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
	if err := s.auth.SetPassword(r.Context(), request.NewPassword); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "password change failed")
		return
	}
	if err := setSessionCookie(w, s.auth, s.isSecureCookie(r)); err != nil {
		writeAPIError(w, http.StatusInternalServerError, "session_error", "could not create session")
		return
	}
	writeJSON(w, http.StatusOK, sessionResponse{Authenticated: true, NeedsSetup: false, Version: s.version})
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	clearSessionCookie(w, s.isSecureCookie(r))
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}
