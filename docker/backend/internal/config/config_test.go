package config

import (
	"bytes"
	"encoding/base64"
	"encoding/hex"
	"os"
	"strings"
	"testing"
	"time"
)

func envMap(values map[string]string) func(string) string {
	return func(key string) string { return values[key] }
}

func testKeyHex() string { return hex.EncodeToString(bytes.Repeat([]byte{0x5a}, MasterKeyBytes)) }

func TestLoadFromEnvironment(t *testing.T) {
	dataDir := t.TempDir()
	cfg, err := LoadFrom(envMap(map[string]string{
		"MYTOKEN_DATA_DIR":               dataDir,
		"MYTOKEN_MASTER_KEY":             testKeyHex(),
		"MYTOKEN_ADMIN_PASSWORD":         "smoke-password",
		"MYTOKEN_REFRESH_COOLDOWN_SEC":   "45",
		"MYTOKEN_SYNC_WORKERS":           "6",
		"MYTOKEN_ALLOW_PRIVATE_UPSTREAM": "true",
		"MYTOKEN_UPDATE_IMAGE":           "acme/mytoken",
		"PORT":                           "9090",
	}))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if cfg.DataDir != dataDir || cfg.Port != 9090 || cfg.SyncWorkers != 6 {
		t.Fatalf("unexpected config: %+v", cfg)
	}
	if cfg.RefreshCooldown != 45*time.Second || !cfg.AllowPrivateUpstream {
		t.Fatalf("unexpected toggles: %+v", cfg)
	}
	if cfg.UpdateImage != "acme/mytoken" {
		t.Fatalf("update image = %q, want acme/mytoken", cfg.UpdateImage)
	}
	if cfg.AdminPassword != "smoke-password" || cfg.MasterKeySource != "env" {
		t.Fatalf("unexpected auth/key source: %+v", cfg)
	}
	if len(cfg.MasterKey) != MasterKeyBytes {
		t.Fatalf("master key length = %d", len(cfg.MasterKey))
	}
}

