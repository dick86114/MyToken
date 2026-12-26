import type { ThemePalette } from '../theme/palettes'
import { blendHex } from '../utils/color'
import {
  clampPercent,
  gaugeToneColor,
  toneForPercent,
  type GaugeTone,
} from './FocusRingGauge'

export interface MetricProgressBarViewProps {
  percent: number | null | undefined
  palette: ThemePalette
  tone?: GaugeTone
  ariaLabel?: string
  /** Optional track colour override (ledger uses the shared --mt-track token). */
  trackColor?: string
}

/**
 * Full-density horizontal progress bar, mirroring the macOS popover metric
 * bar: capsule track derived from the palette tokens and a tone-coloured fill.
 */
export function MetricProgressBarView({
  percent,
  palette,
  tone,
  ariaLabel,
  trackColor,
}: MetricProgressBarViewProps) {
  const clamped = clampPercent(percent)
  const rounded = Math.round(clamped)
  const resolvedTone = tone ?? toneForPercent(percent)
  const fillColor = gaugeToneColor(percent, tone, palette)
  const resolvedTrackColor = trackColor ?? blendHex(palette.sub, palette.card, 0.28)

  return (
    <div
      className="metric-progress-track h-1.5 w-full overflow-hidden rounded-full"
      style={{ background: resolvedTrackColor }}
      role="progressbar"
      aria-label={ariaLabel}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={rounded}
      data-metric-progress-bar
      data-tone={resolvedTone}
    >
      <div
        className="metric-progress-fill h-full rounded-full"
        style={{ width: `${clamped}%`, background: fillColor }}
        data-metric-progress-fill
      />
    </div>
  )
}
