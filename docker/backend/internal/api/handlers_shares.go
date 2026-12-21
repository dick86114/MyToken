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
	"github.com/mytoken/server/internal/transfer"
)

// ShareDTO never contains the token hash or the one-time plaintext.
type ShareDTO struct {
	ID            string   `json:"id"`
	Theme         string   `json:"theme"`
	Mode          string   `json:"mode"`
	HideBalance   bool     `json:"hideBalance"`
	CredentialIDs []string `json:"credentialIds"`
	ExpiresAt     *int64   `json:"expiresAt"`
	CreatedAt     int64    `json:"createdAt"`
}

type createShareRequest struct {
	Theme         string   `json:"theme"`
	Mode          string   `json:"mode"`
	HideBalance   bool     `json:"hideBalance"`
	CredentialIDs []string `json:"credentialIds"`
	ExpiresAt     *int64   `json:"expiresAt"`
	ExpiresInDays *int     `json:"expiresInDays"`
}

type updateShareRequest struct {
	Theme         *string   `json:"theme"`
	Mode          *string   `json:"mode"`
	HideBalance   *bool     `json:"hideBalance"`
	CredentialIDs *[]string `json:"credentialIds"`
	ExpiresAt     *int64    `json:"expiresAt"`
	ExpiresInDays *int      `json:"expiresInDays"`
}

type createShareResponse struct {
	Share ShareDTO `json:"share"`
	Token string   `json:"token"`
	Path  string   `json:"path"`
}

func shareDTO(link storage.ShareLink) ShareDTO {
	credentialIDs := append([]string{}, link.Config.CredentialIDs...)
	sort.Strings(credentialIDs)
	return ShareDTO{
		ID:            link.ID,
		Theme:         link.Config.Theme,
		Mode:          link.Config.Mode,
		HideBalance:   link.Config.HideBalance,
		CredentialIDs: credentialIDs,
		ExpiresAt:     link.ExpiresAt,
		CreatedAt:     link.CreatedAt,
	}
}

func (s *Server) handleListShares(w http.ResponseWriter, r *http.Request) {
	links, err := s.store.ListShareLinks(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("list share links failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list share links")
		return
	}
	dtos := make([]ShareDTO, 0, len(links))
	for _, link := range links {
		dtos = append(dtos, shareDTO(link))
	}
	writeJSON(w, http.StatusOK, map[string]any{"shares": dtos})
}

func (s *Server) handleCreateShare(w http.ResponseWriter, r *http.Request) {
	var request createShareRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	config, expiresAt, message := s.validateShareConfig(r, request.Theme, request.Mode, request.HideBalance,
		request.CredentialIDs, request.ExpiresAt, request.ExpiresInDays)
	if message != "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_share", message)
		return
	}

	plaintext, hash, err := generateShareToken()
	if err != nil {
		slog.Error("generate share token failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not generate share link")
		return
	}
	now := s.now()
	workspaceID := workspaceIDFromContext(r.Context())
	link := storage.ShareLink{
		ID:          uuid.NewString(),
		WorkspaceID: workspaceID,
		TokenHash:   hash,
		Config:      config,
		ExpiresAt:   expiresAt,
		CreatedAt:   now.Unix(),
	}
	if err := s.store.CreateShareLink(r.Context(), workspaceID, &link); err != nil {
		slog.Error("create share link failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not create share link")
		return
	}
	writeJSON(w, http.StatusCreated, createShareResponse{
		Share: shareDTO(link),
		Token: plaintext,
		Path:  "/share/" + plaintext,
	})
}

func (s *Server) handleUpdateShare(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "id")
	links, err := s.store.ListShareLinks(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("load share link failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load share link")
		return
	}
	var existing *storage.ShareLink
	for index := range links {
		if links[index].ID == id {
			existing = &links[index]
			break
		}
	}
	if existing == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "share link not found")
		return
	}

	var request updateShareRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	theme := existing.Config.Theme
	if request.Theme != nil {
		theme = *request.Theme
	}
	theme, message := s.normalizeShareTheme(r, theme)
	if message != "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_share", message)
		return
	}
	mode := existing.Config.Mode
	if request.Mode != nil {
		mode = *request.Mode
	}
	mode, message = normalizeShareMode(mode)
	if message != "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_share", message)
		return
	}
	hideBalance := existing.Config.HideBalance
	if request.HideBalance != nil {
		hideBalance = *request.HideBalance
	}
	credentialIDs := existing.Config.CredentialIDs
	if request.CredentialIDs != nil {
		credentialIDs = *request.CredentialIDs
	}
	credentialIDs, message = s.normalizeShareCredentials(r, credentialIDs)
	if message != "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_share", message)
		return
	}
	expiresAt := existing.ExpiresAt
	if request.ExpiresAt != nil || request.ExpiresInDays != nil {
		expiresAt, message = s.normalizeShareExpiry(request.ExpiresAt, request.ExpiresInDays)
		if message != "" {
			writeAPIError(w, http.StatusBadRequest, "invalid_share", message)
			return
		}
	}
	config := storage.ShareConfig{
		Theme:         theme,
		Mode:          mode,
		HideBalance:   hideBalance,
		CredentialIDs: credentialIDs,
	}
	found, err := s.store.UpdateShareLink(r.Context(), workspaceIDFromContext(r.Context()), id, config, expiresAt)
	if err != nil {
		slog.Error("update share link failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update share link")
		return
	}
	if !found {
		writeAPIError(w, http.StatusNotFound, "not_found", "share link not found")
		return
	}
	existing.Config = config
	existing.ExpiresAt = expiresAt
	writeJSON(w, http.StatusOK, map[string]any{"share": shareDTO(*existing)})
}

