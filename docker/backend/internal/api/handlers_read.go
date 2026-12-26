package api

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"slices"
	"sort"
	"strconv"
	"time"

	"github.com/go-chi/chi/v5"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/transfer"
)

func (s *Server) handleHealthz(w http.ResponseWriter, r *http.Request) {
	response := HealthResponse{
		Status:    "ok",
		DB:        "wal",
		UptimeSec: int64(time.Since(s.startedAt).Seconds()),
	}
	if response.UptimeSec < 0 {
		response.UptimeSec = 0
	}
	mode, err := s.store.JournalMode(r.Context())
	if err != nil {
		response.Status = "degraded"
		response.DB = "unavailable"
		writeJSON(w, http.StatusServiceUnavailable, response)
		return
	}
	response.DB = mode
	writeJSON(w, http.StatusOK, response)
}

func (s *Server) handleSummary(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	s.recordCacheHit(ctx)
	summary, err := s.buildSummaryFor(ctx, workspaceIDFromContext(ctx), tokenPrincipalFrom(ctx))
	if err != nil {
		slog.Error("build summary failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached summary")
		return
	}
	writeJSON(w, http.StatusOK, summary)
}

func (s *Server) handleAccounts(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	s.recordCacheHit(ctx)
	summary, err := s.buildSummaryFor(ctx, workspaceIDFromContext(ctx), tokenPrincipalFrom(ctx))
	if err != nil {
		slog.Error("build accounts failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached accounts")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"accounts": summary.Accounts})
}

func (s *Server) handleAccount(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	s.recordCacheHit(ctx)
	workspaceID := workspaceIDFromContext(ctx)
	id := chi.URLParam(r, "id")
	credential, err := s.store.GetCredential(ctx, workspaceID, id)
	if errors.Is(err, model.ErrCredentialNotFound) {
		// Unknown IDs and credentials in other workspaces are indistinguishable (404).
		writeAPIError(w, http.StatusNotFound, "not_found", "account not found")
		return
	}
	if err != nil {
		slog.Error("load account failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account")
		return
	}
	if principal := tokenPrincipalFrom(ctx); !principal.AllowsCredential(id) {
		writeAPIError(w, http.StatusForbidden, "account_forbidden", "token is not allowed to read this account")
		return
	}
	snapshot, err := s.store.GetLatestSnapshot(ctx, workspaceID, id)
	if err != nil {
		slog.Error("load account snapshot failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account snapshot")
		return
	}
	detail := AccountDetailResponse{
		SummaryAccount: s.buildAccount(*credential, snapshot),
		RecentEvents:   s.buildAccountRecentEvents(ctx, workspaceID, credential.ID),
	}
	if stat, err := s.store.UptimeStats(ctx, workspaceID, credential.ID, s.now().Add(-24*time.Hour).Unix()); err == nil {
		detail.Uptime24h = stat.Ratio()
	} else {
		slog.Warn("load account uptime failed", "error", mtcrypto.Scrub(err.Error()))
	}
	writeJSON(w, http.StatusOK, detail)
}

