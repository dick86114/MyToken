package api

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llm"
)

func TestInsightsScopeWhitelistAndNormalization(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		analysisReply("单账户分析。"),
		analysisReply("跨账户分析。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	glmID, _ := seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, server.URL, "")

	for _, query := range []string{
		"?range=24h&scope=bogus",
		"?range=24h&scope=random-key-to-poison-cache",
		"?range=24h&scope=account",
	} {
		recorder := env.do(http.MethodGet, "/api/v1/insights"+query, nil, cookie)
		if recorder.Code != http.StatusBadRequest {
			t.Fatalf("%s status = %d, body = %s", query, recorder.Code, recorder.Body.String())
		}
		if code := decodeResponse[errorPayload](t, recorder).Error.Code; code != "invalid_request" {
			t.Fatalf("%s code = %q, want invalid_request", query, code)
		}
	}
	if fake.callCount() != 0 {
		t.Fatalf("rejected scope values called the model %d times", fake.callCount())
	}

	// Absent scope with account_id normalizes to account scope.
	accountRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&account_id="+glmID, nil, cookie)
	if accountRecorder.Code != http.StatusOK {
		t.Fatalf("account scope status = %d, body = %s", accountRecorder.Code, accountRecorder.Body.String())
	}
	fake.mu.Lock()
	accountPrompt := fake.lastUser
	fake.mu.Unlock()
	if !strings.Contains(accountPrompt, `"scope": "account"`) {
		t.Fatalf("account scope prompt = %s", accountPrompt)
	}

	// Explicit scope=all with the same account_id normalizes to all scope and
	// does not reuse the account-scoped cache entry.
	allRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=ALL&account_id="+glmID, nil, cookie)
	if allRecorder.Code != http.StatusOK {
		t.Fatalf("all scope status = %d, body = %s", allRecorder.Code, allRecorder.Body.String())
	}
	fake.mu.Lock()
	allPrompt := fake.lastUser
	fake.mu.Unlock()
	if !strings.Contains(allPrompt, `"scope": "all"`) {
		t.Fatalf("all scope prompt = %s", allPrompt)
	}
	if fake.callCount() != 2 {
		t.Fatalf("normalized scopes must have distinct cache keys: calls = %d", fake.callCount())
	}
	// The account-scoped normalized cache key is stable: repeating the request
	// hits the cache without another model call.
	repeat := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&account_id="+glmID, nil, cookie))
	if !repeat.Cached || fake.callCount() != 2 {
		t.Fatalf("normalized account scope cache miss: cached=%v calls=%d", repeat.Cached, fake.callCount())
	}
}

func TestInsightsCallRateLimitOnlyOnCacheMiss(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{analysisReply("限流测试。")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, server.URL, "")

	first := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
	if first.Code != http.StatusOK {
		t.Fatalf("first status = %d, body = %s", first.Code, first.Body.String())
	}
	// Cached polling does not consume the paid-call budget, even past the limit.
	for index := 0; index < defaultLLMCallsPerWindowPerWorkspace+2; index++ {
		cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
		if !cached.Cached {
			t.Fatalf("poll %d was not a cache hit", index)
		}
	}
	if fake.callCount() != 1 {
		t.Fatalf("cached polls called the model: %d", fake.callCount())
	}

	// Generation attempts share the per-workspace fixed-window budget.
	for attempt := 1; attempt < defaultLLMCallsPerWindowPerWorkspace; attempt++ {
		recorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all&refresh=1", nil, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("generation %d status = %d, body = %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	if fake.callCount() != defaultLLMCallsPerWindowPerWorkspace {
		t.Fatalf("model calls = %d, want %d", fake.callCount(), defaultLLMCallsPerWindowPerWorkspace)
	}
	limited := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all&refresh=1", nil, cookie)
	if limited.Code != http.StatusTooManyRequests {
		t.Fatalf("over-limit status = %d, body = %s", limited.Code, limited.Body.String())
	}
	if code := decodeResponse[errorPayload](t, limited).Error.Code; code != "rate_limited" {
		t.Fatalf("over-limit code = %q, want rate_limited", code)
	}
	if limited.Header().Get("Retry-After") == "" {
		t.Fatal("rate-limited insights response has no Retry-After")
	}
	if fake.callCount() != defaultLLMCallsPerWindowPerWorkspace {
		t.Fatalf("rejected request called the model: %d", fake.callCount())
	}
}

func TestSelectionAdviceRateLimitOnlyOnCacheMiss(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{selectionAdviceReply("选型建议。")}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, "")
	body := selectionRequestJSON(t, nil)

	first := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
	if first.Code != http.StatusOK {
		t.Fatalf("first status = %d, body = %s", first.Code, first.Body.String())
	}
	for index := 0; index < defaultLLMCallsPerWindowPerWorkspace+2; index++ {
		cached := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
		if !cached.Cached {
			t.Fatalf("repeat %d was not a cache hit", index)
		}
	}
	if fake.callCount() != 1 {
		t.Fatalf("cached selection polls called the model: %d", fake.callCount())
	}
	for attempt := 1; attempt < defaultLLMCallsPerWindowPerWorkspace; attempt++ {
		recorder := env.do(http.MethodPost, "/api/v1/selection/advice?refresh=1", body, cookie)
		if recorder.Code != http.StatusOK {
			t.Fatalf("generation %d status = %d, body = %s", attempt, recorder.Code, recorder.Body.String())
		}
	}
	limited := env.do(http.MethodPost, "/api/v1/selection/advice?refresh=1", body, cookie)
	if limited.Code != http.StatusTooManyRequests {
		t.Fatalf("over-limit selection status = %d, body = %s", limited.Code, limited.Body.String())
	}
	if code := decodeResponse[errorPayload](t, limited).Error.Code; code != "rate_limited" {
		t.Fatalf("over-limit selection code = %q, want rate_limited", code)
	}
	if limited.Header().Get("Retry-After") == "" {
		t.Fatal("rate-limited selection response has no Retry-After")
	}
}

func TestInsightsCallConcurrencyLimit(t *testing.T) {
	arrived := make(chan struct{}, 4)
	release := make(chan struct{})
	var releaseOnce sync.Once
	releaseAll := func() { releaseOnce.Do(func() { close(release) }) }
	defer releaseAll()
	blocking := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		arrived <- struct{}{}
		<-release
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"choices":[{"message":{"content":` + mustJSONString(analysisReply("并发完成。")) + `}}]}`))
	}))
	defer blocking.Close()

	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, blocking.URL, "")

	path := "/api/v1/insights?range=24h&scope=all&refresh=1"
	recorders := make(chan *httptest.ResponseRecorder, 2)
	for index := 0; index < defaultLLMConcurrentPerWorkspace; index++ {
		go func() {
			recorders <- env.do(http.MethodGet, path, nil, cookie)
		}()
	}
	for index := 0; index < defaultLLMConcurrentPerWorkspace; index++ {
		select {
		case <-arrived:
		case <-time.After(5 * time.Second):
			t.Fatal("in-flight generation did not reach the model server")
		}
	}
	third := env.do(http.MethodGet, path, nil, cookie)
	if third.Code != http.StatusTooManyRequests {
		t.Fatalf("third concurrent request status = %d, body = %s", third.Code, third.Body.String())
	}
	if code := decodeResponse[errorPayload](t, third).Error.Code; code != "rate_limited" {
		t.Fatalf("third request code = %q, want rate_limited", code)
	}
	if third.Header().Get("Retry-After") == "" {
		t.Fatal("concurrency-limited response has no Retry-After")
	}
	releaseAll()
	for index := 0; index < defaultLLMConcurrentPerWorkspace; index++ {
		recorder := <-recorders
		if recorder.Code != http.StatusOK {
			t.Fatalf("in-flight request status = %d, body = %s", recorder.Code, recorder.Body.String())
		}
	}
}

func mustJSONString(value string) string {
	encoded, _ := json.Marshal(value)
	return string(encoded)
}

func TestLLMCallAdmissionPerWorkspaceAndConcurrency(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	admission := newLLMCallAdmission(func() time.Time { return now })
	ctx := context.Background()

	releases := make([]func(), 0, defaultLLMCallsPerWindowPerWorkspace)
	for attempt := 0; attempt < defaultLLMCallsPerWindowPerWorkspace; attempt++ {
		release, err := admission.Admit(ctx, "ws-a")
		if err != nil {
			t.Fatalf("admit %d failed: %v", attempt, err)
		}
		release()
		releases = append(releases, release)
	}
	_, err := admission.Admit(ctx, "ws-a")
	if !errors.Is(err, insights.ErrRateLimited) {
		t.Fatalf("over-limit error = %v, want rate limited", err)
	}
	// Another workspace keeps its own budget.
	otherRelease, err := admission.Admit(ctx, "ws-b")
	if err != nil {
		t.Fatalf("other workspace admit: %v", err)
	}
	otherRelease()

	// Concurrency is bounded per workspace; releasing frees the slot.
	held := make([]func(), 0, defaultLLMConcurrentPerWorkspace)
	for index := 0; index < defaultLLMConcurrentPerWorkspace; index++ {
		release, err := admission.Admit(ctx, "ws-c")
		if err != nil {
			t.Fatalf("concurrent admit %d: %v", index, err)
		}
		held = append(held, release)
	}
	if _, err := admission.Admit(ctx, "ws-c"); !errors.Is(err, insights.ErrRateLimited) {
		t.Fatalf("concurrency excess error = %v, want rate limited", err)
	}
	held[0]()
	if release, err := admission.Admit(ctx, "ws-c"); err != nil {
		t.Fatalf("admit after release: %v", err)
	} else {
		release()
	}
	for _, release := range held[1:] {
		release()
	}

	// The fixed window resets after 60 seconds.
	now = now.Add(llmAdmissionWindowSeconds * time.Second)
	release, err := admission.Admit(ctx, "ws-a")
	if err != nil {
		t.Fatalf("admit after window reset: %v", err)
	}
	release()
}

func TestInsightsManualCacheRetentionIsBoundedInAPI(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		analysisReply("手动第一次。"), analysisReply("超过保留期重新生成。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	seedInsightsAccounts(t, env)
	saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":0`)

	first := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if first.Cached || fake.callCount() != 1 {
		t.Fatalf("first = cached %v calls %d", first.Cached, fake.callCount())
	}
	env.now = env.now.Add(insights.ManualCacheRetention - time.Minute)
	cached := decodeResponse[InsightsResponse](t, env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie))
	if !cached.Cached || fake.callCount() != 1 {
		t.Fatalf("within retention = cached %v calls %d", cached.Cached, fake.callCount())
	}
	env.now = env.now.Add(2 * time.Minute)
	// The 7-day session cookie expired with the retention window; sign in again.
	newCookie, session := loginSuccess(t, env, "admin", testPassword)
	if !session.Authenticated {
		t.Fatal("re-login after retention window failed")
	}
	cookie = newCookie
	expiredRecorder := env.do(http.MethodGet, "/api/v1/insights?range=24h&scope=all", nil, cookie)
	expired := decodeResponse[InsightsResponse](t, expiredRecorder)
	if expired.Cached || fake.callCount() != 2 {
		t.Fatalf("manual cache did not expire at retention cap: status %d cached %v calls %d body %s", expiredRecorder.Code, expired.Cached, fake.callCount(), expiredRecorder.Body.String())
	}
}

