package api

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
)

type credentialCreateRequest struct {
	Name               string            `json:"name"`
	ProviderID         string            `json:"providerId"`
	CredentialKind     string            `json:"credentialKind"`
	Secret             string            `json:"secret"`
	Metadata           map[string]string `json:"metadata"`
	SortOrder          *int              `json:"sortOrder"`
	Enabled            *bool             `json:"enabled"`
	RefreshIntervalSec *int              `json:"refreshIntervalSec"`
}

type credentialUpdateRequest struct {
	Name               *string            `json:"name"`
	ProviderID         *string            `json:"providerId"`
	CredentialKind     *string            `json:"credentialKind"`
	Secret             *string            `json:"secret"`
	Metadata           *map[string]string `json:"metadata"`
	SortOrder          *int               `json:"sortOrder"`
	Enabled            *bool              `json:"enabled"`
	RefreshIntervalSec *int               `json:"refreshIntervalSec"`
}

func (s *Server) handleListCredentials(w http.ResponseWriter, r *http.Request) {
	credentials, err := s.store.ListCredentials(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("list credentials failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list credentials")
		return
	}
	items := make([]CredentialDTO, 0, len(credentials))
	for _, credential := range credentials {
		items = append(items, credentialDTO(credential))
	}
	writeJSON(w, http.StatusOK, map[string]any{"credentials": items})
}

func (s *Server) handleGetCredential(w http.ResponseWriter, r *http.Request) {
	credential, err := s.store.GetCredential(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if errors.Is(err, model.ErrCredentialNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "credential not found")
		return
	}
	if err != nil {
		slog.Error("get credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load credential")
		return
	}
	writeJSON(w, http.StatusOK, credentialDTO(*credential))
}

func (s *Server) handleCreateCredential(w http.ResponseWriter, r *http.Request) {
	var request credentialCreateRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	metadata := request.Metadata
	if metadata == nil {
		metadata = map[string]string{}
	}
	kind := strings.TrimSpace(request.CredentialKind)
	providerID := strings.TrimSpace(request.ProviderID)
	refreshInterval := transfer.DefaultRefreshInterval(providerID)
	if request.RefreshIntervalSec != nil {
		refreshInterval = *request.RefreshIntervalSec
	}
	if err := validateCredentialInput(request.Name, providerID, kind, request.Secret, metadata, refreshInterval, true); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_credential", err.Error())
		return
	}
	existing, err := s.store.ListCredentials(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load credentials")
		return
	}
	sortOrder := len(existing)
	if request.SortOrder != nil {
		sortOrder = *request.SortOrder
	}
	enabled := true
	if request.Enabled != nil {
		enabled = *request.Enabled
	}
	encrypted, err := s.cipher.EncryptString(request.Secret)
	if err != nil {
		slog.Error("encrypt credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not store credential")
		return
	}
	now := time.Now().Unix()
	credential := model.Credential{
		ID:                 uuid.NewString(),
		Name:               strings.TrimSpace(request.Name),
		ProviderID:         providerID,
		CredentialKind:     kind,
		EncryptedSecret:    encrypted,
		SecretMasked:       mtcrypto.MaskSecret(request.Secret),
		Metadata:           metadata,
		SortOrder:          sortOrder,
		Enabled:            enabled,
		RefreshIntervalSec: refreshInterval,
		CreatedAt:          now,
		UpdatedAt:          now,
	}
	if err := s.store.CreateCredential(r.Context(), workspaceIDFromContext(r.Context()), &credential); err != nil {
		slog.Error("create credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not create credential")
		return
	}
	if credential.Enabled {
		s.scheduler.EnqueueImmediate(r.Context(), workspaceIDFromContext(r.Context()), credential.ID)
	}
	writeJSON(w, http.StatusCreated, credentialDTO(credential))
}

type reorderCredentialsRequest struct {
	IDs []string `json:"ids"`
}

func (s *Server) handleReorderCredentials(w http.ResponseWriter, r *http.Request) {
	var request reorderCredentialsRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	if len(request.IDs) == 0 {
		writeAPIError(w, http.StatusBadRequest, "invalid_reorder", "ids must contain every existing credential ID")
		return
	}
	cleaned := make([]string, len(request.IDs))
	for i, id := range request.IDs {
		cleaned[i] = strings.TrimSpace(id)
	}
	reordered, err := s.store.ReorderCredentials(r.Context(), workspaceIDFromContext(r.Context()), cleaned, s.now().Unix())
	if errors.Is(err, storage.ErrInvalidReorder) {
		writeAPIError(w, http.StatusBadRequest, "invalid_reorder", "ids must be a complete permutation of existing credential IDs")
		return
	}
	if err != nil {
		slog.Error("reorder credentials failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not reorder credentials")
		return
	}
	items := make([]CredentialDTO, 0, len(reordered))
	for _, credential := range reordered {
		items = append(items, credentialDTO(credential))
	}
	writeJSON(w, http.StatusOK, map[string]any{"credentials": items})
}

