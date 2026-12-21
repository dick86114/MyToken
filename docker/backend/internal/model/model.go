// Package model defines the provider-independent domain model shared by the
// storage, scheduler, transfer and HTTP layers.
package model

import (
	"errors"
	"slices"
)

// HealthStatus is the normalized health of one credential snapshot.
type HealthStatus string

const (
	HealthNormal     HealthStatus = "normal"
	HealthWarning    HealthStatus = "warning"
	HealthCritical   HealthStatus = "critical"
	HealthStale      HealthStatus = "stale"
	HealthAuthFailed HealthStatus = "auth_failed"
	HealthDisabled   HealthStatus = "disabled"
)

// Valid reports whether the status belongs to the normalized set.
func (h HealthStatus) Valid() bool {
	switch h {
	case HealthNormal, HealthWarning, HealthCritical, HealthStale, HealthAuthFailed, HealthDisabled:
		return true
	}
	return false
}

// MetricSemantic mirrors NormalizedUsageMetricSemantic on macOS/Android.
type MetricSemantic string

const (
	SemanticUsedQuota MetricSemantic = "usedQuota"
	SemanticBalance   MetricSemantic = "balance"
	SemanticValue     MetricSemantic = "value"
	SemanticStatus    MetricSemantic = "status"
)

// SnapshotKind describes the refresh cadence the snapshot belongs to.
type SnapshotKind string

const (
	KindPeriodic  SnapshotKind = "periodic"
	KindBalance   SnapshotKind = "balance"
	KindTokenPack SnapshotKind = "tokenPack"
)

// NormalizedUsageMetric is the cross-platform metric DTO. Numeric fields are
// pointers so that "not reported" is distinguishable from zero.
type NormalizedUsageMetric struct {
	ID           string         `json:"id"`
	Label        string         `json:"label"`
	Semantic     MetricSemantic `json:"semantic"`
	UsedPercent  *float64       `json:"usedPercent"`
	BalanceValue *float64       `json:"balanceValue"`
	Value        *float64       `json:"value"`
	Currency     string         `json:"currency"`
	ResetAt      *int64         `json:"resetAt"`
}

// Snapshot is the latest normalized reading for one credential.
type Snapshot struct {
	CredentialID      string                  `json:"-"`
	HealthStatus      HealthStatus            `json:"healthStatus"`
	Kind              SnapshotKind            `json:"kind"`
	PlanName          string                  `json:"planName"`
	StatusText        string                  `json:"statusText"`
	BillingMode       string                  `json:"billingMode"`
	SubscriptionEndAt *int64                  `json:"subscriptionEndAt"`
	AllowedModels     []string                `json:"allowedModels"`
	Metrics           []NormalizedUsageMetric `json:"metrics"`
	FetchedAt         int64                   `json:"fetchedAt"`
	LastError         string                  `json:"lastError"`
}

// Normalize fills nil slices so JSON responses always contain arrays.
func (s *Snapshot) Normalize() {
	if s.AllowedModels == nil {
		s.AllowedModels = []string{}
	}
	if s.Metrics == nil {
		s.Metrics = []NormalizedUsageMetric{}
	}
}

// EffectiveHealth is the single source of truth for the dashboard health of a
// credential. Disabled credentials are always "disabled"; enabled credentials
// keep a valid snapshot status and fall back to "stale" when no snapshot exists
// or its status is not part of the normalized set. Insights aggregates health
// from this function so its counters can never disagree with /summary and the
// per-account health field.
func EffectiveHealth(enabled bool, snapshot *Snapshot) HealthStatus {
	if !enabled {
		return HealthDisabled
	}
	if snapshot == nil || !snapshot.HealthStatus.Valid() {
		return HealthStale
	}
	return snapshot.HealthStatus
}

// Credential is the persisted account record. EncryptedSecret contains the
// AES-256-GCM envelope (nonce + ciphertext) and is never returned by the API.
type Credential struct {
	ID                    string
	WorkspaceID           string
	Name                  string
	ProviderID            string
	CredentialKind        string
	EncryptedSecret       []byte
	SecretMasked          string
	Metadata              map[string]string
	SortOrder             int
	Enabled               bool
	AutoPaused            bool
	PauseReason           string
	RefreshIntervalSec    int
	CooldownUntil         *int64
	ConsecutiveRateLimits int
	CreatedAt             int64
	UpdatedAt             int64
}

// KeySuffix returns the four-character suffix used by the macOS key list.
func (c Credential) KeySuffix() string { return SuffixFromMask(c.SecretMasked) }

// SuffixFromMask extracts the visible suffix from a masked secret such as
// "sk-****9f2a". A fully masked value yields "".
func SuffixFromMask(masked string) string {
	if masked == "" {
		return ""
	}
	trimmed := []rune(masked)
	if len(trimmed) < 4 {
		return ""
	}
	suffix := string(trimmed[len(trimmed)-4:])
	for _, r := range suffix {
		if r == '*' {
			return ""
		}
	}
	return suffix
}

// Supported provider identifiers, matching shared/provider-contracts.
var SupportedProviderIDs = []string{
	"routin",
	"deepseek",
	"glm",
	"volcengine",
	"newAPI",
	"commandCode",
	"xiaomi",
	"opencode",
	"stepfun",
	"minimax",
	"opendesign",
	"grsai",
}

// Supported credential kinds.
var SupportedCredentialKinds = []string{
	"bearerAPIKey",
	"apiKey",
	"accessKeyPair",
}

// IsSupportedProviderID reports whether id is one of the supported providers.
func IsSupportedProviderID(id string) bool { return slices.Contains(SupportedProviderIDs, id) }

// IsSupportedCredentialKind reports whether kind is a known credential kind.
func IsSupportedCredentialKind(kind string) bool {
	return slices.Contains(SupportedCredentialKinds, kind)
}

// Default health thresholds, aligned with shared/contracts and the macOS app.
const (
	DefaultWarningUsedPercent  = 80.0
	DefaultCriticalUsedPercent = 95.0
)

// HealthForUsedPercent classifies a used-quota percentage with the default
// warning/critical thresholds.
func HealthForUsedPercent(usedPercent float64) HealthStatus {
	switch {
	case usedPercent >= DefaultCriticalUsedPercent:
		return HealthCritical
	case usedPercent >= DefaultWarningUsedPercent:
		return HealthWarning
	default:
		return HealthNormal
	}
}

// ErrCredentialNotFound is returned by storage lookups.
var ErrCredentialNotFound = errors.New("credential not found")
