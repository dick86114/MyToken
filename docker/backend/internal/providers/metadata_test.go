package providers

import (
	"context"
	"net/http"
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
