package transfer

import (
	"context"
	"errors"
	"net"
	"strconv"
	"time"
)

// lanResolveTimeout bounds DNS lookups so a malicious hostname cannot pin a
// handler goroutine.
const lanResolveTimeout = 3 * time.Second

// resolveLANTransferIPs resolves a QR host and enforces the LAN-only policy:
// RFC 1918 IPv4 only by default. Loopback (127.0.0.0/8, ::1, localhost) is
// rejected unless the operator explicitly enables it for development/tests
// with MYTOKEN_LAN_ALLOW_LOOPBACK=true. link-local (169.254.0.0/16, which
// includes the cloud metadata endpoint), CGNAT, multicast, unspecified and
// every public address are always rejected. The receiver dials the returned
// IPs directly so a DNS rebinding answer cannot swap in a public address after
// validation.
func resolveLANTransferIPs(ctx context.Context, host string, allowLoopback bool) ([]net.IP, *LANError) {
	if ip := net.ParseIP(host); ip != nil {
		if !allowedLANIP(ip, allowLoopback) {
			return nil, lanRejectedAddressError(allowLoopback)
		}
		return []net.IP{ip}, nil
	}
	if host == "localhost" {
		if !allowLoopback {
			return nil, lanRejectedAddressError(allowLoopback)
		}
		return []net.IP{net.IPv4(127, 0, 0, 1), net.IPv6loopback}, nil
	}
	lookupCtx, cancel := context.WithTimeout(ctx, lanResolveTimeout)
	defer cancel()
	addresses, err := net.DefaultResolver.LookupIPAddr(lookupCtx, host)
	if err != nil || len(addresses) == 0 {
		return nil, lanErrorf(LANErrorUnreachable, "could not resolve transfer host")
	}
	resolved := make([]net.IP, 0, len(addresses))
	for _, address := range addresses {
		if !allowedLANIP(address.IP, allowLoopback) {
			return nil, lanErrorf(LANErrorPublicAddressRejected, "transfer host resolves to a non-private address")
		}
		resolved = append(resolved, address.IP)
	}
	return resolved, nil
}

func lanRejectedAddressError(allowLoopback bool) *LANError {
	if allowLoopback {
		return lanErrorf(LANErrorPublicAddressRejected, "transfer host must be a loopback or RFC 1918 address")
	}
	return lanErrorf(LANErrorPublicAddressRejected, "transfer host must be an RFC 1918 LAN address; loopback is disabled")
}

// allowedLANIP is the strict address policy for the pull connection.
func allowedLANIP(ip net.IP, allowLoopback bool) bool {
	if ip4 := ip.To4(); ip4 != nil {
		switch {
		case ip4[0] == 127: // loopback requires explicit opt-in
			return allowLoopback
		case ip4[0] == 10:
			return true
		case ip4[0] == 192 && ip4[1] == 168:
			return true
		case ip4[0] == 172 && ip4[1] >= 16 && ip4[1] <= 31:
			return true
		default:
			return false
		}
	}
	// The macOS QR advertises IPv4 only; accept IPv6 loopback only when the
	// explicit loopback opt-in is enabled. ULA/link-local/public IPv6 are
	// rejected.
	return allowLoopback && ip.Equal(net.IPv6loopback)
}

// dialLANTransfer dials the already-validated IPs in order.
func dialLANTransfer(ctx context.Context, ips []net.IP, port int) (net.Conn, error) {
	dialer := net.Dialer{Timeout: 8 * time.Second}
	var lastErr error
	for _, ip := range ips {
		conn, err := dialer.DialContext(ctx, "tcp", net.JoinHostPort(ip.String(), strconv.Itoa(port)))
		if err == nil {
			return conn, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = errors.New("no reachable transfer address")
	}
	return nil, lastErr
}
