import { describe, expect, it } from 'vitest'
import { formatFullDateTime, formatSyncTime } from './time'

describe('formatSyncTime and formatFullDateTime', () => {
  it('formats same-day timestamps as local HH:mm', () => {
    const now = new Date(2026, 11, 2, 14, 30, 0)
    const morning = new Date(2026, 11, 2, 9, 5, 12)
    expect(formatSyncTime(morning.toISOString(), now)).toBe('09:05')

    const unixSeconds = Math.floor(new Date(2026, 11, 2, 10, 12, 45).getTime() / 1000)
    expect(formatSyncTime(unixSeconds, now)).toBe('10:12')
    expect(formatSyncTime(morning.getTime(), now)).toBe('09:05')
  })

  it('formats cross-day and cross-year timestamps as MM/DD HH:mm', () => {
    const now = new Date(2026, 11, 2, 10, 0, 0)
    const yesterday = new Date(2026, 11, 1, 23, 40, 18)
    expect(formatSyncTime(yesterday.toISOString(), now)).toBe('12/01 23:40')

    const lastYear = new Date(2025, 0, 9, 8, 3, 0)
    expect(formatSyncTime(lastYear.getTime(), now)).toBe('01/09 08:03')
  })

  it('falls back to 未同步 for missing, zero, or invalid timestamps', () => {
    const now = new Date(2026, 11, 2, 10, 0, 0)
    expect(formatSyncTime(null, now)).toBe('未同步')
    expect(formatSyncTime(undefined, now)).toBe('未同步')
    expect(formatSyncTime('', now)).toBe('未同步')
    expect(formatSyncTime(0, now)).toBe('未同步')
    expect(formatSyncTime('0', now)).toBe('未同步')
    expect(formatSyncTime('not-a-date', now)).toBe('未同步')
  })

  it('formats full local YYYY-MM-DD HH:mm:ss for tooltips and returns null when unsynced', () => {
    const ts = new Date(2026, 11, 1, 23, 40, 9)
    expect(formatFullDateTime(ts.toISOString())).toBe('2026-12-01 23:40:09')
    expect(formatFullDateTime(Math.floor(ts.getTime() / 1000))).toBe('2026-12-01 23:40:09')
    expect(formatFullDateTime(null)).toBeNull()
    expect(formatFullDateTime(0)).toBeNull()
    expect(formatFullDateTime('invalid')).toBeNull()
  })
})
