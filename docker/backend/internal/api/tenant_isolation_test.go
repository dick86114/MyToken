package api

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

func seedIsolationAccount(
	t *testing.T,
	env *testEnv,
	workspaceID, id, name, provider string,
	health model.HealthStatus,
	statusText string,
	metrics ...model.NormalizedUsageMetric,
) {
	t.Helper()
	credential := model.Credential{
		ID:                 id,
		Name:               name,
		ProviderID:         provider,
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext-" + id),
		SecretMasked:       "sk-****9f2a",
		Metadata:           map[string]string{"baseURL": "https://private-" + id + ".example.invalid"},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          env.now.Unix(),
		UpdatedAt:          env.now.Unix(),
	}
	if err := env.store.CreateCredential(context.Background(), workspaceID, &credential); err != nil {
		t.Fatalf("seed credential %s in %s: %v", id, workspaceID, err)
	}
	if err := env.store.UpsertLatestSnapshot(context.Background(), workspaceID, model.Snapshot{
		CredentialID: id,
		HealthStatus: health,
		Kind:         model.KindPeriodic,
		PlanName:     "Plan " + name,
		StatusText:   statusText,
		Metrics:      metrics,
		FetchedAt:    env.now.Add(-time.Minute).Unix(),
	}); err != nil {
		t.Fatalf("seed snapshot %s in %s: %v", id, workspaceID, err)
	}
}

func assertBodyContains(t *testing.T, label string, body []byte, wanted string) {
	t.Helper()
	if !strings.Contains(string(body), wanted) {
		t.Fatalf("%s response missing %q: %s", label, wanted, string(body))
	}
}

func assertBodyExcludes(t *testing.T, label string, body []byte, forbidden ...string) {
	t.Helper()
	for _, value := range forbidden {
		if value != "" && strings.Contains(string(body), value) {
			t.Fatalf("%s response leaked %q: %s", label, value, string(body))
		}
	}
}

func decodeIDField(t *testing.T, recorder *httptest.ResponseRecorder) string {
	t.Helper()
	value := decodeResponse[struct {
		ID string `json:"id"`
	}](t, recorder)
	if value.ID == "" {
		t.Fatalf("response has no id: %s", recorder.Body.String())
	}
	return value.ID
}

func createShareForTest(t *testing.T, env *testEnv, cookie *http.Cookie, credentialID string, hideBalance bool) (string, string) {
	t.Helper()
	body := fmt.Sprintf(`{"theme":"default","mode":"auto","hideBalance":%t,"credentialIds":[%q]}`, hideBalance, credentialID)
	recorder := env.do(http.MethodPost, "/api/v1/shares", []byte(body), cookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create share = %d, %s", recorder.Code, recorder.Body.String())
	}
	created := decodeResponse[createShareResponse](t, recorder)
	if created.Share.ID == "" || created.Token == "" {
		t.Fatalf("share response = %+v", created)
	}
	return created.Share.ID, created.Token
}

