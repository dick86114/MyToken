import type { HealthStatus } from '../api/types'
import type { ResolvedMode } from '../theme/palettes'

export type HealthTone = 'normal' | 'warning' | 'critical' | 'stale' | 'auth' | 'disabled'

export const HEALTH_WARNING_COLOR = '#D9932E'
export const HEALTH_CRITICAL_COLOR = '#E15B5B'
export const HEALTH_STALE_COLOR = '#F59E0B'

export function healthTone(status: HealthStatus): HealthTone {
  switch (status) {
    case 'warning':
      return 'warning'
    case 'critical':
      return 'critical'
    case 'stale':
      return 'stale'
    case 'auth_failed':
      return 'auth'
    case 'disabled':
      return 'disabled'
    default:
      return 'normal'
  }
}

export function healthColor(status: HealthStatus, mode: ResolvedMode): string {
  const tone = healthTone(status)
  if (tone === 'warning') return HEALTH_WARNING_COLOR
  if (tone === 'critical') return HEALTH_CRITICAL_COLOR
  if (tone === 'stale') return HEALTH_STALE_COLOR
  if (tone === 'auth') return HEALTH_CRITICAL_COLOR
  if (tone === 'disabled') return mode === 'dark' ? '#646D7B' : '#9CA3AF'
  return mode === 'dark' ? '#45B48B' : '#2F9E78'
}

export function healthLabel(status: HealthStatus): string {
  switch (healthTone(status)) {
    case 'warning':
      return '警告'
    case 'critical':
      return '紧急'
    case 'stale':
      return '缓存'
    case 'auth':
      return '认证失效'
    case 'disabled':
      return '已停用'
    default:
      return '正常'
  }
}

export function isAlerting(status: HealthStatus): boolean {
  const tone = healthTone(status)
  return tone !== 'normal' && tone !== 'disabled'
}
