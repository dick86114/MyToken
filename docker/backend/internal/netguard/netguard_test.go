package netguard

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"errors"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"strings"
	"testing"
	"time"
)

type stubResolver struct {
	records map[string][]net.IPAddr
	err     error
}

func (r stubResolver) LookupIPAddr(_ context.Context, host string) ([]net.IPAddr, error) {
	if r.err != nil {
		return nil, r.err
	}
	return r.records[host], nil
}

func TestCheckIPBlocksMetadataAndPrivateRanges(t *testing.T) {
	alwaysBlocked := []string{
		"169.254.169.254",
		"169.254.0.1",
		"0.0.0.0",
		"0.10.20.30",
		"224.0.0.1",
		"255.255.255.255",
		"100.100.100.200",
		"::",
		"fe80::1",
		"ff02::1",
		"fd00:ec2::254",
		"192.0.0.192",
		"192.0.0.1",
		"::ffff:192.0.0.192",
		"::ffff:169.254.169.254",
	}
	for _, raw := range alwaysBlocked {
		ip := net.ParseIP(raw)
		if ip == nil {
			t.Fatalf("parse %s failed", raw)
		}
		if err := CheckIP(ip, false); err == nil {
			t.Errorf("CheckIP(%s, false) expected error", raw)
		}
		if err := CheckIP(ip, true); err == nil {
			t.Errorf("CheckIP(%s, true) must unconditionally block metadata/link-local/unspecified/multicast", raw)
		}
	}

	privateOnly := []string{
		"127.0.0.1",
		"127.255.255.254",
		"10.0.0.1",
		"172.16.5.4",
		"192.168.1.10",
		"100.64.0.1",
		"::1",
		"fc00::1",
		"fd12:3456::1",
		"::ffff:127.0.0.1",
		"::ffff:10.0.0.1",
	}
	for _, raw := range privateOnly {
		ip := net.ParseIP(raw)
		if ip == nil {
			t.Fatalf("parse %s failed", raw)
		}
		if err := CheckIP(ip, false); err == nil {
			t.Errorf("CheckIP(%s, false) expected private block", raw)
		}
		if err := CheckIP(ip, true); err != nil {
			t.Errorf("CheckIP(%s, true) unexpectedly blocked private address: %v", raw, err)
		}
	}

	public := []string{
		"93.184.216.34",
		"1.1.1.1",
		"2606:4700:4700::1111",
	}
	for _, raw := range public {
		ip := net.ParseIP(raw)
		if err := CheckIP(ip, false); err != nil {
			t.Errorf("CheckIP(%s, false) unexpected error: %v", raw, err)
		}
		if err := CheckIP(ip, true); err != nil {
			t.Errorf("CheckIP(%s, true) unexpected error: %v", raw, err)
		}
	}
}

func TestDialerResolvesAllIPsAndPinsValidatedIP(t *testing.T) {
	var dialedTarget string
	dialer := &Dialer{
		AllowPrivate: false,
		Resolver: stubResolver{
			records: map[string][]net.IPAddr{
				"public.example": {{IP: net.ParseIP("93.184.216.34")}},
				"mixed.example":  {{IP: net.ParseIP("93.184.216.34")}, {IP: net.ParseIP("10.0.0.5")}},
				"meta.example":   {{IP: net.ParseIP("169.254.169.254")}},
			},
		},
		BaseDialer: func(_ context.Context, _, address string) (net.Conn, error) {
			dialedTarget = address
			c1, c2 := net.Pipe()
			_ = c2.Close()
			return c1, nil
		},
	}

	conn, err := dialer.DialContext(context.Background(), "tcp", "public.example:443")
	if err != nil {
		t.Fatalf("DialContext public.example: %v", err)
	}
	_ = conn.Close()
	if dialedTarget != "93.184.216.34:443" {
		t.Fatalf("expected pinned IP dial 93.184.216.34:443, got %q", dialedTarget)
	}

	if _, err := dialer.DialContext(context.Background(), "tcp", "mixed.example:443"); err == nil {
		t.Fatal("expected mixed public/private DNS result to be rejected")
	}
	if _, err := dialer.DialContext(context.Background(), "tcp", "meta.example:80"); err == nil {
		t.Fatal("expected metadata DNS result to be rejected")
	}

	dialer.AllowPrivate = true
	if _, err := dialer.DialContext(context.Background(), "tcp", "meta.example:80"); err == nil {
		t.Fatal("expected metadata DNS result to stay rejected even when AllowPrivate=true")
	}
	conn, err = dialer.DialContext(context.Background(), "tcp", "mixed.example:8443")
	if err != nil {
		t.Fatalf("expected private allowed when AllowPrivate=true: %v", err)
	}
	_ = conn.Close()
}

