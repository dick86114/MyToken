package api

import (
	"errors"
	"net/http"
	"strings"

	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"

	"github.com/mytoken/server/internal/storage"
)

// adminUserDTO is the instance-admin view of an account. Password hashes are
// never returned by any endpoint.
type adminUserDTO struct {
	ID              string `json:"id"`
	Username        string `json:"username"`
	DisplayName     string `json:"displayName"`
	IsInstanceAdmin bool   `json:"isInstanceAdmin"`
	IsDisabled      bool   `json:"isDisabled"`
	CreatedAt       int64  `json:"createdAt"`
	LastLoginAt     *int64 `json:"lastLoginAt"`
}

func adminUserDTOFrom(user storage.User) adminUserDTO {
	return adminUserDTO{
		ID:              user.ID,
		Username:        user.Username,
		DisplayName:     user.DisplayName,
		IsInstanceAdmin: user.IsInstanceAdmin,
		IsDisabled:      user.IsDisabled,
		CreatedAt:       user.CreatedAt,
		LastLoginAt:     user.LastLoginAt,
	}
}

func (s *Server) handleListAdminUsers(w http.ResponseWriter, r *http.Request) {
	users, err := s.store.ListUsers(r.Context())
	if err != nil {
		slogError("list users failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list users")
		return
	}
	items := make([]adminUserDTO, 0, len(users))
	for _, user := range users {
		items = append(items, adminUserDTOFrom(user))
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": items})
}

type createAdminUserRequest struct {
	Username        string `json:"username"`
	Password        string `json:"password"`
	DisplayName     string `json:"displayName"`
	IsInstanceAdmin bool   `json:"isInstanceAdmin"`
}

func (s *Server) handleCreateAdminUser(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	var request createAdminUserRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	username := strings.TrimSpace(request.Username)
	if err := ValidateUsername(username); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_username", err.Error())
		return
	}
	hash, err := s.auth.HashPassword(request.Password)
	if err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_password", err.Error())
		return
	}
	now := s.now().Unix()
	user := storage.User{
		ID:              uuid.NewString(),
		Username:        username,
		DisplayName:     strings.TrimSpace(request.DisplayName),
		PasswordHash:    hash,
		IsInstanceAdmin: request.IsInstanceAdmin,
		SessionVersion:  1,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	workspace := storage.Workspace{
		ID:          uuid.NewString(),
		Name:        username + " 的空间",
		OwnerUserID: user.ID,
		CreatedAt:   now,
		UpdatedAt:   now,
	}
	err = s.store.WithTx(ctx, func(tx *storage.Tx) error {
		if err := tx.CreateUser(ctx, &user); err != nil {
			return err
		}
		if err := tx.CreateWorkspace(ctx, &workspace); err != nil {
			return err
		}
		return tx.AddWorkspaceMember(ctx, &storage.WorkspaceMember{
			WorkspaceID: workspace.ID,
			UserID:      user.ID,
			Role:        storage.RoleOwner,
			CreatedAt:   now,
		})
	})
	if errors.Is(err, storage.ErrUsernameTaken) {
		writeAPIError(w, http.StatusConflict, "username_taken", "username is already taken")
		return
	}
	if err != nil {
		slogError("create user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not create user")
		return
	}
	writeJSON(w, http.StatusCreated, adminUserDTOFrom(user))
}

type updateAdminUserRequest struct {
	DisplayName     *string `json:"displayName"`
	IsDisabled      *bool   `json:"isDisabled"`
	IsInstanceAdmin *bool   `json:"isInstanceAdmin"`
}