func TestLoadDefaults(t *testing.T) {
	cfg, err := LoadFrom(envMap(map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if cfg.Port != DefaultPort || cfg.SyncWorkers != DefaultWorkers || cfg.RefreshCooldown != DefaultCooldown {
		t.Fatalf("unexpected defaults: %+v", cfg)
	}
	if cfg.AllowPrivateUpstream {
		t.Fatal("private upstream must default to false")
	}
	if cfg.UpdateImage != DefaultUpdateImage {
		t.Fatalf("update image = %q, want %q", cfg.UpdateImage, DefaultUpdateImage)
	}
}

func TestMasterKeyGeneratedAndPersisted(t *testing.T) {
	dataDir := t.TempDir()
	cfg, err := LoadFrom(envMap(map[string]string{"MYTOKEN_DATA_DIR": dataDir}))
	if err != nil {
		t.Fatalf("LoadFrom: %v", err)
	}
	if !cfg.MasterKeyGenerated() || cfg.MasterKeySource != "generated" {
		t.Fatalf("expected generated key, got %q", cfg.MasterKeySource)
	}
	if len(cfg.MasterKey) != MasterKeyBytes {
		t.Fatalf("key length = %d", len(cfg.MasterKey))
	}
	info, err := os.Stat(cfg.MasterKeyPath)
	if err != nil {
		t.Fatalf("stat master key: %v", err)
	}
	if perm := info.Mode().Perm(); perm != 0o600 {
		t.Fatalf("master.key permissions = %o, want 600", perm)
	}
	raw, err := os.ReadFile(cfg.MasterKeyPath)
	if err != nil {
		t.Fatalf("read master key: %v", err)
	}
	parsed, err := ParseMasterKey(string(raw))
	if err != nil || !bytes.Equal(parsed, cfg.MasterKey) {
		t.Fatalf("persisted key mismatch: %v", err)
	}

	again, err := LoadFrom(envMap(map[string]string{"MYTOKEN_DATA_DIR": dataDir}))
	if err != nil {
		t.Fatalf("second LoadFrom: %v", err)
	}
	if again.MasterKeySource != "file" || !bytes.Equal(again.MasterKey, cfg.MasterKey) {
		t.Fatalf("expected stable file key, got %q", again.MasterKeySource)
	}
}

func TestParseMasterKeyFormats(t *testing.T) {
	key := bytes.Repeat([]byte{1, 2, 3, 4}, 8)
	encoded := []string{
		hex.EncodeToString(key),
		base64.StdEncoding.EncodeToString(key),
		base64.RawStdEncoding.EncodeToString(key),
		base64.URLEncoding.EncodeToString(key),
		base64.RawURLEncoding.EncodeToString(key),
	}
	for _, value := range encoded {
		parsed, err := ParseMasterKey(value)
		if err != nil {
			t.Fatalf("parse %q: %v", value, err)
		}
		if !bytes.Equal(parsed, key) {
			t.Fatalf("round trip mismatch")
		}
	}
}

func TestParseMasterKeyRejectsInvalidWithoutEcho(t *testing.T) {
	const sentinel = "not-a-real-secret-value"
	for _, value := range []string{"", "abcd", sentinel} {
		_, err := ParseMasterKey(value)
		if err == nil {
			t.Fatalf("expected error for %q", value)
		}
		if strings.Contains(err.Error(), sentinel) {
			t.Fatalf("error echoed the input: %v", err)
		}
	}
}

func TestLoadRejectsInvalidEnvironment(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cases := map[string]map[string]string{
		"workers low":     {"MYTOKEN_SYNC_WORKERS": "0"},
		"workers high":    {"MYTOKEN_SYNC_WORKERS": "9"},
		"workers invalid": {"MYTOKEN_SYNC_WORKERS": "many"},
		"port":            {"PORT": "70000"},
		"cooldown":        {"MYTOKEN_REFRESH_COOLDOWN_SEC": "-1"},
		"private":         {"MYTOKEN_ALLOW_PRIVATE_UPSTREAM": "sometimes"},
		"master key":      {"MYTOKEN_MASTER_KEY": "abcd"},
	}
	for name, overrides := range cases {
		t.Run(name, func(t *testing.T) {
			values := map[string]string{}
			for key, value := range base {
				values[key] = value
			}
			for key, value := range overrides {
				values[key] = value
			}
			if _, err := LoadFrom(envMap(values)); err == nil {
				t.Fatal("expected an error")
			}
		})
	}
}

func TestLoadMetricsFlags(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if cfg.MetricsEnabled || cfg.MetricsPublic {
		t.Fatalf("metrics must default to off: %+v", cfg)
	}

	base["MYTOKEN_METRICS_ENABLED"] = "true"
	base["MYTOKEN_METRICS_PUBLIC"] = "1"
	cfg, err = LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom flags: %v", err)
	}
	if !cfg.MetricsEnabled || !cfg.MetricsPublic {
		t.Fatalf("metrics flags = enabled:%v public:%v", cfg.MetricsEnabled, cfg.MetricsPublic)
	}

	base["MYTOKEN_METRICS_ENABLED"] = "sometimes"
	if _, err := LoadFrom(envMap(base)); err == nil {
		t.Fatal("expected an error for an invalid metrics flag")
	}
}

func TestLoadEmbedCookieAndResetFlags(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if cfg.EmbedEnabled {
		t.Fatal("EmbedEnabled must default to false")
	}
	if cfg.EmbedRequireToken {
		t.Fatal("EmbedRequireToken must default to false")
	}
	if !cfg.EmbedForceHideBalance {
		t.Fatal("EmbedForceHideBalance must default to true")
	}
	if cfg.EmbedFrameAncestors != "'self'" {
		t.Fatalf("EmbedFrameAncestors = %q, want 'self'", cfg.EmbedFrameAncestors)
	}
	if cfg.CookieSecure != "auto" {
		t.Fatalf("CookieSecure = %q, want auto", cfg.CookieSecure)
	}
	if cfg.ForceResetPassword {
		t.Fatal("ForceResetPassword must default to false")
	}

	cfg, err = LoadFrom(envMap(map[string]string{
		"MYTOKEN_DATA_DIR":                 t.TempDir(),
		"MYTOKEN_MASTER_KEY":               testKeyHex(),
		"MYTOKEN_EMBED_ENABLED":            "true",
		"MYTOKEN_EMBED_REQUIRE_TOKEN":      "true",
		"MYTOKEN_EMBED_FORCE_HIDE_BALANCE": "false",
		"MYTOKEN_EMBED_FRAME_ANCESTORS":    "  https://dash.example.com   https://*.internal.test:8443 ",
		"MYTOKEN_COOKIE_SECURE":            "TRUE",
		"MYTOKEN_FORCE_RESET_PASSWORD":     "true",
	}))
	if err != nil {
		t.Fatalf("LoadFrom custom embed/cookie: %v", err)
	}
	if !cfg.EmbedEnabled || !cfg.EmbedRequireToken || cfg.EmbedForceHideBalance || !cfg.ForceResetPassword {
		t.Fatalf("unexpected custom flags: %+v", cfg)
	}
	if cfg.EmbedFrameAncestors != "https://dash.example.com https://*.internal.test:8443" {
		t.Fatalf("normalized ancestors = %q", cfg.EmbedFrameAncestors)
	}
	if cfg.CookieSecure != "true" {
		t.Fatalf("CookieSecure = %q, want true", cfg.CookieSecure)
	}

	invalidCases := map[string]map[string]string{
		"crlf":         {"MYTOKEN_EMBED_FRAME_ANCESTORS": "https://a.com\r\nX-Evil: 1"},
		"semicolon":    {"MYTOKEN_EMBED_FRAME_ANCESTORS": "https://a.com; script-src 'unsafe-inline'"},
		"none combo":   {"MYTOKEN_EMBED_FRAME_ANCESTORS": "'none' 'self'"},
		"js scheme":    {"MYTOKEN_EMBED_FRAME_ANCESTORS": "javascript:alert(1)"},
		"path suffix":  {"MYTOKEN_EMBED_FRAME_ANCESTORS": "https://a.com/path"},
		"bad cookie":   {"MYTOKEN_COOKIE_SECURE": "sometimes"},
		"bad embed":    {"MYTOKEN_EMBED_ENABLED": "nope"},
		"bad hide":     {"MYTOKEN_EMBED_FORCE_HIDE_BALANCE": "nope"},
		"bad require":  {"MYTOKEN_EMBED_REQUIRE_TOKEN": "nope"},
		"bad reset pw": {"MYTOKEN_FORCE_RESET_PASSWORD": "nope"},
	}
	for name, overrides := range invalidCases {
		t.Run(name, func(t *testing.T) {
			env := map[string]string{
				"MYTOKEN_DATA_DIR":   t.TempDir(),
				"MYTOKEN_MASTER_KEY": testKeyHex(),
			}
			for k, v := range overrides {
				env[k] = v
			}
			if _, err := LoadFrom(envMap(env)); err == nil {
				t.Fatalf("expected validation error for %s", name)
			}
		})
	}
}

func TestLoadMCPQueryTokenFlag(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if cfg.MCPQueryTokenEnabled {
		t.Fatal("MCPQueryTokenEnabled must default to false")
	}

	for _, value := range []string{"true", "1"} {
		base["MYTOKEN_MCP_QUERY_TOKEN"] = value
		cfg, err = LoadFrom(envMap(base))
		if err != nil {
			t.Fatalf("LoadFrom MYTOKEN_MCP_QUERY_TOKEN=%s: %v", value, err)
		}
		if !cfg.MCPQueryTokenEnabled {
			t.Fatalf("MCPQueryTokenEnabled = false for %q, want true", value)
		}
	}

	for _, value := range []string{"false", "0", ""} {
		base["MYTOKEN_MCP_QUERY_TOKEN"] = value
		cfg, err = LoadFrom(envMap(base))
		if err != nil {
			t.Fatalf("LoadFrom MYTOKEN_MCP_QUERY_TOKEN=%s: %v", value, err)
		}
		if cfg.MCPQueryTokenEnabled {
			t.Fatalf("MCPQueryTokenEnabled = true for %q, want false", value)
		}
	}

	base["MYTOKEN_MCP_QUERY_TOKEN"] = "sometimes"
	if _, err := LoadFrom(envMap(base)); err == nil {
		t.Fatal("expected an error for an invalid MYTOKEN_MCP_QUERY_TOKEN")
	}
}