// buildSummaryFor builds the dashboard for workspaceID and filters it to the
// token's credential allowlist. A nil principal (session) sees every account
// in the workspace.
func (s *Server) buildSummaryFor(ctx context.Context, workspaceID string, principal *TokenPrincipal) (*SummaryResponse, error) {
	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	if principal != nil && principal.Restricted() {
		filtered := credentials[:0]
		for _, credential := range credentials {
			if principal.AllowsCredential(credential.ID) {
				filtered = append(filtered, credential)
			}
		}
		credentials = filtered
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		return nil, err
	}

	summary := &SummaryResponse{
		Version:  s.version,
		Accounts: make([]SummaryAccount, 0, len(credentials)),
		Settings: s.currentSettings(ctx, workspaceID),
	}
	for _, credential := range credentials {
		var snapshot *model.Snapshot
		if cached, ok := snapshots[credential.ID]; ok {
			copied := cached
			snapshot = &copied
		}
		account := s.buildAccount(credential, snapshot)
		summary.Accounts = append(summary.Accounts, account)

		summary.KPIs.Total++
		if account.Enabled {
			summary.KPIs.Enabled++
			switch account.HealthStatus {
			case model.HealthWarning:
				summary.KPIs.Warning++
			case model.HealthCritical:
				summary.KPIs.Critical++
			case model.HealthStale:
				summary.KPIs.Stale++
			}
		}
		if account.FetchedAt > summary.RefreshedAt {
			summary.RefreshedAt = account.FetchedAt
		}
	}
	summary.KPIs.NextRefreshAt = nextRefreshAt(credentials, snapshots)
	restricted := principal != nil && principal.Restricted()
	var allowedIDs []string
	if restricted && len(credentials) > 0 {
		allowedIDs = make([]string, 0, len(credentials))
		for _, credential := range credentials {
			allowedIDs = append(allowedIDs, credential.ID)
		}
	}
	if badge, err := s.store.AlertBadgeSummary(ctx, workspaceID, restricted, allowedIDs, s.now().Add(-24*time.Hour).Unix()); err != nil {
		slog.Warn("read alert badge summary failed", "error", mtcrypto.Scrub(err.Error()))
	} else {
		summary.KPIs.ActiveAlerts = badge.ActiveAlerts
		summary.KPIs.AlertHistoryCount = badge.HistoryCount
		summary.KPIs.LatestAlertID = badge.LatestHistoryID
	}
	if hits, upstreamCalls, err := s.store.CacheHitStats(ctx, utcDayStart(s.now())); err != nil {
		slog.Warn("read cache hit stats failed", "error", mtcrypto.Scrub(err.Error()))
	} else if total := hits + upstreamCalls; total > 0 {
		rate := float64(hits) / float64(total)
		summary.KPIs.CacheHitRate = &rate
	}
	if syncHealth, err := s.store.SyncHealthStatsSince(ctx, workspaceID, s.now().Unix()-86400); err != nil {
		slog.Warn("read 24h sync health stats failed", "error", mtcrypto.Scrub(err.Error()))
	} else {
		summary.KPIs.SyncTotal24h = syncHealth.Total
		summary.KPIs.SyncFailed24h = syncHealth.Failed
		summary.KPIs.SyncSuccessRate24h = syncHealth.SuccessRate()
	}
	return summary, nil
}

// nextRefreshAt returns the earliest scheduled refresh across enabled accounts
// that already have a snapshot. It mirrors the frontend's fallback derivation.
func nextRefreshAt(credentials []model.Credential, snapshots map[string]model.Snapshot) *int64 {
	var next *int64
	for _, credential := range credentials {
		if !credential.Enabled || credential.AutoPaused || credential.RefreshIntervalSec <= 0 {
			continue
		}
		snapshot, ok := snapshots[credential.ID]
		if !ok || snapshot.FetchedAt <= 0 {
			continue
		}
		candidate := snapshot.FetchedAt + int64(credential.RefreshIntervalSec)
		if next == nil || candidate < *next {
			value := candidate
			next = &value
		}
	}
	return next
}

func (s *Server) recordCacheHit(ctx context.Context) {
	s.recordCacheHitSource(ctx, "rest")
}

func utcDayStart(at time.Time) int64 {
	utc := at.UTC()
	return time.Date(utc.Year(), utc.Month(), utc.Day(), 0, 0, 0, 0, time.UTC).Unix()
}

