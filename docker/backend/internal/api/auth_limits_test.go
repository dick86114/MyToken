package api

import (
	"context"
	"errors"
	"fmt"
	"testing"
	"time"
)

func TestUnknownUsernameFailuresSharePerIPBucket(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	ctx := context.Background()
	clientIP := "203.0.113.5"

	// Random unknown usernames from one IP must accumulate in a single bounded
	// bucket instead of creating one map entry per username.
	for attempt := 0; attempt < maxLoginFailures; attempt++ {
		_, err := env.auth.Login(ctx, fmt.Sprintf("ghost-%d-%d", attempt, time.Now().UnixNano()), "wrong-password", clientIP)
		if !errors.Is(err, ErrInvalidCredentials) {
			t.Fatalf("unknown login attempt %d error = %v, want invalid credentials", attempt, err)
		}
	}
	env.auth.lockMu.Lock()
	failureEntries := len(env.auth.loginFailures)
	bucketKey := loginLockKey(unknownLoginBucket, clientIP)
	_, bucketExists := env.auth.loginFailures[bucketKey]
	env.auth.lockMu.Unlock()
	if failureEntries != 1 || !bucketExists {
		t.Fatalf("loginFailures entries = %d, bucket exists = %v; want exactly the unknown bucket", failureEntries, bucketExists)
	}

	// The bucket locks after maxLoginFailures attempts from the same IP.
	_, err := env.auth.Login(ctx, "ghost-final", "wrong-password", clientIP)
	var locked *LockedError
	if !errors.As(err, &locked) {
		t.Fatalf("locked unknown username error = %v, want LockedError", err)
	}

	// A known account name from the same IP keeps its own bucket.
	if _, err := env.auth.Login(ctx, "admin", "wrong-password", clientIP); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("known username from unknown-locked IP error = %v, want invalid credentials", err)
	}
	// Another IP still reaches the credential check.
	if _, err := env.auth.Login(ctx, "ghost-other", "wrong-password", "203.0.113.6"); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("unknown username from another IP error = %v, want invalid credentials", err)
	}
}

func TestLoginFailureTableHardCapAndLRUEviction(t *testing.T) {
	env := newTestEnv(t)
	base := env.now
	total := maxLoginFailureEntries + 250
	for index := 0; index < total; index++ {
		key := loginLockKey(fmt.Sprintf("user%05d", index), "192.0.2.1")
		env.auth.recordLoginFailure(key, base.Add(time.Duration(index)*time.Millisecond))
	}

	env.auth.lockMu.Lock()
	entries := len(env.auth.loginFailures)
	orderLen := env.auth.loginFailureOrder.Len()
	_, oldestExists := env.auth.loginFailures[loginLockKey("user00000", "192.0.2.1")]
	_, recentExists := env.auth.loginFailures[loginLockKey(fmt.Sprintf("user%05d", total-1), "192.0.2.1")]
	env.auth.lockMu.Unlock()
	if entries != maxLoginFailureEntries {
		t.Fatalf("loginFailures size = %d, want hard cap %d", entries, maxLoginFailureEntries)
	}
	if orderLen != entries {
		t.Fatalf("LRU order length = %d, want %d", orderLen, entries)
	}
	if oldestExists {
		t.Fatal("oldest failure entry was not evicted at the cap")
	}
	if !recentExists {
		t.Fatal("most recent failure entry was evicted at the cap")
	}

	// Touching an entry refreshes its LRU position: the least recently failed
	// surviving entry is evicted next instead of the refreshed one.
	refreshKey := loginLockKey("user00250", "192.0.2.1")
	env.auth.recordLoginFailure(refreshKey, base.Add(time.Second))
	env.auth.recordLoginFailure(loginLockKey("user-new", "192.0.2.1"), base.Add(2*time.Second))

	env.auth.lockMu.Lock()
	_, refreshedExists := env.auth.loginFailures[refreshKey]
	_, nextOldestExists := env.auth.loginFailures[loginLockKey("user00251", "192.0.2.1")]
	_, newExists := env.auth.loginFailures[loginLockKey("user-new", "192.0.2.1")]
	size := len(env.auth.loginFailures)
	env.auth.lockMu.Unlock()
	if !refreshedExists || !newExists {
		t.Fatalf("refreshed=%v new=%v must survive eviction", refreshedExists, newExists)
	}
	if nextOldestExists {
		t.Fatal("least recently failed surviving entry was not evicted")
	}
	if size != maxLoginFailureEntries {
		t.Fatalf("size after refresh = %d, want %d", size, maxLoginFailureEntries)
	}
}

func TestLoginFailureTablePeriodicPruneRemovesStaleEntries(t *testing.T) {
	env := newTestEnv(t)
	base := env.now
	aliceKey := loginLockKey("alice", "192.0.2.10")
	bobKey := loginLockKey("bob", "192.0.2.11")
	env.auth.recordLoginFailure(aliceKey, base)
	env.auth.recordLoginFailure(bobKey, base)

	// A second call within the prune interval must not rescan or reset the timer.
	env.auth.lockMu.Lock()
	firstPrune := env.auth.lastLoginPrune
	env.auth.lockMu.Unlock()
	env.auth.checkLoginLock(loginLockKey("carol", "192.0.2.12"), base.Add(30*time.Second))
	env.auth.lockMu.Lock()
	stillThrottled := env.auth.lastLoginPrune.Equal(firstPrune)
	env.auth.lockMu.Unlock()
	if !stillThrottled {
		t.Fatal("login failure sweep ran before the prune interval elapsed")
	}

	// After the lockout window, the next access sweeps stale failures.
	later := base.Add(loginLockoutDuration + loginFailurePruneInterval)
	if err := env.auth.checkLoginLock(loginLockKey("dave", "192.0.2.13"), later); err != nil {
		t.Fatalf("checkLoginLock = %v", err)
	}
	env.auth.lockMu.Lock()
	remaining := len(env.auth.loginFailures)
	orderLen := env.auth.loginFailureOrder.Len()
	env.auth.lockMu.Unlock()
	if remaining != 0 || orderLen != 0 {
		t.Fatalf("stale failures after prune = %d (LRU list %d), want 0", remaining, orderLen)
	}
}
