// Package config loads the process configuration from environment variables and
// resolves the AES master key (environment or /data/master.key).
package config

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/mytoken/server/internal/llm"
)

const (
	DefaultDataDir             = "/data"
	DefaultPort                = 8080
	DefaultCooldown            = 30 * time.Second
	DefaultWorkers             = 4
	MinWorkers                 = 1
	MaxWorkers                 = 8
	MasterKeyFile              = "master.key"
	MasterKeyBytes             = 32
	DefaultEmbedFrameAncestors = "'self'"
	DefaultCookieSecure        = "auto"
	DefaultUpdateImage         = "dick86114/mytoken"
	// MaxFrameAncestorsBytes is the shared byte limit for the frame-ancestors
	// policy, mirrored by docker/web/src/utils/embedPolicy.ts and API.md.
	MaxFrameAncestorsBytes  = 512
	MaxFrameAncestorsTokens = 16
)

// Config is the fully resolved runtime configuration.
type Config struct {
	DataDir              string
	Port                 int
	MasterKey            []byte
	MasterKeySource      string // env | file | generated
	MasterKeyPath        string
	AdminPassword        string
	ForceResetPassword   bool
	RefreshCooldown      time.Duration
	SyncWorkers          int
	AllowPrivateUpstream bool
	LANAllowLoopback     bool
	MetricsEnabled       bool
	MetricsPublic        bool
	// MCPQueryTokenEnabled allows /mcp to authenticate via ?token= when
	// Authorization: Bearer is absent. Default false: any /mcp request that
	// carries a token query parameter is rejected with 401 before validation.
	MCPQueryTokenEnabled  bool
	EmbedEnabled          bool
	EmbedRequireToken     bool
	EmbedForceHideBalance bool
	EmbedFrameAncestors   string
	CookieSecure          string
	// TrustedProxies lists reverse proxies whose X-Forwarded-For hops are
	// trusted. Empty keeps the direct peer address as the client IP.
	TrustedProxies []netip.Prefix
	// ExtensionOrigins whitelists complete browser-extension origins allowed to
	// pass the same-origin write guard (e.g. chrome-extension://<id>). Empty
	// rejects every extension origin like any other cross-origin caller.
	ExtensionOrigins []string
	UpdateImage      string
	// LLM is the read-only AI insights provider configuration. The zero value
	// (empty provider) means the feature is disabled.
	LLM llm.Config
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
	lanAllowLoopback, err := boolEnv(getenv, "MYTOKEN_LAN_ALLOW_LOOPBACK", false)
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
	mcpQueryTokenEnabled, err := boolEnv(getenv, "MYTOKEN_MCP_QUERY_TOKEN", false)
	if err != nil {
		return nil, err
	}
	forceResetPassword, err := boolEnv(getenv, "MYTOKEN_FORCE_RESET_PASSWORD", false)
	if err != nil {
		return nil, err
	}
	embedEnabled, err := boolEnv(getenv, "MYTOKEN_EMBED_ENABLED", false)
	if err != nil {
		return nil, err
	}
	embedRequireToken, err := boolEnv(getenv, "MYTOKEN_EMBED_REQUIRE_TOKEN", false)
	if err != nil {
		return nil, err
	}
	embedForceHideBalance, err := boolEnv(getenv, "MYTOKEN_EMBED_FORCE_HIDE_BALANCE", true)
	if err != nil {
		return nil, err
	}

	rawAncestors := strings.TrimSpace(getenv("MYTOKEN_EMBED_FRAME_ANCESTORS"))
	if rawAncestors == "" {
		rawAncestors = DefaultEmbedFrameAncestors
	}
	embedFrameAncestors, err := ValidateFrameAncestors(rawAncestors)
	if err != nil {
		return nil, fmt.Errorf("MYTOKEN_EMBED_FRAME_ANCESTORS: %w", err)
	}

	cookieSecure, err := NormalizeCookieSecure(getenv("MYTOKEN_COOKIE_SECURE"))
	if err != nil {
		return nil, err
	}
	trustedProxies, err := ParseTrustedProxies(getenv("MYTOKEN_TRUSTED_PROXIES"))
	if err != nil {
		return nil, err
	}
	extensionOrigins, err := ParseExtensionOrigins(getenv("MYTOKEN_EXTENSION_ORIGINS"))
	if err != nil {
		return nil, fmt.Errorf("MYTOKEN_EXTENSION_ORIGINS: %w", err)
	}

	llmTimeoutSec, err := intEnv(getenv, "MYTOKEN_LLM_TIMEOUT_SECONDS", 0)
	if err != nil {
		return nil, err
	}
	llmMaxTokens, err := intEnv(getenv, "MYTOKEN_LLM_MAX_TOKENS", 0)
	if err != nil {
		return nil, err
	}
	llmConfig, err := llm.Normalize(llm.Config{
		Provider:  getenv("MYTOKEN_LLM_PROVIDER"),
		APIKey:    getenv("MYTOKEN_LLM_API_KEY"),
		Model:     getenv("MYTOKEN_LLM_MODEL"),
		BaseURL:   getenv("MYTOKEN_LLM_BASE_URL"),
		Timeout:   time.Duration(llmTimeoutSec) * time.Second,
		MaxTokens: llmMaxTokens,
	})
	if err != nil {
		return nil, fmt.Errorf("MYTOKEN_LLM_*: %w", err)
	}

	updateImage := strings.TrimSpace(getenv("MYTOKEN_UPDATE_IMAGE"))
	if updateImage == "" {
		updateImage = strings.TrimSpace(getenv("MYTOKEN_IMAGE_REPOSITORY"))
	}
	if updateImage == "" {
		updateImage = DefaultUpdateImage
	}

	key, source, keyPath, err := resolveMasterKey(dataDir, strings.TrimSpace(getenv("MYTOKEN_MASTER_KEY")))
	if err != nil {
		return nil, err
	}

	return &Config{
		DataDir:               dataDir,
		Port:                  port,
		MasterKey:             key,
		MasterKeySource:       source,
		MasterKeyPath:         keyPath,
		AdminPassword:         getenv("MYTOKEN_ADMIN_PASSWORD"),
		ForceResetPassword:    forceResetPassword,
		RefreshCooldown:       time.Duration(cooldownSec) * time.Second,
		SyncWorkers:           workers,
		AllowPrivateUpstream:  allowPrivate,
		LANAllowLoopback:      lanAllowLoopback,
		MetricsEnabled:        metricsEnabled,
		MetricsPublic:         metricsPublic,
		MCPQueryTokenEnabled:  mcpQueryTokenEnabled,
		EmbedEnabled:          embedEnabled,
		EmbedRequireToken:     embedRequireToken,
		EmbedForceHideBalance: embedForceHideBalance,
		EmbedFrameAncestors:   embedFrameAncestors,
		CookieSecure:          cookieSecure,
		TrustedProxies:        trustedProxies,
		ExtensionOrigins:      extensionOrigins,
		UpdateImage:           updateImage,
		LLM:                   llmConfig,
	}, nil
}

