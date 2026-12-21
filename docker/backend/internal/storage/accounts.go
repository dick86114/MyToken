package storage

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
)

// Multi-tenant defaults and role vocabulary (migration v4).
const (
	// DefaultWorkspaceID is the fixed workspace that owns every legacy row when
	// a pre-v4 database with an admin password is upgraded in place.
	DefaultWorkspaceID = "00000000-0000-4000-8000-000000000001"
	// DefaultAdminUsername is the username of the legacy single-admin account
	// created by the v4 migration.
	DefaultAdminUsername = "admin"
	// DefaultWorkspaceName is the display name of the migrated default workspace.
	DefaultWorkspaceName = "默认空间"

	RoleOwner  = "owner"
	RoleAdmin  = "admin"
	RoleMember = "member"
	RoleViewer = "viewer"
)

// ValidRoles lists every accepted workspace membership role.
var ValidRoles = []string{RoleOwner, RoleAdmin, RoleMember, RoleViewer}

// IsValidRole reports whether role is one of owner|admin|member|viewer.
func IsValidRole(role string) bool {
	for _, candidate := range ValidRoles {
		if candidate == role {
			return true
		}
	}
	return false
}

// RoleRank orders roles from least to most privileged (viewer=1..owner=4).
// Unknown roles rank 0 and fail every permission check.
func RoleRank(role string) int {
	switch role {
	case RoleViewer:
		return 1
	case RoleMember:
		return 2
	case RoleAdmin:
		return 3
	case RoleOwner:
		return 4
	default:
		return 0
	}
}

// ErrUserNotFound is returned when a user id or username cannot be resolved.
var ErrUserNotFound = errors.New("user not found")

// ErrUsernameTaken is returned by CreateUser when the username is already used
// (usernames are unique case-insensitively).
var ErrUsernameTaken = errors.New("username is already taken")

// ErrAlreadyMember is returned when adding a user who is already in the workspace.
var ErrAlreadyMember = errors.New("user is already a workspace member")

// ErrAlreadyInitialized is returned when a first-admin bootstrap runs on an
// instance that already has at least one user.
var ErrAlreadyInitialized = errors.New("instance is already initialized")

// User is one login account. Usernames are unique case-insensitively and
// PasswordHash is the raw bcrypt digest.
type User struct {
	ID              string
	Username        string
	DisplayName     string
	PasswordHash    []byte
	IsInstanceAdmin bool
	IsDisabled      bool
	SessionVersion  int64
	CreatedAt       int64
	UpdatedAt       int64
	LastLoginAt     *int64
}

// Workspace scopes every business table and setting row.
type Workspace struct {
	ID          string
	Name        string
	OwnerUserID string
	CreatedAt   int64
	UpdatedAt   int64
}

// WorkspaceMember is one membership row joined with the user's display fields.
type WorkspaceMember struct {
	WorkspaceID     string
	UserID          string
	Role            string
	CreatedAt       int64
	Username        string
	DisplayName     string
	IsDisabled      bool
	LastLoginAt     *int64
	IsInstanceAdmin bool
}

// WorkspaceWithRole is a workspace plus the user's role in it.
type WorkspaceWithRole struct {
	Workspace
	Role string
}

const userSelect = `SELECT id, username, display_name, password_hash,
	is_instance_admin, is_disabled, session_version, created_at, updated_at, last_login_at
	FROM users`

func scanUser(row rowScanner) (*User, error) {
	var user User
	var admin, disabled int
	var lastLogin sql.NullInt64
	if err := row.Scan(
		&user.ID,
		&user.Username,
		&user.DisplayName,
		&user.PasswordHash,
		&admin,
		&disabled,
		&user.SessionVersion,
		&user.CreatedAt,
		&user.UpdatedAt,
		&lastLogin,
	); err != nil {
		return nil, err
	}
	user.IsInstanceAdmin = admin != 0
	user.IsDisabled = disabled != 0
	user.LastLoginAt = int64FromNull(lastLogin)
	return &user, nil
}

