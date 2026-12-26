// Package netguard provides unified outbound SSRF validation and dialing for
// provider upstreams, alert webhooks, and alert SMTP servers.
package netguard

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"time"
)

const (
	defaultDialTimeout    = 10 * time.Second
	defaultKeepAlive      = 30 * time.Second
	defaultResolveTimeout = 5 * time.Second
)

var (
	// Unconditionally blocked regardless of AllowPrivate.
	alwaysBlockedPrefixes = []netip.Prefix{
		netip.MustParsePrefix("0.0.0.0/8"),          // "This" network / unspecified
		netip.MustParsePrefix("169.254.0.0/16"),     // IPv4 link-local & AWS/GCP/Azure metadata
		netip.MustParsePrefix("100.100.100.200/32"), // Alibaba Cloud metadata
		netip.MustParsePrefix("192.0.0.0/24"),       // IETF protocol assignments / Oracle Cloud metadata (192.0.0.192)
		netip.MustParsePrefix("fd00:ec2::254/128"),  // AWS EC2 IPv6 metadata
		netip.MustParsePrefix("fe80::/10"),          // IPv6 link-local
		netip.MustParsePrefix("224.0.0.0/4"),        // IPv4 multicast
		netip.MustParsePrefix("ff00::/8"),           // IPv6 multicast
		netip.MustParsePrefix("255.255.255.255/32"), // Limited broadcast
		netip.MustParsePrefix("::/128"),             // IPv6 unspecified
	}

	// Blocked whenever AllowPrivate is false.
	privateAndReservedPrefixes = []netip.Prefix{
		netip.MustParsePrefix("10.0.0.0/8"),      // RFC 1918
		netip.MustParsePrefix("127.0.0.0/8"),     // Loopback
		netip.MustParsePrefix("172.16.0.0/12"),   // RFC 1918
		netip.MustParsePrefix("192.168.0.0/16"),  // RFC 1918
		netip.MustParsePrefix("100.64.0.0/10"),   // CGNAT / RFC 6598
		netip.MustParsePrefix("192.0.2.0/24"),    // TEST-NET-1
		netip.MustParsePrefix("198.18.0.0/15"),   // Benchmarking
		netip.MustParsePrefix("198.51.100.0/24"), // TEST-NET-2
		netip.MustParsePrefix("203.0.113.0/24"),  // TEST-NET-3
		netip.MustParsePrefix("240.0.0.0/4"),     // Reserved / future use
		netip.MustParsePrefix("::1/128"),         // IPv6 loopback
		netip.MustParsePrefix("fc00::/7"),        // IPv6 unique local
		netip.MustParsePrefix("fec0::/10"),       // Deprecated site-local
		netip.MustParsePrefix("2001:db8::/32"),   // Documentation
		netip.MustParsePrefix("2002::/16"),       // 6to4 (can embed private IPv4)
		netip.MustParsePrefix("64:ff9b:1::/48"),  // NAT64 local-use
	}
)

// Resolver looks up IP addresses for a hostname.
type Resolver interface {
	LookupIPAddr(ctx context.Context, host string) ([]net.IPAddr, error)
}

// Dialer validates resolved IP addresses before dialing the verified IP
// directly, eliminating DNS rebinding and blocking cloud metadata endpoints.
type Dialer struct {
	AllowPrivate bool
	Timeout      time.Duration
	KeepAlive    time.Duration
	Resolver     Resolver
	BaseDialer   func(ctx context.Context, network, address string) (net.Conn, error)
}

// CheckIP validates one net.IP against the SSRF policy.
func CheckIP(ip net.IP, allowPrivate bool) error {
	addr, ok := netip.AddrFromSlice(ip)
	if !ok {
		return errors.New("invalid IP address")
	}
	return CheckAddr(addr, allowPrivate)
}

// CheckAddr validates one netip.Addr against the SSRF policy. Link-local,
// cloud metadata, unspecified, and multicast addresses are unconditionally
// rejected regardless of allowPrivate.
func CheckAddr(addr netip.Addr, allowPrivate bool) error {
	if !addr.IsValid() {
		return errors.New("invalid IP address")
	}
	// Strip zone and unwrap IPv4-mapped IPv6 addresses (e.g. ::ffff:169.254.169.254)
	// so every check applies uniformly across v4 and v6 representations.
	unmapped := addr.WithZone("").Unmap()

	if unmapped.IsUnspecified() || unmapped.IsLinkLocalUnicast() || unmapped.IsLinkLocalMulticast() || unmapped.IsMulticast() {
		return fmt.Errorf("address %s is unconditionally blocked", unmapped)
	}
	for _, prefix := range alwaysBlockedPrefixes {
		if prefix.Contains(unmapped) {
			return fmt.Errorf("address %s belongs to blocked range %s", unmapped, prefix)
		}
	}
	if allowPrivate {
		return nil
	}

	if unmapped.IsLoopback() || unmapped.IsPrivate() || unmapped.IsInterfaceLocalMulticast() {
		return fmt.Errorf("private or loopback address %s is blocked", unmapped)
	}
	for _, prefix := range privateAndReservedPrefixes {
		if prefix.Contains(unmapped) {
			return fmt.Errorf("address %s belongs to non-public range %s", unmapped, prefix)
		}
	}
	if !unmapped.IsGlobalUnicast() {
		return fmt.Errorf("non-global address %s is blocked", unmapped)
	}
	return nil
}

