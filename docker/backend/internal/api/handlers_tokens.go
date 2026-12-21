package api

import (
	"crypto/rand"
	"encoding/base64"
	"errors"
	"log/slog"
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// Token scopes. A token may carry any subset; each guarded route requires one.
const (
	ScopeRead    = "read"
	ScopeMCP     = "mcp"
	ScopeEmbed   = "embed"
	ScopeMetrics = "metrics"
	ScopeRefresh = "refresh"
)

// ValidTokenScopes is the closed scope vocabulary accepted by POST /api/v1/tokens.
var ValidTokenScopes = []string{ScopeRead, ScopeMCP, ScopeEmbed, ScopeMetrics, ScopeRefresh}

func isTokenScope(value string) bool {
	for _, scope := range ValidTokenScopes {
		if scope == value {
			return true
		}
	}
	return false
}

// TokenDTO omits the hash and the one-time plaintext.
type TokenDTO struct {
	ID                   string   `json:"id"`
	Name                 string   `json:"name"`
	Prefix               string   `json:"prefix"`
	Scopes               []string `json:"scopes"`
	AllowedCredentialIDs []string `json:"allowedCredentialIds"`
	LastUsedAt           *int64   `json:"lastUsedAt"`
	ExpiresAt            *int64   `json:"expiresAt"`
	Revoked              bool     `json:"revoked"`
	CreatedAt            int64    `json:"createdAt"`
}

type createTokenResponse struct {
	Token     TokenDTO `json:"token"`
	Plaintext string   `json:"plaintext"`
}

type createTokenRequest struct {
	Name                 string   `json:"name"`
	Scopes               []string `json:"scopes"`
	ExpiresAt            *int64   `json:"expiresAt"`
	ExpiresInDays        *int     `json:"expiresInDays"`
	AllowedCredentialIDs []string `json:"allowedCredentialIds"`
}

func tokenDTO(token storage.APIToken) TokenDTO {
	scopes := append([]string{}, token.Scopes...)
	allowed := append([]string{}, token.AllowedCredentialIDs...)
	sort.Strings(scopes)
	sort.Strings(allowed)
	return TokenDTO{
		ID:                   token.ID,
		Name:                 token.Name,
		Prefix:               token.TokenPrefix,
		Scopes:               scopes,
		AllowedCredentialIDs: allowed,
		LastUsedAt:           token.LastUsedAt,
		ExpiresAt:            token.ExpiresAt,
		Revoked:              token.Revoked,
		CreatedAt:            token.CreatedAt,
	}
}

func (s *Server) handleListTokens(w http.ResponseWriter, r *http.Request) {
	tokens, err := s.store.ListAPITokens(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("list api tokens failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list tokens")
		return
	}
	dtos := make([]TokenDTO, 0, len(tokens))
	for _, token := range tokens {
		dtos = append(dtos, tokenDTO(token))
	}
	writeJSON(w, http.StatusOK, map[string]any{"tokens": dtos})
}

func (s *Server) handleCreateToken(w http.ResponseWriter, r *http.Request) {
	var request createTokenRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	name := strings.TrimSpace(request.Name)
	if name == "" || len(name) > 100 {
		writeAPIError(w, http.StatusBadRequest, "invalid_token", "name is required and must be at most 100 characters")
		return
	}

	scopes := make([]string, 0, len(request.Scopes))
	seen := make(map[string]bool, len(request.Scopes))
	for _, scope := range request.Scopes {
		scope = strings.TrimSpace(scope)
		if !isTokenScope(scope) {
			writeAPIError(w, http.StatusBadRequest, "invalid_token", "unsupported scope: "+scope)
			return
		}
		if seen[scope] {
			continue
		}
		seen[scope] = true
		scopes = append(scopes, scope)
	}
	if len(scopes) == 0 {
		writeAPIError(w, http.StatusBadRequest, "invalid_token", "at least one scope is required")
		return
	}
	sort.Strings(scopes)

	now := s.now()
	var expiresAt *int64
	switch {
	case request.ExpiresAt != nil:
		if *request.ExpiresAt <= now.Unix() {
			writeAPIError(w, http.StatusBadRequest, "invalid_token", "expiresAt must be in the future")
			return
		}
		value := *request.ExpiresAt
		expiresAt = &value
	case request.ExpiresInDays != nil:
		if *request.ExpiresInDays <= 0 || *request.ExpiresInDays > 3650 {
			writeAPIError(w, http.StatusBadRequest, "invalid_token", "expiresInDays must be between 1 and 3650")
			return
		}
		value := now.Add(time.Duration(*request.ExpiresInDays) * 24 * time.Hour).Unix()
		expiresAt = &value
	}

	allowedIDs := make([]string, 0, len(request.AllowedCredentialIDs))
	allowedSeen := make(map[string]bool, len(request.AllowedCredentialIDs))
	for _, id := range request.AllowedCredentialIDs {
		id = strings.TrimSpace(id)
		if id == "" || allowedSeen[id] {
			continue
		}
		if _, err := s.store.GetCredential(r.Context(), workspaceIDFromContext(r.Context()), id); err != nil {
			if errors.Is(err, model.ErrCredentialNotFound) {
				writeAPIError(w, http.StatusBadRequest, "invalid_token", "allowedCredentialIds contains an unknown account")
				return
			}
			slog.Error("token account lookup failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not validate allowed accounts")
			return
		}
		allowedSeen[id] = true
		allowedIDs = append(allowedIDs, id)
	}
	sort.Strings(allowedIDs)

	plaintext, prefix, hash, err := generateAPIToken()
	if err != nil {
		slog.Error("generate api token failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not generate token")
		return
	}
	workspaceID := workspaceIDFromContext(r.Context())
	record := storage.APIToken{
		ID:                   uuid.NewString(),
		WorkspaceID:          workspaceID,
		Name:                 name,
		TokenPrefix:          prefix,
		TokenHash:            hash,
		Scopes:               scopes,
		AllowedCredentialIDs: allowedIDs,
		ExpiresAt:            expiresAt,
		CreatedAt:            now.Unix(),
	}
	if err := s.store.CreateAPIToken(r.Context(), workspaceID, &record); err != nil {
		slog.Error("create api token failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not create token")
		return
	}
	writeJSON(w, http.StatusCreated, createTokenResponse{
		Token:     tokenDTO(record),
		Plaintext: plaintext,
	})
}

// handleDeleteToken removes a token. A revoked token is deleted outright; an
// active token is revoked so the existing DELETE contract stays non-destructive.
// ?permanent=true deletes any token, active or revoked.
func (s *Server) handleDeleteToken(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "id")
	permanentParam := strings.TrimSpace(r.URL.Query().Get("permanent"))
	switch {
	case permanentParam == "" || strings.EqualFold(permanentParam, "false") || permanentParam == "0":
		deleted, err := s.store.DeleteRevokedAPIToken(r.Context(), workspaceIDFromContext(r.Context()), id)
		if err != nil && !errors.Is(err, storage.ErrAPITokenActive) {
			slog.Error("delete revoked api token failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not delete token")
			return
		}
		if errors.Is(err, storage.ErrAPITokenActive) {
			found, revokeErr := s.store.RevokeAPIToken(r.Context(), workspaceIDFromContext(r.Context()), id)
			if revokeErr != nil {
				slog.Error("revoke api token failed", "error", mtcrypto.Scrub(revokeErr.Error()))
				writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not revoke token")
				return
			}
			if !found {
				writeAPIError(w, http.StatusNotFound, "not_found", "token not found")
				return
			}
		} else if !deleted {
			writeAPIError(w, http.StatusNotFound, "not_found", "token not found")
			return
		}
		w.WriteHeader(http.StatusNoContent)
	case strings.EqualFold(permanentParam, "true") || permanentParam == "1":
		deleted, err := s.store.DeleteAPIToken(r.Context(), workspaceIDFromContext(r.Context()), id)
		if err != nil {
			slog.Error("permanently delete api token failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not delete token")
			return
		}
		if !deleted {
			writeAPIError(w, http.StatusNotFound, "not_found", "token not found")
			return
		}
		w.WriteHeader(http.StatusNoContent)
	default:
		writeAPIError(w, http.StatusBadRequest, "invalid_query", "permanent must be true or false")
	}
}

func (s *Server) handleClearRevokedTokens(w http.ResponseWriter, r *http.Request) {
	deleted, err := s.store.DeleteAllRevokedAPITokens(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("clear revoked api tokens failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not delete revoked tokens")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"deleted": deleted})
}

// generateAPIToken returns the one-time plaintext, its display prefix and the
// SHA-256 hash that is persisted. The plaintext never reaches the database.
func generateAPIToken() (plaintext, prefix, hash string, err error) {
	buffer := make([]byte, 32)
	if _, err := rand.Read(buffer); err != nil {
		return "", "", "", err
	}
	plaintext = "mt_" + base64.RawURLEncoding.EncodeToString(buffer)
	prefix = plaintext[:11]
	return plaintext, prefix, mtcrypto.TokenHash(plaintext), nil
}
