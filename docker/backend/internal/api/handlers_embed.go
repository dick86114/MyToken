package api

import (
	"bytes"
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"

	"github.com/mytoken/server/internal/config"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
)

// SettingEmbedPolicy persists the administrator-configurable public embed and
// badge security guard inside SQLite system_settings.
const SettingEmbedPolicy = "embed.policy"

// EmbedPolicy controls public access, token scoping, server-enforced balance
// redaction, and CSP frame-ancestors on /embed, /api/v1/embed/summary, and
// /badge/*.svg. /share/{token} links remain independent.
type EmbedPolicy struct {
	Enabled          bool   `json:"enabled"`
	RequireToken     bool   `json:"requireToken"`
	ForceHideBalance bool   `json:"forceHideBalance"`
	FrameAncestors   string `json:"frameAncestors"`
}

type embedPolicyUpdateRequest struct {
	Enabled          *bool   `json:"enabled"`
	RequireToken     *bool   `json:"requireToken"`
	ForceHideBalance *bool   `json:"forceHideBalance"`
	FrameAncestors   *string `json:"frameAncestors"`
}

func defaultEmbedPolicy() EmbedPolicy {
	return EmbedPolicy{
		Enabled:          false,
		RequireToken:     false,
		ForceHideBalance: true,
		FrameAncestors:   config.DefaultEmbedFrameAncestors,
	}
}

func (s *Server) loadEmbedPolicy(ctx context.Context) EmbedPolicy {
	policy := s.embedDefaults
	if strings.TrimSpace(policy.FrameAncestors) == "" {
		policy.FrameAncestors = config.DefaultEmbedFrameAncestors
	}
	var stored EmbedPolicy
	if exists, err := s.store.GetJSON(ctx, SettingEmbedPolicy, &stored); err == nil && exists {
		if normalized, valErr := config.ValidateFrameAncestors(stored.FrameAncestors); valErr == nil {
			stored.FrameAncestors = normalized
		} else {
			stored.FrameAncestors = policy.FrameAncestors
		}
		return stored
	}
	return policy
}

func (s *Server) handleGetEmbedPolicy(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.loadEmbedPolicy(r.Context()))
}

func (s *Server) handlePutEmbedPolicy(w http.ResponseWriter, r *http.Request) {
	var request embedPolicyUpdateRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body must be JSON")
		return
	}
	policy := s.loadEmbedPolicy(r.Context())
	if request.Enabled != nil {
		policy.Enabled = *request.Enabled
	}
	if request.RequireToken != nil {
		policy.RequireToken = *request.RequireToken
	}
	if request.ForceHideBalance != nil {
		policy.ForceHideBalance = *request.ForceHideBalance
	}
	if request.FrameAncestors != nil {
		normalized, err := config.ValidateFrameAncestors(*request.FrameAncestors)
		if err != nil {
			writeAPIError(w, http.StatusBadRequest, "invalid_embed_policy", err.Error())
			return
		}
		policy.FrameAncestors = normalized
	}
	if err := s.store.SetJSON(r.Context(), SettingEmbedPolicy, policy); err != nil {
		slog.Error("save embed policy failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not persist embed policy")
		return
	}
	writeJSON(w, http.StatusOK, policy)
}

