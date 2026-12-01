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
// loopback and RFC 1918 IPv4 only. link-local (169.254.0.0/16, which includes
// the cloud metadata endpoint), CGNAT, multicast, unspecified and every public
// address are rejected. The receiver dials the returned IPs directly so a DNS
// rebinding answer cannot swap in a public address after validation.
func resolveLANTransferIPs(ctx context.Context, host string) ([]net.IP, *LANError) {
	if ip := net.ParseIP(host); ip != nil {
		if !allowedLANIP(ip) {
			return nil, lanErrorf(LANErrorPublicAddressRejected, "transfer host must be a loopback or RFC 1918 address")
		}
		return []net.IP{ip}, nil
	}
	if host == "localhost" {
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
		if !allowedLANIP(address.IP) {
			return nil, lanErrorf(LANErrorPublicAddressRejected, "transfer host resolves to a non-private address")
		}
		resolved = append(resolved, address.IP)
	}
	return resolved, nil
}

// allowedLANIP is the strict address policy for the pull connection.
func allowedLANIP(ip net.IP) bool {
	if ip4 := ip.To4(); ip4 != nil {
		switch {
		case ip4[0] == 127: // loopback
			return true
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
	// The macOS QR advertises IPv4 only; accept IPv6 loopback for tests and
	// localhost. ULA/link-local/public IPv6 are rejected.
	return ip.Equal(net.IPv6loopback)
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
