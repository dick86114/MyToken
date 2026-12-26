package config

import (
	"strings"
	"testing"
)

func TestParseExtensionOrigins(t *testing.T) {
	origins, err := ParseExtensionOrigins("")
	if err != nil || len(origins) != 0 {
		t.Fatalf("empty = %v, %v", origins, err)
	}
	origins, err = ParseExtensionOrigins(" Chrome-Extension://ABCDEFGHIJKLMNOPABCDEFGHIJKLMNOP/ , moz-extension://12345678-1234-1234-1234-123456789ABC ,, chrome-extension://abcdefghijklmnopabcdefghijklmnop ")
	if err != nil {
		t.Fatalf("ParseExtensionOrigins: %v", err)
	}
	want := []string{
		"chrome-extension://abcdefghijklmnopabcdefghijklmnop",
		"moz-extension://12345678-1234-1234-1234-123456789abc",
	}
	if len(origins) != len(want) {
		t.Fatalf("origins = %v, want %v", origins, want)
	}
	for index := range want {
		if origins[index] != want[index] {
			t.Fatalf("origin[%d] = %q, want %q", index, origins[index], want[index])
		}
	}

	for _, invalid := range []string{
		"https://example.com",
		"chrome-extension://",
		"chrome-extension://id/path",
		"chrome-extension://id?query=1",
		"chrome-extension://id#fragment",
		"chrome-extension://user@id",
		"file:///tmp/extension",
		"not-an-origin",
	} {
		if _, err := ParseExtensionOrigins(invalid); err == nil {
			t.Errorf("ParseExtensionOrigins(%q) expected error", invalid)
		}
	}

	tooMany := make([]string, maxExtensionOrigins+1)
	for index := range tooMany {
		tooMany[index] = "chrome-extension://" + strings.Repeat("a", index+1)
	}
	if _, err := ParseExtensionOrigins(strings.Join(tooMany, ",")); err == nil {
		t.Errorf("ParseExtensionOrigins with > %d entries expected error", maxExtensionOrigins)
	}

	normalized, err := NormalizeExtensionOrigin("chrome-extension://AbCd/")
	if err != nil || normalized != "chrome-extension://abcd" {
		t.Fatalf("NormalizeExtensionOrigin = %q, %v", normalized, err)
	}
	if _, err := NormalizeExtensionOrigin("https://example.com"); err == nil {
		t.Fatal("NormalizeExtensionOrigin accepted non-extension origin")
	}
}

func TestLoadExtensionOriginsEnv(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if len(cfg.ExtensionOrigins) != 0 {
		t.Fatalf("default extension origins = %v, want empty", cfg.ExtensionOrigins)
	}
	base["MYTOKEN_EXTENSION_ORIGINS"] = "chrome-extension://abcdefghijklmnopabcdefghijklmnop,moz-extension://12345678-1234-1234-1234-123456789abc"
	cfg, err = LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom extension origins: %v", err)
	}
	if len(cfg.ExtensionOrigins) != 2 || cfg.ExtensionOrigins[0] != "chrome-extension://abcdefghijklmnopabcdefghijklmnop" {
		t.Fatalf("extension origins = %v", cfg.ExtensionOrigins)
	}
	base["MYTOKEN_EXTENSION_ORIGINS"] = "https://evil.example"
	if _, err := LoadFrom(envMap(base)); err == nil {
		t.Fatal("invalid MYTOKEN_EXTENSION_ORIGINS was accepted")
	}
}

func TestHasExtensionOriginScheme(t *testing.T) {
	for _, origin := range []string{
		"chrome-extension://abc",
		"CHROME-EXTENSION://EVIL",
		"moz-extension://x",
		"safari-web-extension://x",
		"chrome-extension:opaque",
		"chrome-extension://evil/path",
	} {
		if !HasExtensionOriginScheme(origin) {
			t.Errorf("HasExtensionOriginScheme(%q) = false, want true", origin)
		}
	}
	for _, origin := range []string{
		"",
		"https://example.com",
		"http://localhost:5173",
		"null",
		"not-an-origin",
		"chrome-extensionx://abc",
	} {
		if HasExtensionOriginScheme(origin) {
			t.Errorf("HasExtensionOriginScheme(%q) = true, want false", origin)
		}
	}
}
