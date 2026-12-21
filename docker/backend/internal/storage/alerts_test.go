package storage

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"testing"
)

func TestAlertChannelCRUD(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	channel := AlertChannel{
		ID:              "channel-1",
		Type:            "webhook",
		Name:            "Ops",
		EncryptedConfig: []byte{1, 2, 3, 4},
		Enabled:         true,
		CreatedAt:       100,
		UpdatedAt:       100,
	}
	if err := store.CreateAlertChannel(ctx, testWorkspaceID, &channel); err != nil {
		t.Fatalf("CreateAlertChannel: %v", err)
	}
	loaded, err := store.GetAlertChannel(ctx, testWorkspaceID, "channel-1")
	if err != nil || loaded == nil {
		t.Fatalf("GetAlertChannel: %v %+v", err, loaded)
	}
	if loaded.Name != "Ops" || loaded.Type != "webhook" || !loaded.Enabled {
		t.Fatalf("loaded = %+v", loaded)
	}
	if string(loaded.EncryptedConfig) != string([]byte{1, 2, 3, 4}) {
		t.Fatalf("encrypted config = %v", loaded.EncryptedConfig)
	}

	channel.Name = "Ops 2"
	channel.Enabled = false
	channel.EncryptedConfig = []byte{9}
	channel.UpdatedAt = 200
	if err := store.UpdateAlertChannel(ctx, testWorkspaceID, &channel); err != nil {
		t.Fatalf("UpdateAlertChannel: %v", err)
	}
	loaded, _ = store.GetAlertChannel(ctx, testWorkspaceID, "channel-1")
	if loaded.Name != "Ops 2" || loaded.Enabled || string(loaded.EncryptedConfig) != string([]byte{9}) {
		t.Fatalf("updated = %+v", loaded)
	}

	list, err := store.ListAlertChannels(ctx, testWorkspaceID)
	if err != nil || len(list) != 1 {
		t.Fatalf("ListAlertChannels: %v %+v", err, list)
	}
	if err := store.DeleteAlertChannel(ctx, testWorkspaceID, "channel-1"); err != nil {
		t.Fatalf("DeleteAlertChannel: %v", err)
	}
	if loaded, _ := store.GetAlertChannel(ctx, testWorkspaceID, "channel-1"); loaded != nil {
		t.Fatalf("channel still exists: %+v", loaded)
	}
	if err := store.DeleteAlertChannel(ctx, testWorkspaceID, "channel-1"); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("delete missing error = %v", err)
	}
}

func TestAlertRuleCRUDAndApplicability(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)
	quiet := `{"enabled":true,"start":"23:00","end":"08:00","allowCritical":true}`

	global := AlertRule{
		ID:             "rule-global",
		RuleType:       "quota_percent",
		ThresholdJSON:  `{"warning":80,"critical":95}`,
		CooldownSec:    3600,
		QuietHoursJSON: &quiet,
		Enabled:        true,
	}
	credentialID := "cred-a"
	specific := AlertRule{
		ID:            "rule-specific",
		CredentialID:  &credentialID,
		RuleType:      "balance_below",
		ThresholdJSON: `{"minBalance":10,"currency":"CNY"}`,
		CooldownSec:   60,
		Enabled:       false,
	}
	otherCredentialID := "cred-b"
	other := AlertRule{
		ID:            "rule-other",
		CredentialID:  &otherCredentialID,
		RuleType:      "plan_expiry",
		ThresholdJSON: `{"warningDays":3,"criticalHours":24}`,
		CooldownSec:   3600,
		Enabled:       true,
	}
	for _, rule := range []*AlertRule{&global, &specific, &other} {
		if err := store.CreateAlertRule(ctx, testWorkspaceID, rule); err != nil {
			t.Fatalf("CreateAlertRule(%s): %v", rule.ID, err)
		}
	}

	loaded, err := store.GetAlertRule(ctx, testWorkspaceID, "rule-global")
	if err != nil || loaded == nil {
		t.Fatalf("GetAlertRule: %v %+v", err, loaded)
	}
	if loaded.CredentialID != nil || loaded.QuietHoursJSON == nil {
		t.Fatalf("global rule = %+v", loaded)
	}
	specificLoaded, _ := store.GetAlertRule(ctx, testWorkspaceID, "rule-specific")
	if specificLoaded.CredentialID == nil || *specificLoaded.CredentialID != "cred-a" {
		t.Fatalf("specific rule = %+v", specificLoaded)
	}

	applicable, err := store.ListApplicableAlertRules(ctx, testWorkspaceID, "cred-a")
	if err != nil {
		t.Fatalf("ListApplicableAlertRules: %v", err)
	}
	ids := map[string]bool{}
	for _, rule := range applicable {
		ids[rule.ID] = true
	}
	if !ids["rule-global"] {
		t.Fatalf("global rule missing: %+v", applicable)
	}
	if ids["rule-specific"] || ids["rule-other"] {
		t.Fatalf("inapplicable rules returned: %+v", applicable)
	}

	global.Enabled = false
	if err := store.UpdateAlertRule(ctx, testWorkspaceID, &global); err != nil {
		t.Fatalf("UpdateAlertRule: %v", err)
	}
	applicable, _ = store.ListApplicableAlertRules(ctx, testWorkspaceID, "cred-a")
	for _, rule := range applicable {
		if rule.ID == "rule-global" {
			t.Fatalf("disabled global rule returned")
		}
	}
	if err := store.DeleteAlertRule(ctx, testWorkspaceID, "rule-other"); err != nil {
		t.Fatalf("DeleteAlertRule: %v", err)
	}
	if err := store.DeleteAlertRule(ctx, testWorkspaceID, "rule-other"); !errors.Is(err, sql.ErrNoRows) {
		t.Fatalf("delete missing rule error = %v", err)
	}
}

