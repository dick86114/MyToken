package alerts

import (
	"context"
	"encoding/json"
	"net/http"
	"path/filepath"
	"strings"
	"testing"

	"github.com/google/uuid"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/storage"
)

func TestChannelConfigIsEncryptedAndRedacted(t *testing.T) {
	harness := newAlertHarness(t, 0)
	rawURL := "https://hooks.example.com/services/T000/B000/super-secret-token"
	channel, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type: ChannelWebhook,
		Name: "生产 Webhook",
		Config: map[string]any{
			"url":    rawURL,
			"secret": "signing-secret",
		},
	})
	if err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}
	if channel.Config["url"] != "https://hooks.example.com/…" {
		t.Fatalf("url was not redacted: %v", channel.Config["url"])
	}
	if channel.Config["secret"] != "••••••" {
		t.Fatalf("secret was not redacted: %v", channel.Config["secret"])
	}
	if strings.Contains(channel.Target, "super-secret-token") {
		t.Fatalf("target leaked the webhook token: %q", channel.Target)
	}

	records, err := harness.store.ListAlertChannels(context.Background(), testWorkspaceID)
	if err != nil || len(records) != 1 {
		t.Fatalf("ListAlertChannels: %v %+v", err, records)
	}
	if strings.Contains(string(records[0].EncryptedConfig), "super-secret-token") ||
		strings.Contains(string(records[0].EncryptedConfig), "hooks.example.com") {
		t.Fatal("plaintext webhook URL was persisted")
	}
	decrypted, err := harness.engine.decryptConfig(records[0].EncryptedConfig)
	if err != nil {
		t.Fatalf("decryptConfig: %v", err)
	}
	if decrypted["url"] != rawURL {
		t.Fatalf("decrypted url = %v", decrypted["url"])
	}

	view, err := harness.engine.GetChannel(context.Background(), testWorkspaceID, channel.ID)
	if err != nil || view == nil {
		t.Fatalf("GetChannel: %v", err)
	}
	encoded, _ := json.Marshal(view)
	if strings.Contains(string(encoded), "super-secret-token") || strings.Contains(string(encoded), "signing-secret") {
		t.Fatalf("API view leaked a secret: %s", encoded)
	}
}

func TestChannelUpdateMergesWithoutResendingSecrets(t *testing.T) {
	harness := newAlertHarness(t, 0)
	channel, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type: ChannelWebhook,
		Name: "旧名称",
		Config: map[string]any{
			"url":    "https://hooks.example.com/services/abc",
			"secret": "old-secret",
		},
	})
	if err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}
	// Send back exactly what the list endpoint exposed: redacted values plus a
	// name change. Empty and masked values must keep the stored configuration.
	updated, err := harness.engine.UpdateChannel(context.Background(), testWorkspaceID, channel.ID, ChannelInput{
		Name:    "新名称",
		Enabled: boolPointer(false),
		Config: map[string]any{
			"url":    channel.Config["url"],
			"secret": channel.Config["secret"],
		},
	})
	if err != nil {
		t.Fatalf("UpdateChannel: %v", err)
	}
	if updated.Name != "新名称" || updated.Enabled {
		t.Fatalf("updated view = %+v", updated)
	}
	records, _ := harness.store.ListAlertChannels(context.Background(), testWorkspaceID)
	decrypted, err := harness.engine.decryptConfig(records[0].EncryptedConfig)
	if err != nil {
		t.Fatalf("decryptConfig: %v", err)
	}
	if decrypted["url"] != "https://hooks.example.com/services/abc" || decrypted["secret"] != "old-secret" {
		t.Fatalf("update overwrote stored config: %+v", decrypted)
	}
}

func boolPointer(value bool) *bool { return &value }

