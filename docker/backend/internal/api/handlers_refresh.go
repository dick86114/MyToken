package api

import (
	"errors"
	"log/slog"
	"net/http"
	"strings"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
)

type refreshRequest struct {
	CredentialID string `json:"credentialId"`
	AccountID    string `json:"accountId"`
}

// handleRefresh is the only manual trigger. The scheduler enforces the 30s
// cooldown and, in Phase 1, never contacts an upstream provider.
func (s *Server) handleRefresh(w http.ResponseWriter, r *http.Request) {
	var request refreshRequest
	if err := decodeJSON(w, r, &request); err != nil && !isEOF(err) {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	credentialID := strings.TrimSpace(request.CredentialID)
	if credentialID == "" {
		credentialID = strings.TrimSpace(request.AccountID)
	}
	principal := tokenPrincipalFrom(r.Context())
	workspaceID := workspaceIDFromContext(r.Context())
	if credentialID != "" {
		if _, err := s.store.GetCredential(r.Context(), workspaceID, credentialID); err != nil {
			if errors.Is(err, model.ErrCredentialNotFound) {
				// Unknown accounts and accounts in other workspaces both 404.
				writeAPIError(w, http.StatusNotFound, "not_found", "account not found")
				return
			}
			slog.Error("refresh lookup failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account")
			return
		}
	}
	if principal.Restricted() {
		if credentialID == "" {
			writeAPIError(w, http.StatusForbidden, "account_forbidden", "this token must refresh a specific allowed account")
			return
		}
		if !principal.AllowsCredential(credentialID) {
			writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to refresh this account")
			return
		}
	}
	result := s.scheduler.TriggerRefresh(r.Context(), scheduler.RefreshRequest{
		WorkspaceID:  workspaceID,
		CredentialID: credentialID,
		TriggerType:  "manual",
	})
	writeJSON(w, http.StatusOK, result)
}
