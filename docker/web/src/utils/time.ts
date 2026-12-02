export type Timestamp = string | number | null | undefined

const MINUTE = 60
const HOUR = 60 * MINUTE
const DAY = 24 * HOUR

/** Accepts ISO strings, Unix seconds (backend stores INTEGER seconds) or ms. */
export function toMillis(value: Timestamp): number | null {
  if (value === null || value === undefined || value === '') return null
  if (typeof value === 'number') {
    if (!Number.isFinite(value) || value === 0) return null
    return value < 1e12 ? value * 1000 : value
  }
  const numeric = Number(value)
  if (Number.isFinite(numeric) && /^\d+(\.\d+)?$/.test(value.trim())) {
    if (numeric === 0) return null
    return numeric < 1e12 ? numeric * 1000 : numeric
  }
  const parsed = Date.parse(value)
  return Number.isFinite(parsed) ? parsed : null
}

export function secondsUntil(value: Timestamp, now = Date.now()): number | null {
  const millis = toMillis(value)
  if (millis === null) return null
  return Math.max(0, Math.round((millis - now) / 1000))
}

/** Compact duration used for reset windows: 18m, 3h 24m, 4d 5h, 18d. */
export function formatResetDuration(totalSeconds: number | null | undefined): string {
  if (totalSeconds === null || totalSeconds === undefined || !Number.isFinite(totalSeconds)) return '—'
  const seconds = Math.max(0, Math.round(totalSeconds))
  if (seconds < MINUTE) return `${seconds}s`
  if (seconds < HOUR) return `${Math.floor(seconds / MINUTE)}m`
  if (seconds < DAY) {
    const hours = Math.floor(seconds / HOUR)
    const minutes = Math.floor((seconds % HOUR) / MINUTE)
    return minutes > 0 ? `${hours}h ${minutes}m` : `${hours}h`
  }
  const days = Math.floor(seconds / DAY)
  const hours = Math.floor((seconds % DAY) / HOUR)
  return hours > 0 ? `${days}d ${hours}h` : `${days}d`
}

/** Countdown clock for the status bar: 02:41 or 1:02:41. */
export function formatClock(totalSeconds: number | null | undefined): string {
  if (totalSeconds === null || totalSeconds === undefined || !Number.isFinite(totalSeconds)) return '—'
  const seconds = Math.max(0, Math.round(totalSeconds))
  const hours = Math.floor(seconds / HOUR)
  const minutes = Math.floor((seconds % HOUR) / MINUTE)
  const rest = seconds % MINUTE
  if (hours > 0) return `${hours}:${String(minutes).padStart(2, '0')}:${String(rest).padStart(2, '0')}`
  return `${String(minutes).padStart(2, '0')}:${String(rest).padStart(2, '0')}`
}

export function formatRelativeTime(value: Timestamp, now = Date.now()): string {
  const millis = toMillis(value)
  if (millis === null) return '—'
  const seconds = Math.max(0, Math.round((now - millis) / 1000))
  if (seconds < MINUTE) return '刚刚'
  if (seconds < HOUR) return `${Math.floor(seconds / MINUTE)}m`
  if (seconds < DAY) {
    const hours = Math.floor(seconds / HOUR)
    const minutes = Math.floor((seconds % HOUR) / MINUTE)
    return minutes > 0 ? `${hours}h ${minutes}m` : `${hours}h`
  }
  return `${Math.floor(seconds / DAY)}d`
}

export function formatClockTime(value: Timestamp): string {
  const millis = toMillis(value)
  if (millis === null) return '—'
  const date = new Date(millis)
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}

export function formatDateTime(value: Timestamp): string {
  const millis = toMillis(value)
  if (millis === null) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(new Date(millis))
}

export function formatDate(value: Timestamp): string {
  const millis = toMillis(value)
  if (millis === null) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date(millis))
}

function pad2(value: number): string {
  return String(value).padStart(2, '0')
}

/**
 * Formats a sync/refresh timestamp into an unambiguous local clock string:
 * - Same local calendar day: `HH:mm` (e.g. `10:12`)
 * - Different day/year: `MM/DD HH:mm` (e.g. `12/01 23:40`)
 * - Empty/invalid/epoch-zero: `未同步`
 */
export function formatSyncTime(value: Timestamp, now: Date | number = Date.now()): string {
  const millis = toMillis(value)
  if (millis === null) return '未同步'
  const date = new Date(millis)
  const ref = now instanceof Date ? now : new Date(now)
  const sameDay =
    date.getFullYear() === ref.getFullYear() &&
    date.getMonth() === ref.getMonth() &&
    date.getDate() === ref.getDate()
  const clock = `${pad2(date.getHours())}:${pad2(date.getMinutes())}`
  if (sameDay) return clock
  return `${pad2(date.getMonth() + 1)}/${pad2(date.getDate())} ${clock}`
}

/** Full local timestamp for hover tooltips: `YYYY-MM-DD HH:mm:ss`, or `null` when unsynced. */
export function formatFullDateTime(value: Timestamp): string | null {
  const millis = toMillis(value)
  if (millis === null) return null
  const date = new Date(millis)
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`
}
