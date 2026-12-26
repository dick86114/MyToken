import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { StatusPill, statusPillLabel, statusPillTone } from './StatusPill'

describe('StatusPill', () => {
  it('renders readable labels for all six health states', () => {
    const cases = [
      { status: 'normal', label: '正常', tone: 'ok' },
      { status: 'warning', label: '预警', tone: 'warn' },
      { status: 'critical', label: '超限', tone: 'crit' },
      { status: 'auth_failed', label: '认证失效', tone: 'crit' },
      { status: 'stale', label: '已陈旧', tone: 'warn' },
      { status: 'disabled', label: '已停用', tone: 'grey' },
    ] as const

    for (const entry of cases) {
      const html = renderToStaticMarkup(<StatusPill status={entry.status} />)
      expect(html).toContain('class="status-pill"')
      expect(html).toContain(`data-tone="${entry.tone}"`)
      expect(html).toContain(`data-health-status="${entry.status}"`)
      expect(html).toContain(`<span>${entry.label}</span>`)
      expect(html).toContain('<i aria-hidden="true"></i>')
      expect(statusPillLabel(entry.status)).toBe(entry.label)
      expect(statusPillTone(entry.status)).toBe(entry.tone)
    }
  })

  it('keeps critical and auth_failed visually distinct from normal by text, not colour alone', () => {
    expect(statusPillLabel('critical')).not.toBe(statusPillLabel('normal'))
    expect(statusPillLabel('auth_failed')).not.toBe(statusPillLabel('critical'))
    expect(statusPillLabel('auth_failed')).not.toBe(statusPillLabel('warning'))
  })

  it('falls back to the normal state for unknown statuses', () => {
    expect(statusPillLabel('something_new')).toBe('正常')
    expect(statusPillTone('something_new')).toBe('ok')
  })
})
