// Package providers implements the vendor adapters from spec §3.1. Every
// adapter normalizes one upstream reading into model.Snapshot; only the
// scheduler and the credential-test endpoint may call them.
package providers

import "github.com/mytoken/server/internal/model"

// NewRegistry returns the registry wired into the HTTP test endpoint.
func NewRegistry() *model.Registry { return model.NewRegistry() }

// RegisterDefaults registers all Phase B adapters with production
// endpoints and the default HTTP client.
func RegisterDefaults(registry *model.Registry) error {
	return RegisterDefaultsWithDependencies(registry, Dependencies{})
}

// RegisterDefaultsWithDependencies is RegisterDefaults with an injected client
// (tests and MYTOKEN_ALLOW_PRIVATE_UPSTREAM).
func RegisterDefaultsWithDependencies(registry *model.Registry, dependencies Dependencies) error {
	adapters := []model.Provider{
		NewRoutin(dependencies),
		NewDeepSeek(dependencies),
		NewGLM(dependencies),
		NewVolcengine(dependencies),
		NewNewAPI(dependencies),
		NewCommandCode(dependencies),
		NewXiaomi(dependencies),
		NewOpenCode(dependencies),
		NewStepFun(dependencies),
		NewMiniMax(dependencies),
		NewOpenDesign(dependencies),
		NewGrsai(dependencies),
	}
	for _, adapter := range adapters {
		if err := registry.Register(adapter); err != nil {
			return err
		}
	}
	return nil
}

// KnownProviderIDs lists the provider IDs recognized by the API.
func KnownProviderIDs() []string {
	return append([]string(nil), model.SupportedProviderIDs...)
}
