package api

import (
	"errors"
	"log/slog"
	"net/http"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/llmconfig"
)

type llmSettingsRequest struct {
	Enabled  bool   `json:"enabled"`
	Provider string `json:"provider"`
	BaseURL  string `json:"baseUrl"`
	Model    string `json:"model"`
	// APIKey is optional. Omitted or empty keeps the stored key; it is never
	// echoed back by any response.
	APIKey *string `json:"apiKey"`
	// CacheTTLMinutes is the analysis refresh interval: 5/10/30/60, or 0 for
	// manual. Omitted preserves the stored value (default 10).
	CacheTTLMinutes *int `json:"cacheTtlMinutes"`
}

func (r llmSettingsRequest) input() llmconfig.Input {
	key := ""
	if r.APIKey != nil {
		key = *r.APIKey
	}
	return llmconfig.Input{
		Enabled:         r.Enabled,
		Provider:        r.Provider,
		BaseURL:         r.BaseURL,
		Model:           r.Model,
		APIKey:          key,
		CacheTTLMinutes: r.CacheTTLMinutes,
	}
}

func (s *Server) requireLLMConfig(w http.ResponseWriter) bool {
	if s.llmConfig == nil {
		writeAPIError(w, http.StatusServiceUnavailable, "llm_settings_unavailable", "LLM settings are not available on this build")
		return false
	}
	return true
}

// handleGetLLMSettings serves GET /api/v1/settings/llm. Only a masked key is
// ever returned; Source reports whether the effective values come from the
// database, the environment fallback, or nowhere.
func (s *Server) handleGetLLMSettings(w http.ResponseWriter, r *http.Request) {
	if !s.requireLLMConfig(w) {
		return
	}
	view, err := s.llmConfig.View(r.Context())
	if err != nil {
		slog.Error("read LLM settings failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read LLM settings")
		return
	}
	writeJSON(w, http.StatusOK, view)
}

// handlePutLLMSettings serves PUT /api/v1/settings/llm. A blank apiKey keeps
// the stored key; saving clears the insights and selection advice caches so the
// next request uses the new provider immediately.
func (s *Server) handlePutLLMSettings(w http.ResponseWriter, r *http.Request) {
	if !s.requireLLMConfig(w) {
		return
	}
	var request llmSettingsRequest
	if err := decodeJSON(w, r, &request); err != nil {
		if isEOF(err) {
			writeAPIError(w, http.StatusBadRequest, "invalid_llm_settings", "request body is required")
			return
		}
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "could not decode LLM settings")
		return
	}

	view, err := s.llmConfig.Save(r.Context(), request.input())
	if err != nil {
		writeLLMSettingsError(w, "save LLM settings failed", err)
		return
	}
	if s.insights != nil {
		s.insights.ClearCache()
	}
	if s.selectionCache != nil {
		s.selectionCache.clear()
	}
	writeJSON(w, http.StatusOK, view)
}

// handleTestLLMSettings serves POST /api/v1/settings/llm/test. It performs one
// minimal model call with the submitted values (falling back to the stored key
// when apiKey is blank) and never persists anything.
func (s *Server) handleTestLLMSettings(w http.ResponseWriter, r *http.Request) {
	if !s.requireLLMConfig(w) {
		return
	}
	var request llmSettingsRequest
	if err := decodeJSON(w, r, &request); err != nil {
		if isEOF(err) {
			writeAPIError(w, http.StatusBadRequest, "invalid_llm_settings", "request body is required")
			return
		}
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "could not decode LLM settings")
		return
	}

	result, err := s.llmConfig.Test(r.Context(), request.input())
	if err != nil {
		writeLLMSettingsError(w, "test LLM connection failed", err)
		return
	}
	writeJSON(w, http.StatusOK, result)
}

// handleListLLMModels serves POST /api/v1/settings/llm/models. It lists the
// models visible to the submitted key (falling back to the stored key, then the
// environment key) and never persists anything. Provider failures return HTTP
// 200 with ok=false, mirroring the test-connection endpoint.
func (s *Server) handleListLLMModels(w http.ResponseWriter, r *http.Request) {
	if !s.requireLLMConfig(w) {
		return
	}
	var request llmSettingsRequest
	if err := decodeJSON(w, r, &request); err != nil {
		if isEOF(err) {
			writeAPIError(w, http.StatusBadRequest, "invalid_llm_settings", "request body is required")
			return
		}
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "could not decode LLM settings")
		return
	}

	result, err := s.llmConfig.Models(r.Context(), request.input())
	if err != nil {
		var validation llmconfig.ValidationError
		if errors.As(err, &validation) {
			writeAPIError(w, http.StatusBadRequest, "invalid_llm_settings", validation.Error())
			return
		}
		slog.Error("list LLM models failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list LLM models")
		return
	}
	if !result.OK {
		// Provider failures are user-actionable. Log only the already scrubbed
		// message: the key and base URL must never reach a log line.
		slog.Warn("list LLM models failed",
			"provider", request.Provider,
			"code", result.Code,
			"error", mtcrypto.Scrub(result.Message),
		)
	}
	writeJSON(w, http.StatusOK, result)
}

func writeLLMSettingsError(w http.ResponseWriter, logMessage string, err error) {
	var validation llmconfig.ValidationError
	if errors.As(err, &validation) {
		writeAPIError(w, http.StatusBadRequest, "invalid_llm_settings", validation.Error())
		return
	}
	slog.Error(logMessage, "error", mtcrypto.Scrub(err.Error()))
	writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not save LLM settings")
}
