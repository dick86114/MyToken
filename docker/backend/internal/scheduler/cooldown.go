package scheduler

import (
	"sync"
	"time"
)

// Cooldown implements the 30s manual-refresh guard from the spec. A full
// refresh acquires the workspace-global lock; a per-account refresh acquires
// both the workspace-global and the account lock, so neither can pierce the
// upstream while a cooldown is active in that workspace. Workspaces never
// share cooldown state.
type Cooldown struct {
	duration      time.Duration
	mu            sync.Mutex
	globalUntil   map[string]time.Time
	credentialMap map[string]time.Time
}

// NewCooldown creates a cooldown with the configured duration. A non-positive
// duration disables the guard.
func NewCooldown(duration time.Duration) *Cooldown {
	return &Cooldown{
		duration:      duration,
		globalUntil:   make(map[string]time.Time),
		credentialMap: make(map[string]time.Time),
	}
}

func cooldownKey(workspaceID, credentialID string) string {
	return workspaceID + "\x00" + credentialID
}

// Remaining reports how much cooldown is left for the credential (or the
// workspace-global lock when credentialID is empty) in the legacy unscoped
// workspace. The larger of the two locks wins.
func (c *Cooldown) Remaining(credentialID string, now time.Time) time.Duration {
	return c.RemainingWorkspace("", credentialID, now)
}

// RemainingWorkspace reports the remaining cooldown for one workspace.
func (c *Cooldown) RemainingWorkspace(workspaceID, credentialID string, now time.Time) time.Duration {
	if c == nil || c.duration <= 0 {
		return 0
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.remainingLocked(workspaceID, credentialID, now)
}

func (c *Cooldown) remainingLocked(workspaceID, credentialID string, now time.Time) time.Duration {
	var remaining time.Duration
	if until, ok := c.globalUntil[workspaceID]; ok && now.Before(until) {
		remaining = until.Sub(now)
	}
	if credentialID != "" {
		if until, ok := c.credentialMap[cooldownKey(workspaceID, credentialID)]; ok && now.Before(until) {
			if accountRemaining := until.Sub(now); accountRemaining > remaining {
				remaining = accountRemaining
			}
		}
	}
	return remaining
}

// Acquire checks the cooldown and, when clear, starts a new one in the legacy
// unscoped workspace. It returns the remaining duration and false while cooling
// down.
func (c *Cooldown) Acquire(credentialID string, now time.Time) (time.Duration, bool) {
	return c.AcquireWorkspace("", credentialID, now)
}

// AcquireWorkspace checks the cooldown for one workspace and starts it on success.
func (c *Cooldown) AcquireWorkspace(workspaceID, credentialID string, now time.Time) (time.Duration, bool) {
	if c == nil || c.duration <= 0 {
		return 0, true
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if remaining := c.remainingLocked(workspaceID, credentialID, now); remaining > 0 {
		return remaining, false
	}
	until := now.Add(c.duration)
	c.globalUntil[workspaceID] = until
	if credentialID != "" {
		c.credentialMap[cooldownKey(workspaceID, credentialID)] = until
	}
	if len(c.credentialMap) > 1024 {
		for id, expiry := range c.credentialMap {
			if !now.Before(expiry) {
				delete(c.credentialMap, id)
			}
		}
	}
	for ws, expiry := range c.globalUntil {
		if len(c.globalUntil) > 1024 && !now.Before(expiry) {
			delete(c.globalUntil, ws)
		}
	}
	return c.duration, true
}