func TestSelectionManualCacheRetentionIsBoundedInAPI(t *testing.T) {
	fake := &fakeLLMServer{replies: []string{
		selectionAdviceReply("手动第一次。"), selectionAdviceReply("超过保留期重新生成。"),
	}}
	server := fake.start(t)
	env := newLLMSettingsEnv(t, llm.Config{})
	cookie := env.setupAdmin()
	saveInsightsLLM(t, env, cookie, server.URL, `,"cacheTtlMinutes":0`)
	body := selectionRequestJSON(t, nil)

	first := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
	if first.Cached || fake.callCount() != 1 {
		t.Fatalf("first = cached %v calls %d", first.Cached, fake.callCount())
	}
	env.now = env.now.Add(insights.ManualCacheRetention - time.Minute)
	cached := decodeResponse[selectionAdviceResponse](t, env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie))
	if !cached.Cached || fake.callCount() != 1 {
		t.Fatalf("within retention = cached %v calls %d", cached.Cached, fake.callCount())
	}
	env.now = env.now.Add(2 * time.Minute)
	// The 7-day session cookie expired with the retention window; sign in again.
	newCookie, session := loginSuccess(t, env, "admin", testPassword)
	if !session.Authenticated {
		t.Fatal("re-login after retention window failed")
	}
	cookie = newCookie
	expiredRecorder := env.do(http.MethodPost, "/api/v1/selection/advice", body, cookie)
	expired := decodeResponse[selectionAdviceResponse](t, expiredRecorder)
	if expired.Cached || fake.callCount() != 2 {
		t.Fatalf("manual selection cache did not expire at retention cap: status %d cached %v calls %d body %s", expiredRecorder.Code, expired.Cached, fake.callCount(), expiredRecorder.Body.String())
	}
}

