import { clampPercent } from '../../domain/health'

export const SEGMENT_COUNT = 12
export const MINIMUM_PARTIAL_FRACTION = 0.083

export interface TickFill {
  fullSegments: number
  partialFraction: number
}

/**
 * 12-cell proportional fill: `value = percent/100 × 12`, `floor(value)` cells
 * fully lit, the next cell filled by `clamp(frac, 0.083, 1)`.
 */
export function tickFill(percent: number | null | undefined): TickFill {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) {
    return { fullSegments: 0, partialFraction: 0 }
  }
  const value = (clampPercent(percent) / 100) * SEGMENT_COUNT
  const fullSegments = Math.min(SEGMENT_COUNT, Math.max(0, Math.floor(value)))
  if (fullSegments >= SEGMENT_COUNT) return { fullSegments: SEGMENT_COUNT, partialFraction: 0 }
  const fraction = value - fullSegments
  if (fraction <= 0) return { fullSegments, partialFraction: 0 }
  return {
    fullSegments,
    partialFraction: Math.min(1, Math.max(MINIMUM_PARTIAL_FRACTION, fraction)),
  }
}

const TONE_COLOR = {
  normal: 'var(--mt-accent)',
  warning: 'var(--mt-gauge-warn)',
  critical: 'var(--mt-gauge-crit)',
} as const

export function TickProgressBar({
  percent,
  tone = 'normal',
  height = 9,
}: {
  percent: number | null | undefined
  tone?: 'normal' | 'warning' | 'critical'
  height?: number
}) {
  const fill = tickFill(percent)
  return (
    <div className="mt-tick-bar" style={{ height }}>
      {Array.from({ length: SEGMENT_COUNT }, (_, index) => {
        const fraction =
          index < fill.fullSegments
            ? 1
            : index === fill.fullSegments
              ? fill.partialFraction
              : 0
        return (
          <span key={index} className="mt-tick-cell">
            {fraction > 0 && (
              <span
                className="mt-tick-fill"
                style={{ width: `${fraction * 100}%`, background: TONE_COLOR[tone], display: 'block' }}
              />
            )}
          </span>
        )
      })}
    </div>
  )
}
