import { blendHex } from '../utils/color'
import type { ThemePalette } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'

/**
 * FocusRingGeometry, byte-for-byte aligned with
 * RoutinUsage/Views/FocusRingGauge.swift, Android UsageRing.kt and the locked
 * UI design: viewBox 0 0 64 64, 12 segments over a 270° arc starting at 135°.
 */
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

/** One ring fill: fully lit segments plus the trailing partial arc. */
export interface RingFill {
  fullSegments: number
  partialSweepDegrees: number
}

/**
 * full = floor(clamp(p, 0, 100) / 100 × 12); the next segment is drawn as a
 * partial arc of clamp(frac × 18.1°, 1.5°, 18.1°). Zero or non-finite → empty.
 * Mirrors FocusRingGeometry.fill (Swift) and UsageRingGeometry.fill (Kotlin).
 */
export function ringFill(percent: number | null | undefined): RingFill {
  const g = FOCUS_RING_GEOMETRY
  const value = (clampPercent(percent) / 100) * g.segmentCount
  const fullSegments = Math.min(g.segmentCount, Math.max(0, Math.floor(value)))
  const fraction = value - fullSegments
  const partialSweepDegrees =
    fullSegments < g.segmentCount && fraction > 0
      ? Math.min(
          g.segmentSweepAngle,
          Math.max(g.minPartialSweepAngle, fraction * g.segmentSweepAngle),
        )
      : 0
  return { fullSegments, partialSweepDegrees }
}

/** 135° + i × 22.5° + 2.2° (0° at 3 o'clock, clockwise, as in SwiftUI). */
export function segmentStartAngle(index: number): number {
  const { arcStartAngle, arcSweepAngle, segmentCount, segmentGapDegrees } = FOCUS_RING_GEOMETRY
  return arcStartAngle + index * (arcSweepAngle / segmentCount) + segmentGapDegrees
}

/** Unlit track starts where the partial arc ends (or at segment 0 when empty). */
export function unlitTrackStartAngle(fill: RingFill): number {
  return segmentStartAngle(fill.fullSegments) + fill.partialSweepDegrees
}

/** Unlit track runs to the last cell's end angle; none when all 12 are lit. */
export function unlitTrackSweep(fill: RingFill): number {
  const { arcStartAngle, arcSweepAngle, segmentGapDegrees, segmentCount } = FOCUS_RING_GEOMETRY
  if (fill.fullSegments >= segmentCount) return 0
  return arcStartAngle + arcSweepAngle - segmentGapDegrees - unlitTrackStartAngle(fill)
}

/** Partial highlight keeps the same 1.5° inset at both ends, or disappears. */
export function partialHighlightSweep(partialSweepDegrees: number): number {
  const g = FOCUS_RING_GEOMETRY
  return Math.min(
    g.segmentHighlightSweepAngle,
    Math.max(0, partialSweepDegrees - 2 * g.segmentHighlightInsetDegrees),
  )
}

export function toneForPercent(percent: number | null | undefined): GaugeTone {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) return 'normal'
  if (percent >= GAUGE_CRITICAL_PERCENT) return 'critical'
  if (percent >= GAUGE_WARNING_PERCENT) return 'warning'
  return 'normal'
}

/**
 * Health accent shared by the focus ring and the full-density progress bar:
 * warning/critical keep their fixed status colours, normal follows the theme
 * accent. An explicit metric tone wins over the percent-derived threshold.
 */
export function gaugeToneColor(
  percent: number | null | undefined,
  tone: GaugeTone | undefined,
  palette: ThemePalette,
): string {
  const resolvedTone = tone ?? toneForPercent(percent)
  if (resolvedTone === 'warning') return GAUGE_WARNING_COLOR
  if (resolvedTone === 'critical') return GAUGE_CRITICAL_COLOR
  return palette.accent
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
  /**
   * Rendered size in px. Standard cards use 52; compact vertical CommandCode
   * cells use 36 so three rings still fit one row without growing the card.
   */
  size?: number
}

export function FocusRingGaugeView({
  percent,
  palette,
  tone,
  size = 52,
}: FocusRingGaugeViewProps) {
  const clamped = clampPercent(percent)
  const fill = ringFill(percent)
  const litColor = gaugeToneColor(percent, tone, palette)
  const tickColor = blendHex(palette.sub, palette.card, 0.28)
  const hubTextClass = size < 44 ? 'text-[9px]' : 'text-xs'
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

        {/* Layer 2: continuous unlit track, then lit full + partial arcs */}
        {fill.fullSegments < g.segmentCount && (
          <path
            d={arcPath(
              g.center,
              g.center,
              g.segmentRadius,
              unlitTrackStartAngle(fill),
              unlitTrackSweep(fill),
            )}
            fill="none"
            stroke={tickColor}
            strokeWidth={g.segmentStroke}
            strokeLinecap="round"
            data-focus-track
            data-track-start={unlitTrackStartAngle(fill).toFixed(2)}
            data-track-sweep={unlitTrackSweep(fill).toFixed(2)}
          />
        )}
        {Array.from({ length: fill.fullSegments }, (_, index) => {
          const start = segmentStartAngle(index)
          return (
            <path
              key={`segment-${index}`}
              d={arcPath(g.center, g.center, g.segmentRadius, start, g.segmentSweepAngle)}
              fill="none"
              stroke={litColor}
              strokeWidth={g.segmentStroke}
              strokeLinecap="round"
              data-focus-segment
              data-segment-index={index}
              data-lit="true"
            />
          )
        })}
        {fill.partialSweepDegrees > 0 && (
          <path
            d={arcPath(
              g.center,
              g.center,
              g.segmentRadius,
              segmentStartAngle(fill.fullSegments),
              fill.partialSweepDegrees,
            )}
            fill="none"
            stroke={litColor}
            strokeWidth={g.segmentStroke}
            strokeLinecap="round"
            data-focus-segment
            data-segment-index={fill.fullSegments}
            data-lit="true"
            data-partial="true"
            data-sweep={fill.partialSweepDegrees.toFixed(2)}
          />
        )}
        {Array.from({ length: fill.fullSegments }, (_, index) => {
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
        {partialHighlightSweep(fill.partialSweepDegrees) > 0 && (
          <path
            d={arcPath(
              g.center,
              g.center,
              g.segmentHighlightRadius,
              segmentStartAngle(fill.fullSegments) + g.segmentHighlightInsetDegrees,
              partialHighlightSweep(fill.partialSweepDegrees),
            )}
            fill="none"
            stroke={palette.card}
            strokeOpacity={0.55}
            strokeWidth={g.hairline}
            strokeLinecap="round"
            data-focus-highlight
            data-partial="true"
          />
        )}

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
        className={`pointer-events-none absolute inset-0 flex items-center justify-center font-mono font-bold tabular-nums ${hubTextClass}`}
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
