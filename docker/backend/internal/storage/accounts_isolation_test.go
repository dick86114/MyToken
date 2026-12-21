package storage

import (
	"context"
	"database/sql"
	"errors"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func TestAccountWorkspaceAndMemberStorage(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	now := int64(1_700_000_000)
	alice := &User{ID: "user-alice", Username: "Alice", DisplayName: "Alice A", PasswordHash: []byte("hash-a"), IsInstanceAdmin: true, SessionVersion: 1, CreatedAt: now, UpdatedAt: now}
	workspace := &Workspace{ID: "ws-alice", Name: "Alice 的空间", OwnerUserID: alice.ID, CreatedAt: now, UpdatedAt: now}
	if err := store.BootstrapFirstAdmin(ctx, alice, workspace, now); err != nil {
		t.Fatalf("BootstrapFirstAdmin: %v", err)
	}
	if err := store.BootstrapFirstAdmin(ctx, &User{ID: "user-x", Username: "other", PasswordHash: []byte("x"), CreatedAt: now, UpdatedAt: now}, &Workspace{ID: "ws-x", Name: "x", OwnerUserID: "user-x", CreatedAt: now, UpdatedAt: now}, now); !errors.Is(err, ErrAlreadyInitialized) {
		t.Fatalf("second bootstrap error = %v, want ErrAlreadyInitialized", err)
	}

	// Usernames are unique case-insensitively.
	if err := store.CreateUser(ctx, &User{ID: "user-dup", Username: "alice", PasswordHash: []byte("x"), CreatedAt: now, UpdatedAt: now}); !errors.Is(err, ErrUsernameTaken) {
		t.Fatalf("duplicate username error = %v, want ErrUsernameTaken", err)
	}
	got, err := store.GetUserByUsername(ctx, "ALICE")
	if err != nil || got == nil || got.ID != alice.ID || !got.IsInstanceAdmin || got.DisplayName != "Alice A" {
		t.Fatalf("GetUserByUsername(ALICE) = %+v, %v", got, err)
	}
	if count, err := store.CountUsers(ctx); err != nil || count != 1 {
		t.Fatalf("CountUsers = %d, %v", count, err)
	}
	if count, err := store.CountActiveInstanceAdmins(ctx); err != nil || count != 1 {
		t.Fatalf("CountActiveInstanceAdmins = %d, %v", count, err)
	}

	bob := &User{ID: "user-bob", Username: "bob", DisplayName: "Bob", PasswordHash: []byte("hash-b"), SessionVersion: 1, CreatedAt: now + 1, UpdatedAt: now + 1}
	if err := store.CreateUser(ctx, bob); err != nil {
		t.Fatalf("CreateUser bob: %v", err)
	}
	// Disabling/deleting admin protection is computed from active admins.
	alice.IsDisabled = true
	alice.UpdatedAt = now + 5
	if err := store.UpdateUser(ctx, alice); err != nil {
		t.Fatalf("UpdateUser alice: %v", err)
	}
	if count, err := store.CountActiveInstanceAdmins(ctx); err != nil || count != 0 {
		t.Fatalf("active admins after disable = %d, %v", count, err)
	}
	alice.IsDisabled = false
	if err := store.UpdateUser(ctx, alice); err != nil {
		t.Fatalf("re-enable alice: %v", err)
	}

	// Membership CRUD.
	aliceWorkspaces, err := store.ListUserWorkspaces(ctx, alice.ID)
	if err != nil || len(aliceWorkspaces) != 1 || aliceWorkspaces[0].ID != workspace.ID || aliceWorkspaces[0].Role != RoleOwner {
		t.Fatalf("alice workspaces = %+v, %v", aliceWorkspaces, err)
	}
	member := &WorkspaceMember{WorkspaceID: workspace.ID, UserID: bob.ID, Role: RoleViewer, CreatedAt: now + 2}
	if err := store.AddWorkspaceMember(ctx, member); err != nil {
		t.Fatalf("AddWorkspaceMember: %v", err)
	}
	if err := store.AddWorkspaceMember(ctx, member); !errors.Is(err, ErrAlreadyMember) {
		t.Fatalf("duplicate member error = %v, want ErrAlreadyMember", err)
	}
	members, err := store.ListWorkspaceMembers(ctx, workspace.ID)
	if err != nil || len(members) != 2 {
		t.Fatalf("ListWorkspaceMembers = %+v, %v", members, err)
	}
	loaded, err := store.GetWorkspaceMember(ctx, workspace.ID, bob.ID)
	if err != nil || loaded == nil || loaded.Role != RoleViewer || loaded.Username != "bob" || loaded.DisplayName != "Bob" {
		t.Fatalf("GetWorkspaceMember = %+v, %v", loaded, err)
	}
	if loaded, err := store.GetWorkspaceMember(ctx, "other-ws", bob.ID); err != nil || loaded != nil {
		t.Fatalf("cross-workspace membership = %+v, %v", loaded, err)
	}
	if owners, err := store.CountWorkspaceOwners(ctx, workspace.ID); err != nil || owners != 1 {
		t.Fatalf("owners = %d, %v", owners, err)
	}
	if found, err := store.UpdateWorkspaceMemberRole(ctx, workspace.ID, bob.ID, RoleAdmin); err != nil || !found {
		t.Fatalf("UpdateWorkspaceMemberRole = %v, %v", found, err)
	}
	if found, err := store.UpdateWorkspaceMemberRole(ctx, "other-ws", bob.ID, RoleAdmin); err != nil || found {
		t.Fatalf("cross-workspace role update = %v, %v", found, err)
	}
	if found, err := store.RemoveWorkspaceMember(ctx, "other-ws", bob.ID); err != nil || found {
		t.Fatalf("cross-workspace remove = %v, %v", found, err)
	}
	if found, err := store.RemoveWorkspaceMember(ctx, workspace.ID, bob.ID); err != nil || !found {
		t.Fatalf("RemoveWorkspaceMember = %v, %v", found, err)
	}
	if found, err := store.UpdateWorkspaceName(ctx, workspace.ID, "Renamed 空间", now+10); err != nil || !found {
		t.Fatalf("UpdateWorkspaceName = %v, %v", found, err)
	}
	if ws, err := store.GetWorkspace(ctx, workspace.ID); err != nil || ws == nil || ws.Name != "Renamed 空间" {
		t.Fatalf("renamed workspace = %+v, %v", ws, err)
	}
	if found, err := store.UpdateWorkspaceName(ctx, "missing", "x", now); err != nil || found {
		t.Fatalf("rename missing = %v, %v", found, err)
	}
}

func TestWorkspaceSettingsAreIsolatedFromSystemAndPeers(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	if err := store.SetWorkspaceJSON(ctx, "ws-a", SettingUIThemeForTest, "fjord"); err != nil {
		t.Fatalf("SetWorkspaceJSON A: %v", err)
	}
	if err := store.SetWorkspaceJSON(ctx, "ws-b", SettingUIThemeForTest, "amber"); err != nil {
		t.Fatalf("SetWorkspaceJSON B: %v", err)
	}
	if err := store.SetSystemJSON(ctx, SettingUIThemeForTest, "sand"); err != nil {
		t.Fatalf("SetSystemJSON: %v", err)
	}
	var themeA, themeB, systemTheme string
	if exists, err := store.GetWorkspaceJSON(ctx, "ws-a", SettingUIThemeForTest, &themeA); err != nil || !exists || themeA != "fjord" {
		t.Fatalf("ws-a theme = %q exists=%v err=%v", themeA, exists, err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, "ws-b", SettingUIThemeForTest, &themeB); err != nil || !exists || themeB != "amber" {
		t.Fatalf("ws-b theme = %q exists=%v err=%v", themeB, exists, err)
	}
	if exists, err := store.GetSystemJSON(ctx, SettingUIThemeForTest, &systemTheme); err != nil || !exists || systemTheme != "sand" {
		t.Fatalf("system theme = %q exists=%v err=%v", systemTheme, exists, err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, "ws-c", SettingUIThemeForTest, &themeA); err != nil || exists {
		t.Fatalf("ws-c unexpectedly has theme (exists=%v err=%v)", exists, err)
	}
	if err := store.DeleteWorkspaceSetting(ctx, "ws-a", SettingUIThemeForTest); err != nil {
		t.Fatalf("DeleteWorkspaceSetting: %v", err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, "ws-a", SettingUIThemeForTest, &themeA); err != nil || exists {
		t.Fatalf("ws-a theme after delete exists=%v err=%v", exists, err)
	}
	if exists, err := store.GetWorkspaceJSON(ctx, "ws-b", SettingUIThemeForTest, &themeB); err != nil || !exists || themeB != "amber" {
		t.Fatalf("ws-b theme after ws-a delete = %q exists=%v err=%v", themeB, exists, err)
	}
}

const SettingUIThemeForTest = "ui.theme"

func TestBusinessDataIsolationAcrossWorkspaces(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)
	const (
		wsA = "ws-a"
		wsB = "ws-b"
	)

	credA := sampleCredential("cred-a", "A Account", "glm", 0)
	credB := sampleCredential("cred-b", "B Account", "deepseek", 0)
	if err := store.CreateCredential(ctx, wsA, &credA); err != nil {
		t.Fatalf("CreateCredential A: %v", err)
	}
	if err := store.CreateCredential(ctx, wsB, &credB); err != nil {
		t.Fatalf("CreateCredential B: %v", err)
	}
	snapA := model.Snapshot{CredentialID: credA.ID, HealthStatus: model.HealthWarning, Kind: model.KindPeriodic, Metrics: []model.NormalizedUsageMetric{}, FetchedAt: 10}
	snapB := model.Snapshot{CredentialID: credB.ID, HealthStatus: model.HealthCritical, Kind: model.KindPeriodic, Metrics: []model.NormalizedUsageMetric{}, FetchedAt: 20}
	if err := store.UpsertLatestSnapshot(ctx, wsA, snapA); err != nil {
		t.Fatalf("UpsertLatestSnapshot A: %v", err)
	}
	if err := store.UpsertLatestSnapshot(ctx, wsB, snapB); err != nil {
		t.Fatalf("UpsertLatestSnapshot B: %v", err)
	}
	metric := model.NormalizedUsageMetric{ID: "fiveHour", Label: "5h", Semantic: model.SemanticUsedQuota, UsedPercent: floatPointerStorage(50)}
	if err := store.InsertUsageSamples(ctx, wsA, credA.ID, []model.NormalizedUsageMetric{metric}, 100); err != nil {
		t.Fatalf("InsertUsageSamples A: %v", err)
	}
	if err := store.InsertUsageSamples(ctx, wsB, credB.ID, []model.NormalizedUsageMetric{metric}, 100); err != nil {
		t.Fatalf("InsertUsageSamples B: %v", err)
	}
	if err := store.UpsertHourlyRollups(ctx, wsA, []HourlyRollup{{CredentialID: credA.ID, MetricID: "fiveHour", BucketStart: 0, SampleCount: 1}}); err != nil {
		t.Fatalf("UpsertHourlyRollups A: %v", err)
	}
	if err := store.UpsertDailyRollups(ctx, wsA, []DailyRollup{{CredentialID: credA.ID, MetricID: "fiveHour", DayStart: 0}}); err != nil {
		t.Fatalf("UpsertDailyRollups A: %v", err)
	}
	if err := store.UpsertHourlyRollups(ctx, wsA, []HourlyRollup{{CredentialID: credB.ID, MetricID: "fiveHour", BucketStart: 0, SampleCount: 1}}); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross-workspace hourly rollup error = %v, want ErrCredentialNotFound", err)
	}
	if err := store.UpsertDailyRollups(ctx, wsA, []DailyRollup{{CredentialID: credB.ID, MetricID: "fiveHour", DayStart: 0}}); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross-workspace daily rollup error = %v, want ErrCredentialNotFound", err)
	}
	if _, err := store.AppendSyncAudit(ctx, wsA, SyncAuditLog{CredentialID: credA.ID, TriggerType: "scheduled", Status: "ok", CreatedAt: 10}); err != nil {
		t.Fatalf("AppendSyncAudit A: %v", err)
	}
	if _, err := store.AppendSyncAudit(ctx, wsB, SyncAuditLog{CredentialID: credB.ID, TriggerType: "scheduled", Status: "error", CreatedAt: 10}); err != nil {
		t.Fatalf("AppendSyncAudit B: %v", err)
	}
	if _, err := store.AppendSyncAudit(ctx, wsA, SyncAuditLog{CredentialID: credB.ID, TriggerType: "scheduled", Status: "ok", CreatedAt: 10}); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross-workspace audit error = %v, want ErrCredentialNotFound", err)
	}

	// Alert channels, rules, history and dedup.
	if err := store.CreateAlertChannel(ctx, wsA, &AlertChannel{ID: "chan-a", Type: "webhook", Name: "A", EncryptedConfig: []byte("a"), Enabled: true}); err != nil {
		t.Fatalf("CreateAlertChannel A: %v", err)
	}
	if err := store.CreateAlertChannel(ctx, wsB, &AlertChannel{ID: "chan-b", Type: "webhook", Name: "B", EncryptedConfig: []byte("b"), Enabled: true}); err != nil {
		t.Fatalf("CreateAlertChannel B: %v", err)
	}
	if channel, err := store.GetAlertChannel(ctx, wsA, "chan-b"); err != nil || channel != nil {
		t.Fatalf("cross GetAlertChannel = %+v, %v", channel, err)
	}
	if channel, _ := store.GetAlertChannel(ctx, wsB, "chan-b"); channel == nil {
		t.Fatal("B cannot read its own channel")
	}
	if err := store.UpdateAlertChannel(ctx, wsA, &AlertChannel{ID: "chan-b", Type: "webhook", Name: "hacked", EncryptedConfig: []byte("x"), Enabled: false}); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("cross UpdateAlertChannel error = %v, want sql.ErrNoRows", err)
	}
	if err := store.DeleteAlertChannel(ctx, wsA, "chan-b"); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("cross DeleteAlertChannel error = %v, want sql.ErrNoRows", err)
	}
	channelsA, err := store.ListAlertChannels(ctx, wsA)
	if err != nil || len(channelsA) != 1 || channelsA[0].ID != "chan-a" {
		t.Fatalf("ListAlertChannels A = %+v, %v", channelsA, err)
	}

	credAID := credA.ID
	if err := store.CreateAlertRule(ctx, wsA, &AlertRule{ID: "rule-a", CredentialID: &credAID, RuleType: "quota_percent", ThresholdJSON: `{"warning":80,"critical":95}`, CooldownSec: 60, Enabled: true}); err != nil {
		t.Fatalf("CreateAlertRule A: %v", err)
	}
	credBID := credB.ID
	if err := store.CreateAlertRule(ctx, wsB, &AlertRule{ID: "rule-b", CredentialID: &credBID, RuleType: "quota_percent", ThresholdJSON: `{"warning":80,"critical":95}`, CooldownSec: 60, Enabled: true}); err != nil {
		t.Fatalf("CreateAlertRule B: %v", err)
	}
	if rule, err := store.GetAlertRule(ctx, wsA, "rule-b"); err != nil || rule != nil {
		t.Fatalf("cross GetAlertRule = %+v, %v", rule, err)
	}
	if err := store.UpdateAlertRule(ctx, wsA, &AlertRule{ID: "rule-b", RuleType: "quota_percent", ThresholdJSON: `{}`, Enabled: false}); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("cross UpdateAlertRule error = %v, want sql.ErrNoRows", err)
	}
	if err := store.DeleteAlertRule(ctx, wsA, "rule-b"); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("cross DeleteAlertRule error = %v, want sql.ErrNoRows", err)
	}
	if rules, err := store.ListApplicableAlertRules(ctx, wsA, credB.ID); err != nil || len(rules) != 0 {
		t.Fatalf("ListApplicableAlertRules A for credB = %+v, %v", rules, err)
	}
	if rules, err := store.ListApplicableAlertRules(ctx, wsB, credB.ID); err != nil || len(rules) != 1 || rules[0].ID != "rule-b" {
		t.Fatalf("ListApplicableAlertRules B for credB = %+v, %v", rules, err)
	}

	historyA := &AlertHistoryRecord{RuleID: "rule-a", CredentialID: credA.ID, MetricID: "fiveHour", CycleKey: "cycle-a", Severity: "critical", Message: "A alert", DeliveredChannelsJSON: "[]", Status: "sent", FiredAt: 100}
	historyB := &AlertHistoryRecord{RuleID: "rule-b", CredentialID: credB.ID, MetricID: "fiveHour", CycleKey: "cycle-b", Severity: "critical", Message: "B alert", DeliveredChannelsJSON: "[]", Status: "sent", FiredAt: 100}
	idA, err := store.InsertAlertHistory(ctx, wsA, historyA)
	if err != nil {
		t.Fatalf("InsertAlertHistory A: %v", err)
	}
	if _, err := store.InsertAlertHistory(ctx, wsB, historyB); err != nil {
		t.Fatalf("InsertAlertHistory B: %v", err)
	}
	rowsA, err := store.ListAlertHistory(ctx, wsA, 10)
	if err != nil || len(rowsA) != 1 || rowsA[0].ID != idA || rowsA[0].Message != "A alert" {
		t.Fatalf("ListAlertHistory A = %+v, %v", rowsA, err)
	}
	if rows, err := store.ListAlertHistoryForCredential(ctx, wsA, credB.ID, 10); err != nil || len(rows) != 0 {
		t.Fatalf("cross credential history = %+v, %v", rows, err)
	}
	if delivered, err := store.HasDeliveredAlert(ctx, wsA, credB.ID, "fiveHour", "cycle-b", "critical"); err != nil || delivered {
		t.Fatalf("cross HasDeliveredAlert = %v, %v", delivered, err)
	}
	if delivered, err := store.HasAnyDeliveredAlert(ctx, wsA, credB.ID, "fiveHour", "cycle-b"); err != nil || delivered {
		t.Fatalf("cross HasAnyDeliveredAlert = %v, %v", delivered, err)
	}
	if latest, err := store.LatestUnrecoveredCriticalAlert(ctx, wsA, credB.ID, "fiveHour"); err != nil || latest != nil {
		t.Fatalf("cross LatestUnrecoveredCriticalAlert = %+v, %v", latest, err)
	}
	if at, err := store.LatestAlertDeliveryAt(ctx, wsA, credB.ID, "rule-b"); err != nil || at != 0 {
		t.Fatalf("cross LatestAlertDeliveryAt = %d, %v", at, err)
	}
	if at, err := store.LatestCredentialAlertAt(ctx, wsA, credB.ID); err != nil || at != 0 {
		t.Fatalf("cross LatestCredentialAlertAt = %d, %v", at, err)
	}
	if err := store.MarkAlertsRecovered(ctx, wsA, credB.ID, "fiveHour", 999); err != nil {
		t.Fatalf("MarkAlertsRecovered cross: %v", err)
	}
	if latest, err := store.LatestUnrecoveredCriticalAlert(ctx, wsB, credB.ID, "fiveHour"); err != nil || latest == nil {
		t.Fatalf("B's critical alert was recovered by workspace A: %+v, %v", latest, err)
	}
	activeA, err := store.ListActiveUnrecoveredAlerts(ctx, wsA)
	if err != nil || len(activeA) != 1 || activeA[0].CredentialID != credA.ID {
		t.Fatalf("ListActiveUnrecoveredAlerts A = %+v, %v", activeA, err)
	}
	badgeA, err := store.AlertBadgeSummary(ctx, wsA, false, nil, 0)
	if err != nil || badgeA.HistoryCount != 1 || badgeA.ActiveAlerts != 1 {
		t.Fatalf("AlertBadgeSummary A = %+v, %v", badgeA, err)
	}

	// Credentials isolation and mutation guards.
	credentialsA, err := store.ListCredentials(ctx, wsA)
	if err != nil || len(credentialsA) != 1 || credentialsA[0].ID != credA.ID {
		t.Fatalf("ListCredentials A = %+v, %v", credentialsA, err)
	}
	if _, err := store.GetCredential(ctx, wsA, credB.ID); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross GetCredential error = %v", err)
	}
	if err := store.UpdateCredential(ctx, wsA, &credB); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross UpdateCredential error = %v", err)
	}
	if err := store.DeleteCredential(ctx, wsA, credB.ID); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross DeleteCredential error = %v", err)
	}
	if created, err := store.UpsertCredential(ctx, wsA, &credB); !errors.Is(err, ErrProviderConflict) || created {
		t.Fatalf("cross UpsertCredential = %v, %v", created, err)
	}
	if _, err := store.ReorderCredentials(ctx, wsA, []string{credA.ID, credB.ID}, 5); !errors.Is(err, ErrInvalidReorder) {
		t.Fatalf("cross ReorderCredentials error = %v", err)
	}
	if err := store.SetCredentialPaused(ctx, wsA, credB.ID, true, "x", 5); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross SetCredentialPaused error = %v", err)
	}
	if err := store.SetCredentialCooldown(ctx, wsA, credB.ID, 10, 1, 5); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross SetCredentialCooldown error = %v", err)
	}
	if err := store.ClearCredentialCooldown(ctx, wsA, credB.ID, 5); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross ClearCredentialCooldown error = %v", err)
	}

	// Snapshots/samples/audit isolation.
	if snapshot, err := store.GetLatestSnapshot(ctx, wsA, credB.ID); err != nil || snapshot != nil {
		t.Fatalf("cross GetLatestSnapshot = %+v, %v", snapshot, err)
	}
	snapshotsA, err := store.ListLatestSnapshots(ctx, wsA)
	if err != nil || len(snapshotsA) != 1 || snapshotsA[credA.ID].HealthStatus != model.HealthWarning {
		t.Fatalf("ListLatestSnapshots A = %+v, %v", snapshotsA, err)
	}
	if err := store.MarkSnapshotHealth(ctx, wsA, credB.ID, model.HealthStale, "cross"); err != nil {
		t.Fatalf("MarkSnapshotHealth cross: %v", err)
	}
	if snapshot, _ := store.GetLatestSnapshot(ctx, wsB, credB.ID); snapshot == nil || snapshot.HealthStatus != model.HealthCritical {
		t.Fatalf("workspace A mutated B's snapshot: %+v", snapshot)
	}
	if err := store.UpsertLatestSnapshot(ctx, wsA, model.Snapshot{CredentialID: credB.ID, HealthStatus: model.HealthStale, FetchedAt: 99}); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross UpsertLatestSnapshot error = %v", err)
	}
	if err := store.InsertUsageSamples(ctx, wsA, credB.ID, []model.NormalizedUsageMetric{metric}, 101); !errors.Is(err, model.ErrCredentialNotFound) {
		t.Fatalf("cross InsertUsageSamples error = %v", err)
	}
	if samples, err := store.ListRawSamples(ctx, wsA, credB.ID, "fiveHour", 0, 1000); err != nil || len(samples) != 0 {
		t.Fatalf("cross ListRawSamples = %+v, %v", samples, err)
	}
	if allSamples, err := store.ListAllRawSamples(ctx, wsA, 1000); err != nil || len(allSamples) != 1 || allSamples[0].CredentialID != credA.ID {
		t.Fatalf("ListAllRawSamples A = %+v, %v", allSamples, err)
	}
	if sample, err := store.LatestRawSample(ctx, wsA, credB.ID, "fiveHour"); err != nil || sample != nil {
		t.Fatalf("cross LatestRawSample = %+v, %v", sample, err)
	}
	if ids, err := store.ListSampleMetricIDs(ctx, wsA, credB.ID, 0); err != nil || len(ids) != 0 {
		t.Fatalf("cross ListSampleMetricIDs = %+v, %v", ids, err)
	}
	if oldest, ok, err := store.OldestRawSampleAt(ctx, wsA); err != nil || !ok || oldest != 100 {
		t.Fatalf("OldestRawSampleAt A = %d, %v, %v", oldest, ok, err)
	}
	if hours, err := store.ListHourlyRollups(ctx, wsA, credB.ID, "fiveHour", 0, 10); err != nil || len(hours) != 0 {
		t.Fatalf("cross ListHourlyRollups = %+v, %v", hours, err)
	}
	if days, err := store.ListDailyRollups(ctx, wsA, credB.ID, "fiveHour", 0, 10); err != nil || len(days) != 0 {
		t.Fatalf("cross ListDailyRollups = %+v, %v", days, err)
	}
	if watermarks, err := store.DailyRollupWatermarks(ctx, wsA); err != nil || len(watermarks) != 1 {
		t.Fatalf("DailyRollupWatermarks A = %+v, %v", watermarks, err)
	}
	if stat, err := store.UptimeStats(ctx, wsA, credB.ID, 0); err != nil || stat.Attempts != 0 {
		t.Fatalf("cross UptimeStats = %+v, %v", stat, err)
	}
	uptimesA, err := store.ListUptimeStats(ctx, wsA, 0)
	if err != nil || len(uptimesA) != 1 || uptimesA[credA.ID].Attempts != 1 {
		t.Fatalf("ListUptimeStats A = %+v, %v", uptimesA, err)
	}
	auditA, err := store.ListSyncAuditLogs(ctx, wsA, "", 10)
	if err != nil || len(auditA) != 1 || auditA[0].CredentialID != credA.ID {
		t.Fatalf("ListSyncAuditLogs A = %+v, %v", auditA, err)
	}
	if anomalies, err := store.RecentAnomalies(ctx, wsA, credB.ID, 0, 10); err != nil || len(anomalies) != 0 {
		t.Fatalf("cross RecentAnomalies = %+v, %v", anomalies, err)
	}
	if health, err := store.SyncHealthStatsSince(ctx, wsA, 0); err != nil || health.Total != 1 || health.Failed != 0 {
		t.Fatalf("SyncHealthStatsSince A = %+v, %v", health, err)
	}

	// API tokens isolation.
	tokenA := &APIToken{ID: "tok-a", Name: "A", TokenPrefix: "mt_a", TokenHash: "hash-a", Scopes: []string{"read"}, CreatedAt: 1}
	tokenB := &APIToken{ID: "tok-b", Name: "B", TokenPrefix: "mt_b", TokenHash: "hash-b", Scopes: []string{"read"}, Revoked: true, CreatedAt: 2}
	if err := store.CreateAPIToken(ctx, wsA, tokenA); err != nil {
		t.Fatalf("CreateAPIToken A: %v", err)
	}
	if err := store.CreateAPIToken(ctx, wsB, tokenB); err != nil {
		t.Fatalf("CreateAPIToken B: %v", err)
	}
	tokensA, err := store.ListAPITokens(ctx, wsA)
	if err != nil || len(tokensA) != 1 || tokensA[0].ID != "tok-a" || tokensA[0].WorkspaceID != wsA {
		t.Fatalf("ListAPITokens A = %+v, %v", tokensA, err)
	}
	if found, err := store.RevokeAPIToken(ctx, wsA, "tok-b"); err != nil || found {
		t.Fatalf("cross RevokeAPIToken = %v, %v", found, err)
	}
	if deleted, err := store.DeleteRevokedAPIToken(ctx, wsA, "tok-b"); err != nil || deleted {
		t.Fatalf("cross DeleteRevokedAPIToken = %v, %v", deleted, err)
	}
	if deleted, err := store.DeleteAPIToken(ctx, wsA, "tok-b"); err != nil || deleted {
		t.Fatalf("cross DeleteAPIToken = %v, %v", deleted, err)
	}
	if deleted, err := store.DeleteAllRevokedAPITokens(ctx, wsA); err != nil || deleted != 0 {
		t.Fatalf("cross DeleteAllRevokedAPITokens = %d, %v", deleted, err)
	}
	loadedB, err := store.GetAPITokenByHash(ctx, "hash-b")
	if err != nil || loadedB == nil || loadedB.WorkspaceID != wsB {
		t.Fatalf("B token was affected by A: %+v, %v", loadedB, err)
	}

	// Share links isolation.
	shareA := &ShareLink{ID: "share-a", TokenHash: "share-hash-a", Config: ShareConfig{Theme: "default", Mode: "auto", CredentialIDs: []string{credA.ID}}, CreatedAt: 1}
	shareB := &ShareLink{ID: "share-b", TokenHash: "share-hash-b", Config: ShareConfig{Theme: "default", Mode: "auto", CredentialIDs: []string{credB.ID}}, CreatedAt: 2}
	if err := store.CreateShareLink(ctx, wsA, shareA); err != nil {
		t.Fatalf("CreateShareLink A: %v", err)
	}
	if err := store.CreateShareLink(ctx, wsB, shareB); err != nil {
		t.Fatalf("CreateShareLink B: %v", err)
	}
	sharesA, err := store.ListShareLinks(ctx, wsA)
	if err != nil || len(sharesA) != 1 || sharesA[0].ID != "share-a" || sharesA[0].WorkspaceID != wsA {
		t.Fatalf("ListShareLinks A = %+v, %v", sharesA, err)
	}
	if found, err := store.UpdateShareLink(ctx, wsA, "share-b", ShareConfig{Theme: "fjord"}, nil); err != nil || found {
		t.Fatalf("cross UpdateShareLink = %v, %v", found, err)
	}
	if found, err := store.DeleteShareLink(ctx, wsA, "share-b"); err != nil || found {
		t.Fatalf("cross DeleteShareLink = %v, %v", found, err)
	}
	loadedShareB, err := store.GetShareLinkByHash(ctx, "share-hash-b")
	if err != nil || loadedShareB == nil || loadedShareB.WorkspaceID != wsB {
		t.Fatalf("B share link was affected: %+v, %v", loadedShareB, err)
	}

	// DeleteAllCredentials is workspace-scoped (overwrite import safety).
	if err := store.DeleteAllCredentials(ctx, wsA); err != nil {
		t.Fatalf("DeleteAllCredentials A: %v", err)
	}
	if credentials, err := store.ListCredentials(ctx, wsB); err != nil || len(credentials) != 1 || credentials[0].ID != credB.ID {
		t.Fatalf("workspace B credentials after A overwrite delete = %+v, %v", credentials, err)
	}
}

func floatPointerStorage(value float64) *float64 { return &value }