func (s *Server) handleUpdateCredential(w http.ResponseWriter, r *http.Request) {
	credential, err := s.store.GetCredential(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if errors.Is(err, model.ErrCredentialNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "credential not found")
		return
	}
	if err != nil {
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load credential")
		return
	}
	var request credentialUpdateRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}

	currentSecret, err := s.cipher.DecryptString(credential.EncryptedSecret)
	if err != nil {
		slog.Error("decrypt credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "credential_error", "could not read stored credential")
		return
	}
	effectiveSecret := currentSecret
	secretChanged := false
	wasEnabled := credential.Enabled
	metadataChanged := request.Metadata != nil
	providerOrKindChanged := false
	if request.Secret != nil && strings.TrimSpace(*request.Secret) != "" {
		effectiveSecret = *request.Secret
		secretChanged = true
	}
	if request.Name != nil {
		credential.Name = strings.TrimSpace(*request.Name)
	}
	if request.ProviderID != nil {
		nextProvider := strings.TrimSpace(*request.ProviderID)
		if nextProvider != credential.ProviderID {
			providerOrKindChanged = true
		}
		credential.ProviderID = nextProvider
	}
	if request.CredentialKind != nil {
		nextKind := strings.TrimSpace(*request.CredentialKind)
		if nextKind != credential.CredentialKind {
			providerOrKindChanged = true
		}
		credential.CredentialKind = nextKind
	}
	if request.Metadata != nil {
		credential.Metadata = *request.Metadata
	}
	if credential.Metadata == nil {
		credential.Metadata = map[string]string{}
	}
	if request.SortOrder != nil {
		credential.SortOrder = *request.SortOrder
	}
	if request.Enabled != nil {
		credential.Enabled = *request.Enabled
	}
	if request.RefreshIntervalSec != nil {
		credential.RefreshIntervalSec = *request.RefreshIntervalSec
	}
	if err := validateCredentialInput(credential.Name, credential.ProviderID, credential.CredentialKind, effectiveSecret, credential.Metadata, credential.RefreshIntervalSec, true); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_credential", err.Error())
		return
	}
	if secretChanged {
		encrypted, err := s.cipher.EncryptString(effectiveSecret)
		if err != nil {
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not store credential")
			return
		}
		credential.EncryptedSecret = encrypted
		credential.SecretMasked = mtcrypto.MaskSecret(effectiveSecret)
		credential.AutoPaused = false
		credential.PauseReason = ""
		credential.CooldownUntil = nil
		credential.ConsecutiveRateLimits = 0
	}
	credential.UpdatedAt = time.Now().Unix()
	if err := s.store.UpdateCredential(r.Context(), workspaceIDFromContext(r.Context()), credential); err != nil {
		slog.Error("update credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update credential")
		return
	}
	if credential.Enabled && (!wasEnabled || secretChanged || metadataChanged || providerOrKindChanged) {
		s.scheduler.EnqueueImmediate(r.Context(), workspaceIDFromContext(r.Context()), credential.ID)
	}
	writeJSON(w, http.StatusOK, credentialDTO(*credential))
}