func (s *Server) handleUpdateAdminUser(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	session := sessionFromContext(ctx)
	if session == nil {
		writeAPIError(w, http.StatusUnauthorized, "unauthorized", "login required")
		return
	}
	target, err := s.store.GetUserByID(ctx, chi.URLParam(r, "id"))
	if err != nil {
		slogError("load user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update user")
		return
	}
	if target == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "user not found")
		return
	}
	var request updateAdminUserRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}

	wasActiveAdmin := target.IsInstanceAdmin && !target.IsDisabled
	wasDisabled := target.IsDisabled
	if request.DisplayName != nil {
		target.DisplayName = strings.TrimSpace(*request.DisplayName)
	}
	if request.IsDisabled != nil {
		target.IsDisabled = *request.IsDisabled
	}
	if request.IsInstanceAdmin != nil {
		target.IsInstanceAdmin = *request.IsInstanceAdmin
	}
	if target.ID == session.User.ID && target.IsDisabled {
		writeAPIError(w, http.StatusBadRequest, "invalid_operation", "cannot disable your own account")
		return
	}
	remainsActiveAdmin := target.IsInstanceAdmin && !target.IsDisabled
	if wasActiveAdmin && !remainsActiveAdmin {
		activeAdmins, countErr := s.store.CountActiveInstanceAdmins(ctx)
		if countErr != nil {
			slogError("count instance admins failed", countErr)
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update user")
			return
		}
		if activeAdmins <= 1 {
			writeAPIError(w, http.StatusBadRequest, "invalid_operation", "cannot remove the last instance admin")
			return
		}
	}
	// Disabling an account invalidates every session it holds.
	if !wasDisabled && target.IsDisabled {
		target.SessionVersion++
		// Legacy accounts created before session_version existed may carry zero.
	}
	if target.SessionVersion <= 0 {
		target.SessionVersion = 1
	}
	target.UpdatedAt = s.now().Unix()
	if err := s.store.UpdateUser(ctx, target); err != nil {
		if errors.Is(err, storage.ErrUserNotFound) {
			writeAPIError(w, http.StatusNotFound, "not_found", "user not found")
			return
		}
		slogError("update user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update user")
		return
	}
	writeJSON(w, http.StatusOK, adminUserDTOFrom(*target))
}

type resetPasswordRequest struct {
	Password string `json:"password"`
}

func (s *Server) handleResetAdminUserPassword(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	var request resetPasswordRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", `request body must be {"password":"..."}`)
		return
	}
	hash, err := s.auth.HashPassword(request.Password)
	if err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_password", err.Error())
		return
	}
	target, err := s.store.GetUserByID(ctx, chi.URLParam(r, "id"))
	if err != nil {
		slogError("load user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not reset password")
		return
	}
	if target == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "user not found")
		return
	}
	target.PasswordHash = hash
	target.SessionVersion++
	if target.SessionVersion <= 0 {
		target.SessionVersion = 1
	}
	target.UpdatedAt = s.now().Unix()
	if err := s.store.UpdateUser(ctx, target); err != nil {
		if errors.Is(err, storage.ErrUserNotFound) {
			writeAPIError(w, http.StatusNotFound, "not_found", "user not found")
			return
		}
		slogError("reset user password failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not reset password")
		return
	}
	writeJSON(w, http.StatusOK, adminUserDTOFrom(*target))
}

// workspaceMemberDTO is the member list/management shape.
type workspaceMemberDTO struct {
	UserID      string `json:"userId"`
	Username    string `json:"username"`
	DisplayName string `json:"displayName"`
	Role        string `json:"role"`
}

func workspaceMemberDTOFrom(member storage.WorkspaceMember) workspaceMemberDTO {
	return workspaceMemberDTO{
		UserID:      member.UserID,
		Username:    member.Username,
		DisplayName: member.DisplayName,
		Role:        member.Role,
	}
}

func (s *Server) handleListWorkspaceMembers(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	members, err := s.store.ListWorkspaceMembers(ctx, workspaceIDFromContext(ctx))
	if err != nil {
		slogError("list workspace members failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not list members")
		return
	}
	items := make([]workspaceMemberDTO, 0, len(members))
	for _, member := range members {
		items = append(items, workspaceMemberDTOFrom(member))
	}
	writeJSON(w, http.StatusOK, map[string]any{"members": items})
}

type addWorkspaceMemberRequest struct {
	Username string `json:"username"`
	Role     string `json:"role"`
}

func (s *Server) handleAddWorkspaceMember(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	var request addWorkspaceMemberRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	username := strings.TrimSpace(request.Username)
	role := strings.TrimSpace(request.Role)
	if username == "" {
		writeAPIError(w, http.StatusBadRequest, "invalid_request", "username is required")
		return
	}
	if !storage.IsValidRole(role) {
		writeAPIError(w, http.StatusBadRequest, "invalid_role", "role must be owner, admin, member or viewer")
		return
	}
	user, err := s.store.GetUserByUsername(ctx, username)
	if err != nil {
		slogError("lookup member user failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not add member")
		return
	}
	if user == nil {
		writeAPIError(w, http.StatusNotFound, "user_not_found", "user not found")
		return
	}
	now := s.now().Unix()
	member := storage.WorkspaceMember{
		WorkspaceID: workspaceID,
		UserID:      user.ID,
		Role:        role,
		CreatedAt:   now,
		Username:    user.Username,
		DisplayName: user.DisplayName,
		IsDisabled:  user.IsDisabled,
	}
	if err := s.store.AddWorkspaceMember(ctx, &member); err != nil {
		if errors.Is(err, storage.ErrAlreadyMember) {
			writeAPIError(w, http.StatusConflict, "already_member", "user is already a member of this workspace")
			return
		}
		slogError("add member failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not add member")
		return
	}
	writeJSON(w, http.StatusCreated, workspaceMemberDTOFrom(member))
}

