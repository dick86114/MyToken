package api

import (
	"fmt"
	"log/slog"
	"net/http"
	"sort"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const diagnosticsRecentLimit = 50

// DiagnosticsExport is the sanitized support bundle served by
// GET /api/v1/diagnostics/export. Secret envelopes, session tokens, plaintext
// API keys and notification channel URLs/passwords are never decrypted or
// included; all error and message strings pass through mtcrypto.Scrub.
type DiagnosticsExport struct {
	GeneratedAt      int64                  `json:"generatedAt"`
	Version          string                 `json:"version"`
	UptimeSeconds    int64                  `json:"uptimeSeconds"`
	Config           DiagnosticsConfig      `json:"config"`
	Database         DiagnosticsDatabase    `json:"database"`
	CacheHitsToday   DiagnosticsCacheHits   `json:"cacheHitsToday"`
	Accounts         []DiagnosticsAccount   `json:"accounts"`
	AlertChannels    []DiagnosticsChannel   `json:"alertChannels"`
	RecentSyncAudits []DiagnosticsSyncAudit `json:"recentSyncAudits"`
	RecentAlerts     []DiagnosticsAlert     `json:"recentAlerts"`
}

// DiagnosticsConfig summarizes non-sensitive runtime flags.
type DiagnosticsConfig struct {
	MetricsEnabled       bool        `json:"metricsEnabled"`
	MetricsPublic        bool        `json:"metricsPublic"`
	AllowPrivateUpstream bool        `json:"allowPrivateUpstream"`
	CookieSecure         string      `json:"cookieSecure"`
	EmbedPolicy          EmbedPolicy `json:"embedPolicy"`
}

// DiagnosticsDatabase reports SQLite schema and journal metadata.
type DiagnosticsDatabase struct {
	SchemaVersion int    `json:"schemaVersion"`
	JournalMode   string `json:"journalMode"`
}

// DiagnosticsCacheHits reports today's local cache-hit summary.
type DiagnosticsCacheHits struct {
	DayStart      int64            `json:"dayStart"`
	Hits          int64            `json:"hits"`
	UpstreamCalls int64            `json:"upstreamCalls"`
	HitRate       float64          `json:"hitRate"`
	BySource      map[string]int64 `json:"bySource"`
}

// DiagnosticsAccount summarizes one credential's sanitized runtime state.
type DiagnosticsAccount struct {
	ID                    string             `json:"id"`
	Name                  string             `json:"name"`
	ProviderID            string             `json:"providerId"`
	CredentialKind        string             `json:"credentialKind"`
	SecretMasked          string             `json:"secretMasked"`
	Enabled               bool               `json:"enabled"`
	AutoPaused            bool               `json:"autoPaused"`
	PauseReason           string             `json:"pauseReason"`
	CooldownUntil         *int64             `json:"cooldownUntil"`
	ConsecutiveRateLimits int                `json:"consecutiveRateLimits"`
	RefreshIntervalSec    int                `json:"refreshIntervalSeconds"`
	HealthStatus          model.HealthStatus `json:"healthStatus"`
	LastFetchedAt         int64              `json:"lastFetchedAt"`
	LastError             string             `json:"lastError"`
}

// DiagnosticsChannel summarizes an alert channel without secrets.
type DiagnosticsChannel struct {
	ID      string `json:"id"`
	Type    string `json:"type"`
	Name    string `json:"name"`
	Enabled bool   `json:"enabled"`
}

// DiagnosticsSyncAudit mirrors one sync_audit_logs row without secret payload.
type DiagnosticsSyncAudit struct {
	ID           int64  `json:"id"`
	CredentialID string `json:"credentialId"`
	TriggerType  string `json:"triggerType"`
	Status       string `json:"status"`
	HTTPStatus   *int   `json:"httpStatus"`
	DurationMS   int64  `json:"durationMs"`
	CreatedAt    int64  `json:"createdAt"`
}

// DiagnosticsAlert mirrors one sanitized alert_history row.
type DiagnosticsAlert struct {
	ID           int64  `json:"id"`
	RuleID       string `json:"ruleId"`
	CredentialID string `json:"credentialId"`
	MetricID     string `json:"metricId"`
	CycleKey     string `json:"cycleKey"`
	Severity     string `json:"severity"`
	Status       string `json:"status"`
	Message      string `json:"message"`
	FiredAt      int64  `json:"firedAt"`
}

func (s *Server) handleDiagnosticsExport(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	now := s.now()
	nowUnix := now.Unix()
	uptimeSeconds := int64(now.Sub(s.startedAt).Seconds())
	if uptimeSeconds < 0 {
		uptimeSeconds = 0
	}

	journalMode, err := s.store.JournalMode(ctx)
	if err != nil {
		slog.Warn("diagnostics journal mode failed", "error", mtcrypto.Scrub(err.Error()))
		journalMode = "unknown"
	}

	dayStart := utcDayStart(now)
	hits, upstreamCalls, err := s.store.CacheHitStats(ctx, dayStart)
	if err != nil {
		slog.Warn("diagnostics cache hit stats failed", "error", mtcrypto.Scrub(err.Error()))
	}
	bySource, err := s.store.CacheHitTotalsBySource(ctx, dayStart)
	if err != nil {
		slog.Warn("diagnostics cache hits by source failed", "error", mtcrypto.Scrub(err.Error()))
		bySource = map[string]int64{}
	}
	var hitRate float64
	if total := hits + upstreamCalls; total > 0 {
		hitRate = float64(hits) / float64(total)
	}

	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		slog.Error("diagnostics list credentials failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not export diagnostics")
		return
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		slog.Error("diagnostics list snapshots failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not export diagnostics")
		return
	}
	sort.SliceStable(credentials, func(i, j int) bool {
		if credentials[i].SortOrder != credentials[j].SortOrder {
			return credentials[i].SortOrder < credentials[j].SortOrder
		}
		return credentials[i].ID < credentials[j].ID
	})

	accounts := make([]DiagnosticsAccount, 0, len(credentials))
	for _, credential := range credentials {
		health := model.HealthStale
		var fetchedAt int64
		var lastError string
		if snapshot, ok := snapshots[credential.ID]; ok {
			health = snapshot.HealthStatus
			fetchedAt = snapshot.FetchedAt
			lastError = mtcrypto.Scrub(snapshot.LastError)
		}
		if !credential.Enabled {
			health = model.HealthDisabled
		}
		accounts = append(accounts, DiagnosticsAccount{
			ID:                    credential.ID,
			Name:                  mtcrypto.Scrub(credential.Name),
			ProviderID:            credential.ProviderID,
			CredentialKind:        credential.CredentialKind,
			SecretMasked:          mtcrypto.Scrub(credential.SecretMasked),
			Enabled:               credential.Enabled,
			AutoPaused:            credential.AutoPaused,
			PauseReason:           mtcrypto.Scrub(credential.PauseReason),
			CooldownUntil:         credential.CooldownUntil,
			ConsecutiveRateLimits: credential.ConsecutiveRateLimits,
			RefreshIntervalSec:    credential.RefreshIntervalSec,
			HealthStatus:          health,
			LastFetchedAt:         fetchedAt,
			LastError:             lastError,
		})
	}

	channels, err := s.store.ListAlertChannels(ctx, workspaceID)
	if err != nil {
		slog.Warn("diagnostics list alert channels failed", "error", mtcrypto.Scrub(err.Error()))
	}
	channelSummaries := make([]DiagnosticsChannel, 0, len(channels))
	for _, channel := range channels {
		channelSummaries = append(channelSummaries, DiagnosticsChannel{
			ID:      channel.ID,
			Type:    channel.Type,
			Name:    mtcrypto.Scrub(channel.Name),
			Enabled: channel.Enabled,
		})
	}

	audits, err := s.store.ListSyncAuditLogs(ctx, workspaceID, "", diagnosticsRecentLimit)
	if err != nil {
		slog.Warn("diagnostics list sync audits failed", "error", mtcrypto.Scrub(err.Error()))
	}
	auditDTOs := make([]DiagnosticsSyncAudit, 0, len(audits))
	for _, audit := range audits {
		auditDTOs = append(auditDTOs, DiagnosticsSyncAudit{
			ID:           audit.ID,
			CredentialID: audit.CredentialID,
			TriggerType:  audit.TriggerType,
			Status:       audit.Status,
			HTTPStatus:   audit.HTTPStatus,
			DurationMS:   audit.DurationMS,
			CreatedAt:    audit.CreatedAt,
		})
	}

	alertRows, err := s.store.ListAlertHistory(ctx, workspaceID, diagnosticsRecentLimit)
	if err != nil {
		slog.Warn("diagnostics list alert history failed", "error", mtcrypto.Scrub(err.Error()))
	}
	alertDTOs := make([]DiagnosticsAlert, 0, len(alertRows))
	for _, row := range alertRows {
		alertDTOs = append(alertDTOs, DiagnosticsAlert{
			ID:           row.ID,
			RuleID:       row.RuleID,
			CredentialID: row.CredentialID,
			MetricID:     row.MetricID,
			CycleKey:     row.CycleKey,
			Severity:     row.Severity,
			Status:       row.Status,
			Message:      mtcrypto.Scrub(row.Message),
			FiredAt:      row.FiredAt,
		})
	}

	bundle := DiagnosticsExport{
		GeneratedAt:   nowUnix,
		Version:       s.version,
		UptimeSeconds: uptimeSeconds,
		Config: DiagnosticsConfig{
			MetricsEnabled:       s.metricsEnabled,
			MetricsPublic:        s.metricsPublic,
			AllowPrivateUpstream: s.allowPrivateUpstream,
			CookieSecure:         s.cookieSecure,
			EmbedPolicy:          s.loadEmbedPolicy(ctx, workspaceID),
		},
		Database: DiagnosticsDatabase{
			SchemaVersion: storage.SchemaVersion,
			JournalMode:   journalMode,
		},
		CacheHitsToday: DiagnosticsCacheHits{
			DayStart:      dayStart,
			Hits:          hits,
			UpstreamCalls: upstreamCalls,
			HitRate:       hitRate,
			BySource:      bySource,
		},
		Accounts:         accounts,
		AlertChannels:    channelSummaries,
		RecentSyncAudits: auditDTOs,
		RecentAlerts:     alertDTOs,
	}

	filename := fmt.Sprintf("mytoken-diagnostics-%s.json", now.UTC().Format("20060102-150405"))
	w.Header().Set("Content-Disposition", fmt.Sprintf("attachment; filename=%q", filename))
	writeJSON(w, http.StatusOK, bundle)
}