func (s *Server) authenticateEmbedRequest(w http.ResponseWriter, r *http.Request, policy EmbedPolicy, jsonErrors bool) (*TokenPrincipal, bool) {
	rawToken := bearerToken(r)
	if rawToken == "" {
		rawToken = strings.TrimSpace(r.URL.Query().Get("token"))
	}
	if rawToken == "" {
		if !policy.RequireToken {
			return nil, true
		}
		w.Header().Set("WWW-Authenticate", `Bearer realm="mytoken-embed"`)
		if jsonErrors {
			writeAPIError(w, http.StatusUnauthorized, "unauthorized", "embed token is required")
		} else {
			http.Error(w, "embed token is required", http.StatusUnauthorized)
		}
		return nil, false
	}
	principal, err := s.auth.AuthenticateToken(r.Context(), rawToken)
	if err != nil {
		w.Header().Set("WWW-Authenticate", `Bearer realm="mytoken-embed"`)
		if jsonErrors {
			writeAPIError(w, http.StatusUnauthorized, "invalid_token", "token is invalid, revoked or expired")
		} else {
			http.Error(w, "invalid embed token", http.StatusUnauthorized)
		}
		return nil, false
	}
	if !principal.HasScope(ScopeEmbed) {
		if jsonErrors {
			writeAPIError(w, http.StatusForbidden, "insufficient_scope", "embed scope is required")
		} else {
			http.Error(w, "insufficient scope: embed required", http.StatusForbidden)
		}
		return nil, false
	}
	return principal, true
}

// EmbedOptions is the normalized /embed query. Invalid values fall back to the
// admin UI preferences so a malformed iframe URL still renders a usable board.
type EmbedOptions struct {
	Theme       string   `json:"theme"`
	Mode        string   `json:"mode"`
	Density     string   `json:"density"`
	Cols        int      `json:"cols"`
	Transparent bool     `json:"transparent"`
	HideBalance bool     `json:"hideBalance"`
	IDs         []string `json:"ids"`
}

const (
	embedMaxIDs     = 100
	embedMaxIDBytes = 128
)

// PublicMetric is the anonymous-safe subset of a normalized metric. No secret,
// key suffix or interface address is ever included.
type PublicMetric struct {
	ID           string               `json:"id"`
	Label        string               `json:"label"`
	Semantic     model.MetricSemantic `json:"semantic"`
	UsedPercent  *float64             `json:"usedPercent,omitempty"`
	BalanceValue *float64             `json:"balanceValue,omitempty"`
	Value        *float64             `json:"value,omitempty"`
	Currency     string               `json:"currency,omitempty"`
	ResetAt      *int64               `json:"resetAt,omitempty"`
}

// PublicAccount is the anonymous-safe account projection. keySuffix, metadata,
// lastError and allowedModels are deliberately absent.
type PublicAccount struct {
	ID                string             `json:"id"`
	Name              string             `json:"name"`
	ProviderID        string             `json:"providerId"`
	Kind              model.SnapshotKind `json:"kind"`
	HealthStatus      model.HealthStatus `json:"healthStatus"`
	PlanName          string             `json:"planName"`
	StatusText        string             `json:"statusText"`
	SubscriptionEndAt *int64             `json:"subscriptionEndAt"`
	FetchedAt         int64              `json:"fetchedAt"`
	Enabled           bool               `json:"enabled"`
	Metrics           []PublicMetric     `json:"metrics"`
}

// PublicKPIs carries only health counts; aggregated balances are never exposed
// on anonymous routes.
type PublicKPIs struct {
	Total    int `json:"total"`
	Enabled  int `json:"enabled"`
	Warning  int `json:"warning"`
	Critical int `json:"critical"`
	Stale    int `json:"stale"`
}

// PublicSummary is the shared response of /api/v1/embed/summary and
// /api/v1/share/{token}/summary.
type PublicSummary struct {
	GeneratedAt int64           `json:"generatedAt"`
	HideBalance bool            `json:"hideBalance"`
	Accounts    []PublicAccount `json:"accounts"`
	KPIs        PublicKPIs      `json:"kpis"`
}

