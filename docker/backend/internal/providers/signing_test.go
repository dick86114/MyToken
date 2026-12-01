package providers

import (
	"net/url"
	"testing"
	"time"
)

// This vector was computed independently from the algorithm in
// RoutinUsage/Providers/VolcengineSigning.swift (canonical request, HMAC chain
// and Authorization layout) so the Go port cannot drift silently.
const (
	signingTestAccessKeyID = "AKLTtestaccesskey0001"
	signingTestSecret      = "test-secret-access-key-0001"
	signingTestRegion      = "cn-beijing"
	signingTestBody        = `{"Plan":"CodingPlan"}`
	signingTestPayloadHash = "9562118cea674b7aa3155c6d0d765248691367e6878eb1a81db873a574c5dbcf"
	signingTestSignature   = "d566440615302edd642ecb0098c047e3612a3da29fcfa3ab93de02db11a502fe"
)

func TestVolcengineSignerMatchesFixedVector(t *testing.T) {
	target, err := url.Parse("https://ark.cn-beijing.volcengineapi.com/?Action=GetPersonalPlan&Version=2024-01-01")
	if err != nil {
		t.Fatalf("parse URL: %v", err)
	}
	date := time.Date(2026, 12, 1, 8, 9, 10, 0, time.UTC)
	signer := VolcengineRequestSigner{Service: "ark", RequestType: "request"}

	headers := signer.Sign(
		"POST",
		target,
		map[string]string{
			"Content-Type": "application/json",
			"Host":         target.Host,
		},
		[]byte(signingTestBody),
		VolcengineCredential{
			AccessKeyID:     signingTestAccessKeyID,
			SecretAccessKey: signingTestSecret,
			Region:          signingTestRegion,
		},
		date,
	)

	if got := headers["X-Date"]; got != "20261201T080910Z" {
		t.Errorf("X-Date = %q", got)
	}
	if got := headers["X-Content-Sha256"]; got != signingTestPayloadHash {
		t.Errorf("X-Content-Sha256 = %q, want %q", got, signingTestPayloadHash)
	}
	wantAuthorization := "HMAC-SHA256 Credential=" + signingTestAccessKeyID +
		"/20261201/" + signingTestRegion + "/ark/request, " +
		"SignedHeaders=content-type;host;x-content-sha256;x-date, Signature=" + signingTestSignature
	if got := headers["Authorization"]; got != wantAuthorization {
		t.Errorf("Authorization = %q\nwant %q", got, wantAuthorization)
	}
	if got := headers["Host"]; got != "ark.cn-beijing.volcengineapi.com" {
		t.Errorf("Host = %q", got)
	}
}

func TestVolcengineSignerCanonicalQueryIsSortedAndEncoded(t *testing.T) {
	target, err := url.Parse("https://ark.cn-beijing.volcengineapi.com/?Version=2024-01-01&Action=GetPersonalPlan&Name=a%20b~c")
	if err != nil {
		t.Fatalf("parse URL: %v", err)
	}
	want := "Action=GetPersonalPlan&Name=a%20b~c&Version=2024-01-01"
	if got := canonicalQueryString(target); got != want {
		t.Fatalf("canonicalQueryString = %q, want %q", got, want)
	}
}

func TestVolcengineSignerQueryOrderDoesNotChangeSignature(t *testing.T) {
	date := time.Date(2026, 12, 1, 8, 9, 10, 0, time.UTC)
	signer := VolcengineRequestSigner{Service: "ark", RequestType: "request"}
	credential := VolcengineCredential{
		AccessKeyID:     signingTestAccessKeyID,
		SecretAccessKey: signingTestSecret,
		Region:          signingTestRegion,
	}
	first, _ := url.Parse("https://ark.cn-beijing.volcengineapi.com/?Action=GetPersonalPlan&Version=2024-01-01")
	second, _ := url.Parse("https://ark.cn-beijing.volcengineapi.com/?Version=2024-01-01&Action=GetPersonalPlan")
	sign := func(target *url.URL) map[string]string {
		return signer.Sign("POST", target, map[string]string{
			"Content-Type": "application/json",
			"Host":         target.Host,
		}, []byte(signingTestBody), credential, date)
	}
	if got, want := sign(first)["Authorization"], sign(second)["Authorization"]; got != want {
		t.Fatalf("query order changed the signature:\n%s\n%s", got, want)
	}
}