func TestRuleDefaultsAndValidation(t *testing.T) {
	harness := newAlertHarness(t, 0)
	credential := harness.createCredential(uuid.NewString(), "校验账号")

	rule, err := harness.engine.CreateRule(context.Background(), testWorkspaceID, RuleInput{Type: RuleQuotaPercent})
	if err != nil {
		t.Fatalf("CreateRule: %v", err)
	}
	if rule.Threshold.Warning == nil || *rule.Threshold.Warning != 80 ||
		rule.Threshold.Critical == nil || *rule.Threshold.Critical != 95 {
		t.Fatalf("quota defaults = %+v", rule.Threshold)
	}
	if !rule.QuietHours.Enabled || rule.QuietHours.Start != "23:00" || rule.QuietHours.End != "08:00" || !rule.QuietHours.AllowsCritical() {
		t.Fatalf("quiet defaults = %+v", rule.QuietHours)
	}
	if rule.CooldownSec != 3600 {
		t.Fatalf("cooldown default = %d", rule.CooldownSec)
	}

	invalidCases := []RuleInput{
		{Type: "nope"},
		{Type: RuleQuotaPercent, Threshold: &Threshold{Warning: floatPointer(96), Critical: floatPointer(90)}},
		{Type: RuleQuotaPercent, Threshold: &Threshold{Warning: floatPointer(-1), Critical: floatPointer(90)}},
		{Type: RuleBalanceBelow, Threshold: &Threshold{Currency: "RMBX"}},
		{Type: RuleResetWarning, Threshold: &Threshold{MinutesBefore: intPointer(0)}},
		{Type: RulePlanExpiry, Threshold: &Threshold{WarningDays: intPointer(1), CriticalHours: intPointer(48)}},
		{Type: RuleRateLimitStreak, Threshold: &Threshold{Streak: intPointer(0)}},
		{Type: RuleQuotaPercent, QuietHours: &QuietHours{Enabled: true, Start: "25:00", End: "08:00"}},
		{Type: RuleAuthFailed, CredentialID: stringPointer("missing-credential")},
	}
	for index, input := range invalidCases {
		if _, err := harness.engine.CreateRule(context.Background(), testWorkspaceID, input); err == nil || !IsValidationError(err) {
			t.Fatalf("case %d error = %v, want validation error", index, err)
		}
	}

	scoped, err := harness.engine.CreateRule(context.Background(), testWorkspaceID, RuleInput{
		Type:         RuleBalanceBelow,
		CredentialID: &credential.ID,
	})
	if err != nil {
		t.Fatalf("scoped CreateRule: %v", err)
	}
	if scoped.CredentialName != credential.Name {
		t.Fatalf("credential name = %q", scoped.CredentialName)
	}
	if scoped.Threshold.ETADays == nil || *scoped.Threshold.ETADays != 3 {
		t.Fatalf("balance eta default = %+v", scoped.Threshold)
	}
}

func stringPointer(value string) *string { return &value }

func TestChannelValidation(t *testing.T) {
	harness := newAlertHarness(t, 0)
	cases := []ChannelInput{
		{Type: "pushplus", Name: "x", Config: map[string]any{}},
		{Type: ChannelWebhook, Name: "x", Config: map[string]any{}},
		{Type: ChannelWebhook, Name: "x", Config: map[string]any{"url": "ftp://example.com"}},
		{Type: ChannelWebhook, Name: "x", Config: map[string]any{"url": "http://169.254.169.254/latest/meta-data"}},
		{Type: ChannelTelegram, Name: "x", Config: map[string]any{"botToken": "token"}},
		{Type: ChannelSMTP, Name: "x", Config: map[string]any{"host": "smtp.example.com", "from": "a@example.com", "to": "not-an-email"}},
		{Type: ChannelBark, Name: "x", Config: map[string]any{"url": "https://api.day.app/key", "level": "loud"}},
		{Type: ChannelWebhook, Name: "", Config: map[string]any{"url": "https://example.com"}},
	}
	for index, input := range cases {
		if _, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, input); err == nil || !IsValidationError(err) {
			t.Fatalf("case %d error = %v, want validation error", index, err)
		}
	}
}

func TestTestChannelDeliversAndReportsFailure(t *testing.T) {
	harness := newAlertHarness(t, 0)
	channel := harness.createWebhookChannel()
	if err := harness.engine.TestChannel(context.Background(), testWorkspaceID, channel.ID); err != nil {
		t.Fatalf("TestChannel: %v", err)
	}
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("test delivery count = %d", deliveries)
	}
	if !strings.Contains(harness.lastBody(), "MyToken 测试通知") {
		t.Fatalf("test body = %s", harness.lastBody())
	}

	failing := newCaptureServer(t, http.StatusInternalServerError, "")
	failingChannel, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type:   ChannelWebhook,
		Name:   "失败渠道",
		Config: map[string]any{"url": failing.server.URL},
	})
	if err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}
	err = harness.engine.TestChannel(context.Background(), testWorkspaceID, failingChannel.ID)
	if err == nil || !strings.Contains(err.Error(), "HTTP 500") {
		t.Fatalf("TestChannel error = %v", err)
	}
	if err := harness.engine.TestChannel(context.Background(), testWorkspaceID, "missing"); err != ErrNotFound {
		t.Fatalf("missing channel error = %v", err)
	}
}