// NormalizeCookieSecure parses MYTOKEN_COOKIE_SECURE (auto | true | false).
func NormalizeCookieSecure(raw string) (string, error) {
	trimmed := strings.ToLower(strings.TrimSpace(raw))
	if trimmed == "" {
		return DefaultCookieSecure, nil
	}
	switch trimmed {
	case "auto", "true", "false":
		return trimmed, nil
	default:
		return "", fmt.Errorf("MYTOKEN_COOKIE_SECURE must be one of auto, true, false")
	}
}

const maxTrustedProxyPrefixes = 64

const maxExtensionOrigins = 64

// ParseExtensionOrigins parses MYTOKEN_EXTENSION_ORIGINS: a comma-separated
// list of complete browser-extension origins (scheme://host) allowed to pass
// the same-origin write guard. An empty value disables all extension-origin
// exemptions. Invalid entries fail startup instead of silently widening CORS.
func ParseExtensionOrigins(raw string) ([]string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return nil, nil
	}
	parts := strings.Split(trimmed, ",")
	if len(parts) > maxExtensionOrigins {
		return nil, fmt.Errorf("MYTOKEN_EXTENSION_ORIGINS must contain at most %d origins", maxExtensionOrigins)
	}
	seen := make(map[string]struct{}, len(parts))
	origins := make([]string, 0, len(parts))
	for _, part := range parts {
		value := strings.TrimSpace(part)
		if value == "" {
			continue
		}
		normalized, err := NormalizeExtensionOrigin(value)
		if err != nil {
			return nil, fmt.Errorf("MYTOKEN_EXTENSION_ORIGINS entry %q: %w", value, err)
		}
		if _, exists := seen[normalized]; exists {
			continue
		}
		seen[normalized] = struct{}{}
		origins = append(origins, normalized)
	}
	return origins, nil
}