func (s *Server) buildAccount(credential model.Credential, snapshot *model.Snapshot) SummaryAccount {
	initialHealth := model.HealthStale
	if !credential.Enabled {
		initialHealth = model.HealthDisabled
	}
	var cooldownUntil *int64
	if credential.CooldownUntil != nil && *credential.CooldownUntil > s.now().Unix() {
		v := *credential.CooldownUntil
		cooldownUntil = &v
	}
	account := SummaryAccount{
		ID:                 credential.ID,
		Name:               credential.Name,
		ProviderID:         credential.ProviderID,
		CredentialKind:     credential.CredentialKind,
		Enabled:            credential.Enabled,
		AutoPaused:         credential.AutoPaused,
		PauseReason:        mtcrypto.Scrub(credential.PauseReason),
		CooldownUntil:      cooldownUntil,
		KeySuffix:          credential.KeySuffix(),
		HealthStatus:       initialHealth,
		Metadata:           redactedMetadata(credential.Metadata),
		RefreshIntervalSec: credential.RefreshIntervalSec,
		Metrics:            []SummaryMetric{},
	}
	if snapshot == nil {
		return account
	}
	snapshot.Normalize()
	account.HealthStatus = model.EffectiveHealth(credential.Enabled, snapshot)
	account.Kind = snapshot.Kind
	account.PlanName = snapshot.PlanName
	account.StatusText = snapshot.StatusText
	account.BillingMode = snapshot.BillingMode
	account.SubscriptionEndAt = snapshot.SubscriptionEndAt
	account.FetchedAt = snapshot.FetchedAt
	account.LastError = mtcrypto.Scrub(snapshot.LastError)
	account.Metrics = snapshot.Metrics
	return account
}

func (s *Server) buildAccountRecentEvents(ctx context.Context, workspaceID, credentialID string) []AccountEvent {
	events := make([]AccountEvent, 0)
	since := s.now().Add(-7 * 24 * time.Hour).Unix()

	if anomalies, err := s.store.RecentAnomalies(ctx, workspaceID, credentialID, since, 10); err == nil {
		for _, anomaly := range anomalies {
			title := "同步异常"
			severity := "warning"
			switch anomaly.Status {
			case "unauthorized":
				title = "认证失败"
				severity = "critical"
			case "rate_limited":
				title = "触发限流 (429)"
				severity = "warning"
			}
			detail := anomaly.Status
			if anomaly.HTTPStatus != nil {
				detail = fmt.Sprintf("HTTP %d (%s)", *anomaly.HTTPStatus, anomaly.Status)
			}
			events = append(events, AccountEvent{
				ID:        "sync-" + strconv.FormatInt(anomaly.ID, 10),
				Kind:      anomaly.Status,
				Severity:  severity,
				Status:    anomaly.Status,
				Title:     title,
				Detail:    mtcrypto.Scrub(detail),
				Timestamp: anomaly.CreatedAt,
			})
		}
	} else {
		slog.Warn("load recent anomalies failed", "error", mtcrypto.Scrub(err.Error()))
	}

	if history, err := s.store.ListAlertHistoryForCredential(ctx, workspaceID, credentialID, 10); err == nil {
		for _, row := range history {
			title := "告警事件"
			if row.Severity == "info" {
				title = "恢复通知"
			}
			events = append(events, AccountEvent{
				ID:        "alert-" + strconv.FormatInt(row.ID, 10),
				Kind:      "alert",
				Severity:  row.Severity,
				Status:    row.Status,
				Title:     title,
				Detail:    mtcrypto.Scrub(row.Message),
				Timestamp: row.FiredAt,
			})
		}
	} else {
		slog.Warn("load credential alert history failed", "error", mtcrypto.Scrub(err.Error()))
	}

	sort.SliceStable(events, func(i, j int) bool {
		if events[i].Timestamp != events[j].Timestamp {
			return events[i].Timestamp > events[j].Timestamp
		}
		return events[i].ID > events[j].ID
	})
	if len(events) > 10 {
		events = events[:10]
	}
	return events
}

func (s *Server) uiSetting(ctx context.Context, workspaceID, key string, allowed []string, fallback string) string {
	var value string
	if exists, err := s.store.GetWorkspaceJSON(ctx, workspaceID, key, &value); err == nil && exists && slices.Contains(allowed, value) {
		return value
	}
	return fallback
}