func TestRuleUpdateReplacesFields(t *testing.T) {
	harness := newAlertHarness(t, 0)
	rule, err := harness.engine.CreateRule(context.Background(), testWorkspaceID, RuleInput{Type: RuleQuotaPercent})
	if err != nil {
		t.Fatalf("CreateRule: %v", err)
	}
	disabled := false
	updated, err := harness.engine.UpdateRule(context.Background(), testWorkspaceID, rule.ID, RuleInput{
		Type:        RulePlanExpiry,
		Threshold:   &Threshold{WarningDays: intPointer(7), CriticalHours: intPointer(12)},
		CooldownSec: intPointer(120),
		Enabled:     &disabled,
		QuietHours:  &QuietHours{Enabled: false, Start: "22:00", End: "07:00"},
	})
	if err != nil {
		t.Fatalf("UpdateRule: %v", err)
	}
	if updated.Type != RulePlanExpiry || updated.CooldownSec != 120 || updated.Enabled {
		t.Fatalf("updated rule = %+v", updated)
	}
	if updated.Threshold.WarningDays == nil || *updated.Threshold.WarningDays != 7 {
		t.Fatalf("threshold = %+v", updated.Threshold)
	}
	if updated.QuietHours.Enabled {
		t.Fatalf("quiet hours = %+v", updated.QuietHours)
	}
	if err := harness.engine.DeleteRule(context.Background(), testWorkspaceID, rule.ID); err != nil {
		t.Fatalf("DeleteRule: %v", err)
	}
	if err := harness.engine.DeleteRule(context.Background(), testWorkspaceID, rule.ID); err != ErrNotFound {
		t.Fatalf("second delete = %v", err)
	}
}

func TestChannelUpdatePreservesNestedHeadersRedactedValues(t *testing.T) {
	harness := newAlertHarness(t, 0)
	created, err := harness.engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
		Type: ChannelWebhook,
		Name: "Headers Hook",
		Config: map[string]any{
			"url":    "https://hooks.example.com/notify",
			"secret": "hook-secret",
			"headers": map[string]any{
				"Authorization": "Bearer real-token-999",
				"X-Env":         "staging",
			},
		},
	})
	if err != nil {
		t.Fatalf("CreateChannel: %v", err)
	}

	// Browser submits back redacted "••••••" for Authorization alongside an updated header.
	_, err = harness.engine.UpdateChannel(context.Background(), testWorkspaceID, created.ID, ChannelInput{
		Config: map[string]any{
			"headers": map[string]any{
				"Authorization": created.Config["headers"].(map[string]string)["Authorization"],
				"X-Env":         "production",
				"X-New":         "added",
			},
		},
	})
	if err != nil {
		t.Fatalf("UpdateChannel: %v", err)
	}

	records, _ := harness.store.ListAlertChannels(context.Background(), testWorkspaceID)
	decrypted, err := harness.engine.decryptConfig(records[0].EncryptedConfig)
	if err != nil {
		t.Fatalf("decryptConfig: %v", err)
	}
	headers, _ := normalizeHeaders(decrypted["headers"])
	if headers["Authorization"] != "Bearer real-token-999" {
		t.Fatalf("nested redacted header overwritten: %+v", headers)
	}
	if headers["X-Env"] != "production" || headers["X-New"] != "added" {
		t.Fatalf("updated/added headers missing: %+v", headers)
	}
}

func TestStrictSSRFBlocksLoopbackWebhookWhenAllowPrivateFalse(t *testing.T) {
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "ssrf.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	key := []byte("0123456789abcdef0123456789abcdef")
	cipher, _ := mtcrypto.NewCipherWithInfo(key, mtcrypto.AlertConfigKeyInfo)
	engine, err := New(Options{Store: store, Cipher: cipher, AllowPrivate: false})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	for _, target := range []string{
		"http://127.0.0.1:8080/hook",
		"http://10.0.0.1/hook",
		"http://169.254.169.254/latest/meta-data",
		"http://100.100.100.200/latest/meta-data",
	} {
		if _, err := engine.CreateChannel(context.Background(), testWorkspaceID, ChannelInput{
			Type:   ChannelWebhook,
			Name:   "ssrf",
			Config: map[string]any{"url": target},
		}); err == nil {
			t.Fatalf("expected strict SSRF rejection for %s", target)
		}
	}
}
