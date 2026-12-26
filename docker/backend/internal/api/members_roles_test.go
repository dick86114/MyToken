package api

import (
	"context"
	"net/http"
	"strings"
	"testing"
)

func createAccountForTest(t *testing.T, env *testEnv, adminCookie *http.Cookie, username string, isInstanceAdmin bool) adminUserDTO {
	t.Helper()
	body := `{"username":"` + username + `","password":"` + testPassword + `","isInstanceAdmin":` + boolJSON(isInstanceAdmin) + `}`
	recorder := env.do(http.MethodPost, "/api/v1/admin/users", []byte(body), adminCookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("create account %s = %d, %s", username, recorder.Code, recorder.Body.String())
	}
	return decodeResponse[adminUserDTO](t, recorder)
}

func boolJSON(value bool) string {
	if value {
		return "true"
	}
	return "false"
}

// loginInWorkspace signs in and switches the session cookie into workspaceID.
func loginInWorkspace(t *testing.T, env *testEnv, username, password, workspaceID string) (*http.Cookie, sessionResponse) {
	t.Helper()
	cookie, session := loginSuccess(t, env, username, password)
	if session.Workspace != nil && session.Workspace.ID == workspaceID {
		return cookie, session
	}
	recorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+workspaceID+`"}`), cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("switch %s into workspace %s = %d, %s", username, workspaceID, recorder.Code, recorder.Body.String())
	}
	return sessionCookieFrom(t, recorder), decodeResponse[sessionResponse](t, recorder)
}