// CountUsers returns the number of accounts; zero means first-run setup.
func (s *Store) CountUsers(ctx context.Context) (int, error) {
	var count int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM users`).Scan(&count); err != nil {
		return 0, fmt.Errorf("count users: %w", err)
	}
	return count, nil
}

// CreateUser inserts an account. Username uniqueness is enforced case-insensitively.
func (s *Store) CreateUser(ctx context.Context, user *User) error {
	return createUser(ctx, s.db, user)
}

// CreateUser is the transaction-scoped variant.
func (t *Tx) CreateUser(ctx context.Context, user *User) error {
	return createUser(ctx, t.tx, user)
}

func createUser(ctx context.Context, q dbtx, user *User) error {
	if user.SessionVersion == 0 {
		user.SessionVersion = 1
	}
	_, err := q.ExecContext(ctx, `INSERT INTO users (
		id, username, display_name, password_hash, is_instance_admin, is_disabled,
		session_version, created_at, updated_at, last_login_at
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		user.ID,
		user.Username,
		user.DisplayName,
		user.PasswordHash,
		boolInt(user.IsInstanceAdmin),
		boolInt(user.IsDisabled),
		user.SessionVersion,
		user.CreatedAt,
		user.UpdatedAt,
		optionalInt64(user.LastLoginAt),
	)
	if err != nil {
		if isUniqueConstraint(err) {
			return ErrUsernameTaken
		}
		return fmt.Errorf("create user: %w", err)
	}
	return nil
}

func isUniqueConstraint(err error) bool {
	if err == nil {
		return false
	}
	message := strings.ToLower(err.Error())
	return strings.Contains(message, "unique constraint") || strings.Contains(message, "constraint failed: users.username")
}

// GetUserByID returns the user or nil when it does not exist.
func (s *Store) GetUserByID(ctx context.Context, id string) (*User, error) {
	row := s.db.QueryRowContext(ctx, userSelect+` WHERE id = ?`, id)
	user, err := scanUser(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load user: %w", err)
	}
	return user, nil
}

// GetUserByUsername resolves a username case-insensitively (nil when missing).
func (s *Store) GetUserByUsername(ctx context.Context, username string) (*User, error) {
	row := s.db.QueryRowContext(ctx, userSelect+` WHERE username = ? COLLATE NOCASE`, strings.TrimSpace(username))
	user, err := scanUser(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load user by username: %w", err)
	}
	return user, nil
}

// ListUsers returns every account oldest first.
func (s *Store) ListUsers(ctx context.Context) ([]User, error) {
	rows, err := s.db.QueryContext(ctx, userSelect+` ORDER BY created_at ASC, id ASC`)
	if err != nil {
		return nil, fmt.Errorf("list users: %w", err)
	}
	defer rows.Close()

	users := make([]User, 0)
	for rows.Next() {
		user, err := scanUser(rows)
		if err != nil {
			return nil, fmt.Errorf("scan user: %w", err)
		}
		users = append(users, *user)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate users: %w", err)
	}
	return users, nil
}

// UpdateUser rewrites the mutable account fields (display name, password hash,
// instance-admin flag, disabled flag, session version and last login).
func (s *Store) UpdateUser(ctx context.Context, user *User) error {
	result, err := s.db.ExecContext(ctx, `UPDATE users SET
		display_name = ?, password_hash = ?, is_instance_admin = ?, is_disabled = ?,
		session_version = ?, updated_at = ?, last_login_at = ?
		WHERE id = ?`,
		user.DisplayName,
		user.PasswordHash,
		boolInt(user.IsInstanceAdmin),
		boolInt(user.IsDisabled),
		user.SessionVersion,
		user.UpdatedAt,
		optionalInt64(user.LastLoginAt),
		user.ID,
	)
	if err != nil {
		return fmt.Errorf("update user: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update user rows: %w", err)
	}
	if affected == 0 {
		return ErrUserNotFound
	}
	return nil
}