func TestSelectionCacheLRUCapacityExpiryAndWorkspaceKey(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	cache := newSelectionCache()
	for index := 0; index < selectionCacheMaxEntries; index++ {
		key := fmt.Sprintf("key-%04d", index)
		cache.store(key, selectionCacheEntry{
			sections:    selectionAdviceSections{Summary: key},
			generatedAt: now.Unix(),
			expiresAt:   now.Add(10 * time.Minute),
		}, now)
	}
	if got := len(cache.entries); got != selectionCacheMaxEntries {
		t.Fatalf("selection cache size = %d, want %d", got, selectionCacheMaxEntries)
	}
	if _, ok := cache.lookup("key-0001", now); !ok {
		t.Fatal("entry key-0001 missing before eviction")
	}
	cache.store("key-new", selectionCacheEntry{
		sections:    selectionAdviceSections{Summary: "new"},
		generatedAt: now.Unix(),
		expiresAt:   now.Add(10 * time.Minute),
	}, now)
	if got := len(cache.entries); got != selectionCacheMaxEntries {
		t.Fatalf("selection cache size after insert = %d, want %d", got, selectionCacheMaxEntries)
	}
	if _, ok := cache.lookup("key-0000", now); ok {
		t.Fatal("least recently used selection entry was not evicted")
	}
	if _, ok := cache.lookup("key-0001", now); !ok {
		t.Fatal("recently accessed selection entry was evicted")
	}
	if _, ok := cache.lookup("key-new", now); !ok {
		t.Fatal("new selection entry missing")
	}

	cache.store("expired", selectionCacheEntry{expiresAt: now.Add(time.Minute)}, now)
	if _, ok := cache.lookup("expired", now.Add(2*time.Minute)); ok {
		t.Fatal("expired selection cache entry was returned")
	}
	cache.store("zero", selectionCacheEntry{}, now)
	if _, ok := cache.lookup("zero", now); ok {
		t.Fatal("zero-expiry selection cache entry must not live forever")
	}
	cache.clear()
	if len(cache.entries) != 0 {
		t.Fatalf("clear left %d selection cache entries", len(cache.entries))
	}

	request, errMsg := normalizeSelectionRequest(validSelectionRequest())
	if errMsg != "" {
		t.Fatalf("normalize selection request: %s", errMsg)
	}
	if selectionCacheKey("ws-a", request, "|fp") == selectionCacheKey("ws-b", request, "|fp") {
		t.Fatal("selection cache key must include the workspace")
	}
	if selectionCacheKey("ws-a", request, "|fp") != selectionCacheKey("ws-a", request, "|fp") {
		t.Fatal("selection cache key must be deterministic")
	}
}
