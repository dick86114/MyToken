package api

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/providers"
)

// TestCredentialTestNewAPIAdapter proves POST /credentials/{id}/test reaches a
// registered newAPI adapter, sends the New-Api-User header and persists the
// snapshot. It is the end-to-end counterpart to the provider stub tests.
func TestCredentialTestNewAPIAdapter(t *testing.T) {
	var requests int
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests++
		if r.Header.Get("Authorization") != "Bearer sk-newapi-e2e" {
			t.Errorf("%s Authorization = %q", r.URL.Path, r.Header.Get("Authorization"))
		}
		if r.Header.Get("New-Api-User") != "7" {
			t.Errorf("%s New-Api-User = %q", r.URL.Path, r.Header.Get("New-Api-User"))
		}
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/api/status":
			_, _ = w.Write([]byte(`{"success":true,"data":{"quota_per_unit":"500000","quota_display_type":"USD"}}`))
		case "/api/user/self":
			_, _ = w.Write([]byte(`{"success":true,"data":{"quota":"5000000","used_quota":"2500000","request_count":321,"group":"default"}}`))
		case "/api/data/self":
			_, _ = w.Write([]byte(`{"success":true,"data":[{"token_used":1000,"count":10,"quota":500000}]}`))
		case "/api/log/self/stat":
			_, _ = w.Write([]byte(`{"success":true,"data":{"quota":500000,"rpm":12,"tpm":3456}}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer upstream.Close()

	registry := model.NewRegistry()
	if err := registry.Register(providers.NewNewAPI(providers.Dependencies{
		HTTPClient:           upstream.Client(),
		AllowPrivateUpstream: true,
	})); err != nil {
		t.Fatalf("register newAPI: %v", err)
	}
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.Registry = registry
	})
	cookie := env.setupAdmin()

	create := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"NAS NewAPI",
		"providerId":"newAPI",
		"credentialKind":"bearerAPIKey",
		"secret":"sk-newapi-e2e",
		"metadata":{"baseURL":"`+upstream.URL+`","userID":"7"}
	}`), cookie)
	if create.Code != http.StatusCreated {
		t.Fatalf("create status = %d, body = %s", create.Code, create.Body.String())
	}
	credential := decodeResponse[CredentialDTO](t, create)

	recorder := env.do(http.MethodPost, "/api/v1/credentials/"+credential.ID+"/test", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("test status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	var result struct {
		Status   string         `json:"status"`
		Message  string         `json:"message"`
		Snapshot model.Snapshot `json:"snapshot"`
	}
	if err := json.Unmarshal(recorder.Body.Bytes(), &result); err != nil {
		t.Fatalf("decode test response: %v", err)
	}
	if result.Status != "ok" {
		t.Fatalf("test status = %q, message = %q", result.Status, result.Message)
	}
	if result.Snapshot.PlanName != "New API · default" || len(result.Snapshot.Metrics) != 12 {
		t.Fatalf("snapshot = %+v", result.Snapshot)
	}
	if requests != 7 {
		t.Fatalf("upstream requests = %d, want 7", requests)
	}

	summary := decodeResponse[SummaryResponse](t, env.do(http.MethodGet, "/api/v1/summary", nil, cookie))
	if len(summary.Accounts) != 1 || len(summary.Accounts[0].Metrics) != 12 {
		t.Fatalf("persisted summary account = %+v", summary.Accounts)
	}

	// The test endpoint surfaces an invalid newAPI configuration instead of
	// pretending the adapter is unavailable.
	invalid := env.do(http.MethodPost, "/api/v1/credentials", []byte(`{
		"name":"Missing user id",
		"providerId":"newAPI",
		"credentialKind":"bearerAPIKey",
		"secret":"sk-newapi-e2e",
		"metadata":{"baseURL":"`+upstream.URL+`"}
	}`), cookie)
	if invalid.Code != http.StatusBadRequest {
		t.Fatalf("missing userID create = %d, body = %s", invalid.Code, invalid.Body.String())
	}
}
