package providers

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func TestRegisterDefaultsRegistersAllProviders(t *testing.T) {
	registry := model.NewRegistry()
	if err := RegisterDefaults(registry); err != nil {
		t.Fatalf("RegisterDefaults: %v", err)
	}
	ids := registry.IDs()
	if len(ids) != len(model.SupportedProviderIDs) {
		t.Fatalf("registered IDs = %v", ids)
	}
	for _, providerID := range model.SupportedProviderIDs {
		provider, ok := registry.Get(providerID)
		if !ok {
			t.Fatalf("%s is not registered", providerID)
		}
		if provider.ID() != providerID {
			t.Errorf("%s adapter reports ID %q", providerID, provider.ID())
		}
	}
	if err := RegisterDefaults(registry); err == nil {
		t.Fatal("duplicate registration succeeded")
	}
}

func TestMetadataValidation(t *testing.T) {
	cases := []struct {
		name       string
		providerID string
		deps       Dependencies
		credential model.Credential
		secret     string
	}{
		{
			name:       "newAPI_missing_baseURL",
			providerID: "newAPI",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"userID": "7"}},
			secret:     "sk-test",
		},
		{
			name:       "newAPI_missing_userID",
			providerID: "newAPI",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"baseURL": "https://newapi.example.com"}},
			secret:     "sk-test",
		},
		{
			name:       "newAPI_relative_baseURL",
			providerID: "newAPI",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"baseURL": "/api", "userID": "7"}},
			secret:     "sk-test",
		},
		{
			name:       "newAPI_private_baseURL_blocked",
			providerID: "newAPI",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"baseURL": "http://127.0.0.1:8080", "userID": "7"}},
			secret:     "sk-test",
		},
		{
			name:       "volcengine_missing_accessKeyID",
			providerID: "volcengine",
			credential: model.Credential{CredentialKind: "accessKeyPair", Metadata: map[string]string{"region": "cn-beijing", "planType": "coding"}},
			secret:     "secret",
		},
		{
			name:       "volcengine_missing_region",
			providerID: "volcengine",
			credential: model.Credential{CredentialKind: "accessKeyPair", Metadata: map[string]string{"accessKeyID": "AK", "planType": "coding"}},
			secret:     "secret",
		},
		{
			name:       "volcengine_bad_planType",
			providerID: "volcengine",
			credential: model.Credential{CredentialKind: "accessKeyPair", Metadata: map[string]string{"accessKeyID": "AK", "region": "cn-beijing", "planType": "team"}},
			secret:     "secret",
		},
		{
			name:       "routin_bad_usageKind",
			providerID: "routin",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"usageKind": "monthly"}},
			secret:     "plan-test-0001",
		},
		{
			name:       "xiaomi_bad_usageKind",
			providerID: "xiaomi",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"usageKind": "monthly"}},
			secret:     "sk-test",
		},
		{
			name:       "xiaomi_key_mode_mismatch",
			providerID: "xiaomi",
			credential: model.Credential{CredentialKind: "bearerAPIKey", Metadata: map[string]string{"usageKind": "plan"}},
			secret:     "sk-test",
		},
		{
			name:       "minimax_bad_usageKind",
			providerID: "minimax",
			credential: model.Credential{CredentialKind: "apiKey", Metadata: map[string]string{"usageKind": "plan2"}},
			secret:     "sk-test",
		},
		{
			name:       "opendesign_unknown_metadata",
			providerID: "opendesign",
			credential: model.Credential{CredentialKind: "apiKey", Metadata: map[string]string{"usageKind": "plan", "evil": "x"}},
			secret:     "vela_ctrl_test",
		},
		{
			name:       "deepseek_bad_threshold",
			providerID: "deepseek",
			credential: model.Credential{CredentialKind: "apiKey", Metadata: map[string]string{"balanceWarningThreshold": "-1"}},
			secret:     "sk-test",
		},
		{
			name:       "glm_bad_baseURL_scheme",
			providerID: "glm",
			credential: model.Credential{CredentialKind: "apiKey", Metadata: map[string]string{"baseURL": "ftp://glm.example.com"}},
			secret:     "sk-test",
		},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			dependencies := testCase.deps
			dependencies.HTTPClient = &http.Client{}
			dependencies.AllowPrivateUpstream = false
			provider := newProviderWithDependencies(t, testCase.providerID, dependencies)
			credential := testCase.credential
			credential.ID = "metadata-credential"
			credential.ProviderID = testCase.providerID
			_, err := provider.Fetch(context.Background(), credential, testCase.secret)
			if err == nil {
				t.Fatal("Fetch accepted invalid metadata")
			}
			kind, typed := model.KindOf(err)
			if !typed || kind != model.ErrorInvalidCredential {
				t.Fatalf("error = %v (kind %q, typed %v), want invalid_credential", err, kind, typed)
			}
		})
	}
}

