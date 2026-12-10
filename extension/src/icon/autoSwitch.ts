import type { MenuBarDisplayStyle, NormalizedMetric } from '../domain/types'

/**
 * Toolbar auto-switch hysteresis, ported from
 * `RoutinUsage/Usage/MenuBarStyleAutoSwitchEvaluator.swift`.
 *
 * Once the gauged metric crosses the threshold the numeric style is latched;
 * a small fluctuation back below the threshold must NOT flip the icon back.
 * Recovery requires strictly passing `threshold - recoveryMargin` (80 → 79/78
 * stay numeric, 77 recovers). A threshold of 0 disables auto switching.
 */

export const RECOVERY_MARGIN = 2

export interface AutoSwitchState {
  switched: boolean
  lastPercent: number | null
  lastMetricId: string | null
  threshold: number
}

export type AutoSwitchSemantic = 'usedQuota' | 'remainingQuota'

export interface AutoSwitchSample {
  metricId: string
  percent: number
  semantic: AutoSwitchSemantic
}

export const INITIAL_AUTO_SWITCH_STATE: AutoSwitchState = {
  switched: false,
  lastPercent: null,
  lastMetricId: null,
  threshold: 80,
}

/** samples the displayed percent from a normalized metric. */
export function sampleFromMetric(metric: NormalizedMetric | null): AutoSwitchSample | null {
  if (!metric || metric.usedPercent === null || !Number.isFinite(metric.usedPercent)) return null
  return {
    metricId: metric.id,
    percent: metric.usedPercent,
    semantic: 'usedQuota',
  }
}

export function evaluateAutoSwitch(
  previous: AutoSwitchState,
  current: AutoSwitchSample | null,
  threshold: number,
): AutoSwitchState {
  // 0% means the auto switch is off; clear any latched state.
  if (threshold <= 0) {
    return {
      switched: false,
      lastPercent: current?.percent ?? previous.lastPercent,
      lastMetricId: current?.metricId ?? previous.lastMetricId,
      threshold: 0,
    }
  }
  if (!current) return { ...previous, threshold }

  // A threshold change only moves the baseline; it must not cause a switch.
  if (previous.threshold !== threshold) {
    return {
      switched: previous.switched,
      lastPercent: current.percent,
      lastMetricId: current.metricId,
      threshold,
    }
  }

  // Different metric or first observation: only seed the baseline.
  if (previous.lastPercent === null || previous.lastMetricId !== current.metricId) {
    return {
      switched: previous.switched,
      lastPercent: current.percent,
      lastMetricId: current.metricId,
      threshold,
    }
  }

  if (!previous.switched) {
    const crossed =
      current.semantic === 'remainingQuota'
        ? previous.lastPercent > threshold && current.percent <= threshold
        : previous.lastPercent < threshold && current.percent >= threshold
    return {
      switched: crossed,
      lastPercent: current.percent,
      lastMetricId: current.metricId,
      threshold,
    }
  }

  const recoveryLine = Math.max(0, threshold - RECOVERY_MARGIN)
  const recovered =
    current.semantic === 'remainingQuota'
      ? current.percent > Math.min(100, threshold + RECOVERY_MARGIN)
      : current.percent < recoveryLine || (recoveryLine === 0 && current.percent <= 0)
  return {
    switched: !recovered,
    lastPercent: current.percent,
    lastMetricId: current.metricId,
    threshold,
  }
}

export function isAutoSwitchEnabled(threshold: number): boolean {
  return threshold > 0
}

/**
 * The style actually painted: an explicit solid-numeral style wins, otherwise
 * the configured style (ring or vertical bar) holds until hysteresis switches
 * it to the numeral.
 */
export function resolveDisplayStyle(
  style: MenuBarDisplayStyle,
  state: AutoSwitchState,
  threshold: number,
): MenuBarDisplayStyle {
  if (style === 'number') return 'number'
  if (!isAutoSwitchEnabled(threshold)) return style
  return state.switched ? 'number' : style
}