func TestWebhookHTTPClientBlocksRedirects(t *testing.T) {
	privateTarget := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
	}))
	defer privateTarget.Close()

	redirector := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, privateTarget.URL, http.StatusFound)
	}))
	defer redirector.Close()

	client := NewHTTPClient(true, 5*time.Second, true)
	resp, err := client.Get(redirector.URL)
	if err == nil {
		resp.Body.Close()
		t.Fatal("expected webhook client to block 302 redirect")
	}
	if !strings.Contains(err.Error(), "redirects are blocked") {
		t.Fatalf("unexpected error: %v", err)
	}
}

func TestProviderRedirectsToCloudMetadataBlockedEvenWithAllowPrivate(t *testing.T) {
	redirector := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, "http://192.0.0.192/latest/meta-data", http.StatusFound)
	}))
	defer redirector.Close()

	client := NewHTTPClient(true, 5*time.Second, false)
	resp, err := client.Get(redirector.URL)
	if err == nil {
		resp.Body.Close()
		t.Fatal("expected redirect to 192.0.0.192 to be rejected")
	}
	if !strings.Contains(err.Error(), "redirect target rejected") {
		t.Fatalf("unexpected error: %v", err)
	}
}

func TestDialTLSContextPreservesSNIAndCancels(t *testing.T) {
	priv, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("generate rsa key: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "smtp.example.test"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		DNSNames:     []string{"smtp.example.test"},
		KeyUsage:     x509.KeyUsageKeyEncipherment | x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &priv.PublicKey, priv)
	if err != nil {
		t.Fatalf("create cert: %v", err)
	}
	cert := tls.Certificate{Certificate: [][]byte{der}, PrivateKey: priv}

	pool := x509.NewCertPool()
	parsedCert, _ := x509.ParseCertificate(der)
	pool.AddCert(parsedCert)

	ln, err := tls.Listen("tcp", "127.0.0.1:0", &tls.Config{Certificates: []tls.Certificate{cert}})
	if err != nil {
		t.Fatalf("tls listen: %v", err)
	}
	defer ln.Close()

	go func() {
		conn, acceptErr := ln.Accept()
		if acceptErr == nil {
			_ = conn.(*tls.Conn).Handshake()
			_ = conn.Close()
		}
	}()

	_, port, _ := net.SplitHostPort(ln.Addr().String())
	d := &Dialer{
		AllowPrivate: true,
		Resolver: stubResolver{
			records: map[string][]net.IPAddr{
				"smtp.example.test": {{IP: net.ParseIP("127.0.0.1")}},
			},
		},
	}

	conn, err := d.DialTLSContext(context.Background(), "tcp", net.JoinHostPort("smtp.example.test", port), &tls.Config{
		RootCAs: pool,
	})
	if err != nil {
		t.Fatalf("DialTLSContext: %v", err)
	}
	_ = conn.Close()

	// Verify pre-canceled context fails immediately without dialing.
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := d.DialTLSContext(ctx, "tcp", net.JoinHostPort("smtp.example.test", port), &tls.Config{RootCAs: pool}); !errors.Is(err, context.Canceled) {
		t.Fatalf("expected context.Canceled, got %v", err)
	}
}

func TestMetadataHostnamesAndResolvedMetadataBlockedEvenWithAllowPrivate(t *testing.T) {
	for _, host := range []string{
		"metadata.google.internal",
		"metadata.goog",
		"metadata.tencentyun.com",
		"instance-data",
		"instance-data.ec2.internal",
		"metadata.google.internal.",
	} {
		if err := ValidateHostLiteral(host, true); err == nil {
			t.Errorf("ValidateHostLiteral(%q, true) expected metadata block", host)
		}
		if _, err := ValidateURL("http://"+host+"/v1", true); err == nil {
			t.Errorf("ValidateURL(%q, true) expected metadata block", host)
		}
	}

	// A public-looking hostname resolving to a metadata IP is blocked at dial
	// time even when AllowPrivate=true.
	dialer := &Dialer{
		AllowPrivate: true,
		Resolver: stubResolver{records: map[string][]net.IPAddr{
			"rebind.example": {{IP: net.ParseIP("169.254.169.254")}},
		}},
		BaseDialer: func(context.Context, string, string) (net.Conn, error) {
			t.Error("BaseDialer must not run for a metadata address")
			return nil, errors.New("unexpected dial")
		},
	}
	if _, err := dialer.DialContext(context.Background(), "tcp", "rebind.example:80"); err == nil {
		t.Fatal("DialContext to host resolving to 169.254.169.254 should fail")
	}

	// Resolved private/RFC1918 and loopback addresses remain reachable with
	// AllowPrivate=true (self-hosted Ollama / LAN model servers).
	for _, raw := range []string{"127.0.0.1", "10.0.0.5", "192.168.1.20", "::1"} {
		addr, err := netip.ParseAddr(raw)
		if err != nil {
			t.Fatalf("ParseAddr(%q): %v", raw, err)
		}
		if err := CheckAddr(addr, true); err != nil {
			t.Errorf("CheckAddr(%s, true) unexpectedly blocked: %v", raw, err)
		}
	}
}