// currentSettings returns the effective web UI preferences for workspaceID,
// falling back to the locked defaults when a value is absent or no longer valid.
func (s *Server) currentSettings(ctx context.Context, workspaceID string) SummarySettings {
	return SummarySettings{
		Theme:              s.uiSetting(ctx, workspaceID, transfer.SettingUITheme, transfer.ValidThemes, "default"),
		Appearance:         s.uiSetting(ctx, workspaceID, transfer.SettingUIAppearance, transfer.ValidAppearances, "system"),
		Density:            normalizeDensity(s.uiSetting(ctx, workspaceID, transfer.SettingUIDensity, transfer.ValidDensities, "full")),
		BackgroundMaterial: s.uiSetting(ctx, workspaceID, transfer.SettingUIBackgroundMaterial, transfer.ValidBackgroundMaterials, "solid"),
	}
}

// redactedMetadataAllowlist is the read-path subset of the configuration backup
// allowlist. accessKeyID is deliberately excluded from dashboard/read-token
// responses and remains visible only on the admin credential DTO.
var redactedMetadataAllowlist = []string{
	"balanceWarningThreshold",
	"baseURL",
	"region",
	"planType",
	"usageKind",
	"userID",
	"websiteURL",
	"workspaceId",
}

func redactedMetadata(metadata map[string]string) map[string]string {
	redacted := make(map[string]string, len(redactedMetadataAllowlist))
	for _, key := range redactedMetadataAllowlist {
		if value, ok := metadata[key]; ok {
			redacted[key] = value
		}
	}
	return redacted
}

func (s *Server) handleEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeAPIError(w, http.StatusInternalServerError, "stream_unsupported", "streaming is not supported")
		return
	}
	principal := tokenPrincipalFrom(r.Context())
	events, cancel := s.scheduler.SnapshotUpdated()
	defer cancel()

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache, no-transform")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")

	if _, err := fmt.Fprint(w, "retry: 3000\n\n"); err != nil {
		return
	}
	now := time.Now()
	ready := scheduler.Event{
		Type: "ready",
		Data: map[string]any{"serverTime": now.Unix()},
		At:   now.Unix(),
	}
	if err := writeSSE(w, ready); err != nil {
		return
	}
	flusher.Flush()

	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case event, open := <-events:
			if !open {
				return
			}
			if !eventVisibleTo(principal, workspaceIDFromContext(r.Context()), event) {
				continue
			}
			if err := writeSSE(w, event); err != nil {
				return
			}
			flusher.Flush()
		case <-heartbeat.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

// eventVisibleTo hides account-scoped scheduler events from tokens whose
// allowedCredentialIds do not include that account. Non-account events (ready,
// heartbeat) stay visible; a full-refresh sync_status carries no account and is
// hidden from restricted tokens.
func eventVisibleTo(principal *TokenPrincipal, workspaceID string, event scheduler.Event) bool {
	switch event.Type {
	case "snapshot_updated", "sync_status", "alert_fired":
		// Account/alert events are strictly workspace-scoped; an event without
		// a matching workspace is never delivered.
		if event.WorkspaceID == "" || event.WorkspaceID != workspaceID {
			return false
		}
		if principal == nil || !principal.Restricted() {
			return true
		}
		data, ok := event.Data.(map[string]any)
		if !ok {
			return false
		}
		credentialID, _ := data["credentialId"].(string)
		return credentialID != "" && principal.AllowsCredential(credentialID)
	}
	// Instance-level control events (ready, heartbeat) are visible to everyone.
	return true
}

func writeSSE(w http.ResponseWriter, event scheduler.Event) error {
	payload, err := json.Marshal(event)
	if err != nil {
		return err
	}
	_, err = fmt.Fprintf(w, "event: %s\ndata: %s\n\n", event.Type, payload)
	return err
}
