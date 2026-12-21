package providers

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/mytoken/server/internal/model"
)

type capabilitiesDocument struct {
	SchemaVersion    int `json:"schemaVersion"`
	HealthThresholds struct {
		WarningUsedPercent  float64 `json:"warningUsedPercent"`
		CriticalUsedPercent float64 `json:"criticalUsedPercent"`
	} `json:"healthThresholds"`
	Providers []capabilityProvider `json:"providers"`
}

type capabilityProvider struct {
	ProviderID      string              `json:"providerId"`
	CredentialKinds []string            `json:"credentialKinds"`
	Variants        []capabilityVariant `json:"variants"`
	Capabilities    capabilityFlags     `json:"capabilities"`
}

type capabilityVariant struct {
	VariantID    string          `json:"variantId"`
	DisplayName  string          `json:"displayName"`
	Capabilities capabilityFlags `json:"capabilities"`
}

type capabilityFlags struct {
	FiveHour       bool `json:"fiveHour"`
	Weekly         bool `json:"weekly"`
	Balance        bool `json:"balance"`
	RemainingQuota bool `json:"remainingQuota"`
	ResetTime      bool `json:"resetTime"`
}

func loadCapabilities(t *testing.T) capabilitiesDocument {
	t.Helper()
	path := filepath.Join("..", "..", "..", "..", "shared", "provider-contracts", "provider-capabilities.json")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read provider capabilities: %v", err)
	}
	var document capabilitiesDocument
	if err := json.Unmarshal(raw, &document); err != nil {
		t.Fatalf("decode provider capabilities: %v", err)
	}
	return document
}