func isExtensionScheme(scheme string) bool {
	switch strings.ToLower(scheme) {
	case "chrome-extension", "moz-extension", "safari-web-extension":
		return true
	default:
		return false
	}
}

// HasExtensionOriginScheme reports whether raw uses one of the browser
// extension schemes (chrome-extension, moz-extension, safari-web-extension),
// even if the rest of the value is not a valid origin. The same-origin write
// guard uses this to reject every extension origin that is not explicitly
// whitelisted instead of letting malformed/unknown ones fall through to the
// Sec-Fetch-Site same-origin heuristic.
func HasExtensionOriginScheme(raw string) bool {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return false
	}
	if parsed, err := url.Parse(trimmed); err == nil && isExtensionScheme(parsed.Scheme) {
		return true
	}
	lower := strings.ToLower(trimmed)
	return strings.HasPrefix(lower, "chrome-extension:") ||
		strings.HasPrefix(lower, "moz-extension:") ||
		strings.HasPrefix(lower, "safari-web-extension:")
}

// NormalizeExtensionOrigin validates a complete extension origin
// (chrome-extension://, moz-extension:// or safari-web-extension://) and
// returns its canonical lowercase scheme://host form.
func NormalizeExtensionOrigin(raw string) (string, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", errors.New("origin is empty")
	}
	parsed, err := url.Parse(trimmed)
	if err != nil {
		return "", errors.New("origin is invalid")
	}
	scheme := strings.ToLower(parsed.Scheme)
	if !isExtensionScheme(scheme) {
		return "", errors.New("origin must use chrome-extension, moz-extension or safari-web-extension")
	}
	if parsed.User != nil || parsed.Opaque != "" || parsed.Host == "" || parsed.RawQuery != "" || parsed.Fragment != "" || (parsed.Path != "" && parsed.Path != "/") {
		return "", errors.New("origin must be scheme://host with no path, query, fragment or userinfo")
	}
	host := strings.ToLower(parsed.Host)
	if host == "" || strings.ContainsAny(host, ":/?#@[]\\ \t") {
		return "", errors.New("origin host is invalid")
	}
	return scheme + "://" + host, nil
}

// ParseTrustedProxies parses MYTOKEN_TRUSTED_PROXIES: a comma-separated list
// of CIDR prefixes for reverse proxies whose X-Forwarded-For entries may be
// trusted. An empty value disables forwarded-header trust (the default).
func ParseTrustedProxies(raw string) ([]netip.Prefix, error) {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return nil, nil
	}
	parts := strings.Split(trimmed, ",")
	if len(parts) > maxTrustedProxyPrefixes {
		return nil, fmt.Errorf("MYTOKEN_TRUSTED_PROXIES must contain at most %d CIDR prefixes", maxTrustedProxyPrefixes)
	}
	prefixes := make([]netip.Prefix, 0, len(parts))
	for _, part := range parts {
		value := strings.TrimSpace(part)
		if value == "" {
			continue
		}
		prefix, err := netip.ParsePrefix(value)
		if err != nil {
			return nil, fmt.Errorf("MYTOKEN_TRUSTED_PROXIES entry %q must be a CIDR prefix (for example 127.0.0.1/32)", value)
		}
		prefixes = append(prefixes, prefix.Masked())
	}
	return prefixes, nil
}

