package api

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

func newTrendsEnv(t *testing.T) *testEnv {
	t.Helper()
	env := newTestEnv(t)
	service, err := analytics.New(analytics.Options{Store: env.store, Location: time.UTC})
	if err != nil {
		t.Fatalf("analytics.New: %v", err)
	}
	server, err := New(Deps{
		Store:     env.store,
		Cipher:    env.cipher,
		Auth:      env.auth,
		Registry:  env.registry,
		Scheduler: env.sched,
		Hub:       env.hub,
		Transfer:  env.transfer,
		Analytics: service,
		StartedAt: env.now,
	})
	if err != nil {
		t.Fatalf("api.New: %v", err)
	}
	env.handler = server.Router()
	return env
}

func seedTrendCredential(t *testing.T, env *testEnv, name, providerID string) model.Credential {
	t.Helper()
	encrypted, err := env.cipher.EncryptString("secret-" + name)
	if err != nil {
		t.Fatalf("EncryptString: %v", err)
	}
	credential := model.Credential{
		ID:                 uuid.NewString(),
		Name:               name,
		ProviderID:         providerID,
		CredentialKind:     "apiKey",
		EncryptedSecret:    encrypted,
		SecretMasked:       "sk-****test",
		Metadata:           map[string]string{},
		Enabled:            true,
		RefreshIntervalSec: 300,
		CreatedAt:          1,
		UpdatedAt:          1,
	}
	if err := env.store.CreateCredential(context.Background(), env.ws(), &credential); err != nil {
		t.Fatalf("CreateCredential: %v", err)
	}
	return credential
}

func seedTrendSnapshot(t *testing.T, env *testEnv, credentialID string, metrics []model.NormalizedUsageMetric) {
	t.Helper()
	if err := env.store.UpsertLatestSnapshot(context.Background(), env.ws(), model.Snapshot{
		CredentialID: credentialID,
		HealthStatus: model.HealthNormal,
		Kind:         model.KindPeriodic,
		Metrics:      metrics,
		FetchedAt:    time.Now().Unix(),
	}); err != nil {
		t.Fatalf("UpsertLatestSnapshot: %v", err)
	}
}

func seedTrendSample(t *testing.T, env *testEnv, credentialID string, metric model.NormalizedUsageMetric, at int64) {
	t.Helper()
	if err := env.store.InsertUsageSamples(context.Background(), env.ws(), credentialID, []model.NormalizedUsageMetric{metric}, at); err != nil {
		t.Fatalf("InsertUsageSamples: %v", err)
	}
}

func percentTrendMetric(percent float64, resetAt int64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:          "fiveHour",
		Label:       "5 小时",
		Semantic:    model.SemanticUsedQuota,
		UsedPercent: &percent,
		ResetAt:     &resetAt,
	}
}

func balanceTrendMetric(amount float64) model.NormalizedUsageMetric {
	return model.NormalizedUsageMetric{
		ID:           "balance",
		Label:        "余额",
		Semantic:     model.SemanticBalance,
		BalanceValue: &amount,
		Currency:     "CNY",
	}
}

// seedBalanceWeek inserts seven local UTC days of balance history with a +100
// recharge at the start of day four. Daily spend is 8 for the first four days
// and 12 for the latest three, so the weighted burn is 10.6.
func seedBalanceWeek(t *testing.T, env *testEnv, credentialID string) float64 {
	t.Helper()
	now := time.Now().UTC()
	todayStart := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, time.UTC)
	startDay := todayStart.AddDate(0, 0, -6)
	daily := []float64{8, 8, 8, 8, 12, 12, 12}
	balance := 200.0
	seedTrendSample(t, env, credentialID, balanceTrendMetric(balance), startDay.Unix())
	for day := 0; day < 7; day++ {
		dayStart := startDay.AddDate(0, 0, day)
		if day == 4 {
			balance += 100
			seedTrendSample(t, env, credentialID, balanceTrendMetric(balance), dayStart.Unix())
		}
		balance -= daily[day]
		if day < 6 {
			seedTrendSample(t, env, credentialID, balanceTrendMetric(balance), dayStart.Add(12*time.Hour).Unix())
			seedTrendSample(t, env, credentialID, balanceTrendMetric(balance), dayStart.Add(23*time.Hour).Unix())
		} else {
			seedTrendSample(t, env, credentialID, balanceTrendMetric(balance), now.Unix())
		}
	}
	return balance
}

