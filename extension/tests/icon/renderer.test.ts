import { describe, expect, it } from 'vitest'
import {
  formatIconNumber,
  ringFill,
  segmentStartAngle,
  toneForPercent,
  unlitTrackStartAngle,
  unlitTrackSweep,
  verticalBarGeometry,
} from '../../src/icon/renderer'
import { MINIMUM_PARTIAL_FRACTION, tickFill } from '../../src/ui/components/TickProgressBar'

describe('270° ring geometry', () => {
  it('starts each segment 2.2° after the 22.5° cell boundary', () => {
    expect(segmentStartAngle(0)).toBeCloseTo(137.2, 6)
    expect(segmentStartAngle(11)).toBeCloseTo(137.2 + 11 * 22.5, 6)
  })

  it('fills twelve cells and leaves a continuous unlit track', () => {
    expect(ringFill(0)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })
    expect(unlitTrackSweep(ringFill(0))).toBeCloseTo(402.8 - segmentStartAngle(0), 6)
    expect(ringFill(100)).toEqual({ fullSegments: 12, partialSweepDegrees: 0 })
    expect(unlitTrackSweep(ringFill(100))).toBe(0)

    const half = ringFill(50)
    expect(half.fullSegments).toBe(6)
    expect(half.partialSweepDegrees).toBe(0)
    expect(unlitTrackStartAngle(half)).toBeCloseTo(segmentStartAngle(6), 6)
    expect(unlitTrackSweep(half)).toBeCloseTo(402.8 - segmentStartAngle(6), 6)
  })

  it('enforces the 1.5° minimum partial sweep', () => {
    expect(ringFill(0.5).partialSweepDegrees).toBeCloseTo(1.5, 6)
    expect(ringFill(1).partialSweepDegrees).toBeCloseTo(2.172, 6)
    expect(ringFill(99).partialSweepDegrees).toBeCloseTo(0.88 * 18.1, 6)
  })

  it('formats neutral numerals and honors hide-units', () => {
    expect(formatIconNumber(16.4, false)).toBe('16%')
    expect(formatIconNumber(16.4, true)).toBe('16')
    expect(toneForPercent(79)).toBe('normal')
    expect(toneForPercent(80)).toBe('warning')
    expect(toneForPercent(95)).toBe('critical')
  })
})

describe('vertical toolbar bar geometry', () => {
  it('fills from the bottom edge in proportion to usage', () => {
    const empty = verticalBarGeometry(16, 0)
    expect(empty.fillHeight).toBe(0)

    const half = verticalBarGeometry(16, 50)
    expect(half.fillHeight).toBe(Math.round(half.height * 0.5))

    const full = verticalBarGeometry(16, 100)
    expect(full.fillHeight).toBe(full.height)

    const clipped = verticalBarGeometry(16, 140)
    expect(clipped.fillHeight).toBe(clipped.height)
  })

  it('keeps a two-pixel minimum so any usage stays visible', () => {
    expect(verticalBarGeometry(16, 1).fillHeight).toBe(2)
    expect(verticalBarGeometry(32, 2).fillHeight).toBeGreaterThanOrEqual(2)
  })

  it('centers a capsule and scales with the icon size', () => {
    const small = verticalBarGeometry(16, 50)
    const large = verticalBarGeometry(32, 50)
    expect(Math.abs(small.x * 2 + small.width - 16)).toBeLessThanOrEqual(1)
    expect(Math.abs(large.x * 2 + large.width - 32)).toBeLessThanOrEqual(1)
    expect(large.width).toBeGreaterThan(small.width)
    expect(small.radius).toBeCloseTo(small.width / 2, 6)
  })
})

describe('12-cell tick bar', () => {
  it('fills floor(percent×12) cells plus a minimum partial cell', () => {
    expect(MINIMUM_PARTIAL_FRACTION).toBe(0.083)
    expect(tickFill(0)).toEqual({ fullSegments: 0, partialFraction: 0 })
    expect(tickFill(41).fullSegments).toBe(4)
    expect(tickFill(41).partialFraction).toBeCloseTo(0.92, 6)
    expect(tickFill(41.7).fullSegments).toBe(5)
    expect(tickFill(0.5).partialFraction).toBe(0.083)
    expect(tickFill(100)).toEqual({ fullSegments: 12, partialFraction: 0 })
  })
})
