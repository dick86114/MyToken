package api

import (
	"errors"
	"fmt"
	"io"
	"log/slog"
	"mime"
	"net/http"
	"strconv"
	"strings"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/transfer"
)

// handleBackupImport accepts either a raw JSON body or multipart form-data
// (field "file"). Query: dryRun=true|false, mode=merge|overwrite.
func (s *Server) handleBackupImport(w http.ResponseWriter, r *http.Request) {
	dryRun := false
	if raw := strings.TrimSpace(r.URL.Query().Get("dryRun")); raw != "" {
		parsed, err := strconv.ParseBool(raw)
		if err != nil {
			writeAPIError(w, http.StatusBadRequest, "invalid_request", "dryRun must be true or false")
			return
		}
		dryRun = parsed
	}
	mode := strings.TrimSpace(r.URL.Query().Get("mode"))
	if mode == "" {
		mode = "merge"
	}

	data, err := readBackupUpload(w, r)
	if err != nil {
		var sizeErr *http.MaxBytesError
		if errors.As(err, &sizeErr) {
			writeAPIError(w, http.StatusRequestEntityTooLarge, "backup_too_large", "backup exceeds 10 MiB")
			return
		}
		writeAPIError(w, http.StatusBadRequest, "invalid_upload", "could not read uploaded backup")
		return
	}

	parsed, err := s.transfer.Parse(data)
	if err != nil {
		s.writeTransferError(w, err)
		return
	}
	workspaceID := workspaceIDFromContext(r.Context())
	preview, err := s.transfer.Import(r.Context(), workspaceID, parsed, transfer.ImportOptions{DryRun: dryRun, Mode: mode})
	if err != nil {
		s.writeTransferError(w, err)
		return
	}
	if !dryRun && s.scheduler != nil {
		ids := make([]string, 0, len(preview.Added)+len(preview.Updated))
		for _, item := range preview.Added {
			if item.Enabled {
				ids = append(ids, item.ID)
			}
		}
		for _, item := range preview.Updated {
			if item.Enabled {
				ids = append(ids, item.ID)
			}
		}
		if len(ids) > 0 {
			s.scheduler.EnqueueImmediate(r.Context(), workspaceID, ids...)
		}
	}
	writeJSON(w, http.StatusOK, preview)
}

func (s *Server) handleBackupExport(w http.ResponseWriter, r *http.Request) {
	mode := strings.TrimSpace(r.URL.Query().Get("mode"))
	if mode == "" {
		mode = "full"
	}
	data, err := s.transfer.Export(r.Context(), workspaceIDFromContext(r.Context()), mode)
	if err != nil {
		s.writeTransferError(w, err)
		return
	}
	filename := fmt.Sprintf("mytoken-backup-%s-%s.json", mode, time.Now().UTC().Format("20060102-150405"))
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=%q", filename))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

func readBackupUpload(w http.ResponseWriter, r *http.Request) ([]byte, error) {
	// Uploads may legitimately be large and slow, so this path explicitly gets
	// a longer read deadline than the default JSON body budget.
	clearDeadline := armBodyReadDeadline(w, backupUploadReadTimeout)
	defer clearDeadline()
	r.Body = http.MaxBytesReader(w, r.Body, maxJSONBody)
	contentType := r.Header.Get("Content-Type")
	if mediaType, _, err := mime.ParseMediaType(contentType); err == nil && mediaType == "multipart/form-data" {
		if err := r.ParseMultipartForm(maxJSONBody); err != nil {
			return nil, err
		}
		file, _, err := r.FormFile("file")
		if err != nil {
			return nil, fmt.Errorf("multipart field \"file\" is required")
		}
		defer file.Close()
		return io.ReadAll(io.LimitReader(file, maxJSONBody+1))
	}
	return io.ReadAll(r.Body)
}

func (s *Server) writeTransferError(w http.ResponseWriter, err error) {
	var importErr *transfer.ImportError
	if errors.As(err, &importErr) {
		writeAPIError(w, http.StatusBadRequest, importErr.Code, importErr.Message)
		return
	}
	slog.Error("backup operation failed", "error", mtcrypto.Scrub(err.Error()))
	writeAPIError(w, http.StatusInternalServerError, "internal_error", "backup operation failed")
}
