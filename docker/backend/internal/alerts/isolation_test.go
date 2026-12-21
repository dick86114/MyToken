package alerts

import (
	"context"
	"errors"
	"testing"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
)

func TestAlertsAreIsolatedAcrossWorkspaces(t *testing.T) {
	ctx := context.Background()
	harness := newAlertHarness(t, 0)
	const wsA = testWorkspaceID
	const wsB = "ws-alerts-b"

	credentialA := harness.createCredential("cred-alert-a", "GLM A")
	credentialCipher, err := mtcrypto.NewCipher([]byte("0123456789abcdef0123456789abcdef"))
	if err != nil {
		t.Fatalf("NewCipher: %v", err)
	}
	secretB, err := credentialCipher.EncryptString("secret-b")
	if err != nil {
		t.Fatalf("encrypt: %v", err)
	}
	credentialB := model.Credential{
		ID:                 "cred-alert-b",
		WorkspaceID:        wsB,
		Name:               "DeepSeek B",
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    secretB,
		SecretMasked:       "sk-****bbbb",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          harness.clock.Now().Unix(),
		UpdatedAt:          harness.clock.Now().Unix(),
	}
	if err := harness.store.CreateCredential(ctx, wsB, &credentialB); err != nil {
		t.Fatalf("create B credential: %v", err)
	}

	channelA := harness.createWebhookChannel()
	channelB, err := harness.engine.CreateChannel(ctx, wsB, ChannelInput{
		Type:   ChannelWebhook,
		Name:   "Webhook B",
		Config: map[string]any{"url": harness.receiver.URL + "/b"},
	})
	if err != nil {
		t.Fatalf("CreateChannel B: %v", err)
	}
	ruleA := harness.createRule(quotaRule())
	ruleB, err := harness.engine.CreateRule(ctx, wsB, quotaRule())
	if err != nil {
		t.Fatalf("CreateRule B: %v", err)
	}

	// A rule cannot reference another workspace's credential.
	if _, err := harness.engine.CreateRule(ctx, wsA, RuleInput{Type: RuleQuotaPercent, CredentialID: &credentialB.ID}); !IsValidationError(err) {
		t.Fatalf("cross-workspace rule credential error = %v, want validation error", err)
	}

	// Service-level CRUD never crosses workspaces.
	if channel, err := harness.engine.GetChannel(ctx, wsA, channelB.ID); !errors.Is(err, ErrNotFound) || channel != nil {
		t.Fatalf("cross GetChannel = %+v, %v", channel, err)
	}
	if channel, err := harness.engine.UpdateChannel(ctx, wsA, channelB.ID, ChannelInput{Type: ChannelWebhook, Name: "Stolen", Config: map[string]any{"url": harness.receiver.URL}}); !errors.Is(err, ErrNotFound) || channel != nil {
		t.Fatalf("cross UpdateChannel = %+v, %v", channel, err)
	}
	if err := harness.engine.TestChannel(ctx, wsA, channelB.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross TestChannel error = %v", err)
	}
	if err := harness.engine.DeleteChannel(ctx, wsA, channelB.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross DeleteChannel error = %v", err)
	}
	if err := harness.engine.DeleteRule(ctx, wsA, ruleB.ID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross DeleteRule error = %v", err)
	}
	if _, err := harness.engine.UpdateRule(ctx, wsA, ruleB.ID, quotaRule()); !errors.Is(err, ErrNotFound) {
		t.Fatalf("cross UpdateRule error = %v", err)
	}
	channelsA, err := harness.engine.ListChannels(ctx, wsA)
	if err != nil || len(channelsA) != 1 || channelsA[0].ID != channelA.ID {
		t.Fatalf("ListChannels A = %+v, %v", channelsA, err)
	}
	channelsB, err := harness.engine.ListChannels(ctx, wsB)
	if err != nil || len(channelsB) != 1 || channelsB[0].ID != channelB.ID {
		t.Fatalf("ListChannels B = %+v, %v", channelsB, err)
	}
	rulesA, err := harness.engine.ListRules(ctx, wsA)
	if err != nil || len(rulesA) != 1 || rulesA[0].ID != ruleA.ID {
		t.Fatalf("ListRules A = %+v, %v", rulesA, err)
	}
	rulesB, err := harness.engine.ListRules(ctx, wsB)
	if err != nil || len(rulesB) != 1 || rulesB[0].ID != ruleB.ID {
		t.Fatalf("ListRules B = %+v, %v", rulesB, err)
	}

	resetAt := harness.clock.Now().Add(2 * time.Hour).Unix()
	harness.engine.SnapshotEvaluated(ctx, credentialA, quotaSnapshot(credentialA.ID, map[string]float64{"fiveHour": 98}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 1 {
		t.Fatalf("deliveries after A critical = %d, want 1", deliveries)
	}
	historyA, err := harness.store.ListAlertHistory(ctx, wsA, 10)
	if err != nil || len(historyA) != 1 || historyA[0].CredentialID != credentialA.ID {
		t.Fatalf("history A = %+v, %v", historyA, err)
	}
	historyB, err := harness.store.ListAlertHistory(ctx, wsB, 10)
	if err != nil || len(historyB) != 0 {
		t.Fatalf("history B after A alert = %+v, %v", historyB, err)
	}

	harness.engine.SnapshotEvaluated(ctx, credentialB, quotaSnapshot(credentialB.ID, map[string]float64{"fiveHour": 97}, resetAt))
	if deliveries := harness.deliveryCount(); deliveries != 2 {
		t.Fatalf("deliveries after B critical = %d, want 2", deliveries)
	}
	historyB, err = harness.store.ListAlertHistory(ctx, wsB, 10)
	if err != nil || len(historyB) != 1 || historyB[0].CredentialID != credentialB.ID {
		t.Fatalf("history B after B alert = %+v, %v", historyB, err)
	}
	historyA, err = harness.store.ListAlertHistory(ctx, wsA, 10)
	if err != nil || len(historyA) != 1 || historyA[0].CredentialID != credentialA.ID {
		t.Fatalf("history A changed after B alert = %+v, %v", historyA, err)
	}
	entriesB, err := harness.engine.History(ctx, wsB, 10)
	if err != nil || len(entriesB) != 1 || entriesB[0].CredentialID != credentialB.ID {
		t.Fatalf("engine History B = %+v, %v", entriesB, err)
	}
	entriesA, err := harness.engine.History(ctx, wsA, 10)
	if err != nil || len(entriesA) != 1 || entriesA[0].CredentialID != credentialA.ID {
		t.Fatalf("engine History A = %+v, %v", entriesA, err)
	}

	// Recovery is workspace-scoped: recovering B from workspace A is a no-op.
	if err := harness.store.MarkAlertsRecovered(ctx, wsA, credentialB.ID, "fiveHour", resetAt); err != nil {
		t.Fatalf("cross MarkAlertsRecovered: %v", err)
	}
	if activeB, err := harness.store.ListActiveUnrecoveredAlerts(ctx, wsB); err != nil || len(activeB) != 1 {
		t.Fatalf("workspace B active alerts after A recovery = %+v, %v", activeB, err)
	}
}