// embedOptions resolves the query against the stored admin preferences and
// active embed security policy.
func (s *Server) embedOptions(r *http.Request, policy EmbedPolicy) EmbedOptions {
	query := r.URL.Query()
	settings := s.currentSettings(r.Context())

	options := EmbedOptions{
		Theme:   settings.Theme,
		Mode:    appearanceToEmbedMode(settings.Appearance),
		Density: settings.Density,
		Cols:    2,
		IDs:     []string{},
	}
	if theme := strings.TrimSpace(query.Get("theme")); containsString(transfer.ValidThemes, theme) {
		options.Theme = theme
	}
	if mode := normalizeEmbedMode(query.Get("mode")); mode != "" {
		options.Mode = mode
	}
	if density := strings.TrimSpace(query.Get("density")); containsString(transfer.ValidDensities, density) {
		options.Density = density
	}
	if cols, err := strconv.Atoi(strings.TrimSpace(query.Get("cols"))); err == nil && cols >= 1 && cols <= 3 {
		options.Cols = cols
	}
	if value, ok := parseQueryBool(query.Get("transparent")); ok {
		options.Transparent = value
	}
	if value, ok := parseQueryBool(query.Get("hideBalance")); ok {
		options.HideBalance = value
	}
	if policy.ForceHideBalance {
		options.HideBalance = true
	}
	options.IDs = parseEmbedIDs(query.Get("ids"))
	return options
}

func appearanceToEmbedMode(appearance string) string {
	if appearance == "light" || appearance == "dark" {
		return appearance
	}
	return "auto"
}

func normalizeEmbedMode(value string) string {
	switch strings.ToLower(strings.TrimSpace(value)) {
	case "light":
		return "light"
	case "dark":
		return "dark"
	case "auto", "system":
		return "auto"
	default:
		return ""
	}
}

func containsString(values []string, value string) bool {
	for _, candidate := range values {
		if candidate == value {
			return true
		}
	}
	return false
}

func parseQueryBool(value string) (bool, bool) {
	switch strings.ToLower(strings.TrimSpace(value)) {
	case "true", "1", "yes", "on":
		return true, true
	case "false", "0", "no", "off":
		return false, true
	default:
		return false, false
	}
}

func parseEmbedIDs(raw string) []string {
	ids := make([]string, 0)
	seen := make(map[string]bool)
	for _, part := range strings.Split(raw, ",") {
		id := strings.TrimSpace(part)
		if id == "" || len(id) > embedMaxIDBytes || seen[id] {
			continue
		}
		seen[id] = true
		ids = append(ids, id)
		if len(ids) >= embedMaxIDs {
			break
		}
	}
	return ids
}

// buildPublicSummary reads the local cache only. It never consults the
// scheduler or a provider. hideBalance removes every metric that carries a
// monetary amount, including the value metrics some providers use for balances,
// as well as currency codes.
func (s *Server) buildPublicSummary(ctx context.Context, allowedIDs []string, hideBalance bool, principal *TokenPrincipal, includeDisabled bool) (*PublicSummary, error) {
	credentials, err := s.store.ListCredentials(ctx)
	if err != nil {
		return nil, err
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx)
	if err != nil {
		return nil, err
	}
	allowed := make(map[string]bool, len(allowedIDs))
	for _, id := range allowedIDs {
		allowed[id] = true
	}

	summary := &PublicSummary{
		GeneratedAt: s.now().Unix(),
		HideBalance: hideBalance,
		Accounts:    make([]PublicAccount, 0, len(credentials)),
	}
	for _, credential := range credentials {
		if !includeDisabled && !credential.Enabled {
			continue
		}
		if principal != nil && !principal.AllowsCredential(credential.ID) {
			continue
		}
		if len(allowed) > 0 && !allowed[credential.ID] {
			continue
		}
		var snapshot *model.Snapshot
		if cached, ok := snapshots[credential.ID]; ok {
			copied := cached
			snapshot = &copied
		}
		account := publicAccount(credential, snapshot, hideBalance)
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
	}
	return summary, nil
}