func (s *Server) handleRevokeShare(w http.ResponseWriter, r *http.Request) {
	found, err := s.store.DeleteShareLink(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if err != nil {
		slog.Error("revoke share link failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not revoke share link")
		return
	}
	if !found {
		writeAPIError(w, http.StatusNotFound, "not_found", "share link not found")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// validateShareConfig normalizes theme/mode/credential selection and expiry. An
// empty message means valid. Expiry is optional; nil means the link never
// expires.
func (s *Server) validateShareConfig(
	r *http.Request,
	theme, mode string,
	hideBalance bool,
	credentialIDs []string,
	expiresAt *int64,
	expiresInDays *int,
) (storage.ShareConfig, *int64, string) {
	theme, message := s.normalizeShareTheme(r, theme)
	if message != "" {
		return storage.ShareConfig{}, nil, message
	}
	mode, message = normalizeShareMode(mode)
	if message != "" {
		return storage.ShareConfig{}, nil, message
	}
	ids, message := s.normalizeShareCredentials(r, credentialIDs)
	if message != "" {
		return storage.ShareConfig{}, nil, message
	}
	expires, message := s.normalizeShareExpiry(expiresAt, expiresInDays)
	if message != "" {
		return storage.ShareConfig{}, nil, message
	}
	return storage.ShareConfig{
		Theme:         theme,
		Mode:          mode,
		HideBalance:   hideBalance,
		CredentialIDs: ids,
	}, expires, ""
}

func (s *Server) normalizeShareTheme(r *http.Request, theme string) (string, string) {
	settings := s.currentSettings(r.Context(), workspaceIDFromContext(r.Context()))
	theme = strings.TrimSpace(theme)
	if theme == "" {
		theme = settings.Theme
	}
	if !containsString(transfer.ValidThemes, theme) {
		return "", "unknown theme"
	}
	return theme, ""
}

func normalizeShareMode(mode string) (string, string) {
	mode = strings.TrimSpace(mode)
	if mode == "" {
		return "auto", ""
	}
	normalized := normalizeEmbedMode(mode)
	if normalized == "" {
		return "", "mode must be light, dark or auto"
	}
	return normalized, ""
}

func (s *Server) normalizeShareCredentials(r *http.Request, credentialIDs []string) ([]string, string) {
	ids := make([]string, 0, len(credentialIDs))
	seen := make(map[string]bool, len(credentialIDs))
	for _, id := range credentialIDs {
		id = strings.TrimSpace(id)
		if id == "" || seen[id] {
			continue
		}
		if _, err := s.store.GetCredential(r.Context(), workspaceIDFromContext(r.Context()), id); err != nil {
			if errors.Is(err, model.ErrCredentialNotFound) {
				return nil, "credentialIds contains an unknown account"
			}
			return nil, "could not validate selected accounts"
		}
		seen[id] = true
		ids = append(ids, id)
	}
	sort.Strings(ids)
	return ids, ""
}

func (s *Server) normalizeShareExpiry(expiresAt *int64, expiresInDays *int) (*int64, string) {
	now := s.now()
	switch {
	case expiresAt != nil:
		if *expiresAt <= now.Unix() {
			return nil, "expiresAt must be in the future"
		}
		value := *expiresAt
		return &value, ""
	case expiresInDays != nil:
		if *expiresInDays <= 0 || *expiresInDays > 3650 {
			return nil, "expiresInDays must be between 1 and 3650"
		}
		value := now.Add(time.Duration(*expiresInDays) * 24 * time.Hour).Unix()
		return &value, ""
	default:
		return nil, ""
	}
}

// generateShareToken returns the one-time plaintext, its hash and stores
// nothing else. The `ms_` prefix makes a leaked share token distinguishable
// from an API token during log review.
func generateShareToken() (plaintext, hash string, err error) {
	buffer := make([]byte, 32)
	if _, err := rand.Read(buffer); err != nil {
		return "", "", err
	}
	plaintext = "ms_" + base64.RawURLEncoding.EncodeToString(buffer)
	return plaintext, mtcrypto.TokenHash(plaintext), nil
}
