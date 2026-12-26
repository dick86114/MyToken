import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { UsageMeter, formatMeterPercent, meterResetTarget } from './UsageMeter'

function renderWithTheme(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 11, 26, 10, 0, 0))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('UsageMeter', () => {
  it('maps percent thresholds to normal/warning/critical tones (80/95)', () => {
    const normal = renderWithTheme(<UsageMeter label="5 小时" percent={79} />)
    expect(normal).toContain('data-tone="normal"')
    expect(normal).toContain('79%')
    expect(normal).not.toContain('data-tone="warning"')

    const warning = renderWithTheme(<UsageMeter label="5 小时" percent={80} />)
    expect(warning).toContain('data-tone="warning"')
    expect(warning).toContain('80%')

    const warningHigh = renderWithTheme(<UsageMeter label="周额度" percent={94} />)
    expect(warningHigh).toContain('data-tone="warning"')

    const critical = renderWithTheme(<UsageMeter label="5 小时" percent={95} />)
    expect(critical).toContain('data-tone="critical"')
    expect(critical).toContain('95%')
  })

  it('lets an explicit metric tone override the percent-derived threshold', () => {
    const markup = renderWithTheme(
      <UsageMeter label="5 小时" percent={32} tone="warning" />,
    )
    expect(markup).toContain('data-tone="warning"')
  })

  it('keeps fractional percents and exposes a labelled progressbar', () => {
    const markup = renderWithTheme(
      <UsageMeter label="每周用量" percent={5.5} resetAt={null} />,
    )
    expect(markup).toContain('5.5%')
    expect(markup).toContain('metric-progress-track h-1.5')
    expect(markup).toContain('role="progressbar"')
    expect(markup).toContain('aria-valuenow="6"')
    expect(markup).toContain('aria-label="每周用量 5.5%"')
    expect(formatMeterPercent(5.5)).toBe('5.5%')
    expect(formatMeterPercent(32)).toBe('32%')
    expect(formatMeterPercent(null)).toBe('—')
  })

  it('renders the reset countdown via formatResetDuration and supports resetInSeconds', () => {
    const resetAt = new Date(2026, 11, 26, 13, 24, 0)
    const markup = renderWithTheme(
      <UsageMeter label="5 小时" percent={32} resetAt={resetAt.toISOString()} />,
    )
    expect(markup).toContain('重置 3h 24m')
    expect(markup).toContain('usage-meter-reset')

    const relative = renderWithTheme(
      <UsageMeter label="周额度" percent={61} resetInSeconds={30 * 60} />,
    )
    expect(relative).toContain('重置 30m')
    expect(
      meterResetTarget(undefined, 1800),
    ).toBe(Date.now() + 1800 * 1000)
  })

  it('shows 无重置周期 when no reset target exists and never renders a countdown clock', () => {
    const markup = renderWithTheme(<UsageMeter label="日额度" percent={12} />)
    expect(markup).toContain('无重置周期')
    expect(markup).not.toContain('重置 ')
    expect(markup).not.toContain('usage-meter-reset" title="重置')
  })

  it('renders the optional detail line with a title', () => {
    const markup = renderWithTheme(
      <UsageMeter
        label="已用"
        percent={28}
        detail="$144.2 / $200"
        labelTitle="已用额度"
      />,
    )
    expect(markup).toContain('usage-meter-detail')
    expect(markup).toContain('$144.2 / $200')
    expect(markup).toContain('title="已用额度"')
    expect(markup).toContain('title="$144.2 / $200"')
  })
})
