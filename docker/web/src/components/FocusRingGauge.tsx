import { blendHex } from '../utils/color'
import type { ThemePalette } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'

/**
 * FocusRingGeometry, byte-for-byte aligned with
 * RoutinUsage/Views/FocusRingGauge.swift and the locked UI design:
 * viewBox 0 0 64 64, 12 segments over a 270° arc starting at 135°.
 */
export const FOCUS_RING_GEOMETRY = {
  viewBox: 64,
  center: 32,
  segmentCount: 12,
  arcStartAngle: 135,
  arcSweepAngle: 270,
  segmentSweepAngle: 18.1,
  segmentGapDegrees: 2.2,
  bezelRadius: 31.4,
  segmentRadius: 26,
  hubRadius: 17.2,
  segmentStroke: 6,
  hairline: 0.9,
  segmentHighlightRadius: 27.4,
  segmentHighlightSweepAngle: 15.1,
  segmentHighlightInsetDegrees: 1.5,
} as const

export type GaugeTone = 'normal' | 'warning' | 'critical'

export const GAUGE_WARNING_COLOR = '#D9932E'
export const GAUGE_CRITICAL_COLOR = '#E15B5B'
export const GAUGE_WARNING_PERCENT = 80
export const GAUGE_CRITICAL_PERCENT = 95

export function clampPercent(percent: number | null | undefined): number {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) return 0
  return Math.min(100, Math.max(0, percent))
}

/**
 * lit = max(1, round(clamp(p, 0, 100) / 100 * 12)); zero or non-finite → 0.
 */
export function litSegmentCount(percent: number | null | undefined): number {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) return 0
  const clamped = clampPercent(percent)
  if (clamped <= 0) return 0
  return Math.max(1, Math.round((clamped / 100) * FOCUS_RING_GEOMETRY.segmentCount))
}

/** 135° + i × 22.5° + 2.2° (0° at 3 o'clock, clockwise, as in SwiftUI). */
export function segmentStartAngle(index: number): number {
  const { arcStartAngle, arcSweepAngle, segmentCount, segmentGapDegrees } = FOCUS_RING_GEOMETRY
  return arcStartAngle + index * (arcSweepAngle / segmentCount) + segmentGapDegrees
}

export function toneForPercent(percent: number | null | undefined): GaugeTone {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) return 'normal'
  if (percent >= GAUGE_CRITICAL_PERCENT) return 'critical'
  if (percent >= GAUGE_WARNING_PERCENT) return 'warning'
  return 'normal'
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

export interface FocusRingGaugeViewProps {
  percent: number | null | undefined
  palette: ThemePalette
  tone?: GaugeTone
  /** Rendered size in px; cards must be >= 52. */
  size?: number
}

export function FocusRingGaugeView({
  percent,
  palette,
  tone,
  size = 52,
}: FocusRingGaugeViewProps) {
  const clamped = clampPercent(percent)
  const lit = litSegmentCount(percent)
  const resolvedTone = tone ?? toneForPercent(percent)
  const litColor =
    resolvedTone === 'warning'
      ? GAUGE_WARNING_COLOR
      : resolvedTone === 'critical'
        ? GAUGE_CRITICAL_COLOR
        : palette.accent
  const tickColor = blendHex(palette.accent, palette.card, 0.42)
  const g = FOCUS_RING_GEOMETRY
  const hubShadowRadius = g.hubRadius - g.hairline * 0.6
  const rounded = Math.round(clamped)

  return (
    <span
      className="relative inline-flex shrink-0 items-center justify-center"
      style={{ width: size, height: size }}
    >
      <svg
        width={size}
        height={size}
        viewBox={`0 0 ${g.viewBox} ${g.viewBox}`}
        role="img"
        aria-label={`${rounded}%`}
        data-focus-ring
      >
        {/* Layer 1: bezel + top highlight + bottom shade */}
        <circle
          cx={g.center}
          cy={g.center}
          r={g.bezelRadius}
          fill={palette.tileSolid}
          stroke={palette.border}
          strokeWidth={g.hairline}
          data-bezel
        />
        <path
          d={arcPath(g.center, g.center, g.bezelRadius, 200, 140)}
          fill="none"
          stroke={palette.card}
          strokeOpacity={0.7}
          strokeWidth={g.hairline}
          strokeLinecap="round"
        />
        <path
          d={arcPath(g.center, g.center, g.bezelRadius, 22, 136)}
          fill="none"
          stroke={palette.ink}
          strokeOpacity={0.08}
          strokeWidth={g.hairline}
          strokeLinecap="round"
        />

        {/* Layer 2: 12 ticks, lit first → unlit, with highlight arcs */}
        {Array.from({ length: g.segmentCount }, (_, index) => {
          const start = segmentStartAngle(index)
          const isLit = index < lit
          return (
            <path
              key={`segment-${index}`}
              d={arcPath(g.center, g.center, g.segmentRadius, start, g.segmentSweepAngle)}
              fill="none"
              stroke={isLit ? litColor : tickColor}
              strokeWidth={g.segmentStroke}
              strokeLinecap="round"
              data-focus-segment
              data-segment-index={index}
              data-lit={isLit ? 'true' : 'false'}
            />
          )
        })}
        {Array.from({ length: lit }, (_, index) => {
          const start = segmentStartAngle(index) + g.segmentHighlightInsetDegrees
          return (
            <path
              key={`highlight-${index}`}
              d={arcPath(
                g.center,
                g.center,
                g.segmentHighlightRadius,
                start,
                g.segmentHighlightSweepAngle,
              )}
              fill="none"
              stroke={palette.card}
              strokeOpacity={0.55}
              strokeWidth={g.hairline}
              strokeLinecap="round"
              data-focus-highlight
            />
          )
        })}

        {/* Layer 3: hub + inner shadow */}
        <circle
          cx={g.center}
          cy={g.center}
          r={g.hubRadius}
          fill={palette.card}
          stroke={palette.border}
          strokeWidth={g.hairline}
          data-hub
        />
        <path
          d={arcPath(g.center, g.center, hubShadowRadius, 150, 240)}
          fill="none"
          stroke={palette.ink}
          strokeOpacity={0.1}
          strokeWidth={g.hairline}
          strokeLinecap="round"
        />
      </svg>
      <span
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 flex items-center justify-center font-mono text-xs font-bold tabular-nums"
        style={{ color: palette.ink }}
      >
        {rounded}%
      </span>
    </span>
  )
}

/** Theme-bound wrapper used by cards and the inspector. */
export function FocusRingGauge(props: Omit<FocusRingGaugeViewProps, 'palette'>) {
  const { palette } = useTheme()
  return <FocusRingGaugeView {...props} palette={palette} />
}
