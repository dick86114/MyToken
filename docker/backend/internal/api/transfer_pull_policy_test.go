package api

import (
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/mytoken/server/internal/transfer"
)

func TestTransferPullRejectsLoopbackByDefault(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.LANAllowLoopback = false
	})
	cookie := env.setupAdmin()
	body := transferPullBody(transferPullURI("127.0.0.1", "1234", time.Now().Add(time.Minute)), "")
	recorder := env.do(http.MethodPost, "/api/v1/transfer/pull", body, cookie)
	if recorder.Code != http.StatusBadRequest {
		t.Fatalf("status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if code := decodeResponse[errorPayload](t, recorder).Error.Code; code != transfer.LANErrorPublicAddressRejected {
		t.Fatalf("code = %q, want %s", code, transfer.LANErrorPublicAddressRejected)
	}
}

func TestTransferPullRateLimitReturns429WithRetryAfter(t *testing.T) {
	fixedNow := time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		receiver := transfer.NewLANReceiver(deps.Store, deps.Cipher)
		receiver.SetAllowLoopback(true)
		receiver.SetClock(func() time.Time { return fixedNow })
		deps.LANReceiver = receiver
	})
	cookie := env.setupAdmin()
	body := transferPullBody(transferPullURI("127.0.0.1", "1234", fixedNow.Add(-time.Minute)), "")
	for attempt := 0; attempt < 10; attempt++ {
		recorder := env.do(http.MethodPost, "/api/v1/transfer/pull", body, cookie)
		if recorder.Code != http.StatusGone {
			t.Fatalf("attempt %d = %d, body = %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	limited := env.do(http.MethodPost, "/api/v1/transfer/pull", body, cookie)
	if limited.Code != http.StatusTooManyRequests {
		t.Fatalf("over-limit status = %d, body = %s", limited.Code, limited.Body.String())
	}
	if code := decodeResponse[errorPayload](t, limited).Error.Code; code != transfer.LANErrorRateLimited {
		t.Fatalf("over-limit code = %q, want %s", code, transfer.LANErrorRateLimited)
	}
	if limited.Header().Get("Retry-After") == "" {
		t.Fatal("rate limited transfer pull has no Retry-After")
	}
}

func TestLANErrorMappingForTimeoutAndRateLimit(t *testing.T) {
	cases := []struct {
		code       string
		wantStatus int
		retryAfter bool
	}{
		{transfer.LANErrorTimeout, http.StatusGatewayTimeout, false},
		{transfer.LANErrorRateLimited, http.StatusTooManyRequests, true},
	}
	for _, testCase := range cases {
		recorder := httptest.NewRecorder()
		(&Server{}).writeLANTransferError(recorder, &transfer.LANError{Code: testCase.code, Message: "test"})
		if recorder.Code != testCase.wantStatus {
			t.Fatalf("%s status = %d, want %d", testCase.code, recorder.Code, testCase.wantStatus)
		}
		payload := decodeResponse[errorPayload](t, recorder)
		if payload.Error.Code != testCase.code {
			t.Fatalf("error code = %q, want %q", payload.Error.Code, testCase.code)
		}
		if testCase.retryAfter && recorder.Header().Get("Retry-After") == "" {
			t.Fatalf("%s missing Retry-After header", testCase.code)
		}
	}
}
