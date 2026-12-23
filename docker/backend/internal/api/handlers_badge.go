package api

import (
	"context"
	"errors"
	"fmt"
	"html"
	"log/slog"
	"math"
	"net/http"
	"strconv"
	"strings"

	"github.com/go-chi/chi/v5"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
)

const (
	badgeNormalColor   = "#2F9E78"
	badgeWarningColor  = "#D9932E"
	badgeCriticalColor = "#E15B5B"
	badgeStaleColor    = "#6B7280"
)

var providerDisplayNames = map[string]string{
	"routin":      "Routin",
	"deepseek":    "DeepSeek",
	"glm":         "GLM",
	"volcengine":  "火山方舟",
	"newAPI":      "New API",
	"commandCode": "CommandCode",
	"xiaomi":      "小米 MiMo",
	"opencode":    "OpenCode",
	"stepfun":     "阶跃星辰",
	"minimax":     "MiniMax",
	"opendesign":  "OpenDesign",
	"grsai":       "Grsai",
}

// handleBadge renders a shields-style SVG from the local cache. The credential
// argument is either a credential id or the literal "summary". Only the
// provider display name, one reading and the health colour are emitted; no
// account name, key suffix or interface address is included.
func (s *Server) handleBadge(w http.ResponseWriter, r *http.Request) {
	workspaceID, principal, policy, ok := s.resolveEmbedAccess(w, r, false)
	if !ok {
		return
	}
	if !s.checkAnonymousLimit(w, r, "badge", embedRequestToken(r)) {
		return
	}
	name := strings.TrimSpace(chi.URLParam(r, "name"))
	hideBalance, _ := parseQueryBool(r.URL.Query().Get("hideBalance"))
	if policy.ForceHideBalance {
		hideBalance = true
	}
	// chi matches the whole segment; the public contract requires the .svg
	// suffix so a browser or Markdown renderer still sees an image path.
	if !strings.HasSuffix(name, ".svg") {
		http.NotFound(w, r)
		return
	}
	name = strings.TrimSuffix(name, ".svg")
	if name == "" {
		http.NotFound(w, r)
		return
	}

	var label, value, color string
	ctx := r.Context()
	if strings.EqualFold(name, "summary") {
		label, value, color = s.summaryBadge(ctx, workspaceID, principal)
	} else {
		if principal != nil && !principal.AllowsCredential(name) {
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		credential, err := s.store.GetCredential(ctx, workspaceID, name)
		if errors.Is(err, model.ErrCredentialNotFound) {
			slog.Debug("badge credential not found", "credentialId", name)
			http.NotFound(w, r)
			return
		}
		if err != nil || credential == nil {
			if err != nil {
				slog.Error("load badge account failed", "error", mtcrypto.Scrub(err.Error()))
			}
			http.NotFound(w, r)
			return
		}
		label = providerBadgeLabel(credential.ProviderID)
		if !credential.Enabled {
			value, color = "已停用", badgeStaleColor
		} else {
			snapshot, err := s.store.GetLatestSnapshot(ctx, workspaceID, credential.ID)
			if err != nil {
				slog.Error("load badge snapshot failed", "error", mtcrypto.Scrub(err.Error()))
				http.NotFound(w, r)
				return
			}
			value, color = credentialBadgeReading(snapshot, hideBalance)
		}
	}
	s.recordCacheHitSource(r.Context(), "embed")

	w.Header().Set("Content-Type", "image/svg+xml; charset=utf-8")
	if policy.RequireToken || principal != nil {
		w.Header().Set("Cache-Control", "private, no-store")
	} else {
		w.Header().Set("Cache-Control", "public, max-age=60")
	}
	w.Header().Set("Content-Disposition", "inline")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write([]byte(renderBadgeSVG(label, value, color)))
}

func (s *Server) summaryBadge(ctx context.Context, workspaceID string, principal *TokenPrincipal) (label, value, color string) {
	credentials, err := s.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		slog.Error("load badge summary failed", "error", mtcrypto.Scrub(err.Error()))
		return "MyToken", "无数据", badgeStaleColor
	}
	snapshots, err := s.store.ListLatestSnapshots(ctx, workspaceID)
	if err != nil {
		slog.Error("load badge snapshots failed", "error", mtcrypto.Scrub(err.Error()))
		return "MyToken", "无数据", badgeStaleColor
	}
	total := 0
	normal := 0
	warning := 0
	failing := 0
	for _, credential := range credentials {
		if !credential.Enabled {
			continue
		}
		if principal != nil && !principal.AllowsCredential(credential.ID) {
			continue
		}
		total++
		snapshot, ok := snapshots[credential.ID]
		if !ok {
			failing++
			continue
		}
		switch snapshot.HealthStatus {
		case model.HealthCritical, model.HealthAuthFailed:
			failing++
		case model.HealthWarning:
			warning++
		case model.HealthStale:
			failing++
		default:
			normal++
		}
	}
	if total == 0 {
		return "MyToken", "无凭证", badgeStaleColor
	}
	switch {
	case failing > 0:
		return "MyToken", fmt.Sprintf("%d 异常", failing), badgeCriticalColor
	case warning > 0:
		return "MyToken", fmt.Sprintf("%d 告警", warning), badgeWarningColor
	default:
		return "MyToken", fmt.Sprintf("%d 正常", normal), badgeNormalColor
	}
}

