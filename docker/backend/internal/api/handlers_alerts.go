package api

import (
	"errors"
	"log/slog"
	"net/http"
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/mytoken/server/internal/alerts"
	mtcrypto "github.com/mytoken/server/internal/crypto"
)

type alertChannelRequest struct {
	Type    string         `json:"type"`
	Name    string         `json:"name"`
	Enabled *bool          `json:"enabled"`
	Config  map[string]any `json:"config"`
}

type alertRuleRequest struct {
	CredentialID *string            `json:"credentialId"`
	RuleType     string             `json:"ruleType"`
	Threshold    *alerts.Threshold  `json:"threshold"`
	CooldownSec  *int               `json:"cooldownSec"`
	QuietHours   *alerts.QuietHours `json:"quietHours"`
	Enabled      *bool              `json:"enabled"`
}

func (s *Server) handleListAlertChannels(w http.ResponseWriter, r *http.Request) {
	channels, err := s.alerts.ListChannels(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("list alert channels failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list alert channels")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"channels": channels})
}

func (s *Server) handleGetAlertChannel(w http.ResponseWriter, r *http.Request) {
	channel, err := s.alerts.GetChannel(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"))
	if errors.Is(err, alerts.ErrNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "alert channel not found")
		return
	}
	if err != nil {
		slog.Error("get alert channel failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load alert channel")
		return
	}
	writeJSON(w, http.StatusOK, channel)
}

func (s *Server) handleCreateAlertChannel(w http.ResponseWriter, r *http.Request) {
	var request alertChannelRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	channel, err := s.alerts.CreateChannel(r.Context(), workspaceIDFromContext(r.Context()), alerts.ChannelInput{
		Type:    request.Type,
		Name:    request.Name,
		Enabled: request.Enabled,
		Config:  request.Config,
	})
	if err != nil {
		s.writeAlertError(w, err, "could not create alert channel")
		return
	}
	writeJSON(w, http.StatusCreated, channel)
}

func (s *Server) handleUpdateAlertChannel(w http.ResponseWriter, r *http.Request) {
	var request alertChannelRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	channel, err := s.alerts.UpdateChannel(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"), alerts.ChannelInput{
		Type:    request.Type,
		Name:    request.Name,
		Enabled: request.Enabled,
		Config:  request.Config,
	})
	if err != nil {
		s.writeAlertError(w, err, "could not update alert channel")
		return
	}
	writeJSON(w, http.StatusOK, channel)
}

func (s *Server) handleDeleteAlertChannel(w http.ResponseWriter, r *http.Request) {
	if err := s.alerts.DeleteChannel(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id")); err != nil {
		s.writeAlertError(w, err, "could not delete alert channel")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleTestAlertChannel(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "id")
	if err := s.alerts.TestChannel(r.Context(), workspaceIDFromContext(r.Context()), id); err != nil {
		if errors.Is(err, alerts.ErrNotFound) {
			writeAPIError(w, http.StatusNotFound, "not_found", "alert channel not found")
			return
		}
		if alerts.IsValidationError(err) {
			writeAPIError(w, http.StatusBadRequest, "invalid_channel", err.Error())
			return
		}
		if errors.Is(err, alerts.ErrDeliveryRateLimited) {
			w.Header().Set("Retry-After", "60")
			writeAPIError(w, http.StatusTooManyRequests, "rate_limited", "too many alert deliveries; try again later")
			return
		}
		slog.Warn("alert channel test failed", "channelId", id, "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusBadGateway, "delivery_failed", mtcrypto.Scrub(err.Error()))
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"sent": true, "channelId": id})
}

func (s *Server) handleListAlertRules(w http.ResponseWriter, r *http.Request) {
	rules, err := s.alerts.ListRules(r.Context(), workspaceIDFromContext(r.Context()))
	if err != nil {
		slog.Error("list alert rules failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list alert rules")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"rules": rules})
}

func (s *Server) handleCreateAlertRule(w http.ResponseWriter, r *http.Request) {
	var request alertRuleRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	rule, err := s.alerts.CreateRule(r.Context(), workspaceIDFromContext(r.Context()), alerts.RuleInput{
		CredentialID: request.CredentialID,
		Type:         request.RuleType,
		Threshold:    request.Threshold,
		CooldownSec:  request.CooldownSec,
		QuietHours:   request.QuietHours,
		Enabled:      request.Enabled,
	})
	if err != nil {
		s.writeAlertError(w, err, "could not create alert rule")
		return
	}
	writeJSON(w, http.StatusCreated, rule)
}

func (s *Server) handleUpdateAlertRule(w http.ResponseWriter, r *http.Request) {
	var request alertRuleRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	rule, err := s.alerts.UpdateRule(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id"), alerts.RuleInput{
		CredentialID: request.CredentialID,
		Type:         request.RuleType,
		Threshold:    request.Threshold,
		CooldownSec:  request.CooldownSec,
		QuietHours:   request.QuietHours,
		Enabled:      request.Enabled,
	})
	if err != nil {
		s.writeAlertError(w, err, "could not update alert rule")
		return
	}
	writeJSON(w, http.StatusOK, rule)
}

func (s *Server) handleDeleteAlertRule(w http.ResponseWriter, r *http.Request) {
	if err := s.alerts.DeleteRule(r.Context(), workspaceIDFromContext(r.Context()), chi.URLParam(r, "id")); err != nil {
		s.writeAlertError(w, err, "could not delete alert rule")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleAlertHistory(w http.ResponseWriter, r *http.Request) {
	limit := 200
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		parsed, err := strconv.Atoi(raw)
		if err != nil || parsed <= 0 {
			writeAPIError(w, http.StatusBadRequest, "invalid_limit", "limit must be a positive integer")
			return
		}
		limit = parsed
	}
	history, err := s.alerts.History(r.Context(), workspaceIDFromContext(r.Context()), limit)
	if err != nil {
		slog.Error("list alert history failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list alert history")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"alerts": history, "history": history})
}

func (s *Server) writeAlertError(w http.ResponseWriter, err error, fallback string) {
	switch {
	case errors.Is(err, alerts.ErrNotFound):
		writeAPIError(w, http.StatusNotFound, "not_found", "alert resource not found")
	case alerts.IsLimitError(err):
		writeAPIError(w, http.StatusConflict, "alert_limit_reached", err.Error())
	case errors.Is(err, alerts.ErrDeliveryRateLimited):
		w.Header().Set("Retry-After", "60")
		writeAPIError(w, http.StatusTooManyRequests, "rate_limited", "too many alert deliveries; try again later")
	case alerts.IsValidationError(err):
		writeAPIError(w, http.StatusBadRequest, "invalid_alert", err.Error())
	default:
		slog.Error(fallback, "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", fallback)
	}
}
