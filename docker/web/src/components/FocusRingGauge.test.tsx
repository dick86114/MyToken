import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import {
  FOCUS_RING_GEOMETRY,
  FocusRingGaugeView,
  arcPath,
  clampPercent,
  partialHighlightSweep,
  ringFill,
  segmentStartAngle,
  toneForPercent,
  unlitTrackStartAngle,
  unlitTrackSweep,
  type RingFill,
} from './FocusRingGauge'
import { THEMES } from '../theme/palettes'

const palette = THEMES.default.light
const count = (markup: string, needle: string) => markup.split(needle).length - 1
const fillOf = (percent: number) => ringFill(percent)
const expectFill = (percent: number, fullSegments: number, partialSweepDegrees: number) => {
  const fill = fillOf(percent)
  expect(fill.fullSegments, `full @ ${percent}%`).toBe(fullSegments)
  expect(fill.partialSweepDegrees, `partial @ ${percent}%`).toBeCloseTo(partialSweepDegrees, 4)
}
const trackStartOf = (percent: number) => unlitTrackStartAngle(fillOf(percent))
const trackSweepOf = (percent: number) => unlitTrackSweep(fillOf(percent))

describe('FocusRingGeometry', () => {
  it('locks the 12-segment 270° arc at 135°', () => {
    expect(FOCUS_RING_GEOMETRY.segmentCount).toBe(12)
    expect(FOCUS_RING_GEOMETRY.arcStartAngle).toBe(135)
    expect(FOCUS_RING_GEOMETRY.arcSweepAngle).toBe(270)
    expect(FOCUS_RING_GEOMETRY.segmentSweepAngle).toBe(18.1)
    expect(FOCUS_RING_GEOMETRY.segmentGapDegrees).toBe(2.2)
    expect(FOCUS_RING_GEOMETRY.minPartialSweepAngle).toBe(1.5)
    expect(FOCUS_RING_GEOMETRY.bezelRadius).toBe(31.4)
    expect(FOCUS_RING_GEOMETRY.segmentRadius).toBe(26)
    expect(FOCUS_RING_GEOMETRY.hubRadius).toBe(17.2)
    expect(FOCUS_RING_GEOMETRY.segmentStroke).toBe(6)
    expect(FOCUS_RING_GEOMETRY.hairline).toBe(0.9)
    expect(FOCUS_RING_GEOMETRY.segmentHighlightRadius).toBe(27.4)
    expect(FOCUS_RING_GEOMETRY.segmentHighlightSweepAngle).toBe(15.1)
    expect(FOCUS_RING_GEOMETRY.segmentHighlightInsetDegrees).toBe(1.5)
  })

  it('starts segment 0 at 137.2° and segment 11 at 384.7°', () => {
    expect(segmentStartAngle(0)).toBeCloseTo(137.2, 6)
    expect(segmentStartAngle(1)).toBeCloseTo(159.7, 6)
    expect(segmentStartAngle(11)).toBeCloseTo(384.7, 6)
    // Last segment ends 2.2° before the 405° arc end.
    expect(segmentStartAngle(11) + FOCUS_RING_GEOMETRY.segmentSweepAngle).toBeCloseTo(402.8, 6)
  })

  it('fills whole segments and a proportional last arc', () => {
    expect(ringFill(null)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })
    expect(ringFill(undefined)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })
    expect(ringFill(Number.NaN)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })
    expect(ringFill(Number.POSITIVE_INFINITY)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })
    expect(ringFill(-5)).toEqual({ fullSegments: 0, partialSweepDegrees: 0 })

    expectFill(0, 0, 0)
    expectFill(0.1, 0, 1.5)
    expectFill(0.5, 0, 1.5)
    expectFill(3, 0, 6.516)
    expectFill(37, 4, 7.964)
    expectFill(79.6, 9, 9.9912)
    expectFill(99.9, 11, 17.8828)
    expectFill(100, 12, 0)
    expectFill(150, 12, 0)
  })

  it('applies the 1.5° minimum below frac ≈ 0.0829', () => {
    expect(fillOf(0.69).partialSweepDegrees).toBeCloseTo(1.5, 4)
    expect(fillOf(0.7).partialSweepDegrees).toBeCloseTo(1.5204, 4)

    const lastSegmentMin = fillOf(92.357)
    expect(lastSegmentMin.fullSegments).toBe(11)
    expect(lastSegmentMin.partialSweepDegrees).toBeCloseTo(1.5, 4)
    expect(fillOf(92.5).partialSweepDegrees).toBeCloseTo(1.81, 4)
  })

  it('starts the unlit track where the partial arc ends', () => {
    expect(trackStartOf(0)).toBeCloseTo(137.2, 4)
    expect(trackStartOf(0.1)).toBeCloseTo(138.7, 4)
    expect(trackStartOf(3)).toBeCloseTo(143.716, 4)
    expect(trackStartOf(37)).toBeCloseTo(235.164, 4)
    expect(trackStartOf(79.6)).toBeCloseTo(349.6912, 4)
    expect(trackStartOf(99.9)).toBeCloseTo(402.5828, 4)

    expect(trackSweepOf(0)).toBeCloseTo(265.6, 4)
    expect(trackSweepOf(0.1)).toBeCloseTo(264.1, 4)
    expect(trackSweepOf(50)).toBeCloseTo(130.6, 4)
    expect(trackSweepOf(100)).toBe(0)
  })

  it('keeps the track ending on the last cell for every partial fill', () => {
    for (let percent = 0; percent < 100; percent += 0.7) {
      expect(trackStartOf(percent) + trackSweepOf(percent)).toBeCloseTo(402.8, 4)
    }
  })

  it('clamps non-finite and out-of-range percentages', () => {
    expect(clampPercent(null)).toBe(0)
    expect(clampPercent(Number.POSITIVE_INFINITY)).toBe(0)
    expect(clampPercent(-10)).toBe(0)
    expect(clampPercent(42)).toBe(42)
    expect(clampPercent(140)).toBe(100)
  })

  it('insets the partial highlight at both ends', () => {
    expect(partialHighlightSweep(1.5)).toBe(0)
    expect(partialHighlightSweep(6.516)).toBeCloseTo(3.516, 4)
    expect(partialHighlightSweep(18.1)).toBeCloseTo(15.1, 4)
  })

  it('uses warning at 80% and critical at 95%', () => {
    expect(toneForPercent(79.9)).toBe('normal')
    expect(toneForPercent(80)).toBe('warning')
    expect(toneForPercent(94.9)).toBe('warning')
    expect(toneForPercent(95)).toBe('critical')
    expect(toneForPercent(null)).toBe('normal')
  })

  it('renders SVG arc paths with the 0°-at-3-o’clock clockwise convention', () => {
    const path = arcPath(32, 32, 26, 0, 90)
    expect(path).toMatch(/^M 58\.00 32\.00 A 26\.00 26\.00 0 0 1 32\.00 58\.00$/)
    const largeArc = arcPath(32, 32, 17.2 - 0.54, 150, 240)
    expect(largeArc).toContain(' A 16.66 16.66 0 1 1 ')
  })
})