// UpdateUser is the transaction-scoped variant.
func (t *Tx) UpdateUser(ctx context.Context, user *User) error {
	result, err := t.tx.ExecContext(ctx, `UPDATE users SET
		display_name = ?, password_hash = ?, is_instance_admin = ?, is_disabled = ?,
		session_version = ?, updated_at = ?, last_login_at = ?
		WHERE id = ?`,
		user.DisplayName,
		user.PasswordHash,
		boolInt(user.IsInstanceAdmin),
		boolInt(user.IsDisabled),
		user.SessionVersion,
		user.UpdatedAt,
		optionalInt64(user.LastLoginAt),
		user.ID,
	)
	if err != nil {
		return fmt.Errorf("update user: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update user rows: %w", err)
	}
	if affected == 0 {
		return ErrUserNotFound
	}
	return nil
}

// TouchUserLastLogin records the newest successful login timestamp.
func (s *Store) TouchUserLastLogin(ctx context.Context, id string, at int64) error {
	if _, err := s.db.ExecContext(ctx, `UPDATE users SET last_login_at = ? WHERE id = ?`, at, id); err != nil {
		return fmt.Errorf("touch user last login: %w", err)
	}
	return nil
}

// CountActiveInstanceAdmins counts enabled instance administrators. Callers use
// it to refuse disabling or demoting the last remaining instance admin.
func (s *Store) CountActiveInstanceAdmins(ctx context.Context) (int, error) {
	var count int
	if err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM users WHERE is_instance_admin = 1 AND is_disabled = 0`).Scan(&count); err != nil {
		return 0, fmt.Errorf("count instance admins: %w", err)
	}
	return count, nil
}

// CountActiveInstanceAdmins is the transaction-scoped variant.
func (t *Tx) CountActiveInstanceAdmins(ctx context.Context) (int, error) {
	var count int
	if err := t.tx.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM users WHERE is_instance_admin = 1 AND is_disabled = 0`).Scan(&count); err != nil {
		return 0, fmt.Errorf("count instance admins: %w", err)
	}
	return count, nil
}

// BootstrapFirstAdmin atomically creates the first instance admin, their
// personal workspace and the owner membership. It fails with
// ErrAlreadyInitialized if any user already exists, so two concurrent setup
// requests cannot both win.
func (s *Store) BootstrapFirstAdmin(ctx context.Context, user *User, workspace *Workspace, now int64) error {
	return s.WithTx(ctx, func(tx *Tx) error {
		var count int
		if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM users`).Scan(&count); err != nil {
			return fmt.Errorf("count users: %w", err)
		}
		if count > 0 {
			return ErrAlreadyInitialized
		}
		if err := tx.CreateUser(ctx, user); err != nil {
			return err
		}
		if err := tx.CreateWorkspace(ctx, workspace); err != nil {
			return err
		}
		return tx.AddWorkspaceMember(ctx, &WorkspaceMember{
			WorkspaceID: workspace.ID,
			UserID:      user.ID,
			Role:        RoleOwner,
			CreatedAt:   now,
		})
	})
}

// CountWorkspaces returns the number of workspaces in the instance.
func (s *Store) CountWorkspaces(ctx context.Context) (int, error) {
	var count int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM workspaces`).Scan(&count); err != nil {
		return 0, fmt.Errorf("count workspaces: %w", err)
	}
	return count, nil
}

// CreateWorkspace inserts a workspace.
func (s *Store) CreateWorkspace(ctx context.Context, workspace *Workspace) error {
	return createWorkspace(ctx, s.db, workspace)
}

// CreateWorkspace is the transaction-scoped variant.
func (t *Tx) CreateWorkspace(ctx context.Context, workspace *Workspace) error {
	return createWorkspace(ctx, t.tx, workspace)
}

func createWorkspace(ctx context.Context, q dbtx, workspace *Workspace) error {
	_, err := q.ExecContext(ctx, `INSERT INTO workspaces (id, name, owner_user_id, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?)`,
		workspace.ID,
		workspace.Name,
		workspace.OwnerUserID,
		workspace.CreatedAt,
		workspace.UpdatedAt,
	)
	if err != nil {
		return fmt.Errorf("create workspace: %w", err)
	}
	return nil
}

// GetWorkspace returns the workspace or nil when it does not exist.
func (s *Store) GetWorkspace(ctx context.Context, id string) (*Workspace, error) {
	var workspace Workspace
	err := s.db.QueryRowContext(ctx, `SELECT id, name, owner_user_id, created_at, updated_at
		FROM workspaces WHERE id = ?`, id).Scan(
		&workspace.ID, &workspace.Name, &workspace.OwnerUserID, &workspace.CreatedAt, &workspace.UpdatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load workspace: %w", err)
	}
	return &workspace, nil
}

// ListWorkspaces returns every workspace oldest first.
func (s *Store) ListWorkspaces(ctx context.Context) ([]Workspace, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, owner_user_id, created_at, updated_at
		FROM workspaces ORDER BY created_at ASC, id ASC`)
	if err != nil {
		return nil, fmt.Errorf("list workspaces: %w", err)
	}
	defer rows.Close()

	workspaces := make([]Workspace, 0)
	for rows.Next() {
		var workspace Workspace
		if err := rows.Scan(&workspace.ID, &workspace.Name, &workspace.OwnerUserID, &workspace.CreatedAt, &workspace.UpdatedAt); err != nil {
			return nil, fmt.Errorf("scan workspace: %w", err)
		}
		workspaces = append(workspaces, workspace)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate workspaces: %w", err)
	}
	return workspaces, nil
}

// ListUserWorkspaces returns every workspace the user belongs to with their role.
func (s *Store) ListUserWorkspaces(ctx context.Context, userID string) ([]WorkspaceWithRole, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT w.id, w.name, w.owner_user_id, w.created_at, w.updated_at, m.role
		FROM workspace_members m
		JOIN workspaces w ON w.id = m.workspace_id
		WHERE m.user_id = ?
		ORDER BY w.created_at ASC, w.id ASC`, userID)
	if err != nil {
		return nil, fmt.Errorf("list user workspaces: %w", err)
	}
	defer rows.Close()

	workspaces := make([]WorkspaceWithRole, 0)
	for rows.Next() {
		var workspace WorkspaceWithRole
		if err := rows.Scan(&workspace.ID, &workspace.Name, &workspace.OwnerUserID,
			&workspace.CreatedAt, &workspace.UpdatedAt, &workspace.Role); err != nil {
			return nil, fmt.Errorf("scan user workspace: %w", err)
		}
		workspaces = append(workspaces, workspace)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate user workspaces: %w", err)
	}
	return workspaces, nil
}

