import { clampPercent } from '../../domain/health'

export const FOCUS_RING_GEOMETRY = {
  viewBox: 64,
  center: 32,
  segmentCount: 12,
  arcStartAngle: 135,
  arcSweepAngle: 270,
  segmentSweepAngle: 18.1,
  segmentGapDegrees: 2.2,
  minPartialSweepAngle: 1.5,
  bezelRadius: 31.4,
  segmentRadius: 26,
  hubRadius: 17.2,
  segmentStroke: 6,
  hairline: 0.9,
} as const

export interface RingFill {
  fullSegments: number
  partialSweepDegrees: number
}

export function ringFill(percent: number | null | undefined): RingFill {
  const value = (clampPercent(percent ?? 0) / 100) * FOCUS_RING_GEOMETRY.segmentCount
  const fullSegments = Math.min(
    FOCUS_RING_GEOMETRY.segmentCount,
    Math.max(0, Math.floor(value)),
  )
  const fraction = value - fullSegments
  const partialSweepDegrees =
    fullSegments < FOCUS_RING_GEOMETRY.segmentCount && fraction > 0
      ? Math.min(
          FOCUS_RING_GEOMETRY.segmentSweepAngle,
          Math.max(
            FOCUS_RING_GEOMETRY.minPartialSweepAngle,
            fraction * FOCUS_RING_GEOMETRY.segmentSweepAngle,
          ),
        )
      : 0
  return { fullSegments, partialSweepDegrees }
}

export function segmentStartAngle(index: number): number {
  return (
    FOCUS_RING_GEOMETRY.arcStartAngle +
    index * (FOCUS_RING_GEOMETRY.arcSweepAngle / FOCUS_RING_GEOMETRY.segmentCount) +
    FOCUS_RING_GEOMETRY.segmentGapDegrees
  )
}

export function unlitTrackStartAngle(fill: RingFill): number {
  return segmentStartAngle(fill.fullSegments) + fill.partialSweepDegrees
}

export function unlitTrackSweep(fill: RingFill): number {
  if (fill.fullSegments >= FOCUS_RING_GEOMETRY.segmentCount) return 0
  return (
    FOCUS_RING_GEOMETRY.arcStartAngle +
    FOCUS_RING_GEOMETRY.arcSweepAngle -
    FOCUS_RING_GEOMETRY.segmentGapDegrees -
    unlitTrackStartAngle(fill)
  )
}

export function arcPath(
  cx: number,
  cy: number,
  radius: number,
  startDegrees: number,
  sweepDegrees: number,
): string {
  const start = (startDegrees * Math.PI) / 180
  const end = ((startDegrees + sweepDegrees) * Math.PI) / 180
  const x1 = cx + radius * Math.cos(start)
  const y1 = cy + radius * Math.sin(start)
  const x2 = cx + radius * Math.cos(end)
  const y2 = cy + radius * Math.sin(end)
  const largeArc = Math.abs(sweepDegrees) > 180 ? 1 : 0
  return `M ${x1.toFixed(2)} ${y1.toFixed(2)} A ${radius.toFixed(2)} ${radius.toFixed(2)} 0 ${largeArc} 1 ${x2.toFixed(2)} ${y2.toFixed(2)}`
}

export type GaugeTone = 'normal' | 'warning' | 'critical'

export interface FocusRingGaugeProps {
  percent: number | null | undefined
  tone?: GaugeTone
  size?: number
}

const TONE_COLOR: Record<GaugeTone, string> = {
  normal: 'var(--mt-accent)',
  warning: 'var(--mt-gauge-warn)',
  critical: 'var(--mt-gauge-crit)',
}

/** 270° 12-segment ring with a single continuous unlit track. */
export function FocusRingGauge({ percent, tone = 'normal', size = 36 }: FocusRingGaugeProps) {
  const fill = ringFill(percent)
  const g = FOCUS_RING_GEOMETRY
  const litColor = TONE_COLOR[tone]
  const rounded = Math.round(clampPercent(percent ?? 0))

  return (
    <span
      className="mt-ring-gauge"
      style={{ width: size, height: size, position: 'relative', display: 'inline-flex', flexShrink: 0 }}
    >
      <svg width={size} height={size} viewBox={`0 0 ${g.viewBox} ${g.viewBox}`} role="img" aria-label={`${rounded}%`}>
        <circle
          cx={g.center}
          cy={g.center}
          r={g.bezelRadius}
          fill="var(--mt-tile)"
          stroke="var(--mt-border)"
          strokeWidth={g.hairline}
        />
        {unlitTrackSweep(fill) > 0 && (
          <path
            d={arcPath(g.center, g.center, g.segmentRadius, unlitTrackStartAngle(fill), unlitTrackSweep(fill))}
            fill="none"
            stroke="var(--mt-ring-track)"
            strokeWidth={g.segmentStroke}
            strokeLinecap="round"
          />
        )}
        {Array.from({ length: fill.fullSegments }, (_, index) => (
          <path
            key={`seg-${index}`}
            d={arcPath(g.center, g.center, g.segmentRadius, segmentStartAngle(index), g.segmentSweepAngle)}
            fill="none"
            stroke={litColor}
            strokeWidth={g.segmentStroke}
            strokeLinecap="round"
          />
        ))}
        {fill.partialSweepDegrees > 0 && (
          <path
            d={arcPath(g.center, g.center, g.segmentRadius, segmentStartAngle(fill.fullSegments), fill.partialSweepDegrees)}
            fill="none"
            stroke={litColor}
            strokeWidth={g.segmentStroke}
            strokeLinecap="round"
          />
        )}
        <circle
          cx={g.center}
          cy={g.center}
          r={g.hubRadius}
          fill="var(--mt-card)"
          stroke="var(--mt-border)"
          strokeWidth={g.hairline}
        />
      </svg>
      <span
        aria-hidden="true"
        className="mt-mono"
        style={{
          position: 'absolute',
          inset: 0,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          fontSize: size <= 36 ? 9 : 11,
          fontWeight: 700,
          color: 'var(--mt-ink)',
          fontVariantNumeric: 'tabular-nums',
        }}
      >
        {rounded}%
      </span>
    </span>
  )
}
