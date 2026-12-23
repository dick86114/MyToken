package model

import (
	"strings"
	"testing"
)

func validProviderMetadataFixtures() map[string]map[string]string {
	return map[string]map[string]string{
		"routin":      {"usageKind": "periodic"},
		"deepseek":    {},
		"glm":         {"baseURL": "https://glm.example.com"},
		"volcengine":  {"accessKeyID": "AKIDTEST", "region": "cn-beijing", "planType": "coding"},
		"newAPI":      {"baseURL": "https://newapi.example.com", "userID": "7"},
		"commandCode": {},
		"xiaomi":      {"usageKind": "plan"},
		"opencode":    {},
		"stepfun":     {"usageKind": "api"},
		"minimax":     {"usageKind": "plan"},
		"opendesign":  {"workspaceId": "ws-123"},
		"grsai":       {},
	}
}

func cloneMetadata(source map[string]string) map[string]string {
	cloned := make(map[string]string, len(source)+1)
	for key, value := range source {
		cloned[key] = value
	}
	return cloned
}

func TestValidateProviderMetadataCoversAllProviders(t *testing.T) {
	if len(SupportedProviderIDs) != 12 {
		t.Fatalf("supported provider count = %d, want 12", len(SupportedProviderIDs))
	}
	validFixtures := validProviderMetadataFixtures()
	commonInvalid := []struct {
		name   string
		mutate func(map[string]string)
	}{
		{"unknown key", func(m map[string]string) { m["evil"] = "x" }},
		{"negative threshold", func(m map[string]string) { m["balanceWarningThreshold"] = "-1" }},
		{"non-numeric threshold", func(m map[string]string) { m["balanceWarningThreshold"] = "abc" }},
		{"relative baseURL", func(m map[string]string) { m["baseURL"] = "/api" }},
		{"ftp baseURL", func(m map[string]string) { m["baseURL"] = "ftp://glm.example.com" }},
		{"baseURL credentials", func(m map[string]string) { m["baseURL"] = "https://user:pass@glm.example.com" }},
		{"zero userID", func(m map[string]string) { m["userID"] = "0" }},
		{"non-numeric userID", func(m map[string]string) { m["userID"] = "seven" }},
	}

	for _, providerID := range SupportedProviderIDs {
		providerID := providerID
		t.Run(providerID, func(t *testing.T) {
			valid, ok := validFixtures[providerID]
			if !ok {
				t.Fatalf("missing valid metadata fixture for %s", providerID)
			}
			if err := ValidateProviderMetadata(providerID, valid); err != nil {
				t.Fatalf("valid metadata rejected: %v", err)
			}
			for _, testCase := range commonInvalid {
				metadata := cloneMetadata(valid)
				testCase.mutate(metadata)
				if err := ValidateProviderMetadata(providerID, metadata); err == nil {
					t.Errorf("%s: %s metadata was accepted", providerID, testCase.name)
				}
			}
		})
	}
}

func TestValidateProviderMetadataProviderSpecificRules(t *testing.T) {
	cases := []struct {
		name       string
		providerID string
		metadata   map[string]string
		wantError  string
	}{
		{"newAPI missing baseURL", "newAPI", map[string]string{"userID": "7"}, "newAPI requires metadata.baseURL"},
		{"newAPI missing userID", "newAPI", map[string]string{"baseURL": "https://newapi.example.com"}, "newAPI requires a positive metadata.userID"},
		{"newAPI zero userID", "newAPI", map[string]string{"baseURL": "https://newapi.example.com", "userID": "0"}, "userID must be a positive integer"},
		{"volcengine missing accessKeyID", "volcengine", map[string]string{"region": "cn-beijing", "planType": "coding"}, "volcengine requires metadata.accessKeyID"},
		{"volcengine missing region", "volcengine", map[string]string{"accessKeyID": "AK", "planType": "coding"}, "volcengine requires metadata.region"},
		{"volcengine bad planType", "volcengine", map[string]string{"accessKeyID": "AK", "region": "cn-beijing", "planType": "personal"}, "volcengine requires metadata.planType"},
		{"xiaomi bad usageKind", "xiaomi", map[string]string{"usageKind": "monthly"}, "xiaomi usageKind must be api|plan"},
		{"stepfun bad usageKind", "stepfun", map[string]string{"usageKind": "monthly"}, "stepfun usageKind must be api|plan"},
		{"minimax bad usageKind", "minimax", map[string]string{"usageKind": "foo"}, "minimax usageKind must be api|plan"},
		{"minimax plan2 usageKind", "minimax", map[string]string{"usageKind": "plan2"}, "minimax usageKind must be api|plan"},
		{"routin bad usageKind", "routin", map[string]string{"usageKind": "monthly"}, "routin usageKind must be periodic|tokenPack"},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			err := ValidateProviderMetadata(testCase.providerID, testCase.metadata)
			if err == nil || !strings.Contains(err.Error(), testCase.wantError) {
				t.Fatalf("error = %v, want substring %q", err, testCase.wantError)
			}
		})
	}

	valid := []struct {
		name       string
		providerID string
		metadata   map[string]string
	}{
		{"minimax api", "minimax", map[string]string{"usageKind": "api"}},
		{"minimax plan", "minimax", map[string]string{"usageKind": "plan"}},
		{"minimax omitted usageKind", "minimax", map[string]string{}},
		{"xiaomi omitted usageKind", "xiaomi", map[string]string{}},
		{"stepfun omitted usageKind", "stepfun", map[string]string{}},
		{"routin tokenPack", "routin", map[string]string{"usageKind": "tokenPack"}},
		{"routin omitted usageKind", "routin", map[string]string{}},
		{"volcengine planType uppercase", "volcengine", map[string]string{"accessKeyID": "AK", "region": "cn-beijing", "planType": "CODING"}},
		{"volcengine agent default", "volcengine", map[string]string{"accessKeyID": "AK", "region": "cn-beijing", "planType": "agent"}},
		{"opendesign ignores usageKind", "opendesign", map[string]string{"usageKind": "plan"}},
	}
	for _, testCase := range valid {
		t.Run(testCase.name, func(t *testing.T) {
			if err := ValidateProviderMetadata(testCase.providerID, testCase.metadata); err != nil {
				t.Fatalf("valid metadata rejected: %v", err)
			}
		})
	}
}
