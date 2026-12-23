package api

import (
	"encoding/base64"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/transfer"
)

func transferPullURI(host, port string, expiry time.Time) string {
	values := url.Values{}
	values.Set("session", "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30")
	values.Set("host", host)
	values.Set("port", port)
	values.Set("publicKey", base64.RawURLEncoding.EncodeToString(make([]byte, 32)))
	values.Set("expiry", expiry.UTC().Format("2006-01-02T15:04:05.000Z"))
	values.Set("code", "482193")
	return "mytoken-transfer://v1?" + values.Encode()
}

func transferPullBody(uri, confirmCode string) []byte {
	payload := map[string]string{"uri": uri}
	if confirmCode != "" {
		payload["confirmCode"] = confirmCode
	}
	body, _ := json.Marshal(payload)
	return body
}

func TestTransferPullRequiresAdminSession(t *testing.T) {
	env := newTestEnv(t)
	recorder := env.do(http.MethodPost, "/api/v1/transfer/pull",
		transferPullBody(transferPullURI("127.0.0.1", "1", time.Now().Add(time.Minute)), ""), nil)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
}

func TestLANInvalidPayloadMapsTo422(t *testing.T) {
	recorder := httptest.NewRecorder()
	(&Server{}).writeLANTransferError(recorder, &transfer.LANError{
		Code:    transfer.LANErrorInvalidPayload,
		Message: "unsupported providerId in transfer package",
	})
	if recorder.Code != http.StatusUnprocessableEntity {
		t.Fatalf("status = %d, want 422", recorder.Code)
	}
	payload := decodeResponse[errorPayload](t, recorder)
	if payload.Error.Code != transfer.LANErrorInvalidPayload {
		t.Fatalf("code = %q, want %q", payload.Error.Code, transfer.LANErrorInvalidPayload)
	}
}

func TestTransferPullValidationAndErrorCodes(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	closedListener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	closedPort := strings.Split(closedListener.Addr().String(), ":")[1]
	_ = closedListener.Close()

	cases := []struct {
		name       string
		body       []byte
		wantStatus int
		wantCode   string
	}{
		{
			name:       "invalid json",
			body:       []byte(`{"uri":`),
			wantStatus: http.StatusBadRequest,
			wantCode:   "invalid_json",
		},
		{
			name:       "empty uri",
			body:       transferPullBody("", ""),
			wantStatus: http.StatusBadRequest,
			wantCode:   "invalid_uri",
		},
		{
			name:       "malformed uri",
			body:       transferPullBody("https://example.com", ""),
			wantStatus: http.StatusBadRequest,
			wantCode:   "invalid_uri",
		},
		{
			name:       "expired",
			body:       transferPullBody(transferPullURI("127.0.0.1", "1", time.Now().Add(-time.Minute)), ""),
			wantStatus: http.StatusGone,
			wantCode:   "expired",
		},
		{
			name:       "public address",
			body:       transferPullBody(transferPullURI("169.254.169.254", "80", time.Now().Add(time.Minute)), ""),
			wantStatus: http.StatusBadRequest,
			wantCode:   "public_address_rejected",
		},
		{
			name:       "confirm without pending",
			body:       transferPullBody(transferPullURI("127.0.0.1", "1", time.Now().Add(time.Minute)), "482193"),
			wantStatus: http.StatusGone,
			wantCode:   "expired",
		},
		{
			name:       "confirm code mismatch",
			body:       transferPullBody(transferPullURI("127.0.0.1", "1", time.Now().Add(time.Minute)), "000000"),
			wantStatus: http.StatusConflict,
			wantCode:   "code_mismatch",
		},
		{
			name:       "unreachable",
			body:       transferPullBody(transferPullURI("127.0.0.1", closedPort, time.Now().Add(time.Minute)), ""),
			wantStatus: http.StatusBadGateway,
			wantCode:   "unreachable",
		},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			recorder := env.do(http.MethodPost, "/api/v1/transfer/pull", testCase.body, cookie)
			if recorder.Code != testCase.wantStatus {
				t.Fatalf("status = %d, want %d, body = %s", recorder.Code, testCase.wantStatus, recorder.Body.String())
			}
			payload := decodeResponse[errorPayload](t, recorder)
			if payload.Error.Code != testCase.wantCode {
				t.Fatalf("code = %q, want %q", payload.Error.Code, testCase.wantCode)
			}
		})
	}
}
