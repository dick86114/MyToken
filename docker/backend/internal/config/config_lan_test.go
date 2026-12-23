package config

import "testing"

func TestLANAllowLoopbackEnvDefaultAndParse(t *testing.T) {
	base := map[string]string{
		"MYTOKEN_DATA_DIR":   t.TempDir(),
		"MYTOKEN_MASTER_KEY": testKeyHex(),
	}
	cfg, err := LoadFrom(envMap(base))
	if err != nil {
		t.Fatalf("LoadFrom defaults: %v", err)
	}
	if cfg.LANAllowLoopback {
		t.Fatal("LANAllowLoopback must default to false")
	}

	enabled := map[string]string{
		"MYTOKEN_DATA_DIR":           t.TempDir(),
		"MYTOKEN_MASTER_KEY":         testKeyHex(),
		"MYTOKEN_LAN_ALLOW_LOOPBACK": "true",
	}
	cfg, err = LoadFrom(envMap(enabled))
	if err != nil {
		t.Fatalf("LoadFrom loopback enabled: %v", err)
	}
	if !cfg.LANAllowLoopback {
		t.Fatal("LANAllowLoopback = false, want true")
	}

	invalid := map[string]string{
		"MYTOKEN_DATA_DIR":           t.TempDir(),
		"MYTOKEN_MASTER_KEY":         testKeyHex(),
		"MYTOKEN_LAN_ALLOW_LOOPBACK": "sometimes",
	}
	if _, err := LoadFrom(envMap(invalid)); err == nil {
		t.Fatal("invalid MYTOKEN_LAN_ALLOW_LOOPBACK was accepted")
	}
}