type updateWorkspaceMemberRequest struct {
	Role string `json:"role"`
}

func (s *Server) handleUpdateWorkspaceMember(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	var request updateWorkspaceMemberRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	role := strings.TrimSpace(request.Role)
	if !storage.IsValidRole(role) {
		writeAPIError(w, http.StatusBadRequest, "invalid_role", "role must be owner, admin, member or viewer")
		return
	}
	userID := chi.URLParam(r, "userId")
	member, err := s.store.GetWorkspaceMember(ctx, workspaceID, userID)
	if err != nil {
		slogError("load member failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update member")
		return
	}
	if member == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "member not found")
		return
	}
	if member.Role == storage.RoleOwner && role != storage.RoleOwner {
		owners, countErr := s.store.CountWorkspaceOwners(ctx, workspaceID)
		if countErr != nil {
			slogError("count workspace owners failed", countErr)
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update member")
			return
		}
		if owners <= 1 {
			writeAPIError(w, http.StatusBadRequest, "last_owner", "workspace must keep at least one owner")
			return
		}
	}
	found, err := s.store.UpdateWorkspaceMemberRole(ctx, workspaceID, userID, role)
	if err != nil {
		slogError("update member role failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not update member")
		return
	}
	if !found {
		writeAPIError(w, http.StatusNotFound, "not_found", "member not found")
		return
	}
	member.Role = role
	writeJSON(w, http.StatusOK, workspaceMemberDTOFrom(*member))
}

func (s *Server) handleRemoveWorkspaceMember(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	userID := chi.URLParam(r, "userId")
	member, err := s.store.GetWorkspaceMember(ctx, workspaceID, userID)
	if err != nil {
		slogError("load member failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not remove member")
		return
	}
	if member == nil {
		writeAPIError(w, http.StatusNotFound, "not_found", "member not found")
		return
	}
	if member.Role == storage.RoleOwner {
		owners, countErr := s.store.CountWorkspaceOwners(ctx, workspaceID)
		if countErr != nil {
			slogError("count workspace owners failed", countErr)
			writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not remove member")
			return
		}
		if owners <= 1 {
			writeAPIError(w, http.StatusBadRequest, "last_owner", "workspace must keep at least one owner")
			return
		}
	}
	found, err := s.store.RemoveWorkspaceMember(ctx, workspaceID, userID)
	if err != nil {
		slogError("remove member failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not remove member")
		return
	}
	if !found {
		writeAPIError(w, http.StatusNotFound, "not_found", "member not found")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

type renameWorkspaceRequest struct {
	Name string `json:"name"`
}

func (s *Server) handleRenameWorkspace(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	workspaceID := workspaceIDFromContext(ctx)
	session := sessionFromContext(ctx)
	var request renameWorkspaceRequest
	if err := decodeJSON(w, r, &request); err != nil {
		writeAPIError(w, http.StatusBadRequest, "invalid_json", "request body is not valid JSON")
		return
	}
	name := strings.TrimSpace(request.Name)
	if name == "" || len([]rune(name)) > 100 {
		writeAPIError(w, http.StatusBadRequest, "invalid_workspace", "name is required and must be at most 100 characters")
		return
	}
	found, err := s.store.UpdateWorkspaceName(ctx, workspaceID, name, s.now().Unix())
	if err != nil {
		slogError("rename workspace failed", err)
		writeAPIError(w, http.StatusInternalServerError, "internal_error", "could not rename workspace")
		return
	}
	if !found {
		writeAPIError(w, http.StatusNotFound, "not_found", "workspace not found")
		return
	}
	role := ""
	if session != nil {
		role = session.Role
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"workspace": sessionWorkspace{ID: workspaceID, Name: name, Role: role},
	})
}
