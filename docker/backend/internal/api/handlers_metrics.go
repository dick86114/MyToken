package api

import (
	"fmt"
	"log/slog"
	"net/http"
	"sort"
	"strconv"
	"strings"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
)

// handleMetrics renders the locked Prometheus text exposition. A session cookie
// is scoped to the session's active workspace and a bearer token to the token's
// workspace (plus allowedCredentialIds); explicit public mode
// (MYTOKEN_METRICS_PUBLIC=true) makes the endpoint anonymous and instance-level
// across workspaces. It reads only latest_snapshots and cache_hit_daily; no
// scheduler or provider is involved.
func (s *Server) handleMetrics(w http.ResponseWriter, r *http.Request) {
	if !s.metricsEnabled {
		writeAPIError(w, http.StatusNotFound, "not_found", "metrics are disabled; set MYTOKEN_METRICS_ENABLED=true")
		return
	}
	ctx := r.Context()
	var principal *TokenPrincipal
	var session *Session
	sessionAuthenticated := false
	if !s.metricsPublic {
		var sessionErr error
		session, sessionErr = s.auth.SessionFromRequest(ctx, r)
		sessionAuthenticated = sessionErr == nil && session != nil
		if !sessionAuthenticated {
			token := bearerToken(r)
			if token == "" {
				writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login, metrics token or MYTOKEN_METRICS_PUBLIC=true required")
				return
			}
			var err error
			principal, err = s.auth.AuthenticateToken(ctx, token)
			if err != nil {
				writeAPIError(w, http.StatusUnauthorized, "invalid_token", "token is invalid, revoked or expired")
				return
			}
			if !principal.HasScope(ScopeMetrics) {
				writeAPIError(w, http.StatusForbidden, "insufficient_scope", "metrics scope required")
				return
			}
		}
	}

	workspaceIDs := []string{}
	cacheHitsVisible := true
	switch {
	case principal != nil:
		workspaceIDs = []string{principal.WorkspaceID}
		cacheHitsVisible = !principal.Restricted()
	case sessionAuthenticated:
		// A session cookie only sees the workspace it is bound to, matching the
		// bearer-token rule (API.md: tenants are isolated).
		workspaceIDs = []string{session.Workspace.ID}
	default:
		// Anonymous public metrics (MYTOKEN_METRICS_PUBLIC=true) are instance-level.
		var err error
		workspaceIDs, err = s.store.ListCredentialWorkspaceIDs(ctx)
		if err != nil {
			slog.Error("metrics list workspaces failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached metrics")
			return
		}
	}
	credentials := make([]model.Credential, 0)
	snapshots := make(map[string]model.Snapshot)
	for _, workspaceID := range workspaceIDs {
		workspaceCredentials, err := s.store.ListCredentials(ctx, workspaceID)
		if err != nil {
			slog.Error("metrics list credentials failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached metrics")
			return
		}
		credentials = append(credentials, workspaceCredentials...)
		workspaceSnapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
		if err != nil {
			slog.Error("metrics list snapshots failed", "error", mtcrypto.Scrub(err.Error()))
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached metrics")
			return
		}
		for id, snapshot := range workspaceSnapshots {
			snapshots[id] = snapshot
		}
	}
	if principal != nil {
		filtered := credentials[:0]
		for _, credential := range credentials {
			if principal.AllowsCredential(credential.ID) {
				filtered = append(filtered, credential)
			}
		}
		credentials = filtered
	}
	s.recordCacheHitSource(ctx, "metrics")
	var hits map[string]int64
	if cacheHitsVisible {
		var err error
		hits, err = s.store.CacheHitTotalsBySource(ctx, utcDayStart(s.now()))
		if err != nil {
			slog.Warn("metrics read cache hits failed", "error", mtcrypto.Scrub(err.Error()))
			hits = map[string]int64{}
		}
	}

	sort.Slice(credentials, func(i, j int) bool {
		if credentials[i].ProviderID != credentials[j].ProviderID {
			return credentials[i].ProviderID < credentials[j].ProviderID
		}
		if credentials[i].Name != credentials[j].Name {
			return credentials[i].Name < credentials[j].Name
		}
		return credentials[i].ID < credentials[j].ID
	})

	var builder strings.Builder
	builder.WriteString("# HELP mytoken_usage_percent Current used quota percentage of the cached metric (0-100).\n")
	builder.WriteString("# TYPE mytoken_usage_percent gauge\n")
	for _, credential := range credentials {
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			continue
		}
		for _, metric := range snapshot.Metrics {
			if metric.Semantic != model.SemanticUsedQuota || metric.UsedPercent == nil {
				continue
			}
			fmt.Fprintf(&builder, "mytoken_usage_percent{account=\"%s\",provider=\"%s\",credential_id=\"%s\",metric_id=\"%s\"} %s\n",
				prometheusLabel(credential.Name),
				prometheusLabel(credential.ProviderID),
				prometheusLabel(credential.ID),
				prometheusLabel(metric.ID),
				prometheusNumber(*metric.UsedPercent),
			)
		}
	}

	builder.WriteString("# HELP mytoken_balance_amount Current account balance in the metric currency.\n")
	builder.WriteString("# TYPE mytoken_balance_amount gauge\n")
	for _, credential := range credentials {
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			continue
		}
		for _, metric := range snapshot.Metrics {
			if metric.Semantic != model.SemanticBalance || metric.BalanceValue == nil {
				continue
			}
			fmt.Fprintf(&builder, "mytoken_balance_amount{account=\"%s\",provider=\"%s\",credential_id=\"%s\",currency=\"%s\"} %s\n",
				prometheusLabel(credential.Name),
				prometheusLabel(credential.ProviderID),
				prometheusLabel(credential.ID),
				prometheusLabel(metric.Currency),
				prometheusNumber(*metric.BalanceValue),
			)
		}
	}

	builder.WriteString("# HELP mytoken_credential_status Cached credential health (1 healthy, 0 disabled, stale or auth failed).\n")
	builder.WriteString("# TYPE mytoken_credential_status gauge\n")
	for _, credential := range credentials {
		status := 0.0
		if credential.Enabled {
			if snapshot, ok := snapshots[credential.ID]; ok && healthyStatus(snapshot.HealthStatus) {
				status = 1
			}
		}
		fmt.Fprintf(&builder, "mytoken_credential_status{account=\"%s\",provider=\"%s\",credential_id=\"%s\"} %s\n",
			prometheusLabel(credential.Name),
			prometheusLabel(credential.ProviderID),
			prometheusLabel(credential.ID),
			prometheusNumber(status),
		)
	}

	builder.WriteString("# HELP mytoken_last_refresh_timestamp_seconds Unix time of the newest cached snapshot.\n")
	builder.WriteString("# TYPE mytoken_last_refresh_timestamp_seconds gauge\n")
	for _, credential := range credentials {
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			continue
		}
		fmt.Fprintf(&builder, "mytoken_last_refresh_timestamp_seconds{account=\"%s\",provider=\"%s\",credential_id=\"%s\"} %d\n",
			prometheusLabel(credential.Name),
			prometheusLabel(credential.ProviderID),
			prometheusLabel(credential.ID),
			snapshot.FetchedAt,
		)
	}

	if cacheHitsVisible {
		builder.WriteString("# HELP mytoken_cache_hits_total Read-path cache hits served today, by source.\n")
		builder.WriteString("# TYPE mytoken_cache_hits_total counter\n")
		sources := make([]string, 0, len(hits))
		for source := range hits {
			sources = append(sources, source)
		}
		sort.Strings(sources)
		for _, source := range sources {
			fmt.Fprintf(&builder, "mytoken_cache_hits_total{source=\"%s\"} %d\n", prometheusLabel(source), hits[source])
		}
	}

	w.Header().Set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write([]byte(builder.String()))
}

func healthyStatus(status model.HealthStatus) bool {
	switch status {
	case model.HealthNormal, model.HealthWarning, model.HealthCritical:
		return true
	}
	return false
}

// prometheusLabel escapes a label value per the text exposition format.
func prometheusLabel(value string) string {
	replacer := strings.NewReplacer(
		"\\", "\\\\",
		"\n", "\\n",
		"\"", "\\\"",
	)
	return replacer.Replace(value)
}

func prometheusNumber(value float64) string {
	return strconv.FormatFloat(value, 'g', -1, 64)
}
