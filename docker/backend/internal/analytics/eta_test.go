package analytics

import (
	"context"
	"path/filepath"
	"testing"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

const testWorkspaceID = "ws-analytics-test"

func newTestService(t *testing.T, now time.Time) (*Service, *storage.Store) {
	t.Helper()
	store, err := storage.Open(context.Background(), filepath.Join(t.TempDir(), "analytics-test.db"))
	if err != nil {
		t.Fatalf("storage.Open: %v", err)
	}
	t.Cleanup(func() { _ = store.Close() })
	service, err := New(Options{
		Store:    store,
		Location: time.UTC,
		Now:      func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}
	return service, store
}

func createTestCredential(t *testing.T, store *storage.Store, id string) model.Credential {
	t.Helper()
	credential := model.Credential{
		ID:                 id,
		Name:               "Test " + id,
		ProviderID:         "deepseek",
		CredentialKind:     "apiKey",
		EncryptedSecret:    []byte("ciphertext"),
		SecretMasked:       "sk-****test",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          1,
		UpdatedAt:          1,
	}
	if err := store.CreateCredential(context.Background(), testWorkspaceID, &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	return credential
}

func balanceMetric(amount float64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:           "balance",
		Label:        "余额",
		Semantic:     model.SemanticBalance,
		BalanceValue: &amount,
		Currency:     "CNY",
	}
}

func insertBalanceSample(t *testing.T, store *storage.Store, credentialID string, at int64, amount float64) {
	t.Helper()
	if err := store.InsertUsageSamples(context.Background(), testWorkspaceID, credentialID, []model.NormalizedUsageMetric{balanceMetric(amount)}, at); err != nil {
		t.Fatalf("InsertUsageSamples: %v", err)
	}
}

// buildSevenDayBalanceSeries builds exact per-day consumption: 8/day for the
// first four days and 12/day for the latest three, with a +100 recharge at the
// start of day four (index 4). Every day is sampled at local midnight, midday
// and 23:00 so the step attribution stays inside its own day.
func buildSevenDayBalanceSeries(t *testing.T, store *storage.Store, credentialID string, startDay time.Time) (finalBalance float64) {
	t.Helper()
	balance := 200.0
	daily := []float64{8, 8, 8, 8, 12, 12, 12}
	insertBalanceSample(t, store, credentialID, startDay.Unix(), balance)
	for day := 0; day < 7; day++ {
		dayStart := startDay.AddDate(0, 0, day)
		if day == 4 {
			balance += 100 // recharge step at the day boundary
			insertBalanceSample(t, store, credentialID, dayStart.Unix(), balance)
		}
		balance -= daily[day]
		insertBalanceSample(t, store, credentialID, dayStart.Add(12*time.Hour).Unix(), balance)
		if day < 6 {
			insertBalanceSample(t, store, credentialID, dayStart.Add(23*time.Hour).Unix(), balance)
		}
	}
	return balance
}

func TestIsRechargeStep(t *testing.T) {
	cases := []struct {
		previous float64
		delta    float64
		want     bool
	}{
		{100, 4.9, false},
		{100, 5.1, true}, // 5% of 100 exceeds the 1.0 floor
		{10, 1.2, true},  // 1.0 floor exceeds 5% of 10
		{10, 0.9, false},
		{100, -20, false}, // consumption is never a recharge
	}
	for _, test := range cases {
		if got := IsRechargeStep(test.previous, test.delta); got != test.want {
			t.Fatalf("IsRechargeStep(%v, %v) = %v, want %v", test.previous, test.delta, got, test.want)
		}
	}
}

func TestBalanceETARechargeStepIsNotConsumption(t *testing.T) {
	now := time.Date(2026, 12, 1, 18, 0, 0, 0, time.UTC)
	service, store := newTestService(t, now)
	credential := createTestCredential(t, store, "etA-test")
	startDay := time.Date(2026, 11, 25, 0, 0, 0, 0, time.UTC)
	finalBalance := buildSevenDayBalanceSeries(t, store, credential.ID, startDay)

	eta, err := service.BalanceETA(context.Background(), testWorkspaceID, credential.ID, "balance", "CNY", &finalBalance, now)
	if err != nil {
		t.Fatalf("BalanceETA: %v", err)
	}
	const wantBurn = 0.65*12 + 0.35*8 // 10.6
	if diff := abs(eta.DailyBurn - wantBurn); diff/wantBurn > 0.05 {
		t.Fatalf("dailyBurn = %v, want %v (error %.2f%% > 5%%)", eta.DailyBurn, wantBurn, diff/wantBurn*100)
	}
	if eta.RechargeDelta7d != 100 {
		t.Fatalf("rechargeDelta7d = %v, want 100", eta.RechargeDelta7d)
	}
	const wantConsumed = 8*4 + 12*3
	if diff := abs(eta.Consumed7d - wantConsumed); diff > 0.001 {
		t.Fatalf("consumed7d = %v, want %v", eta.Consumed7d, wantConsumed)
	}
	if eta.EstimatedRemainingDays == nil {
		t.Fatalf("estimatedRemainingDays is nil")
	}
	wantDays := int(finalBalance / wantBurn)
	if *eta.EstimatedRemainingDays != wantDays {
		t.Fatalf("estimatedRemainingDays = %d, want %d (balance %v)", *eta.EstimatedRemainingDays, wantDays, finalBalance)
	}
	if eta.CurrentBalance == nil || *eta.CurrentBalance != finalBalance {
		t.Fatalf("currentBalance = %v, want %v", eta.CurrentBalance, finalBalance)
	}
}

func TestBalanceETANoData(t *testing.T) {
	now := time.Date(2026, 12, 1, 18, 0, 0, 0, time.UTC)
	service, store := newTestService(t, now)
	credential := createTestCredential(t, store, "etA-empty")
	current := 50.0
	eta, err := service.BalanceETA(context.Background(), testWorkspaceID, credential.ID, "balance", "CNY", &current, now)
	if err != nil {
		t.Fatalf("BalanceETA: %v", err)
	}
	if eta.DailyBurn != 0 || eta.EstimatedRemainingDays != nil {
		t.Fatalf("empty series should not forecast: %+v", eta)
	}
	if eta.CurrentBalance == nil || *eta.CurrentBalance != current {
		t.Fatalf("currentBalance = %v, want %v", eta.CurrentBalance, current)
	}
}

func TestBalanceETAAllRechargeHasNoETA(t *testing.T) {
	now := time.Date(2026, 12, 1, 18, 0, 0, 0, time.UTC)
	service, store := newTestService(t, now)
	credential := createTestCredential(t, store, "etA-recharge")
	startDay := time.Date(2026, 11, 25, 0, 0, 0, 0, time.UTC)
	balances := []float64{100, 150, 200, 250, 300, 350, 400}
	for index, balance := range balances {
		insertBalanceSample(t, store, credential.ID, startDay.AddDate(0, 0, index).Add(12*time.Hour).Unix(), balance)
	}
	final := balances[len(balances)-1]
	eta, err := service.BalanceETA(context.Background(), testWorkspaceID, credential.ID, "balance", "CNY", &final, now)
	if err != nil {
		t.Fatalf("BalanceETA: %v", err)
	}
	if eta.DailyBurn != 0 {
		t.Fatalf("dailyBurn = %v, want 0 (all recharges)", eta.DailyBurn)
	}
	if eta.EstimatedRemainingDays != nil {
		t.Fatalf("estimatedRemainingDays = %v, want nil", eta.EstimatedRemainingDays)
	}
	if eta.RechargeDelta7d == 0 {
		t.Fatalf("rechargeDelta7d = 0, want positive")
	}
}

func abs(value float64) float64 {
	if value < 0 {
		return -value
	}
	return value
}