func TestCapabilityMatrixMatchesSharedContract(t *testing.T) {
	document := loadCapabilities(t)
	if document.SchemaVersion != 1 {
		t.Fatalf("schemaVersion = %d", document.SchemaVersion)
	}
	if document.HealthThresholds.WarningUsedPercent != model.DefaultWarningUsedPercent ||
		document.HealthThresholds.CriticalUsedPercent != model.DefaultCriticalUsedPercent {
		t.Fatalf("health thresholds = %+v, want %v/%v", document.HealthThresholds,
			model.DefaultWarningUsedPercent, model.DefaultCriticalUsedPercent)
	}

	wantKinds := map[string][]string{
		"routin":      {"bearerAPIKey"},
		"deepseek":    {"apiKey"},
		"glm":         {"apiKey"},
		"volcengine":  {"accessKeyPair"},
		"newAPI":      {"bearerAPIKey"},
		"commandCode": {"bearerAPIKey"},
		"xiaomi":      {"bearerAPIKey"},
		"opencode":    {"bearerAPIKey"},
		"stepfun":     {"apiKey"},
		"minimax":     {"apiKey"},
		"opendesign":  {"apiKey"},
		"grsai":       {"apiKey"},
	}
	wantFlags := map[string]capabilityFlags{
		"routin":      {FiveHour: true, Weekly: true, Balance: false, RemainingQuota: true, ResetTime: true},
		"deepseek":    {FiveHour: false, Weekly: false, Balance: true, RemainingQuota: false, ResetTime: false},
		"glm":         {FiveHour: true, Weekly: true, Balance: false, RemainingQuota: true, ResetTime: true},
		"volcengine":  {FiveHour: true, Weekly: true, Balance: false, RemainingQuota: true, ResetTime: true},
		"newAPI":      {FiveHour: false, Weekly: false, Balance: true, RemainingQuota: true, ResetTime: false},
		"commandCode": {FiveHour: true, Weekly: true, Balance: true, RemainingQuota: true, ResetTime: true},
		"xiaomi":      {FiveHour: true, Weekly: false, Balance: true, RemainingQuota: true, ResetTime: true},
		"opencode":    {FiveHour: true, Weekly: true, Balance: false, RemainingQuota: true, ResetTime: true},
		"stepfun":     {FiveHour: false, Weekly: false, Balance: true, RemainingQuota: true, ResetTime: true},
		"minimax":     {FiveHour: true, Weekly: true, Balance: true, RemainingQuota: true, ResetTime: true},
		"opendesign":  {FiveHour: true, Weekly: true, Balance: true, RemainingQuota: true, ResetTime: true},
		"grsai":       {FiveHour: false, Weekly: false, Balance: true, RemainingQuota: false, ResetTime: false},
	}
	wantVariants := map[string][]string{
		"volcengine": {"agentPlan", "codingPlan"},
		"xiaomi":     {"api", "plan"},
		"stepfun":    {"api", "plan"},
		"minimax":    {"plan", "api"},
	}

	if len(document.Providers) != len(model.SupportedProviderIDs) {
		t.Fatalf("providers = %d, want %d", len(document.Providers), len(model.SupportedProviderIDs))
	}
	seen := make(map[string]bool, len(document.Providers))
	for _, provider := range document.Providers {
		if seen[provider.ProviderID] {
			t.Fatalf("duplicate provider %q", provider.ProviderID)
		}
		seen[provider.ProviderID] = true
		if !model.IsSupportedProviderID(provider.ProviderID) {
			t.Fatalf("unsupported provider %q", provider.ProviderID)
		}
		if want := wantFlags[provider.ProviderID]; provider.Capabilities != want {
			t.Errorf("%s capabilities = %+v, want %+v", provider.ProviderID, provider.Capabilities, want)
		}
		kinds := wantKinds[provider.ProviderID]
		if len(provider.CredentialKinds) != len(kinds) {
			t.Errorf("%s credentialKinds = %v, want %v", provider.ProviderID, provider.CredentialKinds, kinds)
		} else {
			for index := range kinds {
				if provider.CredentialKinds[index] != kinds[index] {
					t.Errorf("%s credentialKinds = %v, want %v", provider.ProviderID, provider.CredentialKinds, kinds)
					break
				}
			}
		}
		wantVariantIDs := wantVariants[provider.ProviderID]
		if len(provider.Variants) != len(wantVariantIDs) {
			t.Errorf("%s variants = %d, want %d", provider.ProviderID, len(provider.Variants), len(wantVariantIDs))
			continue
		}
		for index, variant := range provider.Variants {
			if variant.VariantID != wantVariantIDs[index] {
				t.Errorf("%s variant[%d] = %q, want %q", provider.ProviderID, index, variant.VariantID, wantVariantIDs[index])
			}
			if variant.DisplayName == "" {
				t.Errorf("%s variant %q has no displayName", provider.ProviderID, variant.VariantID)
			}
		}
	}
	for _, providerID := range model.SupportedProviderIDs {
		if !seen[providerID] {
			t.Errorf("capability contract is missing %s", providerID)
		}
	}
}