func credentialBadgeReading(snapshot *model.Snapshot, hideBalance bool) (value, color string) {
	color = badgeStaleColor
	if snapshot == nil {
		return "无数据", color
	}
	color = badgeHealthColor(snapshot.HealthStatus)
	snapshot.Normalize()
	var worstPercent *float64
	for _, metric := range snapshot.Metrics {
		if metric.UsedPercent != nil {
			if worstPercent == nil || *metric.UsedPercent > *worstPercent {
				val := *metric.UsedPercent
				worstPercent = &val
			}
		}
	}
	if worstPercent != nil {
		return fmt.Sprintf("%.0f%%", *worstPercent), color
	}
	if hideBalance {
		return "已隐藏", color
	}
	for _, metric := range snapshot.Metrics {
		if metric.Semantic == model.SemanticBalance && metric.BalanceValue != nil {
			return badgeMoney(*metric.BalanceValue, metric.Currency), color
		}
	}
	for _, metric := range snapshot.Metrics {
		if metric.Semantic == model.SemanticValue && metric.Value != nil && strings.TrimSpace(metric.Currency) != "" {
			return badgeMoney(*metric.Value, metric.Currency), color
		}
	}
	for _, metric := range snapshot.Metrics {
		if metric.Value != nil {
			return formatBadgeNumber(*metric.Value), color
		}
	}
	return "—", color
}

func badgeHealthColor(health model.HealthStatus) string {
	switch health {
	case model.HealthNormal:
		return badgeNormalColor
	case model.HealthWarning:
		return badgeWarningColor
	case model.HealthCritical, model.HealthAuthFailed:
		return badgeCriticalColor
	default:
		return badgeStaleColor
	}
}

func providerBadgeLabel(providerID string) string {
	if name, ok := providerDisplayNames[providerID]; ok {
		return name
	}
	if strings.TrimSpace(providerID) == "" {
		return "MyToken"
	}
	return providerID
}

// badgeCurrencySymbols mirrors the symbol map in
// shared/currency-contracts/currency-format-v1.json (and docker/web format.ts).
// Known currencies keep their symbol (two decimals); unsymbolized known codes
// such as 单位 use `CODE amount`; unknown credit-like units (for example
// Grsai「积分」) render as a compact k/M/B/T number without a unit label.
// CURRENCY_CONTRACT_TABLE_BEGIN
var badgeCurrencySymbols = map[string]string{
	"CNY": "¥",
	"RMB": "¥",
	"¥":   "¥",
	"￥":  "¥",
	"人民币": "¥",
	"元":   "¥",
	"USD": "$",
	"$":   "$",
	"US$": "$",
	"EUR": "€",
	"€":   "€",
	"GBP": "£",
	"£":   "£",
	"JPY": "JP¥",
	"HKD": "HK$",
}

// CURRENCY_CONTRACT_TABLE_END

// CURRENCY_CONTRACT_UNSYMBOLIZED_BEGIN
var badgeUnsymbolizedCurrencies = map[string]bool{
	"单位": true,
}

// CURRENCY_CONTRACT_UNSYMBOLIZED_END

func badgeIsKnownCurrency(trimmed string) bool {
	if trimmed == "" {
		return false
	}
	key := strings.ToUpper(trimmed)
	if _, ok := badgeCurrencySymbols[key]; ok {
		return true
	}
	if badgeUnsymbolizedCurrencies[key] {
		return true
	}
	if len(key) != 3 {
		return false
	}
	for index := 0; index < 3; index++ {
		if key[index] < 'A' || key[index] > 'Z' {
			return false
		}
	}
	return true
}

func badgeMoney(amount float64, currency string) string {
	trimmed := strings.TrimSpace(currency)
	// An empty unit keeps the legacy two-decimal number without a prefix.
	if trimmed == "" {
		return strconv.FormatFloat(amount, 'f', 2, 64)
	}
	if badgeIsKnownCurrency(trimmed) {
		return badgeCurrencySymbol(trimmed) + strconv.FormatFloat(amount, 'f', 2, 64)
	}
	return formatBadgeCompact(amount)
}

func badgeCurrencySymbol(currency string) string {
	key := strings.ToUpper(strings.TrimSpace(currency))
	if symbol, ok := badgeCurrencySymbols[key]; ok {
		return symbol
	}
	if key == "" {
		return ""
	}
	// Unsymbolized known codes keep `CODE amount` (e.g. 单位 12.30, AUD 100.00).
	return key + " "
}