// ValidateHostLiteral validates a literal hostname or IP string (without port)
// before dialing or saving URL configuration. Note that domains must still pass
// full DNS resolution checks in Dialer.DialContext when connecting.
func ValidateHostLiteral(host string, allowPrivate bool) error {
	cleaned := strings.TrimSpace(host)
	cleaned = strings.TrimPrefix(cleaned, "[")
	cleaned = strings.TrimSuffix(cleaned, "]")
	if cleaned == "" {
		return errors.New("host is empty")
	}
	if isMetadataHostname(cleaned) {
		return fmt.Errorf("host %q is a cloud metadata endpoint and is blocked", cleaned)
	}
	if !allowPrivate && isLocalhostName(cleaned) {
		return fmt.Errorf("host %q resolves to loopback and is blocked", cleaned)
	}
	if addr, err := netip.ParseAddr(cleaned); err == nil {
		return CheckAddr(addr, allowPrivate)
	}
	if ip := net.ParseIP(cleaned); ip != nil {
		return CheckIP(ip, allowPrivate)
	}
	return nil
}

// ValidateURL parses rawURL, enforces http/https, and validates its host literal.
func ValidateURL(rawURL string, allowPrivate bool) (*url.URL, error) {
	trimmed := strings.TrimSpace(rawURL)
	if trimmed == "" {
		return nil, errors.New("URL is empty")
	}
	parsed, err := url.Parse(trimmed)
	if err != nil {
		return nil, errors.New("URL is invalid")
	}
	scheme := strings.ToLower(parsed.Scheme)
	if scheme != "http" && scheme != "https" {
		return nil, fmt.Errorf("unsupported URL scheme %q", parsed.Scheme)
	}
	hostname := parsed.Hostname()
	if hostname == "" {
		return nil, errors.New("URL host is required")
	}
	if err := ValidateHostLiteral(hostname, allowPrivate); err != nil {
		return nil, err
	}
	return parsed, nil
}

// ResolveAndValidate resolves all A/AAAA records for host and requires every
// returned IP address to pass CheckAddr.
func (d *Dialer) ResolveAndValidate(ctx context.Context, host string) ([]netip.Addr, error) {
	cleaned := strings.TrimSpace(host)
	cleaned = strings.TrimPrefix(cleaned, "[")
	cleaned = strings.TrimSuffix(cleaned, "]")
	if cleaned == "" {
		return nil, errors.New("host is empty")
	}
	if isMetadataHostname(cleaned) {
		return nil, fmt.Errorf("host %q is a cloud metadata endpoint and is blocked", cleaned)
	}

	if addr, err := netip.ParseAddr(cleaned); err == nil {
		if err := CheckAddr(addr, d.AllowPrivate); err != nil {
			return nil, err
		}
		return []netip.Addr{addr.Unmap()}, nil
	}
	if !d.AllowPrivate && isLocalhostName(cleaned) {
		return nil, fmt.Errorf("host %q resolves to loopback and is blocked", cleaned)
	}

	resolveCtx, cancel := context.WithTimeout(ctx, defaultResolveTimeout)
	defer cancel()

	resolver := d.Resolver
	if resolver == nil {
		resolver = net.DefaultResolver
	}
	records, err := resolver.LookupIPAddr(resolveCtx, cleaned)
	if err != nil {
		return nil, fmt.Errorf("resolve host %q: %w", cleaned, err)
	}
	if len(records) == 0 {
		return nil, fmt.Errorf("host %q returned no IP addresses", cleaned)
	}

	validated := make([]netip.Addr, 0, len(records))
	seen := make(map[netip.Addr]struct{}, len(records))
	for _, record := range records {
		addr, ok := netip.AddrFromSlice(record.IP)
		if !ok {
			return nil, fmt.Errorf("host %q returned invalid IP address", cleaned)
		}
		if err := CheckAddr(addr, d.AllowPrivate); err != nil {
			return nil, err
		}
		canonical := addr.WithZone("").Unmap()
		if _, exists := seen[canonical]; !exists {
			seen[canonical] = struct{}{}
			validated = append(validated, canonical)
		}
	}
	return validated, nil
}

