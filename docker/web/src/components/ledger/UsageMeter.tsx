import { useMemo } from 'react'
import type { MetricTone } from '../../api/types'
import { useCountdown } from '../../hooks/useCountdown'
import { useTheme } from '../../theme/ThemeProvider'
import { formatResetDuration, type Timestamp } from '../../utils/time'
import { clampPercent, toneForPercent, type GaugeTone } from '../FocusRingGauge'
import { Icon } from '../Icons'
import { MetricProgressBarView } from '../MetricProgressBar'
import { formatMeterPercent, meterResetTarget } from './ledgerModel'

export { formatMeterPercent, meterResetTarget } from './ledgerModel'

export interface UsageMeterProps {
  label: string
  percent: number | null | undefined
  tone?: MetricTone
  resetAt?: Timestamp
  resetInSeconds?: number | null
  detail?: string | null
  labelTitle?: string
  detailTitle?: string
  valueTitle?: string
}

/**
 * Ledger usage window: label + monospace percent + 6px progress bar + reset
 * countdown. Thresholds reuse the gauge constants (≥80% warning, ≥95% critical)
 * and an explicit metric tone overrides them, matching the desktop gauge.
 */
export function UsageMeter({
  label,
  percent,
  tone,
  resetAt,
  resetInSeconds,
  detail,
  labelTitle,
  detailTitle,
  valueTitle,
}: UsageMeterProps) {
  const { palette } = useTheme()
  const resolvedTone: GaugeTone = tone ?? toneForPercent(percent)
  const percentText = formatMeterPercent(percent)
  const target = useMemo(
    () => meterResetTarget(resetAt, resetInSeconds),
    [resetAt, resetInSeconds],
  )
  const seconds = useCountdown(target)
  const resetText = seconds === null ? '—' : formatResetDuration(seconds)
  const barLabel = `${label} ${percentText}`
  const shownDetail = detail?.trim() ? detail.trim() : null

  return (
    <div className="usage-meter" data-usage-meter data-tone={resolvedTone}>
      <div className="usage-meter-top">
        <span
          className="usage-meter-label"
          title={labelTitle ?? label}
        >
          {label}
        </span>
        <span
          className="usage-meter-value font-mono tabular-nums"
          title={valueTitle ?? barLabel}
        >
          {percentText}
        </span>
      </div>
      {shownDetail ? (
        <div className="usage-meter-detail" title={detailTitle ?? shownDetail}>
          {shownDetail}
        </div>
      ) : null}
      <MetricProgressBarView
        percent={percent === null || percent === undefined ? 0 : clampPercent(percent)}
        palette={palette}
        tone={resolvedTone}
        ariaLabel={barLabel}
        trackColor="var(--mt-track)"
      />
      {target !== null ? (
        <div className="usage-meter-reset" title={`重置 ${resetText}`}>
          <Icon name="clock" size={11} />
          <span>重置 {resetText}</span>
        </div>
      ) : (
        <div className="usage-meter-reset" title="无重置周期">
          <span>无重置周期</span>
        </div>
      )}
    </div>
  )
}
