package providers

import (
	"fmt"
	"strconv"
	"strings"

	"github.com/mytoken/server/internal/model"
)

// metadataAllowlist mirrors the eight persisted metadata keys. Anything else is
// rejected even if it slipped past a non-API importer.
var metadataAllowlist = map[string]bool{
	"accessKeyID":             true,
	"balanceWarningThreshold": true,
	"baseURL":                 true,
	"region":                  true,
	"planType":                true,
	"usageKind":               true,
	"userID":                  true,
	"websiteURL":              true,
	"workspaceId":             true,
}

type credentialMetadata struct {
	BaseURL                 string
	UserID                  int64
	UserIDRaw               string
	Region                  string
	PlanType                string
	UsageKind               string
	AccessKeyID             string
	BalanceWarningThreshold *float64
	WebsiteURL              string
	WorkspaceID             string
}

func parseCredentialMetadata(credential model.Credential, allowPrivate bool) (credentialMetadata, error) {
	var parsed credentialMetadata
	for key := range credential.Metadata {
		if !metadataAllowlist[key] {
			return parsed, model.InvalidCredential(fmt.Sprintf("metadata.%s is not allowed", key))
		}
	}

	if raw := strings.TrimSpace(credential.Metadata["balanceWarningThreshold"]); raw != "" {
		value, err := strconv.ParseFloat(raw, 64)
		if err != nil || value < 0 {
			return parsed, model.InvalidCredential("balanceWarningThreshold must be a non-negative number")
		}
		parsed.BalanceWarningThreshold = &value
	}
	if raw := strings.TrimSpace(credential.Metadata["baseURL"]); raw != "" {
		normalized, err := resolveBaseURL(raw, "", allowPrivate)
		if err != nil {
			return parsed, model.InvalidCredential(err.Error())
		}
		parsed.BaseURL = normalized
	}
	if raw := strings.TrimSpace(credential.Metadata["userID"]); raw != "" {
		value, err := strconv.ParseInt(raw, 10, 64)
		if err != nil || value <= 0 {
			return parsed, model.InvalidCredential("userID must be a positive integer")
		}
		parsed.UserID = value
		parsed.UserIDRaw = raw
	}
	parsed.Region = strings.TrimSpace(credential.Metadata["region"])
	parsed.PlanType = strings.ToLower(strings.TrimSpace(credential.Metadata["planType"]))
	parsed.UsageKind = strings.TrimSpace(credential.Metadata["usageKind"])
	parsed.AccessKeyID = strings.TrimSpace(credential.Metadata["accessKeyID"])
	parsed.WebsiteURL = strings.TrimSpace(credential.Metadata["websiteURL"])
	parsed.WorkspaceID = strings.TrimSpace(credential.Metadata["workspaceId"])
	return parsed, nil
}

func validateProviderMetadata(providerID string, metadata credentialMetadata) error {
	switch providerID {
	case "newAPI":
		if metadata.BaseURL == "" {
			return model.InvalidCredential("newAPI requires metadata.baseURL")
		}
		if metadata.UserID <= 0 {
			return model.InvalidCredential("newAPI requires a positive metadata.userID")
		}
	case "volcengine":
		if metadata.AccessKeyID == "" {
			return model.InvalidCredential("volcengine requires metadata.accessKeyID")
		}
		if metadata.Region == "" {
			return model.InvalidCredential("volcengine requires metadata.region")
		}
		if metadata.PlanType != "agent" && metadata.PlanType != "coding" {
			return model.InvalidCredential("volcengine requires metadata.planType agent|coding")
		}
	case "xiaomi":
		if metadata.UsageKind != "" && metadata.UsageKind != "api" && metadata.UsageKind != "plan" {
			return model.InvalidCredential("xiaomi usageKind must be api|plan")
		}
	case "stepfun":
		if metadata.UsageKind != "" && metadata.UsageKind != "api" && metadata.UsageKind != "plan" {
			return model.InvalidCredential("stepfun usageKind must be api|plan")
		}
	case "minimax":
		if metadata.UsageKind != "" && metadata.UsageKind != "api" && metadata.UsageKind != "plan" {
			return model.InvalidCredential("minimax usageKind must be api|plan")
		}
	case "routin":
		if metadata.UsageKind != "" && metadata.UsageKind != "periodic" && metadata.UsageKind != "tokenPack" {
			return model.InvalidCredential("routin usageKind must be periodic|tokenPack")
		}
	}
	return nil
}

// providerMetadata parses and validates the whitelist in one step.
func providerMetadata(credential model.Credential, allowPrivate bool) (credentialMetadata, error) {
	parsed, err := parseCredentialMetadata(credential, allowPrivate)
	if err != nil {
		return parsed, err
	}
	if err := validateProviderMetadata(credential.ProviderID, parsed); err != nil {
		return parsed, err
	}
	return parsed, nil
}