describe('FocusRingGaugeView', () => {
  it('draws a continuous track plus four lit arcs at 32%', () => {
    const markup = renderToStaticMarkup(
      <FocusRingGaugeView percent={32} palette={palette} size={52} />,
    )
    expect(markup).toContain('viewBox="0 0 64 64"')
    // 3 full segments + 1 partial (0.84 × 18.1° ≈ 15.2°).
    expect(count(markup, 'data-focus-track')).toBe(1)
    expect(count(markup, 'data-focus-segment')).toBe(4)
    expect(count(markup, 'data-partial')).toBe(2) // one segment + one highlight
    expect(count(markup, 'data-lit="true"')).toBe(4)
    expect(count(markup, 'data-focus-highlight')).toBe(4)
    expect(markup).toContain('aria-label="32%"')
    expect(markup).toContain('32%')
  })

  it('draws only the unlit track for zero or missing percentages', () => {
    const zero = renderToStaticMarkup(<FocusRingGaugeView percent={0} palette={palette} />)
    expect(count(zero, 'data-focus-track')).toBe(1)
    expect(count(zero, 'data-focus-segment')).toBe(0)
    expect(count(zero, 'data-lit="true"')).toBe(0)
    expect(zero).toContain('data-track-start="137.20"')
    expect(zero).toContain('data-track-sweep="265.60"')
    expect(zero).toContain('0%')

    const missing = renderToStaticMarkup(<FocusRingGaugeView percent={null} palette={palette} />)
    expect(count(missing, 'data-focus-segment')).toBe(0)
    expect(missing).toContain('0%')
  })

  it('gives a tiny non-zero value a visible 1.5° arc', () => {
    const markup = renderToStaticMarkup(<FocusRingGaugeView percent={0.1} palette={palette} />)
    expect(count(markup, 'data-focus-segment')).toBe(1)
    expect(markup).toContain('data-partial="true"')
    expect(markup).toContain('data-sweep="1.50"')
    expect(markup).toContain('data-track-start="138.70"')
    expect(count(markup, 'data-focus-highlight')).toBe(0)
  })

  it('lights all twelve segments and drops the track at 100%', () => {
    const markup = renderToStaticMarkup(<FocusRingGaugeView percent={100} palette={palette} />)
    expect(count(markup, 'data-focus-track')).toBe(0)
    expect(count(markup, 'data-focus-segment')).toBe(12)
    expect(count(markup, 'data-lit="true"')).toBe(12)
    expect(count(markup, 'data-focus-highlight')).toBe(12)
  })

  it('keeps the three-layer order: bezel, ticks, hub', () => {
    const markup = renderToStaticMarkup(<FocusRingGaugeView percent={50} palette={palette} />)
    const bezel = markup.indexOf('data-bezel')
    const firstSegment = markup.indexOf('data-focus-track')
    const hub = markup.indexOf('data-hub')
    expect(bezel).toBeGreaterThanOrEqual(0)
    expect(firstSegment).toBeGreaterThan(bezel)
    expect(hub).toBeGreaterThan(firstSegment)
  })

  it('uses the theme accent for normal ticks and fixed amber/red for alerts', () => {
    const normal = renderToStaticMarkup(<FocusRingGaugeView percent={20} palette={palette} />)
    expect(normal).toContain(palette.accent)
    const warning = renderToStaticMarkup(<FocusRingGaugeView percent={86} palette={palette} />)
    expect(warning).toContain('#D9932E')
    const critical = renderToStaticMarkup(<FocusRingGaugeView percent={96} palette={palette} />)
    expect(critical).toContain('#E15B5B')
  })
})

describe('RingFill type', () => {
  it('exposes the full/partial pair', () => {
    const fill: RingFill = { fullSegments: 4, partialSweepDegrees: 7.964 }
    expect(unlitTrackStartAngle(fill)).toBeCloseTo(235.164, 4)
  })
})