func (s *Server) handleDeleteCredential(w http.ResponseWriter, r *http.Request) {
	err := s.store.DeleteCredential(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if errors.Is(err, model.ErrCredentialNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "credential not found")
		return
	}
	if err != nil {
		slog.Error("delete credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not delete credential")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

// handleTestCredential calls the registry adapter, or returns an explicit
// not_configured result when Phase B has not registered that provider yet.
func (s *Server) handleTestCredential(w http.ResponseWriter, r *http.Request) {
	credential, err := s.store.GetCredential(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if errors.Is(err, model.ErrCredentialNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "credential not found")
		return
	}
	if err != nil {
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load credential")
		return
	}
	secret, err := s.cipher.DecryptString(credential.EncryptedSecret)
	if err != nil {
		slog.Error("decrypt credential failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "credential_error", "could not read stored credential")
		return
	}
	provider, configured := s.registry.Get(credential.ProviderID)
	if !configured {
		writeJSON(w, http.StatusOK, map[string]any{
			"status":     "not_configured",
			"providerId": credential.ProviderID,
			"message":    "provider adapter is not configured yet",
		})
		return
	}

	// CommandCode /subscriptions gets 30s; keep the endpoint above that so the
	// adapter's own timeout wins.
	ctx, cancel := context.WithTimeout(r.Context(), 35*time.Second)
	defer cancel()
	started := time.Now()
	snapshot, fetchErr := provider.Fetch(ctx, *credential, secret)
	duration := time.Since(started).Milliseconds()
	audit := storage.SyncAuditLog{
		CredentialID: credential.ID,
		TriggerType:  "validate",
		DurationMS:   duration,
		CreatedAt:    time.Now().Unix(),
	}

	if fetchErr == nil {
		snapshot.CredentialID = credential.ID
		snapshot.Normalize()
		if snapshot.FetchedAt == 0 {
			snapshot.FetchedAt = time.Now().Unix()
		}
		if snapshot.HealthStatus == "" {
			snapshot.HealthStatus = model.HealthNormal
		}
		if err := s.store.UpsertLatestSnapshot(r.Context(), workspaceIDFromContext(r.Context()), snapshot); err != nil {
			slog.Error("store test snapshot failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not store snapshot")
			return
		}
		if err := s.store.InsertUsageSamples(r.Context(), workspaceIDFromContext(r.Context()), credential.ID, snapshot.Metrics, snapshot.FetchedAt); err != nil {
			slog.Warn("store test usage samples failed", "error", mtcrypto.Scrub(err.Error()))
		}
		// A successful manual verification is the documented recovery path for
		// the 401/403 circuit breaker and any stale 429 backoff.
		now := time.Now().Unix()
		if err := s.store.SetCredentialPaused(r.Context(), workspaceIDFromContext(r.Context()), credential.ID, false, "", now); err != nil {
			slog.Warn("clear credential pause failed", "error", mtcrypto.Scrub(err.Error()))
		}
		if err := s.store.ClearCredentialCooldown(r.Context(), workspaceIDFromContext(r.Context()), credential.ID, now); err != nil {
			slog.Warn("clear credential backoff failed", "error", mtcrypto.Scrub(err.Error()))
		}
		audit.Status = "ok"
		s.appendAudit(r.Context(), workspaceIDFromContext(r.Context()), audit)
		s.hub.PublishSnapshotUpdated(workspaceIDFromContext(r.Context()), snapshot)
		writeJSON(w, http.StatusOK, map[string]any{"status": "ok", "snapshot": snapshot})
		return
	}

	kind, _ := model.KindOf(fetchErr)
	status := "error"
	message := mtcrypto.Scrub(fetchErr.Error())
	response := map[string]any{"status": status, "message": message}
	var providerErr *model.ProviderError
	if errors.As(fetchErr, &providerErr) {
		if providerErr.StatusCode > 0 {
			code := providerErr.StatusCode
			audit.HTTPStatus = &code
		}
		if providerErr.RetryAfter > 0 {
			response["retryAfterSeconds"] = int(math.Ceil(providerErr.RetryAfter.Seconds()))
		}
	}
	switch kind {
	case model.ErrorUnauthorized:
		status = "unauthorized"
		audit.Status = "unauthorized"
		if err := s.store.SetCredentialPaused(r.Context(), workspaceIDFromContext(r.Context()), credential.ID, true, "credential test returned unauthorized", time.Now().Unix()); err != nil {
			slog.Warn("pause credential failed", "error", mtcrypto.Scrub(err.Error()))
		}
	case model.ErrorRateLimited:
		status = "rate_limited"
		audit.Status = "rate_limited"
	case model.ErrorProviderUnavailable:
		status = "provider_unavailable"
		audit.Status = "error"
	default:
		audit.Status = "error"
	}
	response["status"] = status
	s.appendAudit(r.Context(), workspaceIDFromContext(r.Context()), audit)
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) appendAudit(ctx context.Context, workspaceID string, entry storage.SyncAuditLog) {
	if _, err := s.store.AppendSyncAudit(ctx, workspaceID, entry); err != nil {
		slog.Warn("append sync audit failed", "error", mtcrypto.Scrub(err.Error()))
	}
}

func validateCredentialInput(name, providerID, kind, secret string, metadata map[string]string, refreshIntervalSec int, requireSecret bool) error {
	trimmedName := strings.TrimSpace(name)
	if trimmedName == "" {
		return errors.New("name must not be empty")
	}
	if strings.HasPrefix(strings.ToLower(trimmedName), "plan-") {
		return errors.New("name must not start with plan-")
	}
	if !model.IsSupportedProviderID(providerID) {
		return fmt.Errorf("providerId %q is not supported", providerID)
	}
	if !model.IsSupportedCredentialKind(kind) {
		return fmt.Errorf("credentialKind %q is not supported", kind)
	}
	if requireSecret && strings.TrimSpace(secret) == "" {
		return errors.New("secret is required")
	}
	if secret != "" && providerID == "routin" {
		if !strings.HasPrefix(secret, "plan-") || len(secret)-len("plan-") < 4 {
			return errors.New("routin secret must start with plan- and contain at least 4 more characters")
		}
	}
	if refreshIntervalSec < 60 || refreshIntervalSec > 86400 {
		return errors.New("refreshIntervalSec must be between 60 and 86400")
	}
	for key := range metadata {
		if !slices.Contains(transfer.MetadataAllowlist, key) {
			return fmt.Errorf("metadata.%s is not allowed", key)
		}
	}
	if err := transfer.ValidateProviderMetadata(providerID, metadata); err != nil {
		return err
	}
	return nil
}
