package config

import (
	"net/netip"
	"testing"
)

func TestParseTrustedProxies(t *testing.T) {
	prefixes, err := ParseTrustedProxies("")
	if err != nil || len(prefixes) != 0 {
		t.Fatalf("empty = %v, %v", prefixes, err)
	}
	prefixes, err = ParseTrustedProxies(" 127.0.0.1/32 , 172.18.0.5/16 ,, fd00::/8 ")
	if err != nil {
		t.Fatalf("ParseTrustedProxies: %v", err)
	}
	want := []netip.Prefix{
		netip.MustParsePrefix("127.0.0.1/32"),
		netip.MustParsePrefix("172.18.0.0/16"),
		netip.MustParsePrefix("fd00::/8"),
	}
	if len(prefixes) != len(want) {
		t.Fatalf("prefixes = %v, want %v", prefixes, want)
	}
	for index := range want {
		if prefixes[index] != want[index] {
			t.Fatalf("prefix[%d] = %v, want %v", index, prefixes[index], want[index])
		}
	}

	for _, invalid := range []string{"127.0.0.1", "not-a-cidr", "10.0.0.0/33", "0.0.0.0/0, bad"} {
		if _, err := ParseTrustedProxies(invalid); err == nil {
			t.Errorf("ParseTrustedProxies(%q) expected error", invalid)
		}
	}
}

func TestLoadTrustedProxies(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if len(cfg.TrustedProxies) != 0 {
		t.Fatalf("default trusted proxies = %v, want empty", cfg.TrustedProxies)
	}
	base["MYTOKEN_TRUSTED_PROXIES"] = "127.0.0.1/32,172.18.0.0/16"
	cfg, err = LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom trusted proxies: %v", err)
	}
	if len(cfg.TrustedProxies) != 2 {
		t.Fatalf("trusted proxies = %v", cfg.TrustedProxies)
	}
	base["MYTOKEN_TRUSTED_PROXIES"] = "127.0.0.1"
	if _, err := LoadFrom(envMap(base)); err == nil {
		t.Fatal("bare IP without CIDR prefix should be rejected")
	}
}
