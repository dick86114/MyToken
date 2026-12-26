package api

import (
	"log/slog"
	"net/http"
	"slices"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
)

// updateSettingsRequest is a partial update; an omitted field keeps the stored
// value. Keys mirror the summary settings block so the web settings page can
// PUT back exactly what it rendered.
type updateSettingsRequest struct {
	Theme              *string `json:"theme"`
	Appearance         *string `json:"appearance"`
	Density            *string `json:"density"`
	BackgroundMaterial *string `json:"backgroundMaterial"`
}

// normalizeDensity maps the macOS-only "minimal" density onto the Docker web
// vocabulary. Backups/imports may still carry minimal, and legacy rows may
// store it, but the web UI only renders compact/full.
func normalizeDensity(value string) string {
	if value == "minimal" {
		return "compact"
	}
	return value
}

func (s *Server) handleGetSettings(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.currentSettings(r.Context(), workspaceIDFromContext(r.Context())))
}

func (s *Server) handleUpdateSettings(w http.ResponseWriter, r *http.Request) {
	var request updateSettingsRequest
	if err := decodeJSON(w, r, &request); err != nil {
		if isEOF(err) {
			writeAPIError(w, http.StatusBadRequest, "invalid_settings", "request body is required")
			return
		}
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "could not decode settings")
		return
	}
	if request.Theme != nil && !slices.Contains(transfer.ValidThemes, *request.Theme) {
		writeAPIError(w, http.StatusBadRequest, "invalid_settings", "unknown theme")
		return
	}
	if request.Appearance != nil && !slices.Contains(transfer.ValidAppearances, *request.Appearance) {
		writeAPIError(w, http.StatusBadRequest, "invalid_settings", "unknown appearance")
		return
	}
	if request.Density != nil && !slices.Contains(transfer.ValidDensities, *request.Density) {
		writeAPIError(w, http.StatusBadRequest, "invalid_settings", "unknown density")
		return
	}
	if request.BackgroundMaterial != nil && !slices.Contains(transfer.ValidBackgroundMaterials, *request.BackgroundMaterial) {
		writeAPIError(w, http.StatusBadRequest, "invalid_settings", "unknown backgroundMaterial")
		return
	}

	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	err := s.store.WithTx(ctx, func(tx *storage.Tx) error {
		if request.Theme != nil {
			if err := tx.SetWorkspaceJSON(ctx, workspaceID, transfer.SettingUITheme, *request.Theme); err != nil {
				return err
			}
		}
		if request.Appearance != nil {
			if err := tx.SetWorkspaceJSON(ctx, workspaceID, transfer.SettingUIAppearance, *request.Appearance); err != nil {
				return err
			}
		}
		if request.Density != nil {
			if err := tx.SetWorkspaceJSON(ctx, workspaceID, transfer.SettingUIDensity, normalizeDensity(*request.Density)); err != nil {
				return err
			}
		}
		if request.BackgroundMaterial != nil {
			if err := tx.SetWorkspaceJSON(ctx, workspaceID, transfer.SettingUIBackgroundMaterial, *request.BackgroundMaterial); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		slog.Error("save ui settings failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not save settings")
		return
	}
	writeJSON(w, http.StatusOK, s.currentSettings(ctx, workspaceID))
}
