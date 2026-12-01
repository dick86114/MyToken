package api

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"slices"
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
	summary, err := s.buildSummary(r.Context())
	if err != nil {
		slog.Error("build summary failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached summary")
		return
	}
	writeJSON(w, http.StatusOK, summary)
}

func (s *Server) handleAccounts(w http.ResponseWriter, r *http.Request) {
	summary, err := s.buildSummary(r.Context())
	if err != nil {
		slog.Error("build accounts failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached accounts")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"accounts": summary.Accounts})
}

func (s *Server) handleAccount(w http.ResponseWriter, r *http.Request) {
	id := chi.URLParam(r, "id")
	credential, err := s.store.GetCredential(r.Context(), id)
	if errors.Is(err, model.ErrCredentialNotFound) {
		writeAPIError(w, http.StatusNotFound, "not_found", "account not found")
		return
	}
	if err != nil {
		slog.Error("load account failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account")
		return
	}
	snapshot, err := s.store.GetLatestSnapshot(r.Context(), id)
	if err != nil {
		slog.Error("load account snapshot failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not load account snapshot")
		return
	}
	writeJSON(w, http.StatusOK, buildAccount(*credential, snapshot))
}

func (s *Server) buildSummary(ctx context.Context) (*SummaryResponse, error) {
	credentials, err := s.store.ListCredentials(ctx)
	if err != nil {
		return nil, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx)
	if err != nil {
		return nil, err
	}

	summary := &SummaryResponse{
		Accounts: make([]SummaryAccount, 0, len(credentials)),
		Settings: SummarySettings{
			Theme:      s.uiSetting(ctx, transfer.SettingUITheme, transfer.ValidThemes, "default"),
			Appearance: s.uiSetting(ctx, transfer.SettingUIAppearance, transfer.ValidAppearances, "system"),
			Density:    s.uiSetting(ctx, transfer.SettingUIDensity, transfer.ValidDensities, "full"),
		},
	}
	for _, credential := range credentials {
		var snapshot *model.Snapshot
		if cached, ok := snapshots[credential.ID]; ok {
			copied := cached
			snapshot = &copied
		}
		account := buildAccount(credential, snapshot)
		summary.Accounts = append(summary.Accounts, account)

		summary.KPIs.Total++
		if account.Enabled {
			summary.KPIs.Enabled++
		}
		switch account.HealthStatus {
		case model.HealthWarning:
			summary.KPIs.Warning++
		case model.HealthCritical:
			summary.KPIs.Critical++
		case model.HealthStale:
			summary.KPIs.Stale++
		}
		if account.FetchedAt > summary.RefreshedAt {
			summary.RefreshedAt = account.FetchedAt
		}
	}
	return summary, nil
}

func buildAccount(credential model.Credential, snapshot *model.Snapshot) SummaryAccount {
	account := SummaryAccount{
		ID:             credential.ID,
		Name:           credential.Name,
		ProviderID:     credential.ProviderID,
		CredentialKind: credential.CredentialKind,
		Enabled:        credential.Enabled,
		KeySuffix:      credential.KeySuffix(),
		HealthStatus:   model.HealthStale,
		Metrics:        []SummaryMetric{},
	}
	if snapshot == nil {
		return account
	}
	snapshot.Normalize()
	health := snapshot.HealthStatus
	if !health.Valid() {
		health = model.HealthStale
	}
	account.HealthStatus = health
	account.Kind = snapshot.Kind
	account.PlanName = snapshot.PlanName
	account.StatusText = snapshot.StatusText
	account.BillingMode = snapshot.BillingMode
	account.SubscriptionEndAt = snapshot.SubscriptionEndAt
	account.FetchedAt = snapshot.FetchedAt
	account.LastError = snapshot.LastError
	account.Metrics = snapshot.Metrics
	return account
}

func (s *Server) uiSetting(ctx context.Context, key string, allowed []string, fallback string) string {
	var value string
	if exists, err := s.store.GetJSON(ctx, key, &value); err == nil && exists && slices.Contains(allowed, value) {
		return value
	}
	return fallback
}

func (s *Server) handleEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeAPIError(w, http.StatusInternalServerError, "stream_unsupported", "streaming is not supported")
		return
	}
	events, cancel := s.scheduler.SnapshotUpdated()
	defer cancel()

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache, no-transform")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")

	if _, err := fmt.Fprint(w, "retry: 3000\n\n"); err != nil {
		return
	}
	ready := scheduler.Event{Type: "ready", Data: map[string]any{"serverTime": time.Now().Unix()}}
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

func writeSSE(w http.ResponseWriter, event scheduler.Event) error {
	payload, err := json.Marshal(event)
	if err != nil {
		return err
	}
	_, err = fmt.Fprintf(w, "event: %s\ndata: %s\n\n", event.Type, payload)
	return err
}
