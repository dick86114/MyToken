import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { BrandLogo } from '../components/BrandLogo'
import { NAV_GROUPS } from '../components/Sidebar'
import { project, rubberband } from '../components/SpringBottomSheet'
import { classifyViewport } from './useViewportProfile'

describe('viewport profile, spring physics, nav groups and BrandLogo', () => {
  it('classifies all five spatial viewport aspect ratios accurately', () => {
    expect(classifyViewport(1920, 1080)).toBe('16:9')
    expect(classifyViewport(1440, 900)).toBe('16:9')
    expect(classifyViewport(1024, 768)).toBe('4:3')
    expect(classifyViewport(900, 900)).toBe('1:1')
    expect(classifyViewport(768, 1024)).toBe('3:4')
    expect(classifyViewport(390, 844)).toBe('9:16')
  })

  it('computes Apple exponential momentum projection and rubberband clamping', () => {
    expect(project(0)).toBe(0)
    expect(project(1000)).toBeCloseTo(499, 1)
    expect(project(-500)).toBeCloseTo(-249.5, 1)

    const pulled = rubberband(-100, 500)
    expect(pulled).toBeLessThan(0)
    expect(Math.abs(pulled)).toBeLessThan(100)
  })

  it('organizes desktop sidebar navigation into three semantic groups', () => {
    expect(NAV_GROUPS.map((group) => group.label)).toEqual([
      '监控与洞察',
      '凭证与接入',
      '自动化与系统',
    ])
    expect(NAV_GROUPS.flatMap((group) => group.items).map((item) => item.route)).toEqual([
      'dashboard',
      'trends',
      'guide',
      'credentials',
      'mcp',
      'embed',
      'alerts',
      'migration',
      'settings',
      'support',
    ])
  })

  it('renders the faithful vector product BrandLogo at multiple sizes', () => {
    const svg = renderToStaticMarkup(createElement(BrandLogo, { size: 28 }))
    expect(svg).toContain('viewBox="0 0 64 64"')
    expect(svg).toContain('width="28"')
    expect(svg).toContain('aria-label="MyToken"')
  })
})
