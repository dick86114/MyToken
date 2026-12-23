package api

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/transfer"
)

type transferPullRequest struct {
	URI         string `json:"uri"`
	ConfirmCode string `json:"confirmCode"`
}

// handleTransferPull implements the two-phase LAN pull:
//
//	{"uri": "mytoken-transfer://v1?..."}                       -> preview + code
//	{"uri": "mytoken-transfer://v1?...", "confirmCode":"..."}  -> import result
//
// The first call performs the single-use TCP handshake with the Mac and keeps
// the decrypted package in memory; the second call imports it.
func (s *Server) handleTransferPull(w http.ResponseWriter, r *http.Request) {
	var request transferPullRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	uri := strings.TrimSpace(request.URI)
	if uri == "" {
		writeAPIError(w, http.StatusBadRequest, transfer.LANErrorInvalidURI, "uri is required")
		return
	}
	workspaceID := workspaceIDFromContext(r.Context())
	if strings.TrimSpace(request.ConfirmCode) == "" {
		ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
		defer cancel()
		preview, err := s.lanReceiver.Pull(ctx, workspaceID, uri)
		if err != nil {
			s.writeLANTransferError(w, err)
			return
		}
		writeJSON(w, http.StatusOK, preview)
		return
	}
	result, err := s.lanReceiver.Confirm(r.Context(), workspaceID, uri, strings.TrimSpace(request.ConfirmCode))
	if err != nil {
		s.writeLANTransferError(w, err)
		return
	}
	if s.scheduler != nil && len(result.ImportedIDs) > 0 {
		s.scheduler.EnqueueImmediate(r.Context(), workspaceID, result.ImportedIDs...)
	}
	writeJSON(w, http.StatusOK, result)
}

func (s *Server) writeLANTransferError(w http.ResponseWriter, err error) {
	var lanErr *transfer.LANError
	if errors.As(err, &lanErr) {
		status := http.StatusBadRequest
		switch lanErr.Code {
		case transfer.LANErrorExpired:
			status = http.StatusGone
		case transfer.LANErrorUnreachable, transfer.LANErrorHandshakeRejected:
			status = http.StatusBadGateway
		case transfer.LANErrorTimeout:
			status = http.StatusGatewayTimeout
		case transfer.LANErrorRateLimited:
			status = http.StatusTooManyRequests
			w.Header().Set("Retry-After", "60")
		case transfer.LANErrorCodeMismatch:
			status = http.StatusConflict
		case transfer.LANErrorDecryptFailed, transfer.LANErrorInvalidPayload:
			status = http.StatusUnprocessableEntity
		}
		writeAPIError(w, status, lanErr.Code, lanErr.Message)
		return
	}
	slog.Error("LAN transfer pull failed", "error", mtcrypto.Scrub(err.Error()))
	writeAPIError(w, http.StatusInternalServerError, "internal_error", "transfer pull failed")
}
