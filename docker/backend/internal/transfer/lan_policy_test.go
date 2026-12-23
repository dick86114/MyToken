package transfer

import (
	"context"
	"encoding/base64"
	"net"
	"net/url"
	"testing"
	"time"
)

func TestAllowedLANIPPolicyRequiresLoopbackOptIn(t *testing.T) {
	cases := []struct {
		name       string
		ip         string
		loopbackOn bool
		want       bool
	}{
		{"ipv4 loopback denied by default", "127.0.0.1", false, false},
		{"ipv4 loopback allowed with opt-in", "127.0.0.1", true, true},
		{"ipv4 other loopback /8 denied", "127.10.20.30", false, false},
		{"ipv6 loopback denied by default", "::1", false, false},
		{"ipv6 loopback allowed with opt-in", "::1", true, true},
		{"rfc1918 10/8 always allowed", "10.0.0.5", false, true},
		{"rfc1918 192.168/16 always allowed", "192.168.31.10", false, true},
		{"rfc1918 172.16/12 always allowed", "172.20.1.9", false, true},
		{"link-local metadata rejected", "169.254.169.254", true, false},
		{"cgnat rejected", "100.64.0.1", true, false},
		{"public rejected", "8.8.8.8", true, false},
		{"unspecified rejected", "0.0.0.0", true, false},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			if got := allowedLANIP(net.ParseIP(testCase.ip), testCase.loopbackOn); got != testCase.want {
				t.Fatalf("allowedLANIP(%s, %v) = %v, want %v", testCase.ip, testCase.loopbackOn, got, testCase.want)
			}
		})
	}
}

func TestResolveLANTransferIPsLoopbackRequiresExplicitOptIn(t *testing.T) {
	ctx := context.Background()
	for _, host := range []string{"127.0.0.1", "localhost", "::1"} {
		if _, err := resolveLANTransferIPs(ctx, host, false); LANErrorCode(err) != LANErrorPublicAddressRejected {
			t.Fatalf("resolveLANTransferIPs(%q, false) = %v, want %s", host, err, LANErrorPublicAddressRejected)
		}
	}
	if ips, err := resolveLANTransferIPs(ctx, "127.0.0.1", true); err != nil || len(ips) != 1 {
		t.Fatalf("resolveLANTransferIPs(127.0.0.1, true) = %v, %v", ips, err)
	}
	if ips, err := resolveLANTransferIPs(ctx, "localhost", true); err != nil || len(ips) == 0 {
		t.Fatalf("resolveLANTransferIPs(localhost, true) = %v, %v", ips, err)
	}
	// RFC 1918 targets remain allowed without the loopback opt-in.
	if ips, err := resolveLANTransferIPs(ctx, "10.1.2.3", false); err != nil || len(ips) != 1 {
		t.Fatalf("resolveLANTransferIPs(10.1.2.3, false) = %v, %v", ips, err)
	}
}

func expiredLANTestURI(reference time.Time) string {
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", "10.1.2.3")
	values.Set("port", "1234")
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", reference.Add(-time.Minute).UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", "482193")
	return "mytoken-transfer://v1?" + values.Encode()
}