func TestMinimaxUsageKindValidatedInProviderAdapter(t *testing.T) {
	for _, usageKind := range []string{"", "api", "plan"} {
		credential := model.Credential{
			ID:             "minimax-credential",
			ProviderID:     "minimax",
			CredentialKind: "apiKey",
			Metadata:       map[string]string{"usageKind": usageKind},
		}
		if _, err := providerMetadata(credential, false); err != nil {
			t.Fatalf("minimax usageKind %q rejected: %v", usageKind, err)
		}
	}
	credential := model.Credential{
		ID:             "minimax-credential",
		ProviderID:     "minimax",
		CredentialKind: "apiKey",
		Metadata:       map[string]string{"usageKind": "plan2"},
	}
	_, err := providerMetadata(credential, false)
	kind, typed := model.KindOf(err)
	if !typed || kind != model.ErrorInvalidCredential || !strings.Contains(err.Error(), "minimax usageKind must be api|plan") {
		t.Fatalf("error = %v (kind %q typed %v)", err, kind, typed)
	}
}

func TestAdapterErrorsDoNotLeakSecrets(t *testing.T) {
	secret := "sk-very-secret-value-9f2a"
	server := newStatusServer(t, http.StatusUnauthorized, "")
	defer server.Close()
	credential := model.Credential{
		ID:             "leak-credential",
		ProviderID:     "deepseek",
		CredentialKind: "apiKey",
		Metadata:       map[string]string{},
	}
	provider := NewDeepSeek(Dependencies{HTTPClient: server.Client(), BaseURL: server.URL})
	_, err := provider.Fetch(context.Background(), credential, secret)
	if err == nil {
		t.Fatal("Fetch succeeded")
	}
	if strings.Contains(err.Error(), secret) {
		t.Fatalf("error leaked the secret: %v", err)
	}
}

func TestProviderSSRFUnconditionallyBlocksMetadataAndLANHosts(t *testing.T) {
	metadataTargets := []string{
		"http://169.254.169.254/latest/meta-data",
		"http://[::ffff:169.254.169.254]/latest/meta-data",
		"http://[fe80::1]/latest/meta-data",
		"http://100.100.100.200/latest/meta-data",
		"http://0.0.0.0:8080/api",
	}
	for _, target := range metadataTargets {
		for _, allowPrivate := range []bool{false, true} {
			if _, err := resolveBaseURL(target, "", allowPrivate); err == nil {
				t.Fatalf("resolveBaseURL(%q, allowPrivate=%v) must reject metadata/unspecified address", target, allowPrivate)
			}
			provider := NewNewAPI(Dependencies{AllowPrivateUpstream: allowPrivate})
			cred := model.Credential{
				ID:             "ssrf-cred",
				ProviderID:     "newAPI",
				CredentialKind: "bearerAPIKey",
				Metadata:       map[string]string{"baseURL": target, "userID": "1"},
			}
			if _, err := provider.Fetch(context.Background(), cred, "sk-test"); err == nil {
				t.Fatalf("newAPI.Fetch(%q, allowPrivate=%v) must fail", target, allowPrivate)
			}
		}
	}

	privateOnly := []string{
		"http://127.0.0.1:8080",
		"http://10.0.0.5:3000",
		"http://newapi:3000",
		"http://nas.local:8080",
	}
	for _, target := range privateOnly {
		if _, err := resolveBaseURL(target, "", false); err == nil {
			t.Fatalf("resolveBaseURL(%q, allowPrivate=false) must fail", target)
		}
		if _, err := resolveBaseURL(target, "", true); err != nil {
			t.Fatalf("resolveBaseURL(%q, allowPrivate=true) failed: %v", target, err)
		}
	}
}

