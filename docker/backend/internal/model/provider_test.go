package model

import (
	"context"
	"errors"
	"testing"
)

type stubProvider struct{ id string }

func (p stubProvider) ID() string { return p.id }

func (p stubProvider) Fetch(ctx context.Context, credential Credential, secret string) (Snapshot, error) {
	return Snapshot{CredentialID: credential.ID, HealthStatus: HealthNormal}, nil
}

func TestRegistry(t *testing.T) {
	registry := NewRegistry()
	provider := stubProvider{id: "glm"}
	if err := registry.Register(provider); err != nil {
		t.Fatalf("Register: %v", err)
	}
	if err := registry.Register(provider); err == nil {
		t.Fatal("duplicate registration accepted")
	}
	if err := registry.Register(stubProvider{id: "unknown"}); err == nil {
		t.Fatal("unknown provider accepted")
	}
	found, ok := registry.Get("glm")
	if !ok || found.ID() != "glm" {
		t.Fatalf("Get = %v, %v", found, ok)
	}
	if _, ok := registry.Get("deepseek"); ok {
		t.Fatal("unregistered provider found")
	}
	if ids := registry.IDs(); len(ids) != 1 || ids[0] != "glm" {
		t.Fatalf("IDs = %v", ids)
	}
}

func TestProviderErrorKind(t *testing.T) {
	kind, ok := KindOf(Unauthorized("nope"))
	if !ok || kind != ErrorUnauthorized {
		t.Fatalf("unauthorized kind = %q, %v", kind, ok)
	}
	kind, ok = KindOf(RateLimited(0, "slow down"))
	if !ok || kind != ErrorRateLimited {
		t.Fatalf("rate limit kind = %q, %v", kind, ok)
	}
	kind, ok = KindOf(Unavailable(503, "down"))
	if !ok || kind != ErrorProviderUnavailable {
		t.Fatalf("unavailable kind = %q, %v", kind, ok)
	}
	if _, ok := KindOf(errors.New("plain")); ok {
		t.Fatal("plain error mapped to a provider kind")
	}
}

func TestHealthForUsedPercent(t *testing.T) {
	cases := map[float64]HealthStatus{
		0:    HealthNormal,
		79.9: HealthNormal,
		80:   HealthWarning,
		94.9: HealthWarning,
		95:   HealthCritical,
		120:  HealthCritical,
	}
	for percent, expected := range cases {
		if got := HealthForUsedPercent(percent); got != expected {
			t.Fatalf("HealthForUsedPercent(%v) = %q, want %q", percent, got, expected)
		}
	}
}

func TestSuffixFromMask(t *testing.T) {
	if got := SuffixFromMask("sk-****9f2a"); got != "9f2a" {
		t.Fatalf("suffix = %q", got)
	}
	if got := SuffixFromMask("****"); got != "" {
		t.Fatalf("full mask suffix = %q", got)
	}
	if got := SuffixFromMask(""); got != "" {
		t.Fatalf("empty suffix = %q", got)
	}
}
