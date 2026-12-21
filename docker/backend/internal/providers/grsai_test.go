package providers

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
)

func newGrsaiTestProvider(t *testing.T, handler http.HandlerFunc) (*GrsaiProvider, *httptest.Server) {
	t.Helper()
	server := httptest.NewServer(handler)
	t.Cleanup(server.Close)
	provider := NewGrsai(Dependencies{
		HTTPClient:           server.Client(),
		BaseURL:              server.URL,
		AllowPrivateUpstream: true,
	})
	return provider, server
}

func grsaiCredential(metadata map[string]string) model.Credential {
	if metadata == nil {
		metadata = map[string]string{}
	}
	return model.Credential{
		ID:             "grsai-credential",
		ProviderID:     "grsai",
		CredentialKind: "apiKey",
		Metadata:       metadata,
	}
}

func writeGrsaiJSON(w http.ResponseWriter, status int, body string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_, _ = w.Write([]byte(body))
}

func TestGrsaiFetchType0ActiveKeyUsesRawCreditsAndEncodesQuery(t *testing.T) {
	secret := "sk-test+key/with&special=1"
	var gotQuery, gotMethod, gotBody, gotAccept, gotContentType string
	provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/client/common/getCredits":
			gotMethod = r.Method
			gotQuery = r.URL.Query().Get("apikey")
			gotAccept = r.Header.Get("Accept")
			writeGrsaiJSON(w, http.StatusOK, `{"code":"0","data":{"credits":"3800"},"msg":"success"}`)
		case "/client/openapi/getAPIKeyCredits":
			body, _ := io.ReadAll(r.Body)
			gotBody = string(body)
			gotAccept = r.Header.Get("Accept")
			gotContentType = r.Header.Get("Content-Type")
			writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"createTime":"1797860256","credits":"0","expireTime":"0","type":"0"},"msg":"success"}`)
		default:
			http.NotFound(w, r)
		}
	})

	snapshot, err := provider.Fetch(context.Background(), grsaiCredential(nil), secret)
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if gotMethod != http.MethodGet {
		t.Errorf("getCredits method = %q, want GET", gotMethod)
	}
	if gotQuery != secret {
		t.Errorf("apikey query = %q, want %q", gotQuery, secret)
	}
	if gotAccept != "application/json" || gotContentType != "application/json" {
		t.Errorf("headers Accept=%q Content-Type=%q", gotAccept, gotContentType)
	}
	var keyPayload map[string]string
	if err := json.Unmarshal([]byte(gotBody), &keyPayload); err != nil {
		t.Fatalf("decode key payload: %v (%q)", err, gotBody)
	}
	if keyPayload["apiKey"] != secret {
		t.Errorf("apiKey body = %q, want %q", keyPayload["apiKey"], secret)
	}
	if snapshot.Kind != model.KindBalance || snapshot.PlanName != "Grsai" || snapshot.StatusText != "" {
		t.Errorf("snapshot metadata = %+v", snapshot)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
	if len(snapshot.Metrics) != 1 {
		t.Fatalf("metrics = %+v, want only balance", snapshot.Metrics)
	}
	metric := snapshot.Metrics[0]
	if metric.ID != "balance" || metric.Label != "剩余积分" || metric.Semantic != model.SemanticBalance {
		t.Errorf("balance metric = %+v", metric)
	}
	if metric.BalanceValue == nil || *metric.BalanceValue != 3800 {
		t.Errorf("balance = %v, want 3800", metric.BalanceValue)
	}
	if metric.Value != nil || metric.UsedPercent != nil || metric.ResetAt != nil {
		t.Errorf("balance metric fabricated fields: %+v", metric)
	}
	if metric.Currency != "积分" {
		t.Errorf("currency = %q, want 积分", metric.Currency)
	}
	if len(snapshot.AllowedModels) != 0 {
		t.Errorf("allowedModels = %v, want empty", snapshot.AllowedModels)
	}
}

func TestGrsaiFetchType1LimitedKeyAppendsKeyRemaining(t *testing.T) {
	provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/client/common/getCredits":
			writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"credits":50000},"msg":"success"}`)
		case "/client/openapi/getAPIKeyCredits":
			writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"createTime":1797860256,"credits":1200,"expireTime":1799999999,"type":1},"msg":"success"}`)
		default:
			http.NotFound(w, r)
		}
	})

	snapshot, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
	if err != nil {
		t.Fatalf("Fetch: %v", err)
	}
	if snapshot.HealthStatus != model.HealthNormal {
		t.Errorf("health = %q, want normal", snapshot.HealthStatus)
	}
	if len(snapshot.Metrics) != 2 {
		t.Fatalf("metrics = %+v, want balance + key-remaining", snapshot.Metrics)
	}
	balance, keyRemaining := snapshot.Metrics[0], snapshot.Metrics[1]
	if balance.ID != "balance" || balance.BalanceValue == nil || *balance.BalanceValue != 50000 {
		t.Errorf("balance metric = %+v", balance)
	}
	if keyRemaining.ID != "key-remaining" || keyRemaining.Label != "本 Key 剩余积分" ||
		keyRemaining.Semantic != model.SemanticValue {
		t.Errorf("key-remaining metric = %+v", keyRemaining)
	}
	if keyRemaining.Value == nil || *keyRemaining.Value != 1200 {
		t.Errorf("key-remaining value = %v, want 1200", keyRemaining.Value)
	}
	if keyRemaining.BalanceValue != nil || keyRemaining.UsedPercent != nil || keyRemaining.ResetAt != nil {
		t.Errorf("key-remaining fabricated fields: %+v", keyRemaining)
	}
	if keyRemaining.Currency != "积分" {
		t.Errorf("key-remaining currency = %q, want 积分", keyRemaining.Currency)
	}
}

func TestGrsaiFetchHealthRules(t *testing.T) {
	type expectation struct {
		name         string
		metadata     map[string]string
		account      int
		keyType      int
		keyCredits   int
		wantHealth   model.HealthStatus
		wantMetricCt int
	}
	cases := []expectation{
		{name: "zero_account_is_critical", account: 0, keyType: 0, keyCredits: 0, wantHealth: model.HealthCritical, wantMetricCt: 1},
		{name: "exhausted_limited_key_is_critical", account: 50000, keyType: 1, keyCredits: 0, wantHealth: model.HealthCritical, wantMetricCt: 2},
		{name: "account_below_threshold_is_warning", metadata: map[string]string{"balanceWarningThreshold": "5000"}, account: 3800, keyType: 0, keyCredits: 0, wantHealth: model.HealthWarning, wantMetricCt: 1},
		{name: "key_below_threshold_is_warning", metadata: map[string]string{"balanceWarningThreshold": "5000"}, account: 6000, keyType: 1, keyCredits: 1200, wantHealth: model.HealthWarning, wantMetricCt: 2},
		{name: "threshold_equal_is_normal", metadata: map[string]string{"balanceWarningThreshold": "3800"}, account: 3800, keyType: 0, keyCredits: 0, wantHealth: model.HealthNormal, wantMetricCt: 1},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
				switch r.URL.Path {
				case "/client/common/getCredits":
					writeGrsaiJSON(w, http.StatusOK, jsonBody(map[string]any{
						"code": 0,
						"data": map[string]any{"credits": testCase.account},
						"msg":  "success",
					}))
				case "/client/openapi/getAPIKeyCredits":
					writeGrsaiJSON(w, http.StatusOK, jsonBody(map[string]any{
						"code": 0,
						"data": map[string]any{"type": testCase.keyType, "credits": testCase.keyCredits},
						"msg":  "success",
					}))
				default:
					http.NotFound(w, r)
				}
			})
			snapshot, err := provider.Fetch(context.Background(), grsaiCredential(testCase.metadata), "sk-test")
			if err != nil {
				t.Fatalf("Fetch: %v", err)
			}
			if snapshot.HealthStatus != testCase.wantHealth {
				t.Errorf("health = %q, want %q", snapshot.HealthStatus, testCase.wantHealth)
			}
			if len(snapshot.Metrics) != testCase.wantMetricCt {
				t.Errorf("metrics count = %d, want %d: %+v", len(snapshot.Metrics), testCase.wantMetricCt, snapshot.Metrics)
			}
		})
	}
}

func jsonBody(value any) string {
	encoded, err := json.Marshal(value)
	if err != nil {
		panic(err)
	}
	return string(encoded)
}

func TestGrsaiErrorMapping(t *testing.T) {
	t.Run("invalid_key_envelope_is_unauthorized", func(t *testing.T) {
		for _, message := range []string{"apikey not found", "apikey不存在", "APIKEY NOT FOUND"} {
			provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
				writeGrsaiJSON(w, http.StatusOK, jsonBody(map[string]any{
					"code": -1, "data": nil, "msg": message,
				}))
			})
			_, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test-secret")
			kind, typed := model.KindOf(err)
			if !typed || kind != model.ErrorUnauthorized {
				t.Fatalf("msg %q: error = %v (kind %q, typed %v), want unauthorized", message, err, kind, typed)
			}
			if !strings.Contains(err.Error(), "API Key") || strings.Contains(err.Error(), "sk-test-secret") {
				t.Errorf("msg %q: unauthorized error = %v", message, err)
			}
		}
	})

	t.Run("other_business_code_is_provider_message_without_secret", func(t *testing.T) {
		secret := "sk-very-secret-grsai"
		provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
			writeGrsaiJSON(w, http.StatusOK, jsonBody(map[string]any{
				"code": 5001,
				"data": nil,
				"msg":  "quota service busy for " + secret,
			}))
		})
		_, err := provider.Fetch(context.Background(), grsaiCredential(nil), secret)
		if err == nil {
			t.Fatal("Fetch succeeded")
		}
		if _, typed := model.KindOf(err); typed {
			t.Fatalf("business error must be an untyped provider message, got %v", err)
		}
		if !strings.Contains(err.Error(), "quota service busy") || !strings.Contains(err.Error(), "***") {
			t.Errorf("error = %v", err)
		}
		if strings.Contains(err.Error(), secret) {
			t.Fatalf("error leaked secret: %v", err)
		}
	})

	t.Run("provider_message_is_truncated", func(t *testing.T) {
		longMessage := strings.Repeat("超长错误信息", 80)
		provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
			writeGrsaiJSON(w, http.StatusOK, jsonBody(map[string]any{
				"code": 5001, "data": nil, "msg": longMessage,
			}))
		})
		_, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
		if err == nil {
			t.Fatal("Fetch succeeded")
		}
		if !strings.HasSuffix(err.Error(), "…") {
			t.Errorf("truncated error = %v", err)
		}
		if len([]rune(err.Error())) > len([]rune("Grsai："))+grsaiMaxMessageRunes+1 {
			t.Errorf("error not truncated: %d runes", len([]rune(err.Error())))
		}
	})

	t.Run("invalid_envelopes_and_payloads_are_invalid_response", func(t *testing.T) {
		bodies := []string{
			`not-json`,
			`"string"`,
			`{"data":{"credits":1},"msg":"ok"}`,
			`{"code":0,"data":null,"msg":"ok"}`,
			`{"code":0,"msg":"ok"}`,
			`{"code":0,"data":{},"msg":"ok"}`,
			`{"code":0,"data":{"credits":"abc"},"msg":"ok"}`,
		}
		for _, body := range bodies {
			provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
				writeGrsaiJSON(w, http.StatusOK, body)
			})
			_, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
			if err == nil {
				t.Fatalf("body %q: Fetch succeeded", body)
			}
			kind, typed := model.KindOf(err)
			if typed {
				t.Fatalf("body %q: error = %v (kind %q), want untyped invalid response", body, err, kind)
			}
		}
	})

	httpCases := []struct {
		status     int
		headers    map[string]string
		wantKind   model.ErrorKind
		wantStatus int
	}{
		{status: http.StatusUnauthorized, wantKind: model.ErrorUnauthorized, wantStatus: 401},
		{status: http.StatusForbidden, wantKind: model.ErrorUnauthorized, wantStatus: 403},
		{status: http.StatusTooManyRequests, headers: map[string]string{"Retry-After": "7"}, wantKind: model.ErrorRateLimited, wantStatus: 429},
		{status: http.StatusInternalServerError, wantKind: model.ErrorProviderUnavailable, wantStatus: 500},
	}
	for _, testCase := range httpCases {
		testCase := testCase
		t.Run(http.StatusText(testCase.status), func(t *testing.T) {
			provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
				for key, value := range testCase.headers {
					w.Header().Set(key, value)
				}
				w.WriteHeader(testCase.status)
			})
			_, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
			kind, typed := model.KindOf(err)
			if !typed || kind != testCase.wantKind {
				t.Fatalf("error = %v (kind %q, typed %v), want %q", err, kind, typed, testCase.wantKind)
			}
			var providerErr *model.ProviderError
			if !errors.As(err, &providerErr) || providerErr.StatusCode != testCase.wantStatus {
				t.Fatalf("error = %#v, want status %d", err, testCase.wantStatus)
			}
			if testCase.wantKind == model.ErrorRateLimited && providerErr.RetryAfter != 7*time.Second {
				t.Errorf("retryAfter = %v, want 7s", providerErr.RetryAfter)
			}
		})
	}
}

func TestGrsaiAuxiliaryFailureHandling(t *testing.T) {
	t.Run("non_auth_failure_degrades_to_balance_only", func(t *testing.T) {
		postResponses := []struct {
			status int
			body   string
		}{
			{status: http.StatusInternalServerError, body: `{}`},
			{status: http.StatusOK, body: `{"code":5001,"data":null,"msg":"temporary failure"}`},
			{status: http.StatusOK, body: `not-json`},
			{status: http.StatusOK, body: `{"code":0,"data":{"type":1},"msg":"success"}`},
		}
		for _, post := range postResponses {
			provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
				switch r.URL.Path {
				case "/client/common/getCredits":
					writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"credits":3800},"msg":"success"}`)
				case "/client/openapi/getAPIKeyCredits":
					writeGrsaiJSON(w, post.status, post.body)
				default:
					http.NotFound(w, r)
				}
			})
			snapshot, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
			if err != nil {
				t.Fatalf("POST %d %s: Fetch: %v", post.status, post.body, err)
			}
			if len(snapshot.Metrics) != 1 || snapshot.Metrics[0].ID != "balance" {
				t.Errorf("POST %d %s: metrics = %+v, want only balance", post.status, post.body, snapshot.Metrics)
			}
			if snapshot.HealthStatus != model.HealthNormal {
				t.Errorf("POST %d %s: health = %q, want normal", post.status, post.body, snapshot.HealthStatus)
			}
		}
	})

	t.Run("invalid_key_on_auxiliary_endpoint_is_unauthorized", func(t *testing.T) {
		provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
			switch r.URL.Path {
			case "/client/common/getCredits":
				writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"credits":3800},"msg":"success"}`)
			case "/client/openapi/getAPIKeyCredits":
				writeGrsaiJSON(w, http.StatusOK, `{"code":-1,"data":null,"msg":"apikey不存在"}`)
			default:
				http.NotFound(w, r)
			}
		})
		_, err := provider.Fetch(context.Background(), grsaiCredential(nil), "sk-test")
		kind, typed := model.KindOf(err)
		if !typed || kind != model.ErrorUnauthorized {
			t.Fatalf("error = %v (kind %q, typed %v), want unauthorized", err, kind, typed)
		}
	})
}

func TestGrsaiCredentialAndMetadataValidation(t *testing.T) {
	cases := []struct {
		name       string
		credential model.Credential
		secret     string
	}{
		{
			name:       "wrong_credential_kind",
			credential: model.Credential{ProviderID: "grsai", CredentialKind: "bearerAPIKey", Metadata: map[string]string{}},
			secret:     "sk-test",
		},
		{
			name:       "wrong_provider",
			credential: model.Credential{ProviderID: "deepseek", CredentialKind: "apiKey", Metadata: map[string]string{}},
			secret:     "sk-test",
		},
		{
			name:       "empty_secret",
			credential: model.Credential{ProviderID: "grsai", CredentialKind: "apiKey", Metadata: map[string]string{}},
			secret:     "   ",
		},
		{
			name:       "unknown_metadata",
			credential: model.Credential{ProviderID: "grsai", CredentialKind: "apiKey", Metadata: map[string]string{"evil": "1"}},
			secret:     "sk-test",
		},
		{
			name:       "negative_threshold",
			credential: model.Credential{ProviderID: "grsai", CredentialKind: "apiKey", Metadata: map[string]string{"balanceWarningThreshold": "-1"}},
			secret:     "sk-test",
		},
	}
	for _, testCase := range cases {
		testCase := testCase
		t.Run(testCase.name, func(t *testing.T) {
			provider := NewGrsai(Dependencies{HTTPClient: http.DefaultClient})
			_, err := provider.Fetch(context.Background(), testCase.credential, testCase.secret)
			kind, typed := model.KindOf(err)
			if !typed || kind != model.ErrorInvalidCredential {
				t.Fatalf("error = %v (kind %q, typed %v), want invalid_credential", err, kind, typed)
			}
		})
	}

	t.Run("arbitrary_key_prefix_is_accepted", func(t *testing.T) {
		provider, _ := newGrsaiTestProvider(t, func(w http.ResponseWriter, r *http.Request) {
			switch r.URL.Path {
			case "/client/common/getCredits":
				writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"credits":10},"msg":"success"}`)
			case "/client/openapi/getAPIKeyCredits":
				writeGrsaiJSON(w, http.StatusOK, `{"code":0,"data":{"type":0,"credits":0},"msg":"success"}`)
			default:
				http.NotFound(w, r)
			}
		})
		if _, err := provider.Fetch(context.Background(), grsaiCredential(nil), "plain-grsai-key"); err != nil {
			t.Fatalf("Fetch rejected a non-sk key: %v", err)
		}
	})
}