func TestCommandCodeCombinesBalanceAndUsedQuotaHealth(t *testing.T) {
	serveCommandCode := func(t *testing.T, monthlyRemaining float64, fiveHourUsed float64) model.Snapshot {
		t.Helper()
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", "application/json")
			switch {
			case r.URL.Path == "/alpha/whoami":
				_ = json.NewEncoder(w).Encode(map[string]any{
					"user": map[string]any{"id": "u1", "userName": "u"},
					"org":  map[string]any{"id": "o1", "login": "acme"},
				})
			case r.URL.Path == "/alpha/billing/credits":
				_ = json.NewEncoder(w).Encode(map[string]any{
					"credits": map[string]any{
						"planId":           "individual-pro", // $30/mo plan
						"monthlyCredits":   monthlyRemaining,
						"purchasedCredits": 0,
						"freeCredits":      0,
					},
					"windowLimits": map[string]any{
						"limited": true,
						"fiveHour": map[string]any{
							"used":    fiveHourUsed,
							"cap":     10.0,
							"resetAt": 1796101200000,
						},
					},
				})
			case r.URL.Path == "/alpha/billing/subscriptions":
				_ = json.NewEncoder(w).Encode(map[string]any{
					"data": map[string]any{
						"planId":           "individual-pro",
						"status":           "active",
						"currentPeriodEnd": "2026-12-01T00:00:00Z",
					},
				})
			case r.URL.Path == "/alpha/usage/summary":
				_ = json.NewEncoder(w).Encode(map[string]any{
					"totalCost":  30.0 - monthlyRemaining,
					"totalCount": 100,
				})
			case r.URL.Path == "/provider/v1/models":
				_ = json.NewEncoder(w).Encode(map[string]any{"data": []any{}})
			default:
				http.NotFound(w, r)
			}
		}))
		t.Cleanup(server.Close)

		provider := NewCommandCode(Dependencies{
			HTTPClient:           server.Client(),
			BaseURL:              server.URL,
			AllowPrivateUpstream: true,
		})
		cred := model.Credential{ID: "cc-1", ProviderID: "commandCode", CredentialKind: "bearerAPIKey"}
		snapshot, err := provider.Fetch(context.Background(), cred, "sk-cc")
		if err != nil {
			t.Fatalf("CommandCode Fetch: %v", err)
		}
		return snapshot
	}

	// $0.68 remaining on $30 Pro plan => 97.73% used -> must be HealthCritical even though balance > 0!
	criticalSnap := serveCommandCode(t, 0.68, 1.0)
	if criticalSnap.HealthStatus != model.HealthCritical {
		t.Fatalf("97.73%% used health = %q, want critical", criticalSnap.HealthStatus)
	}

	// $4.50 remaining on $30 Pro plan => 85% used -> HealthWarning.
	warningSnap := serveCommandCode(t, 4.5, 1.0)
	if warningSnap.HealthStatus != model.HealthWarning {
		t.Fatalf("85%% used health = %q, want warning", warningSnap.HealthStatus)
	}

	// Low monthly usage (10%) but 5h window at 96% -> HealthCritical from 5h metric.
	windowCriticalSnap := serveCommandCode(t, 27.0, 9.6)
	if windowCriticalSnap.HealthStatus != model.HealthCritical {
		t.Fatalf("96%% five-hour window health = %q, want critical", windowCriticalSnap.HealthStatus)
	}
}
