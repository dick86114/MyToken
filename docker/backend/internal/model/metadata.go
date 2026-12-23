package model

import (
	"fmt"
	"net/url"
	"slices"
	"strconv"
	"strings"
)

// ProviderMetadataAllowlist is the single authoritative field whitelist for
// provider credential metadata. It is shared by credential create/update,
// ConfigurationBackupV1 import, LAN transfer import and the provider adapters,
// so a credential accepted by one path can never be rejected by another.
var ProviderMetadataAllowlist = []string{
	"accessKeyID",
	"balanceWarningThreshold",
	"baseURL",
	"region",
	"planType",
	"usageKind",
	"userID",
	"websiteURL",
	"workspaceId",
}

// IsAllowedProviderMetadataKey reports whether key is in the allowlist.
func IsAllowedProviderMetadataKey(key string) bool {
	return slices.Contains(ProviderMetadataAllowlist, key)
}

// ValidateProviderMetadata is the single authoritative validation of provider
// credential metadata rules (allowed keys, field types, required fields and the
// per-provider enum values). Network-aware base URL policy (private/LAN
// resolution) remains in the provider adapters because it depends on the
// deployment's MYTOKEN_ALLOW_PRIVATE_UPSTREAM setting.
func ValidateProviderMetadata(providerID string, metadata map[string]string) error {
	for key := range metadata {
		if !IsAllowedProviderMetadataKey(key) {
			return fmt.Errorf("metadata.%s is not allowed", key)
		}
	}
	if raw := strings.TrimSpace(metadata["balanceWarningThreshold"]); raw != "" {
		value, err := strconv.ParseFloat(raw, 64)
		if err != nil || value < 0 {
			return fmt.Errorf("balanceWarningThreshold must be a non-negative number")
		}
	}
	if raw := strings.TrimSpace(metadata["baseURL"]); raw != "" {
		parsed, err := url.Parse(raw)
		if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.Host == "" {
			return fmt.Errorf("baseURL must be an absolute http(s) URL")
		}
		if parsed.User != nil {
			return fmt.Errorf("baseURL must not contain credentials")
		}
	}
	userID := strings.TrimSpace(metadata["userID"])
	if userID != "" {
		value, err := strconv.ParseInt(userID, 10, 64)
		if err != nil || value <= 0 {
			return fmt.Errorf("userID must be a positive integer")
		}
	}
	usageKind := strings.TrimSpace(metadata["usageKind"])
	planType := strings.ToLower(strings.TrimSpace(metadata["planType"]))
	switch providerID {
	case "newAPI":
		if strings.TrimSpace(metadata["baseURL"]) == "" {
			return fmt.Errorf("newAPI requires metadata.baseURL")
		}
		if userID == "" {
			return fmt.Errorf("newAPI requires a positive metadata.userID")
		}
	case "volcengine":
		if strings.TrimSpace(metadata["accessKeyID"]) == "" {
			return fmt.Errorf("volcengine requires metadata.accessKeyID")
		}
		if strings.TrimSpace(metadata["region"]) == "" {
			return fmt.Errorf("volcengine requires metadata.region")
		}
		if planType != "agent" && planType != "coding" {
			return fmt.Errorf("volcengine requires metadata.planType agent|coding")
		}
	case "xiaomi", "stepfun", "minimax":
		if usageKind != "" && usageKind != "api" && usageKind != "plan" {
			return fmt.Errorf("%s usageKind must be api|plan", providerID)
		}
	case "routin":
		if usageKind != "" && usageKind != "periodic" && usageKind != "tokenPack" {
			return fmt.Errorf("routin usageKind must be periodic|tokenPack")
		}
	}
	return nil
}
