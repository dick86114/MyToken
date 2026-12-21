package api

import (
	"context"
	"encoding/json"
	"net/http"
	"testing"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

func TestSummarySyncHealthKPIs(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	ctx := context.Background()

	// 1. Fresh empty DB: syncTotal24h == 0, syncFailed24h == 0, syncSuccessRate24h == nil
	resp := env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie)
	if resp.Code != http.StatusOK {
		t.Fatalf("GET /api/v1/summary status = %d", resp.Code)
	}
	var emptyPayload struct {
		KPIs SummaryKPIs `json:"kpis"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&emptyPayload); err != nil {
		t.Fatalf("decode empty summary: %v", err)
	}
	if emptyPayload.KPIs.SyncTotal24h != 0 || emptyPayload.KPIs.SyncFailed24h != 0 {
		t.Fatalf("empty counts = %+v, want 0/0", emptyPayload.KPIs)
	}
	if emptyPayload.KPIs.SyncSuccessRate24h != nil {
		t.Fatalf("empty syncSuccessRate24h = %v, want nil", *emptyPayload.KPIs.SyncSuccessRate24h)
	}

	// 2. Seed credential + mixed sync_audit_logs (within 24h, skipped_cooldown, >24h)
	secret, err := env.cipher.EncryptString("sk-sync-health-test")
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	nowUnix := env.now.Unix()
	cred := model.Credential{
		ID:                 "cred-sync-kpi",
		Name:               "Sync KPI",
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    secret,
		SecretMasked:       "sk-****test",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          nowUnix,
		UpdatedAt:          nowUnix,
	}
	if err := env.store.CreateCredential(ctx, env.ws(), &cred); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}

	rows := []storage.SyncAuditLog{
		{CredentialID: cred.ID, TriggerType: "scheduled", Status: "error", DurationMS: 12, CreatedAt: nowUnix - 90000},
		{CredentialID: cred.ID, TriggerType: "manual", Status: "skipped_cooldown", DurationMS: 0, CreatedAt: nowUnix - 500},
		{CredentialID: cred.ID, TriggerType: "scheduled", Status: "ok", DurationMS: 10, CreatedAt: nowUnix - 400},
		{CredentialID: cred.ID, TriggerType: "scheduled", Status: "ok", DurationMS: 11, CreatedAt: nowUnix - 300},
		{CredentialID: cred.ID, TriggerType: "scheduled", Status: "ok", DurationMS: 12, CreatedAt: nowUnix - 200},
		{CredentialID: cred.ID, TriggerType: "scheduled", Status: "rate_limited", DurationMS: 15, CreatedAt: nowUnix - 100},
	}
	for _, row := range rows {
		if _, err := env.store.AppendSyncAudit(ctx, env.ws(), row); err != nil {
			t.Fatalf("AppendSyncAudit: %v", err)
		}
	}

	resp2 := env.do(http.MethodGet, "/api/v1/summary", nil, env.cookie)
	if resp2.Code != http.StatusOK {
		t.Fatalf("GET /api/v1/summary populated status = %d", resp2.Code)
	}
	var filledPayload struct {
		KPIs SummaryKPIs `json:"kpis"`
	}
	if err := json.NewDecoder(resp2.Body).Decode(&filledPayload); err != nil {
		t.Fatalf("decode populated summary: %v", err)
	}
	if filledPayload.KPIs.SyncTotal24h != 4 || filledPayload.KPIs.SyncFailed24h != 1 {
		t.Fatalf("counts = total:%d failed:%d, want total:4 failed:1", filledPayload.KPIs.SyncTotal24h, filledPayload.KPIs.SyncFailed24h)
	}
	if filledPayload.KPIs.SyncSuccessRate24h == nil || *filledPayload.KPIs.SyncSuccessRate24h != 0.75 {
		t.Fatalf("syncSuccessRate24h = %v, want 0.75", filledPayload.KPIs.SyncSuccessRate24h)
	}
	if filledPayload.KPIs.CacheHitRate == nil {
		t.Fatalf("cacheHitRate should remain preserved for compatibility")
	}
}
