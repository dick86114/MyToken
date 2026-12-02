package api

import "github.com/mytoken/server/internal/model"

// SummaryMetric intentionally reuses the normalized metric JSON contract:
// id/label/semantic/usedPercent/balanceValue/value/currency/resetAt.
type SummaryMetric = model.NormalizedUsageMetric

// SummaryAccount is the locked dashboard DTO. Keys must not be renamed.
// Metadata carries only the redacted read allowlist; accessKeyID stays on the
// admin-only credential DTO.
type SummaryAccount struct {
	ID                 string             `json:"id"`
	Name               string             `json:"name"`
	ProviderID         string             `json:"providerId"`
	CredentialKind     string             `json:"credentialKind"`
	Enabled            bool               `json:"enabled"`
	AutoPaused         bool               `json:"autoPaused"`
	PauseReason        string             `json:"pauseReason"`
	CooldownUntil      *int64             `json:"cooldownUntil"`
	KeySuffix          string             `json:"keySuffix"`
	HealthStatus       model.HealthStatus `json:"healthStatus"`
	Kind               model.SnapshotKind `json:"kind"`
	PlanName           string             `json:"planName"`
	StatusText         string             `json:"statusText"`
	BillingMode        string             `json:"billingMode"`
	SubscriptionEndAt  *int64             `json:"subscriptionEndAt"`
	FetchedAt          int64              `json:"fetchedAt"`
	LastError          string             `json:"lastError"`
	Metadata           map[string]string  `json:"metadata"`
	RefreshIntervalSec int                `json:"refreshIntervalSec"`
	Metrics            []SummaryMetric    `json:"metrics"`
}

// AccountEvent represents a recent sync anomaly or alert history item shown in
// the account inspector timeline.
type AccountEvent struct {
	ID        string `json:"id"`
	Kind      string `json:"kind"`
	Severity  string `json:"severity"`
	Status    string `json:"status"`
	Title     string `json:"title"`
	Detail    string `json:"detail"`
	Timestamp int64  `json:"timestamp"`
}

// AccountDetailResponse extends SummaryAccount with trailing-24h availability
// and recent status/alert events for GET /api/v1/accounts/{id}.
type AccountDetailResponse struct {
	SummaryAccount
	Uptime24h    *float64       `json:"uptime24h"`
	RecentEvents []AccountEvent `json:"recentEvents"`
}

// SummaryKPIs is the dashboard headline count.
type SummaryKPIs struct {
	Total             int   `json:"total"`
	Enabled           int   `json:"enabled"`
	Warning           int   `json:"warning"`
	Critical          int   `json:"critical"`
	Stale             int   `json:"stale"`
	ActiveAlerts      int   `json:"activeAlerts"`
	AlertHistoryCount int   `json:"alertHistoryCount"`
	LatestAlertID     int64 `json:"latestAlertId"`
	// CacheHitRate is the share of today's read-path cache hits plus upstream
	// sync attempts that were served from the local cache (0..1). Null when
	// nothing has been recorded yet.
	CacheHitRate *float64 `json:"cacheHitRate"`
	// SyncSuccessRate24h is the trailing-24h share of successful upstream sync
	// attempts (excluding skipped_cooldown), in 0..1. Null when SyncTotal24h == 0.
	SyncSuccessRate24h *float64 `json:"syncSuccessRate24h"`
	SyncTotal24h       int64    `json:"syncTotal24h"`
	SyncFailed24h      int64    `json:"syncFailed24h"`
	// NextRefreshAt is the earliest scheduled refresh across enabled accounts
	// with a snapshot (Unix seconds). Null when no account can be scheduled.
	NextRefreshAt *int64 `json:"nextRefreshAt"`
}

// SummarySettings carries the web UI preferences mapped from a macOS backup.
type SummarySettings struct {
	Theme              string `json:"theme"`
	Appearance         string `json:"appearance"`
	Density            string `json:"density"`
	BackgroundMaterial string `json:"backgroundMaterial"`
}

// VersionResponse is the GET /api/v1/version contract. Latest is null when the
// Docker Hub lookup failed or the running build is not a release version.
type VersionResponse struct {
	Current         string  `json:"current"`
	Latest          *string `json:"latest"`
	UpdateAvailable bool    `json:"updateAvailable"`
	Image           string  `json:"image"`
}

// SummaryResponse is the locked GET /api/v1/summary contract.
type SummaryResponse struct {
	Version     string           `json:"version"`
	Accounts    []SummaryAccount `json:"accounts"`
	KPIs        SummaryKPIs      `json:"kpis"`
	Settings    SummarySettings  `json:"settings"`
	RefreshedAt int64            `json:"refreshedAt"`
}

// CredentialDTO is the admin credential view (never contains plaintext).
type CredentialDTO struct {
	ID                 string            `json:"id"`
	Name               string            `json:"name"`
	ProviderID         string            `json:"providerId"`
	CredentialKind     string            `json:"credentialKind"`
	KeySuffix          string            `json:"keySuffix"`
	MaskedSecret       string            `json:"maskedSecret"`
	Metadata           map[string]string `json:"metadata"`
	SortOrder          int               `json:"sortOrder"`
	Enabled            bool              `json:"enabled"`
	AutoPaused         bool              `json:"autoPaused"`
	PauseReason        string            `json:"pauseReason"`
	RefreshIntervalSec int               `json:"refreshIntervalSec"`
	CreatedAt          int64             `json:"createdAt"`
	UpdatedAt          int64             `json:"updatedAt"`
}

func credentialDTO(credential model.Credential) CredentialDTO {
	metadata := credential.Metadata
	if metadata == nil {
		metadata = map[string]string{}
	}
	return CredentialDTO{
		ID:                 credential.ID,
		Name:               credential.Name,
		ProviderID:         credential.ProviderID,
		CredentialKind:     credential.CredentialKind,
		KeySuffix:          credential.KeySuffix(),
		MaskedSecret:       credential.SecretMasked,
		Metadata:           metadata,
		SortOrder:          credential.SortOrder,
		Enabled:            credential.Enabled,
		AutoPaused:         credential.AutoPaused,
		PauseReason:        credential.PauseReason,
		RefreshIntervalSec: credential.RefreshIntervalSec,
		CreatedAt:          credential.CreatedAt,
		UpdatedAt:          credential.UpdatedAt,
	}
}

// HealthResponse is the Docker HEALTHCHECK contract.
type HealthResponse struct {
	Status    string `json:"status"`
	DB        string `json:"db"`
	UptimeSec int64  `json:"uptimeSec"`
}
