import { describe, expect, it } from 'vitest'
import {
  INITIAL_AUTO_SWITCH_STATE,
  RECOVERY_MARGIN,
  evaluateAutoSwitch,
  resolveDisplayStyle,
  type AutoSwitchState,
} from '../../src/icon/autoSwitch'

function feed(
  state: AutoSwitchState,
  percents: number[],
  threshold: number,
): AutoSwitchState {
  return percents.reduce(
    (current, percent) =>
      evaluateAutoSwitch(current, { metricId: 'fiveHour', percent, semantic: 'usedQuota' }, threshold),
    state,
  )
}

describe('toolbar auto-switch hysteresis', () => {
  it('latches at the threshold and holds through 80 → 79 → 78, recovering at 77', () => {
    expect(RECOVERY_MARGIN).toBe(2)
    let state = feed({ ...INITIAL_AUTO_SWITCH_STATE, threshold: 80 }, [79], 80)
    expect(state.switched).toBe(false)

    state = feed(state, [80], 80)
    expect(state.switched).toBe(true)

    state = feed(state, [79], 80)
    expect(state.switched).toBe(true)

    state = feed(state, [78], 80)
    expect(state.switched).toBe(true)

    state = feed(state, [77], 80)
    expect(state.switched).toBe(false)
  })

  it('requires an observed crossing: starting above never switches', () => {
    const state = feed({ ...INITIAL_AUTO_SWITCH_STATE, threshold: 80 }, [96], 80)
    expect(state.switched).toBe(false)
    const next = feed(state, [97], 80)
    expect(next.switched).toBe(false)
    const crossed = feed(feed(next, [79], 80), [81], 80)
    expect(crossed.switched).toBe(true)
  })

  it('0% disables auto switch entirely', () => {
    let state = feed({ ...INITIAL_AUTO_SWITCH_STATE, threshold: 80 }, [10], 0)
    state = feed(state, [100], 0)
    expect(state.switched).toBe(false)
    expect(resolveDisplayStyle('ring', state, 0)).toBe('ring')
  })

  it('threshold edits move the baseline without causing a switch', () => {
    const state = feed({ ...INITIAL_AUTO_SWITCH_STATE, threshold: 80 }, [79], 80)
    const changed = feed(state, [85], 70)
    expect(changed.switched).toBe(false)
    expect(changed.threshold).toBe(70)
  })

  it('an explicit numeric style always wins', () => {
    expect(resolveDisplayStyle('number', INITIAL_AUTO_SWITCH_STATE, 80)).toBe('number')
  })

  it('keeps the vertical bar style until hysteresis switches it to numerals', () => {
    const idle = feed({ ...INITIAL_AUTO_SWITCH_STATE, threshold: 80 }, [40], 80)
    expect(resolveDisplayStyle('bar', idle, 80)).toBe('bar')

    const latched = feed(idle, [80], 80)
    expect(resolveDisplayStyle('bar', latched, 80)).toBe('number')
    expect(resolveDisplayStyle('bar', latched, 0)).toBe('bar')
  })
})