func TestTrendsRequiresAuthentication(t *testing.T) {
	env := newTrendsEnv(t)
	recorder := env.do(http.MethodGet, "/api/v1/trends", nil, nil)
	if recorder.Code != http.StatusUnauthorized {
		t.Fatalf("trends status = %d, want 401", recorder.Code)
	}
}

func TestTrendsPeriodicSeriesReferenceLinesHitsAndCompare(t *testing.T) {
	env := newTrendsEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()
	now := time.Now().Unix()

	periodic := seedTrendCredential(t, env, "GLM Coding", "glm")
	seedTrendSnapshot(t, env, periodic.ID, []model.NormalizedUsageMetric{percentTrendMetric(96, 5000)})
	balanceAccount := seedTrendCredential(t, env, "DeepSeek", "deepseek")
	seedTrendSnapshot(t, env, balanceAccount.ID, []model.NormalizedUsageMetric{balanceTrendMetric(42)})

	seedTrendSample(t, env, periodic.ID, percentTrendMetric(50, 5000), now-3*3600)
	seedTrendSample(t, env, periodic.ID, percentTrendMetric(94, 5000), now-2*3600)
	seedTrendSample(t, env, periodic.ID, percentTrendMetric(96, 5000), now-1*3600)
	seedTrendSample(t, env, periodic.ID, percentTrendMetric(97, 5000), now-1800)

	for _, entry := range []storage.SyncAuditLog{
		{CredentialID: periodic.ID, TriggerType: "scheduled", Status: "ok", CreatedAt: now - 3*3600},
		{CredentialID: periodic.ID, TriggerType: "scheduled", Status: "ok", CreatedAt: now - 2*3600},
		{CredentialID: periodic.ID, TriggerType: "scheduled", Status: "error", CreatedAt: now - 3600},
	} {
		if _, err := env.store.AppendSyncAudit(ctx, env.ws(), entry); err != nil {
			t.Fatalf("AppendSyncAudit: %v", err)
		}
	}

	recorder := env.do(http.MethodGet,
		"/api/v1/trends?account_id="+periodic.ID+"&range=24h&compare=1", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("trends status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[TrendsResponse](t, recorder)
	if response.Account == nil || response.Account.ID != periodic.ID {
		t.Fatalf("account = %+v", response.Account)
	}
	if response.Metric == nil || response.Metric.ID != "fiveHour" || response.Metric.Semantic != model.SemanticUsedQuota {
		t.Fatalf("metric = %+v", response.Metric)
	}
	if len(response.Points) == 0 {
		t.Fatalf("points are empty")
	}
	if response.BucketSec != 300 || response.DataSource != "raw" {
		t.Fatalf("bucket/source = %d/%q", response.BucketSec, response.DataSource)
	}
	if len(response.ReferenceLines) != 2 ||
		response.ReferenceLines[0].Value != 80 || response.ReferenceLines[1].Value != 95 {
		t.Fatalf("reference lines = %+v", response.ReferenceLines)
	}
	if response.HitCount != 1 {
		t.Fatalf("hitCount = %d, want 1", response.HitCount)
	}
	if response.HitWindowDays != 7 {
		t.Fatalf("hitWindowDays = %d, want 7", response.HitWindowDays)
	}
	if response.Uptime.Attempts != 3 || response.Uptime.Successes != 2 ||
		response.Uptime.Ratio == nil || *response.Uptime.Ratio < 0.66 || *response.Uptime.Ratio > 0.67 {
		t.Fatalf("uptime = %+v, want 2/3", response.Uptime)
	}
	if len(response.Anomalies) != 1 || response.Anomalies[0].Status != "error" {
		t.Fatalf("anomalies = %+v", response.Anomalies)
	}
	if len(response.CompareRows) != 2 {
		t.Fatalf("compareRows = %d, want 2", len(response.CompareRows))
	}
	if response.Empty {
		t.Fatalf("response marked empty despite points")
	}
	if response.ETA != nil {
		t.Fatalf("periodic metric eta = %+v, want nil", response.ETA)
	}

	compareOnly := decodeResponse[TrendsResponse](t, env.do(http.MethodGet,
		"/api/v1/trends?range=24h&compare=1", nil, cookie))
	if compareOnly.Account != nil || compareOnly.Metric != nil {
		t.Fatalf("compare-only response carried an account: %+v", compareOnly.Account)
	}
	if len(compareOnly.CompareRows) != 2 || compareOnly.Empty {
		t.Fatalf("compare-only rows = %d, empty = %v", len(compareOnly.CompareRows), compareOnly.Empty)
	}
}

func TestTrendsBalanceETAAndCSV(t *testing.T) {
	env := newTrendsEnv(t)
	cookie := env.setupAdmin()
	balanceAccount := seedTrendCredential(t, env, "DeepSeek", "deepseek")
	finalBalance := seedBalanceWeek(t, env, balanceAccount.ID)
	seedTrendSnapshot(t, env, balanceAccount.ID, []model.NormalizedUsageMetric{balanceTrendMetric(finalBalance)})

	recorder := env.do(http.MethodGet,
		"/api/v1/trends?account_id="+balanceAccount.ID+"&range=7d", nil, cookie)
	if recorder.Code != http.StatusOK {
		t.Fatalf("trends status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	response := decodeResponse[TrendsResponse](t, recorder)
	if response.Metric == nil || response.Metric.Semantic != model.SemanticBalance {
		t.Fatalf("metric = %+v", response.Metric)
	}
	if len(response.ReferenceLines) != 0 {
		t.Fatalf("balance metric reference lines = %+v, want none", response.ReferenceLines)
	}
	if response.ETA == nil {
		t.Fatalf("eta is nil")
	}
	const wantBurn = 0.65*12 + 0.35*8
	if diff := response.ETA.DailyBurn - wantBurn; diff > 0.05*wantBurn || diff < -0.05*wantBurn {
		t.Fatalf("dailyBurn = %v, want %v (within 5%%)", response.ETA.DailyBurn, wantBurn)
	}
	if response.ETA.EstimatedRemainingDays == nil || *response.ETA.EstimatedRemainingDays != int(finalBalance/wantBurn) {
		t.Fatalf("estimatedRemainingDays = %v, want %d", response.ETA.EstimatedRemainingDays, int(finalBalance/wantBurn))
	}
	if response.ETA.RechargeDelta7d != 100 || response.ETA.Consumed7d != 68 {
		t.Fatalf("eta flows = %+v, want recharge 100 consumed 68", response.ETA)
	}
	if len(response.DailyBurn) == 0 {
		t.Fatalf("dailyBurn bars are empty")
	}

	csvRecorder := env.do(http.MethodGet,
		"/api/v1/trends/export.csv?account_id="+balanceAccount.ID+"&range=7d", nil, cookie)
	if csvRecorder.Code != http.StatusOK {
		t.Fatalf("csv status = %d, body = %s", csvRecorder.Code, csvRecorder.Body.String())
	}
	if contentType := csvRecorder.Header().Get("Content-Type"); !strings.Contains(contentType, "text/csv") {
		t.Fatalf("csv content type = %q", contentType)
	}
	if disposition := csvRecorder.Header().Get("Content-Disposition"); !strings.Contains(disposition, "mytoken-trends-7d-") {
		t.Fatalf("csv disposition = %q", disposition)
	}
	lines := strings.Split(strings.TrimSpace(csvRecorder.Body.String()), "\n")
	if len(lines) < 2 {
		t.Fatalf("csv lines = %d, want header + data", len(lines))
	}
	if !strings.HasPrefix(lines[0], "time,unix_time,account_id") {
		t.Fatalf("csv header = %q", lines[0])
	}

	empty := seedTrendCredential(t, env, "Empty", "opencode")
	seedTrendSnapshot(t, env, empty.ID, []model.NormalizedUsageMetric{balanceTrendMetric(5)})
	emptyCSV := env.do(http.MethodGet,
		"/api/v1/trends/export.csv?account_id="+empty.ID+"&range=24h", nil, cookie)
	if emptyCSV.Code != http.StatusOK {
		t.Fatalf("empty csv status = %d", emptyCSV.Code)
	}
	if lines := strings.Split(strings.TrimSpace(emptyCSV.Body.String()), "\n"); len(lines) != 1 {
		t.Fatalf("empty csv lines = %d, want header only", len(lines))
	}
}

func TestTrendsValidationAndEmptyState(t *testing.T) {
	env := newTrendsEnv(t)
	cookie := env.setupAdmin()

	if recorder := env.do(http.MethodGet, "/api/v1/trends?range=1y", nil, cookie); recorder.Code != http.StatusBadRequest {
		t.Fatalf("invalid range status = %d, want 400", recorder.Code)
	}
	missing := env.do(http.MethodGet, "/api/v1/trends?account_id="+uuid.NewString(), nil, cookie)
	if missing.Code != http.StatusNotFound {
		t.Fatalf("missing account status = %d, want 404", missing.Code)
	}
	empty := seedTrendCredential(t, env, "No data", "glm")
	noMetric := env.do(http.MethodGet, "/api/v1/trends?account_id="+empty.ID+"&metric_id=weekly", nil, cookie)
	if noMetric.Code != http.StatusBadRequest {
		t.Fatalf("unknown metric status = %d, want 400", noMetric.Code)
	}

	emptyResponse := decodeResponse[TrendsResponse](t, env.do(http.MethodGet,
		"/api/v1/trends?account_id="+empty.ID, nil, cookie))
	if !emptyResponse.Empty || len(emptyResponse.Points) != 0 {
		t.Fatalf("empty account response = %+v", emptyResponse)
	}
	if emptyResponse.Account == nil || emptyResponse.Account.ID != empty.ID {
		t.Fatalf("empty account = %+v", emptyResponse.Account)
	}
	if emptyResponse.Points == nil || emptyResponse.CompareRows == nil || emptyResponse.Anomalies == nil {
		t.Fatalf("empty arrays must serialize as []: %+v", emptyResponse)
	}
}

func TestTrendsAcceptsReadTokenButNotRefreshToken(t *testing.T) {
	env := newTrendsEnv(t)
	ctx := context.Background()
	insertToken := func(raw, scope string) {
		if _, err := env.store.DB().ExecContext(ctx,
			`INSERT INTO api_tokens (id, workspace_id, name, token_prefix, token_hash, scopes_json, is_revoked, created_at)
			 VALUES (?, ?, ?, ?, ?, ?, 0, ?)`,
			uuid.NewString(), env.ws(), scope+" token", "mt_ro_test", mtcrypto.TokenHash(raw),
			fmt.Sprintf(`["%s"]`, scope), time.Now().Unix(),
		); err != nil {
			t.Fatalf("insert token: %v", err)
		}
	}
	readToken := "mt_read_token_value"
	insertToken(readToken, "read")
	refreshToken := "mt_refresh_token_value"
	insertToken(refreshToken, "refresh")

	requestWithToken := func(token string) *httptest.ResponseRecorder {
		request := httptest.NewRequest(http.MethodGet, "/api/v1/trends?compare=1", nil)
		request.Header.Set("Authorization", "Bearer "+token)
		recorder := httptest.NewRecorder()
		env.handler.ServeHTTP(recorder, request)
		return recorder
	}

	if recorder := requestWithToken(readToken); recorder.Code != http.StatusOK {
		t.Fatalf("read token status = %d, body = %s", recorder.Code, recorder.Body.String())
	}
	if recorder := requestWithToken(refreshToken); recorder.Code != http.StatusForbidden {
		t.Fatalf("refresh token status = %d, want 403", recorder.Code)
	}
}

func TestTrendsNamedShortAndMidRanges(t *testing.T) {
	env := newTrendsEnv(t)
	cookie := env.setupAdmin()
	now := time.Now().Unix()

	credential := seedTrendCredential(t, env, "GLM Coding", "glm")
	seedTrendSnapshot(t, env, credential.ID, []model.NormalizedUsageMetric{percentTrendMetric(72, now+3600)})
	sampleTimes := []int64{now - 5*60, now - 20*60, now - 70*60, now - 2*86400 - 12*3600}
	for index, at := range sampleTimes {
		seedTrendSample(t, env, credential.ID, percentTrendMetric(float64(60+index), now+3600), at)
	}

	// The point count is the number of distinct epoch-aligned buckets, so the
	// test stays correct regardless of the wall-clock hour when it runs.
	countBuckets := func(span, bucketSec int64) int {
		buckets := make(map[int64]struct{})
		for _, at := range sampleTimes {
			if at >= now-span {
				buckets[at/bucketSec] = struct{}{}
			}
		}
		return len(buckets)
	}

	cases := []struct {
		rangeKey      string
		windowMinutes int
		bucketSec     int64
		wantPoints    int
	}{
		{"30m", 30, 60, 2},
		{"2h", 120, 60, 3},
		{"24h", 1440, 300, 3},
		{"3d", 4320, 3600, countBuckets(3*24*3600, 3600)},
	}
	for _, testCase := range cases {
		recorder := env.do(http.MethodGet,
			"/api/v1/trends?account_id="+credential.ID+"&range="+testCase.rangeKey, nil, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("range=%s status = %d, body = %s", testCase.rangeKey, recorder.Code, recorder.Body.String())
		}
		response := decodeResponse[TrendsResponse](t, recorder)
		if response.Range != testCase.rangeKey {
			t.Fatalf("range=%s response range = %q", testCase.rangeKey, response.Range)
		}
		if response.WindowMinutes != testCase.windowMinutes || response.BucketSec != testCase.bucketSec {
			t.Fatalf("range=%s window/bucket = %d/%d, want %d/%d",
				testCase.rangeKey, response.WindowMinutes, response.BucketSec,
				testCase.windowMinutes, testCase.bucketSec)
		}
		if len(response.Points) != testCase.wantPoints {
			t.Fatalf("range=%s points = %d, want %d", testCase.rangeKey, len(response.Points), testCase.wantPoints)
		}
		if response.DataSource != "raw" {
			t.Fatalf("range=%s dataSource = %q, want raw", testCase.rangeKey, response.DataSource)
		}
		if response.Empty {
			t.Fatalf("range=%s marked empty despite points", testCase.rangeKey)
		}
	}

	empty := seedTrendCredential(t, env, "No samples", "glm")
	seedTrendSnapshot(t, env, empty.ID, []model.NormalizedUsageMetric{percentTrendMetric(20, now+3600)})
	for _, key := range []string{"30m", "2h", "3d"} {
		recorder := env.do(http.MethodGet,
			"/api/v1/trends?account_id="+empty.ID+"&range="+key, nil, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("empty range=%s status = %d, body = %s", key, recorder.Code, recorder.Body.String())
		}
		response := decodeResponse[TrendsResponse](t, recorder)
		if len(response.Points) != 0 || !response.Empty {
			t.Fatalf("empty range=%s points=%d empty=%v", key, len(response.Points), response.Empty)
		}
		if response.Points == nil {
			t.Fatalf("empty range=%s points must serialize as []", key)
		}
	}
}

func TestTrendsContinuousWindowAndAllActiveAccounts(t *testing.T) {
	env := newTrendsEnv(t)
	cookie := env.setupAdmin()
	ctx := context.Background()
	now := time.Now().Unix()

	activeQuota := seedTrendCredential(t, env, "GLM Coding", "glm")
	seedTrendSnapshot(t, env, activeQuota.ID, []model.NormalizedUsageMetric{percentTrendMetric(72, now+3600)})

	activeBalance := seedTrendCredential(t, env, "DeepSeek", "deepseek")
	seedTrendSnapshot(t, env, activeBalance.ID, []model.NormalizedUsageMetric{balanceTrendMetric(58.4)})

	disabled := seedTrendCredential(t, env, "Disabled GLM", "glm")
	disabled.Enabled = false
	if err := env.store.UpdateCredential(ctx, env.ws(), &disabled); err != nil {
		t.Fatalf("UpdateCredential disable: %v", err)
	}
	seedTrendSnapshot(t, env, disabled.ID, []model.NormalizedUsageMetric{percentTrendMetric(91, now+3600)})

	// Insert fine-grained samples inside 30m and 2h windows
	seedTrendSample(t, env, activeQuota.ID, percentTrendMetric(64, now+3600), now-90*60)
	seedTrendSample(t, env, activeQuota.ID, percentTrendMetric(68, now+3600), now-20*60)
	seedTrendSample(t, env, activeQuota.ID, percentTrendMetric(72, now+3600), now-5*60)
	seedTrendSample(t, env, activeBalance.ID, balanceTrendMetric(60.0), now-25*60)
	seedTrendSample(t, env, activeBalance.ID, balanceTrendMetric(58.4), now-5*60)
	seedTrendSample(t, env, disabled.ID, percentTrendMetric(91, now+3600), now-10*60)

	// 1. Validation & clamping
	for _, bad := range []string{"0", "-5", "abc"} {
		rec := env.do(http.MethodGet, "/api/v1/trends?windowMinutes="+bad, nil, cookie)
		if rec.Code != http.StatusBadRequest {
			t.Fatalf("windowMinutes=%s status = %d, want 400", bad, rec.Code)
		}
	}
	clampedMin := decodeResponse[TrendsResponse](t, env.do(http.MethodGet, "/api/v1/trends?windowMinutes=5", nil, cookie))
	if clampedMin.WindowMinutes != 30 {
		t.Fatalf("clamped min windowMinutes = %d, want 30", clampedMin.WindowMinutes)
	}
	clampedMax := decodeResponse[TrendsResponse](t, env.do(http.MethodGet, "/api/v1/trends?windowMinutes=99999", nil, cookie))
	if clampedMax.WindowMinutes != 43200 {
		t.Fatalf("clamped max windowMinutes = %d, want 43200", clampedMax.WindowMinutes)
	}

	// 2. All-active batch at windowMinutes=30 excludes disabled credential and keeps fine points
	res30 := decodeResponse[TrendsResponse](t, env.do(http.MethodGet, "/api/v1/trends?scope=all&windowMinutes=30", nil, cookie))
	if res30.WindowMinutes != 30 {
		t.Fatalf("windowMinutes = %d, want 30", res30.WindowMinutes)
	}
	if len(res30.Accounts) != 2 {
		t.Fatalf("active accounts = %d, want 2 (disabled must be excluded)", len(res30.Accounts))
	}
	for _, entry := range res30.Accounts {
		if entry.Account.ID == disabled.ID {
			t.Fatalf("disabled credential %s leaked into active trend accounts", disabled.ID)
		}
		if entry.Account.ID == activeQuota.ID && len(entry.Points) != 2 {
			t.Fatalf("activeQuota 30m points = %d, want 2", len(entry.Points))
		}
	}
	if len(res30.ReferenceLines) != 2 {
		t.Fatalf("referenceLines = %+v, want 80%%/95%%", res30.ReferenceLines)
	}

	// 3. Single account at windowMinutes=120 includes 90m sample
	single120 := decodeResponse[TrendsResponse](t, env.do(http.MethodGet,
		"/api/v1/trends?account_id="+activeQuota.ID+"&windowMinutes=120", nil, cookie))
	if single120.WindowMinutes != 120 || len(single120.Points) != 3 {
		t.Fatalf("single 120m = window=%d points=%d, want 120/3", single120.WindowMinutes, len(single120.Points))
	}

	// 4. Restricted read token only receives allowed active accounts
	if _, err := env.store.DB().ExecContext(ctx,
		`INSERT INTO api_tokens (id, workspace_id, name, token_prefix, token_hash, scopes_json, allowed_credential_ids_json, is_revoked, created_at)
		 VALUES (?, ?, 'scoped', 'mt_sc', ?, '["read"]', ?, 0, ?)`,
		uuid.NewString(), env.ws(), mtcrypto.TokenHash("mt_scoped_read"), fmt.Sprintf(`[%q]`, activeQuota.ID), now,
	); err != nil {
		t.Fatalf("insert scoped token: %v", err)
	}
	req := httptest.NewRequest(http.MethodGet, "/api/v1/trends?scope=all&windowMinutes=120", nil)
	req.Header.Set("Authorization", "Bearer mt_scoped_read")
	rec := httptest.NewRecorder()
	env.handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("scoped status = %d, body = %s", rec.Code, rec.Body.String())
	}
	scopedRes := decodeResponse[TrendsResponse](t, rec)
	if len(scopedRes.Accounts) != 1 || scopedRes.Accounts[0].Account.ID != activeQuota.ID {
		t.Fatalf("scoped accounts = %+v, want only %s", scopedRes.Accounts, activeQuota.ID)
	}
}
