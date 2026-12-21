package api

import (
	"context"
	"encoding/json"
	"log/slog"
	"strings"

	mtcrypto "github.com/mytoken/server/internal/crypto"
)

type mcpResource struct {
	URI         string `json:"uri"`
	Name        string `json:"name"`
	Title       string `json:"title,omitempty"`
	Description string `json:"description"`
	MimeType    string `json:"mimeType"`
}

func mcpResources() []mcpResource {
	return []mcpResource{
		{
			URI:         "mytoken://summary",
			Name:        "summary",
			Title:       "MyToken usage summary",
			Description: "Full cached quota, balance, health, routing order and KPI snapshot (no secrets).",
			MimeType:    "application/json",
		},
		{
			URI:         "mytoken://alerts/active",
			Name:        "active-alerts",
			Title:       "Active alerts",
			Description: "Active unrecovered alerts from alert history together with unhealthy enabled account snapshots.",
			MimeType:    "application/json",
		},
	}
}

type mcpResourceContent struct {
	URI      string `json:"uri"`
	MimeType string `json:"mimeType"`
	Text     string `json:"text"`
}

func (s *Server) handleMCPResourceRead(ctx context.Context, principal *TokenPrincipal, raw json.RawMessage) (any, *mcpError) {
	var params struct {
		URI string `json:"uri"`
	}
	if err := json.Unmarshal(raw, &params); err != nil || strings.TrimSpace(params.URI) == "" {
		return nil, &mcpError{Code: rpcInvalidParams, Message: "params.uri is required"}
	}
	var value any
	switch strings.TrimSpace(params.URI) {
	case "mytoken://summary":
		summary, err := s.mcpSummaryOutput(ctx, principal, "", "")
		if err != nil {
			slog.Error("mcp summary resource failed", "error", mtcrypto.Scrub(err.Error()))
			return nil, &mcpError{Code: rpcInternalError, Message: "could not read cached summary"}
		}
		value = struct {
			*mcpSummaryOutput
			Settings SummarySettings `json:"settings"`
		}{
			mcpSummaryOutput: summary,
			Settings:         s.currentSettings(ctx, principal.WorkspaceID),
		}
	case "mytoken://alerts/active":
		alerts, err := s.mcpAlerts(ctx, principal, "active", 50)
		if err != nil {
			slog.Error("mcp alerts resource failed", "error", mtcrypto.Scrub(err.Error()))
			return nil, &mcpError{Code: rpcInternalError, Message: "could not read cached alerts"}
		}
		value = alerts
	default:
		return nil, &mcpError{Code: rpcInvalidParams, Message: "unknown resource: " + params.URI}
	}
	encoded, err := json.Marshal(value)
	if err != nil {
		return nil, &mcpError{Code: rpcInternalError, Message: "could not encode resource"}
	}
	s.recordCacheHitSource(ctx, "mcp")
	return map[string]any{
		"contents": []mcpResourceContent{{
			URI:      strings.TrimSpace(params.URI),
			MimeType: "application/json",
			Text:     string(encoded),
		}},
	}, nil
}
