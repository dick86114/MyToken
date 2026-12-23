package providers

import (
	"strconv"
	"strings"

	"github.com/mytoken/server/internal/model"
)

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

// parseCredentialMetadata validates the shared provider metadata rules through
// model.ValidateProviderMetadata (the single authoritative validator) and then
// resolves the deployment-specific base URL policy and typed fields.
func parseCredentialMetadata(credential model.Credential, allowPrivate bool) (credentialMetadata, error) {
	var parsed credentialMetadata
	if err := model.ValidateProviderMetadata(credential.ProviderID, credential.Metadata); err != nil {
		return parsed, model.InvalidCredential(err.Error())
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

// providerMetadata parses and validates the metadata in one step.
func providerMetadata(credential model.Credential, allowPrivate bool) (credentialMetadata, error) {
	return parseCredentialMetadata(credential, allowPrivate)
}
