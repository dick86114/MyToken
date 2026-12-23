package api

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/alerts"
)

func TestAlertChannelQuotaAPI(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	for index := 0; index < alerts.MaxChannelsPerWorkspace; index++ {
		body := fmt.Sprintf(`{"type":"webhook","name":"channel-%d","config":{"url":"https://hooks.example.com/services/T000/B000/ch%d"}}`, index, index)
		recorder := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(body), cookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("channel %d status = %d, body = %s", index, recorder.Code, recorder.Body.String())
		}
	}
	overflow := env.do(http.MethodPost, "/api/v1/alerts/channels",
		[]byte(`{"type":"webhook","name":"overflow","config":{"url":"https://hooks.example.com/services/T000/B000/overflow"}}`), cookie)
	if overflow.Code != http.StatusConflict {
		t.Fatalf("overflow status = %d, body = %s", overflow.Code, overflow.Body.String())
	}
	payload := decodeResponse[errorPayload](t, overflow)
	if payload.Error.Code != "alert_limit_reached" || !strings.Contains(payload.Error.Message, "limit of 20 alert channels") {
		t.Fatalf("overflow error = %+v", payload.Error)
	}
}

func TestAlertRuleQuotaAPI(t *testing.T) {
	env := newTestEnv(t)
	cookie := env.setupAdmin()
	body := []byte(`{"ruleType":"quota_percent","threshold":{"warning":80,"critical":95}}`)
	for index := 0; index < alerts.MaxRulesPerWorkspace; index++ {
		recorder := env.do(http.MethodPost, "/api/v1/alerts/rules", body, cookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("rule %d status = %d, body = %s", index, recorder.Code, recorder.Body.String())
		}
	}
	overflow := env.do(http.MethodPost, "/api/v1/alerts/rules", body, cookie)
	if overflow.Code != http.StatusConflict {
		t.Fatalf("overflow status = %d, body = %s", overflow.Code, overflow.Body.String())
	}
	payload := decodeResponse[errorPayload](t, overflow)
	if payload.Error.Code != "alert_limit_reached" || !strings.Contains(payload.Error.Message, "limit of 50 alert rules") {
		t.Fatalf("overflow error = %+v", payload.Error)
	}
}

func TestAlertDeliveryRateLimitErrorMapping(t *testing.T) {
	server := &Server{}

	rateLimited := httptest.NewRecorder()
	server.writeAlertError(rateLimited, alerts.ErrDeliveryRateLimited, "fallback")
	if rateLimited.Code != http.StatusTooManyRequests {
		t.Fatalf("rate limited status = %d, want 429", rateLimited.Code)
	}
	if rateLimited.Header().Get("Retry-After") == "" {
		t.Fatal("rate limited alert error has no Retry-After")
	}
	if payload := decodeResponse[errorPayload](t, rateLimited); payload.Error.Code != "rate_limited" {
		t.Fatalf("rate limited code = %q, want rate_limited", payload.Error.Code)
	}

	limit := httptest.NewRecorder()
	server.writeAlertError(limit, &alerts.LimitError{Resource: "channels", Limit: 20}, "fallback")
	if limit.Code != http.StatusConflict {
		t.Fatalf("limit status = %d, want 409", limit.Code)
	}
	if payload := decodeResponse[errorPayload](t, limit); payload.Error.Code != "alert_limit_reached" {
		t.Fatalf("limit code = %q, want alert_limit_reached", payload.Error.Code)
	}
}