func publicAccount(credential model.Credential, snapshot *model.Snapshot, hideBalance bool) PublicAccount {
	initialHealth := model.HealthStale
	if !credential.Enabled {
		initialHealth = model.HealthDisabled
	}
	account := PublicAccount{
		ID:           credential.ID,
		Name:         credential.Name,
		ProviderID:   credential.ProviderID,
		Kind:         model.KindPeriodic,
		HealthStatus: initialHealth,
		Enabled:      credential.Enabled,
		Metrics:      []PublicMetric{},
	}
	if snapshot == nil {
		return account
	}
	snapshot.Normalize()
	health := snapshot.HealthStatus
	if !credential.Enabled {
		health = model.HealthDisabled
	} else if !health.Valid() {
		health = model.HealthStale
	}
	account.Kind = snapshot.Kind
	account.HealthStatus = health
	account.PlanName = snapshot.PlanName
	if !hideBalance {
		// Status text is provider-controlled prose that can embed amounts, so it
		// is suppressed whenever balance values are hidden.
		account.StatusText = snapshot.StatusText
	}
	account.SubscriptionEndAt = snapshot.SubscriptionEndAt
	account.FetchedAt = snapshot.FetchedAt
	for _, metric := range snapshot.Metrics {
		if hideBalance && metricRevealsBalance(metric) {
			continue
		}
		currency := metric.Currency
		if hideBalance {
			currency = ""
		}
		publicMetric := PublicMetric{
			ID:          metric.ID,
			Label:       metric.Label,
			Semantic:    metric.Semantic,
			UsedPercent: metric.UsedPercent,
			Value:       metric.Value,
			Currency:    currency,
			ResetAt:     metric.ResetAt,
		}
		if !hideBalance {
			publicMetric.BalanceValue = metric.BalanceValue
		}
		account.Metrics = append(account.Metrics, publicMetric)
	}
	return account
}

// metricRevealsBalance reports whether a metric carries a monetary amount. All
// currency-bearing value metrics in the provider set are balances or spend
// totals; percentage metrics with a currency are safe because only the percent
// is rendered.
func metricRevealsBalance(metric model.NormalizedUsageMetric) bool {
	if metric.Semantic == model.SemanticBalance {
		return true
	}
	return metric.Semantic == model.SemanticValue && strings.TrimSpace(metric.Currency) != ""
}

// handleEmbedPage serves the SPA shell with the normalized options injected as
// window.__MYTOKEN_EMBED__. The frontend renders a chrome-less board from it.
func (s *Server) handleEmbedPage(w http.ResponseWriter, r *http.Request) {
	policy := s.loadEmbedPolicy(r.Context())
	if !policy.Enabled {
		http.NotFound(w, r)
		return
	}
	if !s.checkAnonymousLimit(w, r, "embed-page", "") {
		return
	}
	if _, ok := s.authenticateEmbedRequest(w, r, policy, false); !ok {
		return
	}
	options := s.embedOptions(r, policy)
	s.serveInjectedIndex(w, r, "__MYTOKEN_EMBED__", struct {
		Options EmbedOptions `json:"options"`
	}{Options: options}, func(header http.Header) {
		embedFrameHeaders(header, policy.FrameAncestors)
	})
}

func (s *Server) handleEmbedSummary(w http.ResponseWriter, r *http.Request) {
	policy := s.loadEmbedPolicy(r.Context())
	if !policy.Enabled {
		writeAPIError(w, http.StatusNotFound, "embed_disabled", "public embed endpoints are disabled")
		return
	}
	if !s.checkAnonymousLimit(w, r, "embed-data", "") {
		return
	}
	principal, ok := s.authenticateEmbedRequest(w, r, policy, true)
	if !ok {
		return
	}
	options := s.embedOptions(r, policy)
	summary, err := s.buildPublicSummary(r.Context(), options.IDs, options.HideBalance, principal, false)
	if err != nil {
		slog.Error("build embed summary failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached summary")
		return
	}
	s.recordCacheHitSource(r.Context(), "embed")
	writeJSON(w, http.StatusOK, summary)
}

// serveInjectedIndex inserts an inline config script into the built SPA shell.
func (s *Server) serveInjectedIndex(w http.ResponseWriter, r *http.Request, global string, config any, headers func(http.Header)) {
	if len(s.indexHTML) == 0 {
		http.Error(w, "frontend build is missing", http.StatusServiceUnavailable)
		return
	}
	payload, err := json.Marshal(config)
	if err != nil {
		http.Error(w, "frontend build is missing", http.StatusInternalServerError)
		return
	}
	script := append(append([]byte("<script>window."+global+"="), payload...), []byte(";</script>")...)
	injected := injectBeforeClosingTag(s.indexHTML, script)

	headers(w.Header())
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Content-Length", strconv.Itoa(len(injected)))
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(injected)
}

