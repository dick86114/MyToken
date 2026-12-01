import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import {
  FOCUS_RING_GEOMETRY,
  FocusRingGaugeView,
  arcPath,
  clampPercent,
  litSegmentCount,
  segmentStartAngle,
  toneForPercent,
} from './FocusRingGauge'
import { THEMES } from '../theme/palettes'

const palette = THEMES.default.light
const count = (markup: string, needle: string) => markup.split(needle).length - 1

describe('FocusRingGeometry', () => {
  it('locks the 12-segment 270° arc at 135°', () => {
    expect(FOCUS_RING_GEOMETRY.segmentCount).toBe(12)
    expect(FOCUS_RING_GEOMETRY.arcStartAngle).toBe(135)
    expect(FOCUS_RING_GEOMETRY.arcSweepAngle).toBe(270)
    expect(FOCUS_RING_GEOMETRY.segmentSweepAngle).toBe(18.1)
    expect(FOCUS_RING_GEOMETRY.segmentGapDegrees).toBe(2.2)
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

  it('fills segments with max(1, round(p/100*12))', () => {
    expect(litSegmentCount(null)).toBe(0)
    expect(litSegmentCount(undefined)).toBe(0)
    expect(litSegmentCount(Number.NaN)).toBe(0)
    expect(litSegmentCount(-5)).toBe(0)
    expect(litSegmentCount(0)).toBe(0)
    expect(litSegmentCount(0.1)).toBe(1)
    expect(litSegmentCount(4.1)).toBe(1)
    expect(litSegmentCount(4.2)).toBe(1)
    expect(litSegmentCount(12.5)).toBe(2)
    expect(litSegmentCount(32)).toBe(4)
    expect(litSegmentCount(50)).toBe(6)
    expect(litSegmentCount(79.1)).toBe(9)
    expect(litSegmentCount(80)).toBe(10)
    expect(litSegmentCount(95)).toBe(11)
    expect(litSegmentCount(100)).toBe(12)
    expect(litSegmentCount(150)).toBe(12)
  })

  it('clamps non-finite and out-of-range percentages', () => {
    expect(clampPercent(null)).toBe(0)
    expect(clampPercent(Number.POSITIVE_INFINITY)).toBe(0)
    expect(clampPercent(-10)).toBe(0)
    expect(clampPercent(42)).toBe(42)
    expect(clampPercent(140)).toBe(100)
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
  it('draws exactly 12 segments and lights four at 32%', () => {
    const markup = renderToStaticMarkup(
      <FocusRingGaugeView percent={32} palette={palette} size={52} />,
    )
    expect(markup).toContain('viewBox="0 0 64 64"')
    expect(count(markup, 'data-focus-segment')).toBe(12)
    expect(count(markup, 'data-lit="true"')).toBe(4)
    expect(count(markup, 'data-focus-highlight')).toBe(4)
    expect(markup).toContain('aria-label="32%"')
    expect(markup).toContain('32%')
  })

  it('draws no lit segment for zero or missing percentages', () => {
    const zero = renderToStaticMarkup(<FocusRingGaugeView percent={0} palette={palette} />)
    expect(count(zero, 'data-focus-segment')).toBe(12)
    expect(count(zero, 'data-lit="true"')).toBe(0)
    const missing = renderToStaticMarkup(<FocusRingGaugeView percent={null} palette={palette} />)
    expect(count(missing, 'data-lit="true"')).toBe(0)
    expect(missing).toContain('0%')
  })

  it('lights all twelve segments at 100%', () => {
    const markup = renderToStaticMarkup(<FocusRingGaugeView percent={100} palette={palette} />)
    expect(count(markup, 'data-lit="true"')).toBe(12)
    expect(count(markup, 'data-focus-highlight')).toBe(12)
  })

  it('keeps the three-layer order: bezel, ticks, hub', () => {
    const markup = renderToStaticMarkup(<FocusRingGaugeView percent={50} palette={palette} />)
    const bezel = markup.indexOf('data-bezel')
    const firstSegment = markup.indexOf('data-focus-segment')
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