func TestAlertHistoryRetentionAndDedupQueries(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	for index := 0; index < AlertHistoryRetention+5; index++ {
		record := AlertHistoryRecord{
			RuleID:                "rule-1",
			CredentialID:          "cred-1",
			MetricID:              fmt.Sprintf("metric-%d", index),
			CycleKey:              "cycle-1",
			Severity:              "warning",
			Message:               "message",
			DeliveredChannelsJSON: `[{"type":"webhook","status":"sent"}]`,
			Status:                "sent",
			FiredAt:               int64(1000 + index),
		}
		if _, err := store.InsertAlertHistory(ctx, testWorkspaceID, &record); err != nil {
			t.Fatalf("InsertAlertHistory(%d): %v", index, err)
		}
	}
	history, err := store.ListAlertHistory(ctx, testWorkspaceID, 500)
	if err != nil {
		t.Fatalf("ListAlertHistory: %v", err)
	}
	if len(history) != AlertHistoryRetention {
		t.Fatalf("history length = %d, want %d", len(history), AlertHistoryRetention)
	}
	if history[0].FiredAt != int64(1000+AlertHistoryRetention+4) {
		t.Fatalf("newest record = %+v", history[0])
	}
	if history[len(history)-1].FiredAt != 1005 {
		t.Fatalf("oldest retained record = %+v", history[len(history)-1])
	}

	critical := AlertHistoryRecord{
		RuleID:                "rule-1",
		CredentialID:          "cred-1",
		MetricID:              "fiveHour",
		CycleKey:              "cycle-2",
		Severity:              "critical",
		Message:               "critical",
		DeliveredChannelsJSON: `[]`,
		Status:                "sent",
		FiredAt:               2000,
	}
	if _, err := store.InsertAlertHistory(ctx, testWorkspaceID, &critical); err != nil {
		t.Fatalf("InsertAlertHistory critical: %v", err)
	}
	delivered, err := store.HasDeliveredAlert(ctx, testWorkspaceID, "cred-1", "fiveHour", "cycle-2", "critical")
	if err != nil || !delivered {
		t.Fatalf("HasDeliveredAlert = %v, %v", delivered, err)
	}
	anyDelivered, err := store.HasAnyDeliveredAlert(ctx, testWorkspaceID, "cred-1", "fiveHour", "cycle-2")
	if err != nil || !anyDelivered {
		t.Fatalf("HasAnyDeliveredAlert = %v, %v", anyDelivered, err)
	}
	missing, _ := store.HasDeliveredAlert(ctx, testWorkspaceID, "cred-1", "fiveHour", "cycle-2", "warning")
	if missing {
		t.Fatal("warning reported as delivered")
	}
	latestRule, err := store.LatestAlertDeliveryAt(ctx, testWorkspaceID, "cred-1", "rule-1")
	if err != nil || latestRule != 2000 {
		t.Fatalf("LatestAlertDeliveryAt = %d, %v", latestRule, err)
	}
	latestCredential, err := store.LatestCredentialAlertAt(ctx, testWorkspaceID, "cred-1")
	if err != nil || latestCredential != 2000 {
		t.Fatalf("LatestCredentialAlertAt = %d, %v", latestCredential, err)
	}
}