func injectBeforeClosingTag(index, script []byte) []byte {
	for _, tag := range [][]byte{[]byte("</head>"), []byte("</body>")} {
		if at := bytes.Index(index, tag); at >= 0 {
			result := make([]byte, 0, len(index)+len(script))
			result = append(result, index[:at]...)
			result = append(result, script...)
			result = append(result, index[at:]...)
			return result
		}
	}
	return append(append([]byte{}, index...), script...)
}

func embedFrameHeaders(header http.Header, frameAncestors string) {
	header.Set("Cache-Control", "no-store")
	header.Set("Content-Security-Policy", "frame-ancestors "+frameAncestors)
	header.Set("Referrer-Policy", "no-referrer")
}

// handleSharePage validates the token server-side before serving the shell.
// Unknown, expired and revoked tokens all return an identical 404.
func (s *Server) handleSharePage(w http.ResponseWriter, r *http.Request) {
	if !s.checkAnonymousLimit(w, r, "share-page", chi.URLParam(r, "token")) {
		return
	}
	link, err := s.validShareLink(r.Context(), chi.URLParam(r, "token"))
	if err != nil {
		slog.Error("load share link failed", "error", mtcrypto.Scrub(err.Error()))
		http.Error(w, "share link is unavailable", http.StatusInternalServerError)
		return
	}
	if link == nil {
		http.NotFound(w, r)
		return
	}
	s.serveInjectedIndex(w, r, "__MYTOKEN_SHARE__", struct {
		Theme       string `json:"theme"`
		Mode        string `json:"mode"`
		HideBalance bool   `json:"hideBalance"`
	}{
		Theme:       link.Config.Theme,
		Mode:        link.Config.Mode,
		HideBalance: link.Config.HideBalance,
	}, sharePageHeaders)
}

func (s *Server) handleShareSummary(w http.ResponseWriter, r *http.Request) {
	token := chi.URLParam(r, "token")
	if !s.checkAnonymousLimit(w, r, "share-data", token) {
		return
	}
	link, err := s.validShareLink(r.Context(), token)
	if err != nil {
		slog.Error("load share link failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read share link")
		return
	}
	if link == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "share link not found")
		return
	}
	summary, err := s.buildPublicSummary(r.Context(), link.Config.CredentialIDs, link.Config.HideBalance, nil, true)
	if err != nil {
		slog.Error("build share summary failed", "error", mtcrypto.Scrub(err.Error()))
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not read cached summary")
		return
	}
	s.recordCacheHitSource(r.Context(), "share")
	writeJSON(w, http.StatusOK, summary)
}

// validShareLink resolves a raw token to its stored config. It returns (nil,
// nil) for unknown, expired and revoked links so callers cannot distinguish
// them.
func (s *Server) validShareLink(ctx context.Context, token string) (*storage.ShareLink, error) {
	if token == "" || len(token) > 256 {
		return nil, nil
	}
	link, err := s.store.GetShareLinkByHash(ctx, mtcrypto.TokenHash(token))
	if err != nil {
		return nil, err
	}
	if link == nil {
		return nil, nil
	}
	if link.ExpiresAt != nil && *link.ExpiresAt <= s.now().Unix() {
		return nil, nil
	}
	return link, nil
}

func sharePageHeaders(header http.Header) {
	header.Set("Cache-Control", "no-store")
	header.Set("Content-Security-Policy", "frame-ancestors 'none'")
	header.Set("X-Frame-Options", "DENY")
	header.Set("Referrer-Policy", "no-referrer")
	header.Set("X-Robots-Tag", "noindex, nofollow")
}
