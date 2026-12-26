import type { HealthStatus } from '../../api/types'
import { healthTone, type HealthTone } from '../../utils/health'

export type StatusPillTone = 'ok' | 'warn' | 'crit' | 'grey'

interface StatusPillMeta {
  label: string
  tone: StatusPillTone
}

export const STATUS_PILL_META: Record<HealthTone, StatusPillMeta> = {
  normal: { label: '正常', tone: 'ok' },
  warning: { label: '预警', tone: 'warn' },
  critical: { label: '超限', tone: 'crit' },
  auth: { label: '认证失效', tone: 'crit' },
  stale: { label: '已陈旧', tone: 'warn' },
  disabled: { label: '已停用', tone: 'grey' },
}

export function statusPillLabel(status: HealthStatus): string {
  return STATUS_PILL_META[healthTone(status)].label
}

export function statusPillTone(status: HealthStatus): StatusPillTone {
  return STATUS_PILL_META[healthTone(status)].tone
}

/**
 * Health state as a dot + readable label. The label carries the meaning so
 * status is never encoded by colour alone; semantic text colours use the
 * AA-grade `--mt-*-text` tokens.
 */
export function StatusPill({
  status,
  label,
}: {
  status: HealthStatus
  label?: string
}) {
  const tone = statusPillTone(status)
  const text = label ?? statusPillLabel(status)
  return (
    <span className="status-pill" data-tone={tone} data-health-status={status}>
      <i aria-hidden="true" />
      <span>{text}</span>
    </span>
  )
}
