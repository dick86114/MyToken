// Package config loads the process configuration from environment variables and
// resolves the AES master key (environment or /data/master.key).
package config

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	DefaultDataDir  = "/data"
	DefaultPort     = 8080
	DefaultCooldown = 30 * time.Second
	DefaultWorkers  = 4
	MinWorkers      = 1
	MaxWorkers      = 8
	MasterKeyFile   = "master.key"
	MasterKeyBytes  = 32
)

// Config is the fully resolved runtime configuration.
type Config struct {
	DataDir              string
	Port                 int
	MasterKey            []byte
	MasterKeySource      string // env | file | generated
	MasterKeyPath        string
	AdminPassword        string
	RefreshCooldown      time.Duration
	SyncWorkers          int
	AllowPrivateUpstream bool
	MetricsEnabled       bool
	MetricsPublic        bool
}

// MasterKeyGenerated reports whether the key was created on this startup. The
// caller must warn the operator to back it up, without ever logging the key.
func (c *Config) MasterKeyGenerated() bool { return c.MasterKeySource == "generated" }

// Load reads the process environment.
func Load() (*Config, error) { return LoadFrom(os.Getenv) }

// LoadFrom is Load with an injectable environment lookup for tests.
func LoadFrom(getenv func(string) string) (*Config, error) {
	dataDir := strings.TrimSpace(getenv("MYTOKEN_DATA_DIR"))
	if dataDir == "" {
		dataDir = DefaultDataDir
	}

	port, err := intEnv(getenv, "PORT", DefaultPort)
	if err != nil {
		return nil, err
	}
	if port < 1 || port > 65535 {
		return nil, fmt.Errorf("PORT must be between 1 and 65535")
	}

	workers, err := intEnv(getenv, "MYTOKEN_SYNC_WORKERS", DefaultWorkers)
	if err != nil {
		return nil, err
	}
	if workers < MinWorkers || workers > MaxWorkers {
		return nil, fmt.Errorf("MYTOKEN_SYNC_WORKERS must be between %d and %d", MinWorkers, MaxWorkers)
	}

	cooldownSec, err := intEnv(getenv, "MYTOKEN_REFRESH_COOLDOWN_SEC", int(DefaultCooldown/time.Second))
	if err != nil {
		return nil, err
	}
	if cooldownSec < 0 || cooldownSec > 86400 {
		return nil, fmt.Errorf("MYTOKEN_REFRESH_COOLDOWN_SEC must be between 0 and 86400")
	}

	allowPrivate, err := boolEnv(getenv, "MYTOKEN_ALLOW_PRIVATE_UPSTREAM", false)
	if err != nil {
		return nil, err
	}
	metricsEnabled, err := boolEnv(getenv, "MYTOKEN_METRICS_ENABLED", false)
	if err != nil {
		return nil, err
	}
	metricsPublic, err := boolEnv(getenv, "MYTOKEN_METRICS_PUBLIC", false)
	if err != nil {
		return nil, err
	}

	key, source, keyPath, err := resolveMasterKey(dataDir, strings.TrimSpace(getenv("MYTOKEN_MASTER_KEY")))
	if err != nil {
		return nil, err
	}

	return &Config{
		DataDir:              dataDir,
		Port:                 port,
		MasterKey:            key,
		MasterKeySource:      source,
		MasterKeyPath:        keyPath,
		AdminPassword:        getenv("MYTOKEN_ADMIN_PASSWORD"),
		RefreshCooldown:      time.Duration(cooldownSec) * time.Second,
		SyncWorkers:          workers,
		AllowPrivateUpstream: allowPrivate,
		MetricsEnabled:       metricsEnabled,
		MetricsPublic:        metricsPublic,
	}, nil
}

func boolEnv(getenv func(string) string, key string, fallback bool) (bool, error) {
	raw := strings.TrimSpace(getenv(key))
	if raw == "" {
		return fallback, nil
	}
	value, err := strconv.ParseBool(raw)
	if err != nil {
		return false, fmt.Errorf("%s must be a boolean", key)
	}
	return value, nil
}

func intEnv(getenv func(string) string, key string, fallback int) (int, error) {
	raw := strings.TrimSpace(getenv(key))
	if raw == "" {
		return fallback, nil
	}
	value, err := strconv.Atoi(raw)
	if err != nil {
		return 0, fmt.Errorf("%s must be an integer", key)
	}
	return value, nil
}

func resolveMasterKey(dataDir, envValue string) (key []byte, source, path string, err error) {
	if envValue != "" {
		key, err = ParseMasterKey(envValue)
		if err != nil {
			return nil, "", "", fmt.Errorf("MYTOKEN_MASTER_KEY: %w", err)
		}
		return key, "env", "", nil
	}

	path = filepath.Join(dataDir, MasterKeyFile)
	raw, readErr := os.ReadFile(path)
	switch {
	case readErr == nil:
		key, err = ParseMasterKey(string(raw))
		if err != nil {
			return nil, "", path, fmt.Errorf("master key file %s: %w", path, err)
		}
		return key, "file", path, nil
	case !errors.Is(readErr, os.ErrNotExist):
		return nil, "", path, fmt.Errorf("read master key file: %w", readErr)
	}

	key, err = generateMasterKeyFile(path)
	if err != nil {
		return nil, "", path, err
	}
	return key, "generated", path, nil
}

func generateMasterKeyFile(path string) ([]byte, error) {
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, fmt.Errorf("create data directory: %w", err)
	}
	key := make([]byte, MasterKeyBytes)
	if _, err := rand.Read(key); err != nil {
		return nil, fmt.Errorf("generate master key: %w", err)
	}
	encoded := hex.EncodeToString(key) + "\n"

	file, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
	if err != nil {
		if errors.Is(err, os.ErrExist) {
			// Another process won the race; read its key instead.
			raw, readErr := os.ReadFile(path)
			if readErr != nil {
				return nil, fmt.Errorf("read concurrently created master key: %w", readErr)
			}
			return ParseMasterKey(string(raw))
		}
		return nil, fmt.Errorf("create master key file: %w", err)
	}
	if _, err := file.WriteString(encoded); err != nil {
		file.Close()
		return nil, fmt.Errorf("write master key file: %w", err)
	}
	if err := file.Close(); err != nil {
		return nil, fmt.Errorf("close master key file: %w", err)
	}
	return key, nil
}

// ParseMasterKey accepts a 32-byte key encoded as hex or standard/URL base64
// (padded or raw). The input value is never echoed in errors.
func ParseMasterKey(raw string) ([]byte, error) {
	value := strings.TrimSpace(raw)
	if value == "" {
		return nil, errors.New("master key is empty")
	}
	if decoded, err := hex.DecodeString(value); err == nil && len(decoded) == MasterKeyBytes {
		return decoded, nil
	}
	encodings := []*base64.Encoding{
		base64.StdEncoding,
		base64.RawStdEncoding,
		base64.URLEncoding,
		base64.RawURLEncoding,
	}
	for _, encoding := range encodings {
		decoded, err := encoding.DecodeString(value)
		if err == nil && len(decoded) == MasterKeyBytes {
			return decoded, nil
		}
	}
	return nil, fmt.Errorf("master key must decode to %d bytes (hex or base64)", MasterKeyBytes)
}
