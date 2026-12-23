package transfer

import (
	"context"
	"encoding/base64"
	"net"
	"net/url"
	"testing"
	"time"
)

func testURIValues() url.Values {
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", "192.168.1.20")
	values.Set("port", "53210")
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", "2026-12-01T10:05:00.000Z")
	values.Set("code", "482193")
	return values
}

func testURIRaw(values url.Values) string {
	return "mytoken-transfer://v1?" + values.Encode()
}

func TestParseLANTransferURI(t *testing.T) {
	uri, err := ParseLANTransferURI(testURIRaw(testURIValues()))
	if err != nil {
		t.Fatalf("parse valid URI: %v", err)
	}
	if uri.SessionID != "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30" ||
		uri.Host != "192.168.1.20" || uri.Port != 53210 ||
		uri.ConnectionCode != "482193" || len(uri.PublicKey) != 32 {
		t.Fatalf("unexpected parsed URI: %+v", uri)
	}
	if got := uri.ExpiresAt.UTC(); !got.Equal(time.Date(2026, 12, 1, 10, 5, 0, 0, time.UTC)) {
		t.Fatalf("expiresAt = %s", got)
	}
}

func TestParseLANTransferURIRejections(t *testing.T) {
	cases := map[string]func() string{
		"empty": func() string { return "" },
		"wrong scheme": func() string {
			return "https://v1?" + testURIValues().Encode()
		},
		"wrong version": func() string {
			values := testURIValues()
			return "mytoken-transfer://v2?" + values.Encode()
		},
		"path": func() string {
			return "mytoken-transfer://v1/x?" + testURIValues().Encode()
		},
		"fragment": func() string { return testURIRaw(testURIValues()) + "#frag" },
		"userinfo": func() string {
			return "mytoken-transfer://user@v1?" + testURIValues().Encode()
		},
		"missing key": func() string {
			values := testURIValues()
			values.Del("code")
			return testURIRaw(values)
		},
		"extra key": func() string {
			values := testURIValues()
			values.Set("extra", "1")
			return testURIRaw(values)
		},
		"duplicate key": func() string {
			return testURIRaw(testURIValues()) + "&code=482193"
		},
		"lowercase uuid": func() string {
			values := testURIValues()
			values.Set("session", "5e7b0a62-9c1f-4e3a-8d2b-1f6c4a9e7d30")
			return testURIRaw(values)
		},
		"bad uuid": func() string {
			values := testURIValues()
			values.Set("session", "not-a-uuid")
			return testURIRaw(values)
		},
		"bad host": func() string {
			values := testURIValues()
			values.Set("host", "exa mple")
			return testURIRaw(values)
		},
		"host with colon": func() string {
			values := testURIValues()
			values.Set("host", "192.168.1.20:80")
			return testURIRaw(values)
		},
		"numeric host": func() string {
			values := testURIValues()
			values.Set("host", "1.2.3")
			return testURIRaw(values)
		},
		"port zero": func() string {
			values := testURIValues()
			values.Set("port", "0")
			return testURIRaw(values)
		},
		"port too large": func() string {
			values := testURIValues()
			values.Set("port", "70000")
			return testURIRaw(values)
		},
		"port not decimal": func() string {
			values := testURIValues()
			values.Set("port", "53k")
			return testURIRaw(values)
		},
		"short public key": func() string {
			values := testURIValues()
			values.Set("publicKey", "A")
			return testURIRaw(values)
		},
		"padded public key": func() string {
			values := testURIValues()
			values.Set("publicKey", base64.URLEncoding.EncodeToString(make([]byte, 32)))
			return testURIRaw(values)
		},
		"bad expiry": func() string {
			values := testURIValues()
			values.Set("expiry", "soon")
			return testURIRaw(values)
		},
		"expiry no ms": func() string {
			values := testURIValues()
			values.Set("expiry", "2026-12-01T10:05:00Z")
			return testURIRaw(values)
		},
		"short code": func() string {
			values := testURIValues()
			values.Set("code", "12345")
			return testURIRaw(values)
		},
		"code out of range": func() string {
			values := testURIValues()
			values.Set("code", "99999")
			return testURIRaw(values)
		},
		"code not digits": func() string {
			values := testURIValues()
			values.Set("code", "48219x")
			return testURIRaw(values)
		},
	}
	for name, build := range cases {
		t.Run(name, func(t *testing.T) {
			raw := build()
			if _, err := ParseLANTransferURI(raw); err == nil {
				t.Fatalf("expected rejection for %q", raw)
			} else if code := LANErrorCode(err); code != LANErrorInvalidURI {
				t.Fatalf("error code = %q, want %q", code, LANErrorInvalidURI)
			}
		})
	}
}

func TestLANTransferURIExpiry(t *testing.T) {
	now := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	values := testURIValues()
	values.Set("expiry", now.Add(time.Minute).Format("2006-01-02T15:04:05.000Z"))
	uri, err := ParseLANTransferURI(testURIRaw(values))
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if uri.Expired(now) {
		t.Fatal("future expiry must not be expired")
	}
	if !uri.Expired(now.Add(time.Minute)) {
		t.Fatal("expiry boundary must be expired")
	}
}

func TestAllowedLANIP(t *testing.T) {
	allowedWithLoopbackOptIn := []string{"127.0.0.1", "10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.5", "::1"}
	rfc1918Only := []string{"10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.5"}
	loopback := []string{"127.0.0.1", "::1"}
	rejected := []string{"8.8.8.8", "169.254.169.254", "169.254.1.1", "100.100.100.200", "100.64.0.1", "172.32.0.1", "0.0.0.0", "224.0.0.1", "fd00::1", "fe80::1", "2001:4860:4860::8888"}
	for _, value := range allowedWithLoopbackOptIn {
		ip := net.ParseIP(value)
		if ip == nil || !allowedLANIP(ip, true) {
			t.Errorf("%s must be allowed with the loopback opt-in", value)
		}
	}
	for _, value := range rfc1918Only {
		ip := net.ParseIP(value)
		if ip == nil || !allowedLANIP(ip, false) {
			t.Errorf("%s must be allowed without the loopback opt-in", value)
		}
	}
	for _, value := range loopback {
		ip := net.ParseIP(value)
		if ip == nil || allowedLANIP(ip, false) {
			t.Errorf("%s must be rejected without the loopback opt-in", value)
		}
	}
	for _, value := range rejected {
		ip := net.ParseIP(value)
		if ip == nil || allowedLANIP(ip, true) {
			t.Errorf("%s must be rejected", value)
		}
	}
}

func TestResolveLANTransferIPsRejectsPublicAndMetadata(t *testing.T) {
	for _, host := range []string{"8.8.8.8", "169.254.169.254", "100.100.100.200", "0.0.0.0", "fd00::1"} {
		if _, err := resolveLANTransferIPs(context.Background(), host, false); err == nil {
			t.Fatalf("%s must be rejected", host)
		} else if err.Code != LANErrorPublicAddressRejected {
			t.Fatalf("%s error = %q, want %q", host, err.Code, LANErrorPublicAddressRejected)
		}
	}
	if _, err := resolveLANTransferIPs(context.Background(), "localhost", false); err == nil || err.Code != LANErrorPublicAddressRejected {
		t.Fatalf("localhost without opt-in error = %v, want %q", err, LANErrorPublicAddressRejected)
	}
	ips, err := resolveLANTransferIPs(context.Background(), "localhost", true)
	if err != nil || len(ips) == 0 || !allowedLANIP(ips[0], true) {
		t.Fatalf("localhost must resolve to an allowed address with the opt-in: %v %v", ips, err)
	}
}
