import type { AccountSnapshot, Credential, ExtensionSettings } from '../domain/types'
import { alertForSnapshot, alertText, type AlertInfo, type Thresholds } from '../domain/health'

/**
 * chrome.notifications policy: threshold alerts only, de-duplicated per
 * (credential, level, reset window/day bucket) and suppressed during quiet
 * hours. Disabled accounts never notify.
 */

export function parseClock(value: string): number {
  const match = /^(\d{1,2}):(\d{2})$/.exec(value.trim())
  if (!match) return 0
  return (Number(match[1]) % 24) * 60 + Number(match[2]) % 60
}

export function inQuietHours(start: string, end: string, date = new Date()): boolean {
  const now = date.getHours() * 60 + date.getMinutes()
  const from = parseClock(start)
  const to = parseClock(end)
  if (from === to) return false
  if (from < to) return now >= from && now < to
  // Overnight window, e.g. 23:00 → 08:00.
  return now >= from || now < to
}

export function dayBucket(unixSeconds: number): string {
  return new Date(unixSeconds * 1000).toISOString().slice(0, 10)
}

export function dedupeKey(
  credentialId: string,
  alert: AlertInfo,
  snapshot: AccountSnapshot,
): string {
  const bucket = alert.metric.resetAt
    ? `reset:${alert.metric.resetAt}`
    : `day:${dayBucket(snapshot.fetchedAt || Date.now() / 1000)}`
  return `${credentialId}:${alert.level}:${alert.metric.id}:${bucket}`
}

export interface NotificationCandidate {
  credentialId: string
  key: string
  title: string
  message: string
  level: 'warning' | 'critical'
}

export function collectNotifications(
  credentials: Credential[],
  snapshots: Record<string, AccountSnapshot>,
  settings: ExtensionSettings,
  alertState: Record<string, number>,
  thresholds: Thresholds,
  now = new Date(),
): NotificationCandidate[] {
  if (!settings.notificationsEnabled) return []
  if (settings.quietHoursEnabled && inQuietHours(settings.quietStart, settings.quietEnd, now)) {
    return []
  }
  const candidates: NotificationCandidate[] = []
  for (const credential of credentials) {
    const snapshot = snapshots[credential.id]
    if (!snapshot) continue
    const alert = alertForSnapshot(snapshot, credential, thresholds)
    if (!alert) continue
    const key = dedupeKey(credential.id, alert, snapshot)
    if (alertState[key]) continue
    candidates.push({
      credentialId: credential.id,
      key,
      level: alert.level,
      title: alert.level === 'critical' ? 'MyToken · 临界用量' : 'MyToken · 用量警告',
      message: `${credential.name}：${alertText(alert)}`,
    })
  }
  return candidates
}

const RETENTION_SECONDS = 30 * 24 * 60 * 60

export function pruneAlertState(
  state: Record<string, number>,
  nowSeconds = Math.floor(Date.now() / 1000),
): Record<string, number> {
  const result: Record<string, number> = {}
  for (const [key, timestamp] of Object.entries(state)) {
    if (nowSeconds - timestamp <= RETENTION_SECONDS) result[key] = timestamp
  }
  return result
}

/** Sends candidates through chrome.notifications when available. */
export async function dispatchNotifications(
  candidates: NotificationCandidate[],
): Promise<Record<string, number>> {
  const sent: Record<string, number> = {}
  const nowSeconds = Math.floor(Date.now() / 1000)
  if (typeof chrome === 'undefined' || !chrome.notifications) return sent
  for (const candidate of candidates) {
    try {
      await chrome.notifications.create(candidate.key, {
        type: 'basic',
        iconUrl: 'icons/icon-128.png',
        title: candidate.title,
        message: candidate.message,
        priority: candidate.level === 'critical' ? 2 : 1,
      })
      sent[candidate.key] = nowSeconds
    } catch {
      // Ignore notification permission/OS failures; alerts stay in the popup.
    }
  }
  return sent
}