// UpdateWorkspaceName renames a workspace.
func (s *Store) UpdateWorkspaceName(ctx context.Context, id, name string, updatedAt int64) (bool, error) {
	result, err := s.db.ExecContext(ctx,
		`UPDATE workspaces SET name = ?, updated_at = ? WHERE id = ?`, name, updatedAt, id)
	if err != nil {
		return false, fmt.Errorf("update workspace name: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("update workspace rows: %w", err)
	}
	return affected > 0, nil
}

// AddWorkspaceMember adds a user to a workspace.
func (s *Store) AddWorkspaceMember(ctx context.Context, member *WorkspaceMember) error {
	return addWorkspaceMember(ctx, s.db, member)
}

// AddWorkspaceMember is the transaction-scoped variant.
func (t *Tx) AddWorkspaceMember(ctx context.Context, member *WorkspaceMember) error {
	return addWorkspaceMember(ctx, t.tx, member)
}

func addWorkspaceMember(ctx context.Context, q dbtx, member *WorkspaceMember) error {
	_, err := q.ExecContext(ctx, `INSERT INTO workspace_members (workspace_id, user_id, role, created_at)
		VALUES (?, ?, ?, ?)`,
		member.WorkspaceID,
		member.UserID,
		member.Role,
		member.CreatedAt,
	)
	if err != nil {
		if isUniqueConstraint(err) {
			return ErrAlreadyMember
		}
		return fmt.Errorf("add workspace member: %w", err)
	}
	return nil
}

// GetWorkspaceMember returns the membership row or nil when the user is not a
// member of that workspace.
func (s *Store) GetWorkspaceMember(ctx context.Context, workspaceID, userID string) (*WorkspaceMember, error) {
	return getWorkspaceMember(ctx, s.db, workspaceID, userID)
}

// GetWorkspaceMember is the transaction-scoped variant.
func (t *Tx) GetWorkspaceMember(ctx context.Context, workspaceID, userID string) (*WorkspaceMember, error) {
	return getWorkspaceMember(ctx, t.tx, workspaceID, userID)
}

func getWorkspaceMember(ctx context.Context, q dbtx, workspaceID, userID string) (*WorkspaceMember, error) {
	row := q.QueryRowContext(ctx, `SELECT m.workspace_id, m.user_id, m.role, m.created_at,
		u.username, u.display_name, u.is_disabled, u.last_login_at, u.is_instance_admin
		FROM workspace_members m
		JOIN users u ON u.id = m.user_id
		WHERE m.workspace_id = ? AND m.user_id = ?`, workspaceID, userID)
	member, err := scanWorkspaceMember(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load workspace member: %w", err)
	}
	return member, nil
}

func scanWorkspaceMember(row rowScanner) (*WorkspaceMember, error) {
	var member WorkspaceMember
	var disabled, admin int
	var lastLogin sql.NullInt64
	if err := row.Scan(
		&member.WorkspaceID,
		&member.UserID,
		&member.Role,
		&member.CreatedAt,
		&member.Username,
		&member.DisplayName,
		&disabled,
		&lastLogin,
		&admin,
	); err != nil {
		return nil, err
	}
	member.IsDisabled = disabled != 0
	member.IsInstanceAdmin = admin != 0
	member.LastLoginAt = int64FromNull(lastLogin)
	return &member, nil
}

// ListWorkspaceMembers returns every member of a workspace with user details.
func (s *Store) ListWorkspaceMembers(ctx context.Context, workspaceID string) ([]WorkspaceMember, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT m.workspace_id, m.user_id, m.role, m.created_at,
		u.username, u.display_name, u.is_disabled, u.last_login_at, u.is_instance_admin
		FROM workspace_members m
		JOIN users u ON u.id = m.user_id
		WHERE m.workspace_id = ?
		ORDER BY m.created_at ASC, m.user_id ASC`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list workspace members: %w", err)
	}
	defer rows.Close()

	members := make([]WorkspaceMember, 0)
	for rows.Next() {
		member, err := scanWorkspaceMember(rows)
		if err != nil {
			return nil, fmt.Errorf("scan workspace member: %w", err)
		}
		members = append(members, *member)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate workspace members: %w", err)
	}
	return members, nil
}

// UpdateWorkspaceMemberRole changes a member's role. The boolean reports whether
// the membership existed.
func (s *Store) UpdateWorkspaceMemberRole(ctx context.Context, workspaceID, userID, role string) (bool, error) {
	result, err := s.db.ExecContext(ctx,
		`UPDATE workspace_members SET role = ? WHERE workspace_id = ? AND user_id = ?`,
		role, workspaceID, userID)
	if err != nil {
		return false, fmt.Errorf("update workspace member role: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("update workspace member rows: %w", err)
	}
	return affected > 0, nil
}

// RemoveWorkspaceMember removes a member from a workspace.
func (s *Store) RemoveWorkspaceMember(ctx context.Context, workspaceID, userID string) (bool, error) {
	result, err := s.db.ExecContext(ctx,
		`DELETE FROM workspace_members WHERE workspace_id = ? AND user_id = ?`, workspaceID, userID)
	if err != nil {
		return false, fmt.Errorf("remove workspace member: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return false, fmt.Errorf("remove workspace member rows: %w", err)
	}
	return affected > 0, nil
}

// CountWorkspaceOwners counts active owner memberships of a workspace.
func (s *Store) CountWorkspaceOwners(ctx context.Context, workspaceID string) (int, error) {
	var count int
	if err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND role = ?`,
		workspaceID, RoleOwner).Scan(&count); err != nil {
		return 0, fmt.Errorf("count workspace owners: %w", err)
	}
	return count, nil
}

// CountWorkspaceOwners is the transaction-scoped variant.
func (t *Tx) CountWorkspaceOwners(ctx context.Context, workspaceID string) (int, error) {
	var count int
	if err := t.tx.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND role = ?`,
		workspaceID, RoleOwner).Scan(&count); err != nil {
		return 0, fmt.Errorf("count workspace owners: %w", err)
	}
	return count, nil
}