func TestWorkspaceMembersManagementAndRoleMatrix(t *testing.T) {
	env := newTestEnv(t)
	ownerCookie := env.setupAdmin()
	sharedWorkspaceID := env.workspaceID

	createAccountForTest(t, env, ownerCookie, "viewer1", false)
	createAccountForTest(t, env, ownerCookie, "member1", false)
	createAccountForTest(t, env, ownerCookie, "admin1", false)
	createAccountForTest(t, env, ownerCookie, "outsider1", false)

	// Add member validation.
	if recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"nobody","role":"member"}`), ownerCookie); recorder.Code != http.StatusNotFound || decodeResponse[errorPayload](t, recorder).Error.Code != "user_not_found" {
		t.Fatalf("add unknown user = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"viewer1","role":"superuser"}`), ownerCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_role" {
		t.Fatalf("add invalid role = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":""}`), ownerCookie); recorder.Code != http.StatusBadRequest {
		t.Fatalf("add empty username = %d, %s", recorder.Code, recorder.Body.String())
	}
	for _, entry := range []struct {
		username string
		role     string
	}{
		{"viewer1", "viewer"},
		{"member1", "member"},
		{"admin1", "admin"},
	} {
		recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"`+entry.username+`","role":"`+entry.role+`"}`), ownerCookie)
		if recorder.Code != http.StatusCreated {
			t.Fatalf("add %s = %d, %s", entry.username, recorder.Code, recorder.Body.String())
		}
		member := decodeResponse[workspaceMemberDTO](t, recorder)
		if member.Username != entry.username || member.Role != entry.role || member.UserID == "" {
			t.Fatalf("added member = %+v", member)
		}
	}
	// Duplicate (case-insensitive lookup) membership.
	if recorder := env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"VIEWER1","role":"viewer"}`), ownerCookie); recorder.Code != http.StatusConflict || decodeResponse[errorPayload](t, recorder).Error.Code != "already_member" {
		t.Fatalf("duplicate member = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Non-member cannot be found for update/remove.
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace/members/nonexistent", []byte(`{"role":"member"}`), ownerCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("patch unknown member = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/workspace/members/nonexistent", nil, ownerCookie); recorder.Code != http.StatusNotFound {
		t.Fatalf("delete unknown member = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace/members/nonexistent", []byte(`{"role":"bogus"}`), ownerCookie); recorder.Code != http.StatusBadRequest {
		t.Fatalf("patch invalid role = %d, %s", recorder.Code, recorder.Body.String())
	}

	viewerCookie, viewerSession := loginInWorkspace(t, env, "viewer1", testPassword, sharedWorkspaceID)
	memberCookie, memberSession := loginInWorkspace(t, env, "member1", testPassword, sharedWorkspaceID)
	adminCookie, adminSession := loginInWorkspace(t, env, "admin1", testPassword, sharedWorkspaceID)
	if viewerSession.Workspace.Role != "viewer" || memberSession.Workspace.Role != "member" || adminSession.Workspace.Role != "admin" {
		t.Fatalf("roles = %v %v %v", viewerSession.Workspace.Role, memberSession.Workspace.Role, adminSession.Workspace.Role)
	}

	// Every member can list members; the list is workspace-scoped.
	recorder := env.do(http.MethodGet, "/api/v1/workspace/members", nil, viewerCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("viewer list members = %d, %s", recorder.Code, recorder.Body.String())
	}
	membersList := decodeResponse[struct {
		Members []workspaceMemberDTO `json:"members"`
	}](t, recorder)
	if len(membersList.Members) != 4 {
		t.Fatalf("members = %+v", membersList.Members)
	}
	if body := recorder.Body.String(); strings.Contains(body, "outsider1") {
		t.Fatalf("member list includes non-member: %s", body)
	}

	// Non-member cannot switch into the workspace and only sees their own.
	outsiderPlain, outsiderLogin := loginSuccess(t, env, "outsider1", testPassword)
	if outsiderLogin.Workspace == nil || outsiderLogin.Workspace.ID == sharedWorkspaceID {
		t.Fatalf("outsider default workspace = %+v", outsiderLogin.Workspace)
	}
	if recorder := env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+sharedWorkspaceID+`"}`), outsiderPlain); recorder.Code != http.StatusNotFound {
		t.Fatalf("outsider switch = %d, %s", recorder.Code, recorder.Body.String())
	}
	recorder = env.do(http.MethodGet, "/api/v1/workspace/members", nil, outsiderPlain)
	if recorder.Code != http.StatusOK || strings.Contains(recorder.Body.String(), "viewer1") {
		t.Fatalf("outsider member list = %d, %s", recorder.Code, recorder.Body.String())
	}

	credentialBody := []byte(`{"name":"Team Key","providerId":"glm","credentialKind":"apiKey","secret":"sk-fakefakefakefake9f2a"}`)

	// Viewer: reads allowed, all business/admin writes forbidden.
	if recorder := env.do(http.MethodGet, "/api/v1/credentials", nil, viewerCookie); recorder.Code != http.StatusOK {
		t.Fatalf("viewer GET credentials = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/summary", nil, viewerCookie); recorder.Code != http.StatusOK {
		t.Fatalf("viewer GET summary = %d, %s", recorder.Code, recorder.Body.String())
	}
	viewerForbidden := []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodPost, "/api/v1/credentials", string(credentialBody)},
		{http.MethodPut, "/api/v1/settings", `{"theme":"fjord"}`},
		{http.MethodPost, "/api/v1/refresh", `{}`},
		{http.MethodPost, "/api/v1/tokens", `{"name":"t","scopes":["read"]}`},
		{http.MethodPut, "/api/v1/embed/policy", `{"enabled":true}`},
		{http.MethodPatch, "/api/v1/workspace", `{"name":"Viewer Rename"}`},
		{http.MethodPost, "/api/v1/workspace/members", `{"username":"outsider1","role":"viewer"}`},
	}
	for _, call := range viewerForbidden {
		recorder := env.do(call.method, call.path, []byte(call.body), viewerCookie)
		if recorder.Code != http.StatusForbidden || decodeResponse[errorPayload](t, recorder).Error.Code != "forbidden" {
			t.Fatalf("viewer %s %s = %d, %s", call.method, call.path, recorder.Code, recorder.Body.String())
		}
	}

	// Member: business writes and refresh allowed, workspace admin forbidden.
	recorder = env.do(http.MethodPost, "/api/v1/credentials", credentialBody, memberCookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("member create credential = %d, %s", recorder.Code, recorder.Body.String())
	}
	credentialID := decodeResponse[CredentialDTO](t, recorder).ID
	if recorder := env.do(http.MethodPut, "/api/v1/settings", []byte(`{"theme":"fjord"}`), memberCookie); recorder.Code != http.StatusOK {
		t.Fatalf("member settings = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPost, "/api/v1/refresh", []byte(`{"credentialId":"`+credentialID+`"}`), memberCookie); recorder.Code != http.StatusOK {
		t.Fatalf("member refresh = %d, %s", recorder.Code, recorder.Body.String())
	}
	if _, token := createTokenForTest(t, env, memberCookie, `{"name":"Member Token","scopes":["read"]}`); !strings.HasPrefix(token, "mt_") {
		t.Fatalf("member token = %q", token)
	}
	if recorder := env.do(http.MethodPut, "/api/v1/embed/policy", []byte(`{"enabled":true}`), memberCookie); recorder.Code != http.StatusOK {
		t.Fatalf("member embed policy = %d, %s", recorder.Code, recorder.Body.String())
	}
	memberForbidden := []struct {
		method string
		path   string
		body   string
	}{
		{http.MethodPatch, "/api/v1/workspace", `{"name":"Member Rename"}`},
		{http.MethodPost, "/api/v1/workspace/members", `{"username":"outsider1","role":"viewer"}`},
	}
	for _, call := range memberForbidden {
		recorder := env.do(call.method, call.path, []byte(call.body), memberCookie)
		if recorder.Code != http.StatusForbidden {
			t.Fatalf("member %s %s = %d, %s", call.method, call.path, recorder.Code, recorder.Body.String())
		}
	}

	// Admin: rename and member management allowed; viewer cannot read the
	// credential list? it can, but admin adding/updating/removing works.
	recorder = env.do(http.MethodPatch, "/api/v1/workspace", []byte(`{"name":"Team Space"}`), adminCookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("admin rename = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace", []byte(`{"name":""}`), adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "invalid_workspace" {
		t.Fatalf("empty rename = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace", []byte(`{"name":"`+strings.Repeat("x", 101)+`"}`), adminCookie); recorder.Code != http.StatusBadRequest {
		t.Fatalf("long rename = %d", recorder.Code)
	}
	// Rename is visible on the session.
	recorder = env.do(http.MethodGet, "/api/auth/session", nil, adminCookie)
	if session := decodeResponse[sessionResponse](t, recorder); session.Workspace == nil || session.Workspace.Name != "Team Space" {
		t.Fatalf("session after rename = %+v", session.Workspace)
	}

	recorder = env.do(http.MethodPost, "/api/v1/workspace/members", []byte(`{"username":"outsider1","role":"viewer"}`), adminCookie)
	if recorder.Code != http.StatusCreated {
		t.Fatalf("admin add outsider = %d, %s", recorder.Code, recorder.Body.String())
	}
	outsiderMember := decodeResponse[workspaceMemberDTO](t, recorder)
	recorder = env.do(http.MethodPatch, "/api/v1/workspace/members/"+outsiderMember.UserID, []byte(`{"role":"member"}`), adminCookie)
	if recorder.Code != http.StatusOK || decodeResponse[workspaceMemberDTO](t, recorder).Role != "member" {
		t.Fatalf("admin update member = %d, %s", recorder.Code, recorder.Body.String())
	}
	// outsider can now switch into the shared workspace as member.
	recorder = env.do(http.MethodPost, "/api/auth/workspace", []byte(`{"workspaceId":"`+sharedWorkspaceID+`"}`), outsiderPlain)
	if recorder.Code != http.StatusOK {
		t.Fatalf("outsider switch after add = %d, %s", recorder.Code, recorder.Body.String())
	}
	// Switching revokes the previous browser cookie and issues a fresh jti.
	outsiderSwitched := sessionCookieFrom(t, recorder)
	if recorder := env.do(http.MethodGet, "/api/v1/credentials", nil, outsiderPlain); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("outsider pre-switch cookie = %d, want 401", recorder.Code)
	}
	// Removed membership invalidates the previously switched workspace cookie.
	if recorder := env.do(http.MethodGet, "/api/v1/credentials", nil, outsiderSwitched); recorder.Code != http.StatusOK {
		t.Fatalf("outsider switched credentials = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/workspace/members/"+outsiderMember.UserID, nil, adminCookie); recorder.Code != http.StatusNoContent {
		t.Fatalf("admin remove member = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodGet, "/api/v1/credentials", nil, outsiderSwitched); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("removed member old cookie = %d", recorder.Code)
	}

	// Last-owner protection: only one owner exists (the original admin).
	adminMember, err := env.store.GetWorkspaceMember(context.Background(), sharedWorkspaceID, env.userID)
	if err != nil || adminMember == nil {
		t.Fatalf("owner membership lookup = %+v, %v", adminMember, err)
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace/members/"+env.userID, []byte(`{"role":"member"}`), adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "last_owner" {
		t.Fatalf("demote last owner = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/workspace/members/"+env.userID, nil, adminCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "last_owner" {
		t.Fatalf("remove last owner = %d, %s", recorder.Code, recorder.Body.String())
	}
	// With a second owner, demoting one works; the remaining owner still can't leave.
	recorder = env.do(http.MethodPatch, "/api/v1/workspace/members/"+memberSession.User.ID, []byte(`{"role":"owner"}`), ownerCookie)
	if recorder.Code != http.StatusOK || decodeResponse[workspaceMemberDTO](t, recorder).Role != "owner" {
		t.Fatalf("promote second owner = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace/members/"+memberSession.User.ID, []byte(`{"role":"member"}`), ownerCookie); recorder.Code != http.StatusOK {
		t.Fatalf("demote second owner = %d, %s", recorder.Code, recorder.Body.String())
	}
	if recorder := env.do(http.MethodDelete, "/api/v1/workspace/members/"+env.userID, nil, ownerCookie); recorder.Code != http.StatusBadRequest || decodeResponse[errorPayload](t, recorder).Error.Code != "last_owner" {
		t.Fatalf("owner remove self last = %d, %s", recorder.Code, recorder.Body.String())
	}

	// Unauthenticated calls are 401.
	if recorder := env.do(http.MethodGet, "/api/v1/workspace/members", nil, nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous members list = %d", recorder.Code)
	}
	if recorder := env.do(http.MethodPatch, "/api/v1/workspace", []byte(`{"name":"Anon"}`), nil); recorder.Code != http.StatusUnauthorized {
		t.Fatalf("anonymous rename = %d", recorder.Code)
	}
}