// formatBadgeCompact mirrors formatCompactNumber in web/src/utils/format.ts:
// k=10^3 / M=10^6 / B=10^9 / T=10^12 with one decimal (half-up) for >=1000 and
// up to two decimals for <1000, trimming trailing zeros and promoting the unit
// when the mantissa rounds to 1000. Tiny negatives rounding to zero render "0".
func formatBadgeCompact(value float64) string {
	if math.IsNaN(value) || math.IsInf(value, 0) {
		return strconv.FormatFloat(value, 'f', -1, 64)
	}
	sign := ""
	if value < 0 {
		sign = "-"
		value = -value
	}
	if value < 1000 {
		if math.Round(value*10) >= 10000 {
			return sign + "1k"
		}
		hundredths := math.Round(value * 100)
		if hundredths == 0 {
			return "0"
		}
		return sign + formatBadgeScaled(int64(hundredths), 2)
	}
	unitPower := 3
	switch {
	case value >= 1e12:
		unitPower = 12
	case value >= 1e9:
		unitPower = 9
	case value >= 1e6:
		unitPower = 6
	}
	unitSuffix := map[int]string{3: "k", 6: "M", 9: "B", 12: "T"}
	for {
		tenths := math.Round(value / math.Pow10(unitPower-1))
		if tenths >= 10000 && unitPower < 12 {
			unitPower += 3
			continue
		}
		return sign + formatBadgeScaled(int64(tenths), 1) + unitSuffix[unitPower]
	}
}

func formatBadgeScaled(scaled int64, decimals int) string {
	if decimals <= 0 {
		return strconv.FormatInt(scaled, 10)
	}
	divisor := int64(math.Pow10(decimals))
	whole := scaled / divisor
	fraction := strconv.FormatInt(scaled%divisor, 10)
	for len(fraction) < decimals {
		fraction = "0" + fraction
	}
	fraction = strings.TrimRight(fraction, "0")
	if fraction == "" {
		return strconv.FormatInt(whole, 10)
	}
	return strconv.FormatInt(whole, 10) + "." + fraction
}

func formatBadgeNumber(value float64) string {
	if math.Abs(value) >= 1000 {
		return strconv.FormatFloat(value, 'f', 0, 64)
	}
	return strconv.FormatFloat(value, 'f', -1, 64)
}

// renderBadgeSVG builds a compact two-cell shield. Every text node is escaped:
// provider ids are user-editable metadata in imported backups.
func renderBadgeSVG(label, value, color string) string {
	labelWidth := badgeTextWidth(label)
	valueWidth := badgeTextWidth(value)
	totalWidth := labelWidth + valueWidth
	labelText := html.EscapeString(label)
	valueText := html.EscapeString(value)
	ariaLabel := html.EscapeString(label + ": " + value)
	labelX := labelWidth / 2
	valueX := labelWidth + valueWidth/2

	var builder strings.Builder
	fmt.Fprintf(&builder, `<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="20" role="img" aria-label="%s">`, totalWidth, ariaLabel)
	fmt.Fprintf(&builder, `<title>%s</title>`, ariaLabel)
	builder.WriteString(`<linearGradient id="s" x2="0" y2="100%"><stop offset="0" stop-color="#bbb" stop-opacity=".1"/><stop offset="1" stop-opacity=".1"/></linearGradient>`)
	fmt.Fprintf(&builder, `<clipPath id="r"><rect width="%d" height="20" rx="3" fill="#fff"/></clipPath>`, totalWidth)
	builder.WriteString(`<g clip-path="url(#r)">`)
	fmt.Fprintf(&builder, `<rect width="%d" height="20" fill="#555"/>`, labelWidth)
	fmt.Fprintf(&builder, `<rect x="%d" width="%d" height="20" fill="%s"/>`, labelWidth, valueWidth, html.EscapeString(color))
	fmt.Fprintf(&builder, `<rect width="%d" height="20" fill="url(#s)"/>`, totalWidth)
	builder.WriteString(`</g>`)
	builder.WriteString(`<g fill="#fff" text-anchor="middle" font-family="Verdana,Geneva,DejaVu Sans,sans-serif" font-size="11">`)
	fmt.Fprintf(&builder, `<text x="%d" y="14" fill="#010101" fill-opacity=".3">%s</text>`, labelX, labelText)
	fmt.Fprintf(&builder, `<text x="%d" y="13">%s</text>`, labelX, labelText)
	fmt.Fprintf(&builder, `<text x="%d" y="14" fill="#010101" fill-opacity=".3">%s</text>`, valueX, valueText)
	fmt.Fprintf(&builder, `<text x="%d" y="13">%s</text>`, valueX, valueText)
	builder.WriteString(`</g></svg>`)
	return builder.String()
}

func badgeTextWidth(text string) int {
	width := 0.0
	for _, r := range text {
		if r < 0x80 {
			width += 6.6
		} else {
			width += 11.5
		}
	}
	width = math.Ceil(width) + 12
	if width < 32 {
		width = 32
	}
	return int(width)
}
