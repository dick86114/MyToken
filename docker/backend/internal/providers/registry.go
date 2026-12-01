// Package providers is the Phase B integration point for the eight vendor
// adapters. Phase 1 ships an empty registry on purpose: the API reports
// "not_configured" instead of fabricating readings.
package providers

import "github.com/mytoken/server/internal/model"

// NewRegistry returns the registry wired into the HTTP test endpoint.
func NewRegistry() *model.Registry { return model.NewRegistry() }

// RegisterDefaults is where Phase B adapters (routin, deepseek, glm,
// volcengine, newAPI, commandCode, xiaomi, opencode) will be registered. Each
// adapter only needs to implement model.Provider.
func RegisterDefaults(registry *model.Registry) error {
	_ = registry
	return nil
}

// KnownProviderIDs lists the provider IDs recognized by the API.
func KnownProviderIDs() []string {
	return append([]string(nil), model.SupportedProviderIDs...)
}