// DialContext resolves host, validates all resolved IPs, and connects directly
// to a validated IP literal to prevent DNS rebinding.
func (d *Dialer) DialContext(ctx context.Context, network, address string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(address)
	if err != nil {
		return nil, fmt.Errorf("invalid dial address: %w", err)
	}
	addrs, err := d.ResolveAndValidate(ctx, host)
	if err != nil {
		return nil, err
	}

	dialFn := d.BaseDialer
	if dialFn == nil {
		timeout := d.Timeout
		if timeout <= 0 {
			timeout = defaultDialTimeout
		}
		keepAlive := d.KeepAlive
		if keepAlive <= 0 {
			keepAlive = defaultKeepAlive
		}
		nd := &net.Dialer{Timeout: timeout, KeepAlive: keepAlive}
		dialFn = nd.DialContext
	}

	var lastErr error
	for _, addr := range addrs {
		target := net.JoinHostPort(addr.String(), port)
		conn, dialErr := dialFn(ctx, network, target)
		if dialErr == nil {
			return conn, nil
		}
		lastErr = dialErr
	}
	if lastErr == nil {
		lastErr = errors.New("no validated addresses available")
	}
	return nil, lastErr
}

// DialTLSContext establishes a TCP connection via DialContext (blocking SSRF
// and DNS rebinding) and performs a context-cancellable TLS handshake using the
// original hostname for SNI and certificate verification.
func (d *Dialer) DialTLSContext(ctx context.Context, network, address string, tlsCfg *tls.Config) (net.Conn, error) {
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return nil, fmt.Errorf("invalid TLS dial address: %w", err)
	}
	rawConn, err := d.DialContext(ctx, network, address)
	if err != nil {
		return nil, err
	}

	var cfg *tls.Config
	if tlsCfg == nil {
		cfg = &tls.Config{MinVersion: tls.VersionTLS12}
	} else {
		cfg = tlsCfg.Clone()
	}
	if cfg.ServerName == "" {
		cfg.ServerName = strings.TrimSuffix(strings.TrimPrefix(host, "["), "]")
	}
	if cfg.MinVersion == 0 {
		cfg.MinVersion = tls.VersionTLS12
	}

	tlsConn := tls.Client(rawConn, cfg)
	if err := tlsConn.HandshakeContext(ctx); err != nil {
		_ = rawConn.Close()
		return nil, err
	}
	return tlsConn, nil
}

// NewHTTPClient returns an http.Client backed by the unified SSRF dialer.
// When blockRedirects is true (used for alert webhooks), any HTTP 3xx redirect
// immediately fails. When false (used for providers), redirects are capped at 10
// hops and each hop is re-validated for scheme and SSRF constraints.
func NewHTTPClient(allowPrivate bool, timeout time.Duration, blockRedirects bool) *http.Client {
	dialer := &Dialer{
		AllowPrivate: allowPrivate,
		Timeout:      defaultDialTimeout,
		KeepAlive:    defaultKeepAlive,
	}
	transport := &http.Transport{
		Proxy:               nil, // Prevent HTTP_PROXY environment bypass of SSRF dialer.
		DialContext:         dialer.DialContext,
		TLSHandshakeTimeout: defaultDialTimeout,
		IdleConnTimeout:     90 * time.Second,
		ForceAttemptHTTP2:   true,
	}
	client := &http.Client{
		Transport: transport,
		Timeout:   timeout,
	}
	if blockRedirects {
		client.CheckRedirect = func(*http.Request, []*http.Request) error {
			return errors.New("http redirects are blocked by webhook SSRF policy")
		}
	} else {
		client.CheckRedirect = func(req *http.Request, via []*http.Request) error {
			if len(via) >= 10 {
				return errors.New("stopped after 10 redirects")
			}
			if _, err := ValidateURL(req.URL.String(), allowPrivate); err != nil {
				return fmt.Errorf("redirect target rejected: %w", err)
			}
			return nil
		}
	}
	return client
}

func isLocalhostName(host string) bool {
	lower := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	return lower == "localhost" || strings.HasSuffix(lower, ".localhost")
}

// metadataHostnames are known cloud instance-metadata hostnames. They are
// rejected unconditionally, even when AllowPrivate is true, because they
// resolve to link-local metadata services.
var metadataHostnames = map[string]bool{
	"metadata":                   true,
	"metadata.google.internal":   true,
	"metadata.goog":              true,
	"metadata.tencentyun.com":    true,
	"instance-data":              true,
	"instance-data.ec2.internal": true,
}

func isMetadataHostname(host string) bool {
	lower := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	return metadataHostnames[lower]
}
