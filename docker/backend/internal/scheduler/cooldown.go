package scheduler

import (
	"sync"
	"time"
)

// Cooldown implements the 30s manual-refresh guard from the spec. A full
// refresh acquires the global lock; a per-account refresh acquires both the
// global and the account lock, so neither can pierce the upstream while a
// cooldown is active.
type Cooldown struct {
	duration      time.Duration
	mu            sync.Mutex
	globalUntil   time.Time
	credentialMap map[string]time.Time
}

// NewCooldown creates a cooldown with the configured duration. A non-positive
// duration disables the guard.
func NewCooldown(duration time.Duration) *Cooldown {
	return &Cooldown{duration: duration, credentialMap: make(map[string]time.Time)}
}

// Remaining reports how much cooldown is left for the credential (or globally
// when credentialID is empty). The larger of the two locks wins.
func (c *Cooldown) Remaining(credentialID string, now time.Time) time.Duration {
	if c == nil || c.duration <= 0 {
		return 0
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.remainingLocked(credentialID, now)
}

func (c *Cooldown) remainingLocked(credentialID string, now time.Time) time.Duration {
	var remaining time.Duration
	if now.Before(c.globalUntil) {
		remaining = c.globalUntil.Sub(now)
	}
	if credentialID != "" {
		if until, ok := c.credentialMap[credentialID]; ok && now.Before(until) {
			if accountRemaining := until.Sub(now); accountRemaining > remaining {
				remaining = accountRemaining
			}
		}
	}
	return remaining
}

// Acquire checks the cooldown and, when clear, starts a new one. It returns the
// remaining duration and false while cooling down.
func (c *Cooldown) Acquire(credentialID string, now time.Time) (time.Duration, bool) {
	if c == nil || c.duration <= 0 {
		return 0, true
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if remaining := c.remainingLocked(credentialID, now); remaining > 0 {
		return remaining, false
	}
	until := now.Add(c.duration)
	c.globalUntil = until
	if credentialID != "" {
		c.credentialMap[credentialID] = until
	}
	if len(c.credentialMap) > 1024 {
		for id, expiry := range c.credentialMap {
			if !now.Before(expiry) {
				delete(c.credentialMap, id)
			}
		}
	}
	return c.duration, true
}