// ValidateFrameAncestors validates and normalizes a CSP frame-ancestors policy
// value, blocking header injection characters (CR, LF, NUL, semicolons, quotes,
// paths, and unsafe schemes).
func ValidateFrameAncestors(raw string) (string, error) {
	if len(raw) > MaxFrameAncestorsBytes {
		return "", fmt.Errorf("frame-ancestors exceeds %d bytes", MaxFrameAncestorsBytes)
	}
	for i := 0; i < len(raw); i++ {
		ch := raw[i]
		if ch < 0x20 && ch != '\t' || ch == 0x7f || ch == ';' || ch == ',' {
			return "", errors.New("frame-ancestors contains forbidden control or delimiter characters")
		}
	}
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return "", errors.New("frame-ancestors cannot be empty")
	}
	tokens := strings.Fields(trimmed)
	if len(tokens) == 0 || len(tokens) > MaxFrameAncestorsTokens {
		return "", fmt.Errorf("frame-ancestors must contain between 1 and %d sources", MaxFrameAncestorsTokens)
	}

	hasNone := false
	normalized := make([]string, 0, len(tokens))
	for _, token := range tokens {
		if token == "'none'" {
			hasNone = true
		}
		if !isValidFrameAncestorToken(token) {
			return "", fmt.Errorf("invalid frame-ancestors source %q", token)
		}
		normalized = append(normalized, token)
	}
	if hasNone && len(normalized) > 1 {
		return "", errors.New("'none' cannot be combined with other frame-ancestors sources")
	}
	return strings.Join(normalized, " "), nil
}

func isValidFrameAncestorToken(token string) bool {
	if token == "'self'" || token == "'none'" || token == "*" || token == "https:" || token == "http:" {
		return true
	}

	lower := strings.ToLower(token)
	hostPort := token
	switch {
	case strings.HasPrefix(lower, "https://"):
		hostPort = token[len("https://"):]
	case strings.HasPrefix(lower, "http://"):
		hostPort = token[len("http://"):]
	case strings.Contains(lower, "://"):
		return false
	}
	if hostPort == "" || strings.ContainsAny(hostPort, "'\"`\\/?#@") {
		return false
	}
	if strings.Contains(hostPort, ":") {
		// Wait: check if port suffix or bracketed IPv6; reject non-port colons cleanly.
		if strings.HasPrefix(hostPort, "[") {
			closeBracket := strings.IndexByte(hostPort, ']')
			if closeBracket <= 1 {
				return false
			}
			host := hostPort[1:closeBracket]
			rest := hostPort[closeBracket+1:]
			if !isValidIPv6HostChars(host) {
				return false
			}
			if rest == "" {
				return true
			}
			if !strings.HasPrefix(rest, ":") {
				return false
			}
			return isValidCSPPort(rest[1:])
		}
		parts := strings.Split(hostPort, ":")
		if len(parts) != 2 {
			return false
		}
		return isValidCSPHost(parts[0]) && isValidCSPPort(parts[1])
	}
	return isValidCSPHost(hostPort)
}

func isValidCSPHost(host string) bool {
	if host == "" {
		return false
	}
	if host == "*" {
		return true
	}
	trimmed := strings.TrimPrefix(host, "*.")
	if trimmed == "" || strings.HasPrefix(trimmed, ".") || strings.HasSuffix(trimmed, ".") || strings.Contains(trimmed, "..") || strings.Contains(trimmed, "*") {
		return false
	}
	for i := 0; i < len(trimmed); i++ {
		ch := trimmed[i]
		if (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '.' || ch == '-' {
			continue
		}
		return false
	}
	return true
}

func isValidIPv6HostChars(host string) bool {
	if host == "" {
		return false
	}
	for i := 0; i < len(host); i++ {
		ch := host[i]
		if (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F') || ch == ':' || ch == '.' {
			continue
		}
		return false
	}
	return true
}

func isValidCSPPort(port string) bool {
	if port == "*" {
		return true
	}
	if port == "" {
		return false
	}
	value, err := strconv.Atoi(port)
	if err != nil {
		return false
	}
	return value >= 1 && value <= 65535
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