func TestFixtureMetricsNeverFabricateValues(t *testing.T) {
	document := loadCapabilities(t)
	flags := make(map[string]capabilityFlags, len(document.Providers))
	for _, provider := range document.Providers {
		flags[provider.ProviderID] = provider.Capabilities
	}
	files := loadFixtureFiles(t)
	for providerID, fixture := range files {
		providerFlags := flags[providerID]
		for _, testCase := range fixture.Cases {
			for _, metric := range testCase.Expected.Metrics {
				switch model.MetricSemantic(metric.Semantic) {
				case model.SemanticUsedQuota:
					if metric.UsedPercent == nil {
						t.Errorf("%s/%s metric %s: usedQuota without usedPercent", providerID, testCase.Name, metric.ID)
					}
					if metric.BalanceValue != nil || metric.Value != nil {
						t.Errorf("%s/%s metric %s: usedQuota also sets balance/value", providerID, testCase.Name, metric.ID)
					}
				case model.SemanticBalance:
					if metric.BalanceValue == nil {
						t.Errorf("%s/%s metric %s: balance without balanceValue", providerID, testCase.Name, metric.ID)
					}
					if metric.UsedPercent != nil || metric.Value != nil {
						t.Errorf("%s/%s metric %s: balance also sets usedPercent/value", providerID, testCase.Name, metric.ID)
					}
				case model.SemanticValue, model.SemanticStatus:
					if metric.Value == nil {
						t.Errorf("%s/%s metric %s: %s without value", providerID, testCase.Name, metric.ID, metric.Semantic)
					}
					if metric.UsedPercent != nil || metric.BalanceValue != nil {
						t.Errorf("%s/%s metric %s: %s also sets usedPercent/balanceValue", providerID, testCase.Name, metric.ID, metric.Semantic)
					}
				default:
					t.Errorf("%s/%s metric %s: unknown semantic %q", providerID, testCase.Name, metric.ID, metric.Semantic)
				}
				if !providerFlags.ResetTime && metric.ResetAt != nil {
					t.Errorf("%s/%s metric %s: contract says resetTime=false but fixture has resetAt", providerID, testCase.Name, metric.ID)
				}
				if !providerFlags.FiveHour && (metric.ID == "fiveHour" || metric.ID == "five-hour") {
					t.Errorf("%s/%s metric %s: contract says fiveHour=false", providerID, testCase.Name, metric.ID)
				}
			}
		}
	}
	if metrics := files["deepseek"].Cases[0].Expected.Metrics; len(metrics) > 0 {
		for _, metric := range metrics {
			if metric.UsedPercent != nil {
				t.Errorf("deepseek is balance-only but fixture fabricates usedPercent on %s", metric.ID)
			}
		}
	}
	newAPIMetrics := files["newAPI"].Cases[0].Expected.Metrics
	hasQuotaPercent := false
	for _, metric := range newAPIMetrics {
		if metric.ID == "quota-progress" && metric.UsedPercent != nil {
			hasQuotaPercent = true
		}
	}
	if !hasQuotaPercent {
		t.Error("newAPI declares remainingQuota but the fixture has no usedPercent quota metric")
	}
}

type credentialFixture struct {
	SchemaVersion  int               `json:"schemaVersion"`
	CredentialID   string            `json:"credentialId"`
	ProviderID     string            `json:"providerId"`
	CredentialKind string            `json:"credentialKind"`
	Metadata       map[string]string `json:"metadata"`
}

func TestCredentialFixtureCoverage(t *testing.T) {
	dir := filepath.Join("..", "..", "..", "..", "shared", "fixtures", "credentials")
	paths, err := filepath.Glob(filepath.Join(dir, "*.json"))
	if err != nil {
		t.Fatalf("glob credential fixtures: %v", err)
	}
	byProvider := make(map[string]credentialFixture, len(paths))
	for _, path := range paths {
		raw, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("read credential fixture %s: %v", path, err)
		}
		var fixture credentialFixture
		if err := json.Unmarshal(raw, &fixture); err != nil {
			t.Fatalf("decode credential fixture %s: %v", path, err)
		}
		byProvider[fixture.ProviderID] = fixture
	}

	// This is the current shared-fixture coverage. New credential fixtures
	// should be added to this map, not silently ignored.
	covered := map[string]bool{"routin": true, "deepseek": true, "glm": true, "volcengine": true}
	for providerID := range covered {
		if _, ok := byProvider[providerID]; !ok {
			t.Errorf("expected credential fixture for %s", providerID)
		}
	}
	for _, providerID := range model.SupportedProviderIDs {
		if _, ok := byProvider[providerID]; !ok && !covered[providerID] {
			t.Logf("shared credential fixture coverage gap: %s (provider response fixture is the source)", providerID)
		}
	}

	files := loadFixtureFiles(t)
	for providerID, fixture := range files {
		credential, ok := byProvider[providerID]
		if !ok {
			continue
		}
		testCase := fixture.Cases[0]
		if credential.CredentialKind != testCase.Credential.CredentialKind {
			t.Errorf("%s credential fixture kind = %q, response fixture kind = %q",
				providerID, credential.CredentialKind, testCase.Credential.CredentialKind)
		}
		for key, value := range credential.Metadata {
			if got := testCase.Credential.Metadata[key]; got != value {
				t.Errorf("%s credential fixture metadata.%s = %q, response fixture = %q", providerID, key, value, got)
			}
		}
	}
}