func TestCrossTenantIsolationMatrixSessionsTokensAndLists(t *testing.T) {
	env := newPrivateAlertEnv(t)
	cookieA := env.setupAdmin()
	wsA := env.workspaceID

	ownerUserB := createAccountForTest(t, env, cookieA, "ownerb", false)
	ownerBCookie, ownerBSession := loginSuccess(t, env, "ownerb", testPassword)
	wsB := ownerBSession.Workspace.ID
	if wsB == "" || wsB == wsA {
		t.Fatalf("owner B workspace = %+v", ownerBSession.Workspace)
	}
	if recorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+wsB+`"}`), cookieA); recorder.Code != http.StatusNotFound {
		t.Fatalf("instance admin switch into foreign workspace = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+wsA+`"}`), ownerBCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("foreign switch into workspace A = %d, %s", recorder.Code, recorder.Body.String())
	}

	// The instance admin account list is instance-level but grants no workspace access.
	recorder := env.do(http.MethodGet, "/api/v1/admin/users", nil, cookieA)
	assertBodyContains(t, "admin users", recorder.Body.Bytes(), "ownerb")
	if recorder := env.do(http.MethodGet, "/api/v1/credentials/cred-shared-probe", nil, ownerBCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("foreign probe = %d", recorder.Code)
	}

	seedIsolationAccount(t, env, wsA, "cred-a", "Account Alpha", "glm", model.HealthWarning, "5h 窗口",
		publicBalanceMetric("balance", "余额", 88.5, "CNY"), publicPercentMetric("fiveHour", "5 小时", 40))
	seedIsolationAccount(t, env, wsB, "cred-b", "Account Bravo", "deepseek", model.HealthCritical, "critical prose",
		publicBalanceMetric("balance", "余额", 12.25, "USD"), publicPercentMetric("fiveHour", "5 小时", 91))

	// Alert channels and rules in both workspaces through the real API.
	receiver := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"ok":true}`))
	}))
	defer receiver.Close()
	createChannel := func(cookie *http.Cookie, name, path string) string {
		body := fmt.Sprintf(`{"type":"webhook","name":%q,"config":{"url":%q}}`, name, receiver.URL+path)
		recorder := env.do(http.MethodPost, "/api/v1/alerts/channels", []byte(body), cookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("create channel %s = %d, %s", name, recorder.Code, recorder.Body.String())
		}
		return decodeIDField(t, recorder)
	}
	chanA := createChannel(cookieA, "Ops A", "/a")
	chanB := createChannel(ownerBCookie, "Ops B", "/b")

	createRule := func(cookie *http.Cookie, credentialID string) string {
		body := fmt.Sprintf(`{"ruleType":"quota_percent","credentialId":%q}`, credentialID)
		recorder := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(body), cookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("create rule %s = %d, %s", credentialID, recorder.Code, recorder.Body.String())
		}
		return decodeIDField(t, recorder)
	}
	ruleA := createRule(cookieA, "cred-a")
	ruleB := createRule(ownerBCookie, "cred-b")

	// Alert history rows in both workspaces.
	nowUnix := env.now.Unix()
	historyA, err := env.store.InsertAlertHistory(context.Background(), wsA, &storage.AlertHistoryRecord{
		RuleID: ruleA, CredentialID: "cred-a", MetricID: "fiveHour", CycleKey: "cycle-a",
		Severity: "warning", Message: "A alert message", DeliveredChannelsJSON: "[]", Status: "sent", FiredAt: nowUnix,
	})
	if err != nil {
		t.Fatalf("history A: %v", err)
	}
	historyB, err := env.store.InsertAlertHistory(context.Background(), wsB, &storage.AlertHistoryRecord{
		RuleID: ruleB, CredentialID: "cred-b", MetricID: "fiveHour", CycleKey: "cycle-b",
		Severity: "critical", Message: "B alert message", DeliveredChannelsJSON: "[]", Status: "sent", FiredAt: nowUnix,
	})
	if err != nil {
		t.Fatalf("history B: %v", err)
	}
	if historyA == 0 || historyB == 0 {
		t.Fatalf("history ids = %d %d", historyA, historyB)
	}

	tokenA, plaintextA := createTokenForTest(t, env, cookieA, `{"name":"Token A","scopes":["read","refresh","embed","mcp","metrics"]}`)
	_, restrictedPlaintextA := createTokenForTest(t, env, cookieA, `{"name":"Restricted A","scopes":["read","refresh","embed"],"allowedCredentialIds":["cred-a"]}`)
	tokenB, plaintextB := createTokenForTest(t, env, ownerBCookie, `{"name":"Token B","scopes":["read","refresh","embed","mcp","metrics"]}`)

	// Cross-creation validation never references another workspace's resources.
	if recorder := env.do(http.MethodPost, "/api/v1/shares", []byte(`{"credentialIds":["cred-b"]}`), cookieA); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_share" {
		t.Fatalf("cross share create = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/alerts/rules", []byte(`{"ruleType":"quota_percent","credentialId":"cred-b"}`), cookieA); recorder.Code != http.StatusBadRequest {
		t.Fatalf("cross rule create = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/tokens", []byte(`{"name":"Cross","scopes":["read"],"allowedCredentialIds":["cred-b"]}`), cookieA); recorder.Code != http.StatusBadRequest {
		t.Fatalf("cross token create = %d, %s", recorder.Code, recorder.Body.String())
	}

	shareA, _ := createShareForTest(t, env, cookieA, "cred-a", false)
	shareB, _ := createShareForTest(t, env, ownerBCookie, "cred-b", false)

	// A's cross-tenant writes and reads against B's IDs are all indistinguishable 404s.
	crossCases := []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodGet, "/api/v1/credentials/cred-b", ""},
		{http.MethodPut, "/api/v1/credentials/cred-b", `{"name":"Stolen"}`},
		{http.MethodDelete, "/api/v1/credentials/cred-b", ""},
		{http.MethodPost, "/api/v1/credentials/cred-b/test", ""},
		{http.MethodGet, "/api/v1/accounts/cred-b", ""},
		{http.MethodPost, "/api/v1/refresh", `{"credentialId":"cred-b"}`},
		{http.MethodGet, "/api/v1/alerts/channels/" + chanB, ""},
		{http.MethodPut, "/api/v1/alerts/channels/" + chanB, fmt.Sprintf(`{"type":"webhook","name":"Stolen","config":{"url":%q}}`, receiver.URL+"/stolen")},
		{http.MethodDelete, "/api/v1/alerts/channels/" + chanB, ""},
		{http.MethodPost, "/api/v1/alerts/channels/" + chanB + "/test", ""},
		{http.MethodPut, "/api/v1/alerts/rules/" + ruleB, `{"ruleType":"quota_percent","credentialId":"cred-b"}`},
		{http.MethodDelete, "/api/v1/alerts/rules/" + ruleB, ""},
		{http.MethodDelete, "/api/v1/tokens/" + tokenB.ID, ""},
		{http.MethodDelete, "/api/v1/tokens/" + tokenB.ID + "?permanent=true", ""},
		{http.MethodPut, "/api/v1/shares/" + shareB, `{"theme":"amber"}`},
		{http.MethodDelete, "/api/v1/shares/" + shareB, ""},
	}
	for _, call := range crossCases {
		var body []byte
		if call.body != "" {
			body = []byte(call.body)
		}
		recorder := env.do(call.method, call.path, body, cookieA)
		if recorder.Code != http.StatusNotFound {
			t.Fatalf("cross %s %s = %d, %s (want 404)", call.method, call.path, recorder.Code, recorder.Body.String())
		}
		if payload := decodeResponse[errorPayload](t, recorder); payload.Error.Code != "not_found" {
			t.Fatalf("cross %s %s error code = %q", call.method, call.path, payload.Error.Code)
		}
	}
	// A cannot remove B's revoked/active tokens via clear-revoked either, and
	// B's token remains usable.
	if recorder := env.do(http.MethodDelete, "/api/v1/tokens/revoked", nil, cookieA); recorder.Code != http.StatusOK {
		t.Fatalf("clear revoked A = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintextB); recorder.Code != http.StatusOK {
		t.Fatalf("token B broken after A cross-delete attempts: %d, %s", recorder.Code, recorder.Body.String())
	}

	// Verify B's data is untouched via B's own session.
	recorder = env.do(http.MethodGet, "/api/v1/credentials/cred-b", nil, ownerBCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("B credential after cross attempts = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "B credential", recorder.Body.Bytes(), "Account Bravo")
	recorder = env.do(http.MethodGet, "/api/v1/alerts/channels/"+chanB, nil, ownerBCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("B channel after cross attempts = %d", recorder.Code)
	}
	assertBodyContains(t, "B channel", recorder.Body.Bytes(), "Ops B")
	for _, listCase := range []struct {
		path   string
		needle string
	}{
		{"/api/v1/alerts/rules", ruleB},
		{"/api/v1/alerts/history", "B alert message"},
		{"/api/v1/tokens", tokenB.ID},
		{"/api/v1/shares", shareB},
		{"/api/v1/credentials", "cred-b"},
		{"/api/v1/accounts", "cred-b"},
		{"/api/v1/summary", "cred-b"},
	} {
		recorder := env.do(http.MethodGet, listCase.path, nil, ownerBCookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("B GET %s = %d", listCase.path, recorder.Code)
		}
		assertBodyContains(t, "B "+listCase.path, recorder.Body.Bytes(), listCase.needle)
		assertBodyExcludes(t, "B "+listCase.path, recorder.Body.Bytes(), "cred-a", "Account Alpha", chanA, ruleA, shareA, "A alert message")
	}

	// A's lists only contain A's data.
	for _, listCase := range []struct {
		path   string
		needle string
	}{
		{"/api/v1/credentials", "cred-a"},
		{"/api/v1/accounts", "cred-a"},
		{"/api/v1/summary", "cred-a"},
		{"/api/v1/alerts/channels", chanA},
		{"/api/v1/alerts/rules", ruleA},
		{"/api/v1/alerts/history", "A alert message"},
		{"/api/v1/tokens", tokenA.ID},
		{"/api/v1/shares", shareA},
		{"/api/v1/workspace/members", "admin"},
	} {
		recorder := env.do(http.MethodGet, listCase.path, nil, cookieA)
		if recorder.Code != http.StatusOK {
			t.Fatalf("A GET %s = %d, %s", listCase.path, recorder.Code, recorder.Body.String())
		}
		assertBodyContains(t, "A "+listCase.path, recorder.Body.Bytes(), listCase.needle)
		excluded := []string{"cred-b", "Account Bravo", chanB, ruleB, shareB, "B alert message", ownerUserB.Username}
		if listCase.path == "/api/v1/workspace/members" {
			// Exclude only username of owner B; admin user list is tested separately.
			excluded = []string{"ownerb"}
		}
		assertBodyExcludes(t, "A "+listCase.path, recorder.Body.Bytes(), excluded...)
	}

	// Settings and embed policies are per workspace.
	if recorder := env.do(http.MethodPut, "/api/v1/settings", []byte(`{"theme":"fjord"}`), cookieA); recorder.Code != http.StatusOK {
		t.Fatalf("A settings = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPut, "/api/v1/settings", []byte(`{"theme":"amber"}`), ownerBCookie); recorder.Code != http.StatusOK {
		t.Fatalf("B settings = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true,"requireToken":false,"forceHideBalance":false}`), cookieA); recorder.Code != http.StatusOK {
		t.Fatalf("A embed policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true,"requireToken":true,"forceHideBalance":true}`), ownerBCookie); recorder.Code != http.StatusOK {
		t.Fatalf("B embed policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	recorder = env.do(http.MethodGet, "/api/v1/settings", nil, cookieA)
	assertBodyContains(t, "A settings", recorder.Body.Bytes(), "fjord")
	assertBodyExcludes(t, "A settings", recorder.Body.Bytes(), "amber")
	recorder = env.do(http.MethodGet, "/api/v1/settings", nil, ownerBCookie)
	assertBodyContains(t, "B settings", recorder.Body.Bytes(), "amber")
	assertBodyExcludes(t, "B settings", recorder.Body.Bytes(), "fjord")
	recorder = env.do(http.MethodGet, "/api/v1/embed/policy", nil, cookieA)
	assertBodyContains(t, "A embed policy", recorder.Body.Bytes(), `"forceHideBalance":false`)
	assertBodyExcludes(t, "A embed policy", recorder.Body.Bytes(), `"requireToken":true`)
	recorder = env.do(http.MethodGet, "/api/v1/embed/policy", nil, ownerBCookie)
	assertBodyContains(t, "B embed policy", recorder.Body.Bytes(), `"requireToken":true`)

	// Bearer tokens are bound to their workspace and allowlist.
	recorder = bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintextA)
	if recorder.Code != http.StatusOK {
		t.Fatalf("token A summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "token A summary", recorder.Body.Bytes(), "cred-a")
	assertBodyExcludes(t, "token A summary", recorder.Body.Bytes(), "cred-b", "Account Bravo")
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-b", plaintextA); recorder.Code != http.StatusNotFound {
		t.Fatalf("token A foreign account = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-a", plaintextA); recorder.Code != http.StatusOK {
		t.Fatalf("token A own account = %d, %s", recorder.Code, recorder.Body.String())
	}
	{
		request := httptest.NewRequest(http.MethodPost, "/api/v1/refresh", strings.NewReader(`{"credentialId":"cred-b"}`))
		request.Header.Set("Content-Type", "application/json")
		request.Header.Set("Authorization", "Bearer "+plaintextA)
		recorder := httptest.NewRecorder()
		env.handler.ServeHTTP(recorder, request)
		if recorder.Code != http.StatusNotFound {
			t.Fatalf("token A foreign refresh = %d, %s", recorder.Code, recorder.Body.String())
		}
	}
	{
		request := httptest.NewRequest(http.MethodPost, "/api/v1/refresh", strings.NewReader(`{"credentialId":"cred-a"}`))
		request.Header.Set("Content-Type", "application/json")
		request.Header.Set("Authorization", "Bearer "+plaintextA)
		recorder := httptest.NewRecorder()
		env.handler.ServeHTTP(recorder, request)
		if recorder.Code != http.StatusOK {
			t.Fatalf("token A own refresh = %d, %s", recorder.Code, recorder.Body.String())
		}
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-b", restrictedPlaintextA); recorder.Code != http.StatusNotFound {
		t.Fatalf("restricted token A foreign account = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-a", restrictedPlaintextA); recorder.Code != http.StatusOK {
		t.Fatalf("restricted token A own account = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-a", plaintextB); recorder.Code != http.StatusNotFound {
		t.Fatalf("token B foreign account = %d, %s", recorder.Code, recorder.Body.String())
	}
	recorder = bearerRequest(t, env, http.MethodGet, "/api/v1/summary", plaintextB)
	if recorder.Code != http.StatusOK {
		t.Fatalf("token B summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "token B summary", recorder.Body.Bytes(), "cred-b")
	assertBodyExcludes(t, "token B summary", recorder.Body.Bytes(), "cred-a", "Account Alpha")
	if recorder := bearerRequest(t, env, http.MethodGet, "/api/v1/accounts/cred-a", plaintextA+"-bad"); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("tampered token = %d", recorder.Code)
	}
	_ = tokenA
	_ = tokenB
}

func TestPublicShareEmbedAndBadgeWorkspaceIsolation(t *testing.T) {
	env := newTestEnv(t)
	cookieA := env.setupAdmin()
	wsA := env.workspaceID
	createAccountForTest(t, env, cookieA, "ownerb", false)
	ownerBCookie, ownerBSession := loginSuccess(t, env, "ownerb", testPassword)
	wsB := ownerBSession.Workspace.ID
	if wsB == wsA || wsB == "" {
		t.Fatalf("B workspace = %+v", wsB)
	}

	seedIsolationAccount(t, env, wsA, "cred-a", "Account Alpha", "glm", model.HealthWarning, "status A",
		publicBalanceMetric("balance", "余额", 88.5, "CNY"), publicPercentMetric("fiveHour", "5 小时", 40))
	seedIsolationAccount(t, env, wsB, "cred-b", "Account Bravo", "deepseek", model.HealthCritical, "status B",
		publicBalanceMetric("balance", "余额", 12.25, "USD"), publicPercentMetric("fiveHour", "5 小时", 91))

	_, shareTokenA := createShareForTest(t, env, cookieA, "cred-a", false)
	_, shareTokenB := createShareForTest(t, env, ownerBCookie, "cred-b", false)

	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true,"requireToken":false,"forceHideBalance":false}`), cookieA); recorder.Code != http.StatusOK {
		t.Fatalf("A policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true,"requireToken":true,"forceHideBalance":true}`), ownerBCookie); recorder.Code != http.StatusOK {
		t.Fatalf("B policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	_, embedTokenA := createTokenForTest(t, env, cookieA, `{"name":"Embed A","scopes":["embed"]}`)
	_, restrictedEmbedA := createTokenForTest(t, env, cookieA, `{"name":"Embed A restricted","scopes":["embed"],"allowedCredentialIds":["cred-a"]}`)
	_, embedTokenB := createTokenForTest(t, env, ownerBCookie, `{"name":"Embed B","scopes":["embed"]}`)

	// Share summaries resolve the workspace from the share link.
	recorder := anonymousRequest(env, http.MethodGet, "/api/v1/share/"+shareTokenA+"/summary", "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("share A summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "share A", recorder.Body.Bytes(), "cred-a")
	assertBodyExcludes(t, "share A", recorder.Body.Bytes(), "cred-b", "Account Bravo", "status B")
	recorder = anonymousRequest(env, http.MethodGet, "/api/v1/share/"+shareTokenB+"/summary", "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("share B summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "share B", recorder.Body.Bytes(), "cred-b")
	assertBodyExcludes(t, "share B", recorder.Body.Bytes(), "cred-a", "Account Alpha", "status A")

	// Embed token A: workspace A data and A's policy (balance visible, no token requirement).
	recorder = anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary?token="+embedTokenA, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed A summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	embedA := decodeResponse[PublicSummary](t, recorder)
	if embedA.HideBalance {
		t.Fatalf("embed A hideBalance = true, want false from workspace A policy")
	}
	assertBodyContains(t, "embed A", recorder.Body.Bytes(), "cred-a")
	assertBodyExcludes(t, "embed A", recorder.Body.Bytes(), "cred-b", "Account Bravo", "status B")
	if len(embedA.Accounts) != 1 || embedA.Accounts[0].ID != "cred-a" || len(embedA.Accounts[0].Metrics) != 2 {
		t.Fatalf("embed A accounts = %+v", embedA.Accounts)
	}
	if embedA.Accounts[0].Metrics[0].BalanceValue == nil || *embedA.Accounts[0].Metrics[0].BalanceValue != 88.5 {
		t.Fatalf("embed A balance metric = %+v", embedA.Accounts[0].Metrics[0])
	}

	// Embed token B: workspace B data and B's policy (forceHideBalance true).
	recorder = anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary?token="+embedTokenB, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed B summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	embedB := decodeResponse[PublicSummary](t, recorder)
	if !embedB.HideBalance {
		t.Fatalf("embed B hideBalance = false, want true from workspace B policy")
	}
	assertBodyContains(t, "embed B", recorder.Body.Bytes(), "cred-b")
	assertBodyExcludes(t, "embed B", recorder.Body.Bytes(), "cred-a", "Account Alpha", "status A", "balanceValue", "status B")
	if len(embedB.Accounts) != 1 || embedB.Accounts[0].ID != "cred-b" {
		t.Fatalf("embed B accounts = %+v", embedB.Accounts)
	}

	// Restricted embed token A still cannot expose workspace B and hides the
	// other credential from the allowlist.
	recorder = anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary?token="+restrictedEmbedA, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("restricted embed A = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "restricted embed A", recorder.Body.Bytes(), "cred-a")
	assertBodyExcludes(t, "restricted embed A", recorder.Body.Bytes(), "cred-b", "Account Bravo")

	// Anonymous embed resolves no data workspace on a multi-workspace instance
	// (there is no legacy default workspace): A's enabled policy does not leak.
	if recorder := anonymousRequest(env, http.MethodGet, "/api/v1/embed/summary", ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("anonymous embed summary on multi-workspace = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := anonymousRequest(env, http.MethodGet, "/embed?ids=cred-a", ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("anonymous embed page on multi-workspace = %d", recorder.Code)
	}
	if recorder := anonymousRequest(env, http.MethodGet, "/badge/cred-a.svg", ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("anonymous badge on multi-workspace = %d", recorder.Code)
	}

	// Badge with tokens follows token workspace; a workspace-scoped token cannot
	// render another workspace's credential.
	recorder = anonymousRequest(env, http.MethodGet, "/badge/cred-a.svg?token="+embedTokenA, "")
	if recorder.Code != http.StatusOK || !strings.Contains(recorder.Body.String(), "<svg") {
		t.Fatalf("badge A cred = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyExcludes(t, "badge A cred", recorder.Body.Bytes(), "Account Bravo")
	if recorder := anonymousRequest(env, http.MethodGet, "/badge/cred-b.svg?token="+embedTokenA, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("badge cross token A credB = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := anonymousRequest(env, http.MethodGet, "/badge/cred-a.svg?token="+embedTokenB, ""); recorder.Code != http.StatusNotFound {
		t.Fatalf("badge cross token B credA = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := anonymousRequest(env, http.MethodGet, "/badge/cred-b.svg?token="+restrictedEmbedA, ""); recorder.Code != http.StatusForbidden {
		t.Fatalf("restricted badge foreign credential = %d, want 403 before existence probe", recorder.Code)
	}
	recorder = anonymousRequest(env, http.MethodGet, "/badge/summary.svg?token="+embedTokenA, "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("badge summary A = %d", recorder.Code)
	}
	// The embed page with token A carries A's options/policy, not B's.
	recorder = anonymousRequest(env, http.MethodGet, "/embed?token="+embedTokenA+"&ids=cred-a", "")
	if recorder.Code != http.StatusOK {
		t.Fatalf("embed page A = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "embed page A", recorder.Body.Bytes(), "__MYTOKEN_EMBED__")
	assertBodyExcludes(t, "embed page A", recorder.Body.Bytes(), "cred-b", "Account Bravo")

	// Share links from workspace B cannot be revoked with A's cookie and vice versa.
	shareBID, _ := createShareForTest(t, env, ownerBCookie, "cred-b", false)
	if recorder := env.do(http.MethodDelete, "/api/v1/shares/"+shareBID, nil, cookieA); recorder.Code != http.StatusNotFound {
		t.Fatalf("cross revoke share = %d", recorder.Code)
	}
}

func TestMetricsScopeAndMCPFollowTokenWorkspace(t *testing.T) {
	env := newTestEnvWithMetrics(t, true, false)
	cookieA := env.setupAdmin()
	wsA := env.workspaceID
	createAccountForTest(t, env, cookieA, "ownerb", false)
	ownerBCookie, ownerBSession := loginSuccess(t, env, "ownerb", testPassword)
	wsB := ownerBSession.Workspace.ID

	seedIsolationAccount(t, env, wsA, "cred-a", "Account Alpha", "glm", model.HealthNormal, "a",
		publicPercentMetric("fiveHour", "5 小时", 40))
	seedIsolationAccount(t, env, wsB, "cred-b", "Account Bravo", "deepseek", model.HealthNormal, "b",
		publicPercentMetric("fiveHour", "5 小时", 91))

	_, metricsTokenA := createTokenForTest(t, env, cookieA, `{"name":"Metrics A","scopes":["metrics","mcp","read"]}`)
	_, metricsTokenArestricted := createTokenForTest(t, env, cookieA, `{"name":"Metrics A restricted","scopes":["metrics"],"allowedCredentialIds":["cred-a"]}`)
	_, tokenB := createTokenForTest(t, env, ownerBCookie, `{"name":"Metrics B","scopes":["metrics"]}`)

	// Session metrics are scoped to the session's active workspace: an admin
	// session in A sees A's credentials only, never B's.
	recorder := env.do(http.MethodGet, "/metrics", nil, cookieA)
	if recorder.Code != http.StatusOK {
		t.Fatalf("session metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "session metrics", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyExcludes(t, "session metrics", recorder.Body.Bytes(), "Account Bravo", "cred-b")

	// A viewer session in workspace A is likewise limited to workspace A and
	// cannot read workspace B's credentials through /metrics.
	createAccountForTest(t, env, cookieA, "viewerA", false)
	recorder = env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"viewerA","role":"viewer"}`), cookieA)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("add viewerA member = %d, %s", recorder.Code, recorder.Body.String())
	}
	viewerCookie, _ := loginSuccess(t, env, "viewerA", testPassword)
	recorder = env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+wsA+`"}`), viewerCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("viewerA switch to workspace A = %d, %s", recorder.Code, recorder.Body.String())
	}
	viewerCookie = sessionCookieFrom(t, recorder)
	if switched := decodeResponse[sessionResponse](t, recorder); switched.Workspace == nil || switched.Workspace.Role != "viewer" || switched.Workspace.ID != wsA {
		t.Fatalf("viewerA switched session = %+v", switched)
	}
	recorder = env.do(http.MethodGet, "/metrics", nil, viewerCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("viewer session metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "viewer session metrics", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyExcludes(t, "viewer session metrics", recorder.Body.Bytes(), "Account Bravo", "cred-b", `account="Account Bravo"`)

	// Metrics token only exposes its own workspace.
	recorder = bearerRequest(t, env, http.MethodGet, "/metrics", metricsTokenA)
	if recorder.Code != http.StatusOK {
		t.Fatalf("token A metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "token A metrics", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyExcludes(t, "token A metrics", recorder.Body.Bytes(), "Account Bravo", "cred-b")
	recorder = bearerRequest(t, env, http.MethodGet, "/metrics", metricsTokenArestricted)
	if recorder.Code != http.StatusOK {
		t.Fatalf("restricted token A metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "restricted token A metrics", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyExcludes(t, "restricted token A metrics", recorder.Body.Bytes(), "Account Bravo")
	recorder = bearerRequest(t, env, http.MethodGet, "/metrics", tokenB)
	if recorder.Code != http.StatusOK {
		t.Fatalf("token B metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "token B metrics", recorder.Body.Bytes(), `account="Account Bravo"`)
	assertBodyExcludes(t, "token B metrics", recorder.Body.Bytes(), "Account Alpha", "cred-a")
	if recorder := anonymousRequest(env, http.MethodGet, "/metrics", ""); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous metrics = %d", recorder.Code)
	}

	// Public metrics (MYTOKEN_METRICS_PUBLIC=true) stay instance-level. The
	// anonymous request above proves the flag is off here; use the dedicated
	// public env to prove the anonymous view spans both workspaces.
	publicEnv := newTestEnvWithMetrics(t, true, true)
	publicCookie := publicEnv.setupAdmin()
	publicA := publicEnv.workspaceID
	createAccountForTest(t, publicEnv, publicCookie, "ownerb", false)
	_, publicBSession := loginSuccess(t, publicEnv, "ownerb", testPassword)
	publicB := publicBSession.Workspace.ID
	seedIsolationAccount(t, publicEnv, publicA, "cred-a", "Account Alpha", "glm", model.HealthNormal, "a",
		publicPercentMetric("fiveHour", "5 小时", 40))
	seedIsolationAccount(t, publicEnv, publicB, "cred-b", "Account Bravo", "deepseek", model.HealthNormal, "b",
		publicPercentMetric("fiveHour", "5 小时", 91))
	recorder = publicEnv.do(http.MethodGet, "/metrics", nil, nil)
	if recorder.Code != http.StatusOK {
		t.Fatalf("public metrics = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "public metrics A", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyContains(t, "public metrics B", recorder.Body.Bytes(), `account="Account Bravo"`)
	// Public mode is instance-level even when a session cookie is supplied.
	recorder = publicEnv.do(http.MethodGet, "/metrics", nil, publicCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("public metrics with session = %d, %s", recorder.Code, recorder.Body.String())
	}
	assertBodyContains(t, "public metrics session A", recorder.Body.Bytes(), `account="Account Alpha"`)
	assertBodyContains(t, "public metrics session B", recorder.Body.Bytes(), `account="Account Bravo"`)

	// MCP tools operate in the token's workspace.
	sessionID := initializeMCP(t, env, metricsTokenA)
	_, summaryOutput := callTool(t, env, metricsTokenA, sessionID, "get_usage_summary", map[string]any{})
	summaryText := toolText(t, summaryOutput)
	if !strings.Contains(summaryText, "Account Alpha") || strings.Contains(summaryText, "Account Bravo") || strings.Contains(summaryText, "cred-b") {
		t.Fatalf("MCP summary crossed workspace: %s", summaryText)
	}
	_, detailOutput := callTool(t, env, metricsTokenA, sessionID, "get_account_detail", map[string]any{"account_id": "cred-b"})
	if !detailOutput.IsError && strings.Contains(toolText(t, detailOutput), "Account Bravo") {
		t.Fatalf("MCP detail leaked foreign credential: %+v", detailOutput)
	}
	_, detailOwn := callTool(t, env, metricsTokenA, sessionID, "get_account_detail", map[string]any{"account_id": "cred-a"})
	if detailOwn.IsError || !strings.Contains(toolText(t, detailOwn), "Account Alpha") {
		t.Fatalf("MCP own detail = %+v", detailOwn)
	}
	_, alertsOutput := callTool(t, env, metricsTokenA, sessionID, "list_alerts", map[string]any{})
	if alertsOutput.IsError {
		t.Fatalf("MCP list_alerts error = %+v", alertsOutput)
	}
}