func TestSuppressedMergesAndNeverEvictsDedup(t *testing.T) {
	ctx := context.Background()
	store := newTestStore(t)

	// Record one critical sent alert for target cycle.
	if _, err := store.InsertAlertHistory(ctx, testWorkspaceID, &AlertHistoryRecord{
		RuleID:                "rule-1",
		CredentialID:          "cred-target",
		MetricID:              "fiveHour",
		CycleKey:              "cycle-quiet",
		Severity:              "critical",
		Message:               "97%",
		DeliveredChannelsJSON: `[{"type":"webhook","status":"sent"}]`,
		Status:                "sent",
		FiredAt:               1000,
	}); err != nil {
		t.Fatalf("InsertAlertHistory sent: %v", err)
	}

	// Simulate 10 repeated suppressed evaluations for the same cycle: merges in place.
	for i := 0; i < 10; i++ {
		if _, err := store.InsertAlertHistory(ctx, testWorkspaceID, &AlertHistoryRecord{
			RuleID:                "rule-1",
			CredentialID:          "cred-target",
			MetricID:              "fiveHour",
			CycleKey:              "cycle-quiet",
			Severity:              "warning",
			Message:               "85%",
			DeliveredChannelsJSON: `[{"type":"policy","status":"suppressed","error":"quiet_hours"}]`,
			Status:                "suppressed",
			FiredAt:               int64(2000 + i),
		}); err != nil {
			t.Fatalf("InsertAlertHistory suppressed #%d: %v", i, err)
		}
	}

	history, err := store.ListAlertHistory(ctx, testWorkspaceID, 200)
	if err != nil {
		t.Fatalf("ListAlertHistory: %v", err)
	}
	if len(history) != 2 {
		t.Fatalf("expected suppressed updates to merge in place (len=2), got %d", len(history))
	}

	// Even if >200 distinct cycles generate suppressed rows OR 205 other sent rows arrive,
	// alert_dedup retains sent state independently.
	for i := 0; i < AlertHistoryRetention+10; i++ {
		if _, err := store.InsertAlertHistory(ctx, testWorkspaceID, &AlertHistoryRecord{
			RuleID:                "rule-other",
			CredentialID:          "cred-noise",
			MetricID:              fmt.Sprintf("m-%d", i),
			CycleKey:              fmt.Sprintf("c-%d", i),
			Severity:              "warning",
			Message:               "suppressed",
			DeliveredChannelsJSON: `[]`,
			Status:                "suppressed",
			FiredAt:               int64(3000 + i),
		}); err != nil {
			t.Fatalf("noise suppressed %d: %v", i, err)
		}
	}
	history, err = store.ListAlertHistory(ctx, testWorkspaceID, 500)
	if err != nil {
		t.Fatalf("ListAlertHistory after noise: %v", err)
	}
	foundOriginalSent := false
	for _, row := range history {
		if row.CredentialID == "cred-target" && row.Status == "sent" {
			foundOriginalSent = true
			break
		}
	}
	if !foundOriginalSent {
		t.Fatal("suppressed flood evicted the sent alert from alert_history")
	}

	delivered, err := store.HasDeliveredAlert(ctx, testWorkspaceID, "cred-target", "fiveHour", "cycle-quiet", "critical")
	if err != nil || !delivered {
		t.Fatalf("HasDeliveredAlert lost after flood: %v, %v", delivered, err)
	}

	// Cross-cycle unrecovered lookup + recovery marking.
	active, err := store.LatestUnrecoveredCriticalAlert(ctx, testWorkspaceID, "cred-target", "fiveHour")
	if err != nil || active == nil || active.CycleKey != "cycle-quiet" {
		t.Fatalf("LatestUnrecoveredCriticalAlert = %+v, %v", active, err)
	}
	allActive, err := store.ListActiveUnrecoveredAlerts(ctx, testWorkspaceID)
	if err != nil || len(allActive) != 1 {
		t.Fatalf("ListActiveUnrecoveredAlerts = %+v, %v", allActive, err)
	}
	if err := store.MarkAlertsRecovered(ctx, testWorkspaceID, "cred-target", "fiveHour", 9999); err != nil {
		t.Fatalf("MarkAlertsRecovered: %v", err)
	}
	active, err = store.LatestUnrecoveredCriticalAlert(ctx, testWorkspaceID, "cred-target", "fiveHour")
	if err != nil || active != nil {
		t.Fatalf("expected nil after recovery, got %+v, %v", active, err)
	}
}