func TestLANPendingBucketsPerWorkspaceAndNoCrossTenantEviction(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	receiver.SetClock(func() time.Time { return base })

	makePending := func(workspaceID, sessionID string, offset time.Duration) *lanPendingPull {
		created := base.Add(offset)
		return &lanPendingPull{
			workspaceID: workspaceID,
			uri:         &LANTransferURI{SessionID: sessionID},
			createdAt:   created,
			expiresAt:   created.Add(LANDefaultSessionTTL),
		}
	}

	// Workspace B fills its own quota first.
	for index := 0; index < lanMaxPendingPulls; index++ {
		receiver.storePending(makePending("ws-b", "b-"+string(rune('a'+index)), time.Duration(index)*time.Second))
	}
	// Workspace A overflows its quota: only its own oldest entries are evicted.
	for index := 0; index < lanMaxPendingPulls+2; index++ {
		receiver.storePending(makePending("ws-a", "a-"+string(rune('a'+index)), time.Duration(index)*time.Second))
	}
	if got := receiver.PendingSessions(); got != 2*lanMaxPendingPulls {
		t.Fatalf("pending sessions = %d, want %d", got, 2*lanMaxPendingPulls)
	}
	// Every workspace B entry survived A's overflow.
	for index := 0; index < lanMaxPendingPulls; index++ {
		sessionID := "b-" + string(rune('a'+index))
		if _, ok := receiver.takePending("ws-b", sessionID, base.Add(time.Second)); !ok {
			t.Fatalf("workspace B pending %s was evicted by workspace A overflow", sessionID)
		}
	}
	// Workspace A kept only its newest quota-sized entries.
	if _, ok := receiver.takePending("ws-a", "a-a", base.Add(time.Second)); ok {
		t.Fatal("workspace A oldest entry should have been evicted by its own overflow")
	}
	if _, ok := receiver.takePending("ws-a", "a-b", base.Add(time.Second)); ok {
		t.Fatal("workspace A second-oldest entry should have been evicted by its own overflow")
	}
	last := "a-" + string(rune('a'+lanMaxPendingPulls+1))
	if _, ok := receiver.takePending("ws-a", last, base.Add(time.Second)); !ok {
		t.Fatalf("workspace A newest entry %s was evicted", last)
	}

	// A session ID present in one workspace bucket is not visible in another.
	receiver.storePending(makePending("ws-a", "shared-session", 0))
	receiver.storePending(makePending("ws-b", "shared-session", 0))
	if _, ok := receiver.takePending("ws-b", "shared-session", base.Add(time.Second)); !ok {
		t.Fatal("workspace B session missing")
	}
	if _, ok := receiver.takePending("ws-a", "shared-session", base.Add(time.Second)); !ok {
		t.Fatal("workspace A session was removed by workspace B confirm")
	}
}

func TestLANPullRateLimitIsPerWorkspaceAndWindowResets(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	now := base
	receiver.SetClock(func() time.Time { return now })
	uri := expiredLANTestURI(base)
	ctx := context.Background()

	for attempt := 0; attempt < lanMaxPullsPerWindow; attempt++ {
		if _, err := receiver.Pull(ctx, "ws-a", uri); LANErrorCode(err) != LANErrorExpired {
			t.Fatalf("attempt %d error = %v, want expired", attempt, err)
		}
	}
	if _, err := receiver.Pull(ctx, "ws-a", uri); LANErrorCode(err) != LANErrorRateLimited {
		t.Fatalf("over-limit error = %v, want rate_limited", err)
	}
	// Another workspace has an independent budget.
	if _, err := receiver.Pull(ctx, "ws-b", uri); LANErrorCode(err) != LANErrorExpired {
		t.Fatalf("other workspace error = %v, want expired", err)
	}
	// The fixed window resets after 60 seconds.
	now = base.Add(lanPullWindowSeconds * time.Second)
	if _, err := receiver.Pull(ctx, "ws-a", uri); LANErrorCode(err) != LANErrorExpired {
		t.Fatalf("after window reset error = %v, want expired", err)
	}
}

func TestLANPullConcurrencyLimit(t *testing.T) {
	receiver, _, _ := newLANTestEnv(t)
	base := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	receiver.SetClock(func() time.Time { return base })
	for index := 0; index < lanMaxConcurrentPulls; index++ {
		receiver.pullSlots <- struct{}{}
	}
	_, err := receiver.Pull(context.Background(), "ws-concurrency", expiredLANTestURI(base))
	if LANErrorCode(err) != LANErrorRateLimited {
		t.Fatalf("concurrency-limited Pull error = %v, want rate_limited", err)
	}
	for index := 0; index < lanMaxConcurrentPulls; index++ {
		<-receiver.pullSlots
	}
}

func TestLANTimeoutErrorIsUnified(t *testing.T) {
	// Exercise the mapping helper for both deadline shapes.
	cases := []error{
		context.DeadlineExceeded,
		&net.OpError{Op: "dial", Net: "tcp", Err: timeoutStub{}},
	}
	for _, cause := range cases {
		got := lanTransferIOError(cause, "could not connect to the Mac transfer service")
		if got.Code != LANErrorTimeout {
			t.Fatalf("lanTransferIOError(%T, ...) code = %q, want %q", cause, got.Code, LANErrorTimeout)
		}
	}
	if got := lanTransferIOError(context.Canceled, "fallback message"); got.Code != LANErrorUnreachable {
		t.Fatalf("canceled code = %q, want unreachable", got.Code)
	}
}

type timeoutStub struct{}

func (timeoutStub) Error() string   { return "i/o deadline exceeded" }
func (timeoutStub) Timeout() bool   { return true }
func (timeoutStub) Temporary() bool { return true }
