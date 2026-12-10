import { describe, expect, it } from 'vitest'
import {
  ICON_COLOR_SCHEMES,
  iconThemeIsDark,
  isIconColorScheme,
  normalizeIconColorScheme,
  resolveIconTheme,
  shouldRedrawForSystemTheme,
} from '../../src/icon/theme'
import { TOOLBAR_PALETTES, toolbarPalette } from '../../src/icon/renderer'

/** Relative luminance of an #rrggbb color (WCAG). */
function luminance(hex: string): number {
  const value = hex.replace('#', '')
  const channels = [0, 2, 4].map((offset) => parseInt(value.slice(offset, offset + 2), 16) / 255)
  const linear = channels.map((channel) =>
    channel <= 0.03928 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4,
  )
  return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
}

function contrast(a: string, b: string): number {
  const [light, dark] = [luminance(a), luminance(b)].sort((x, y) => y - x)
  return (light + 0.05) / (dark + 0.05)
}

describe('toolbar color-scheme resolution', () => {
  it('follows the system scheme by default', () => {
    expect(resolveIconTheme('system', false)).toBe('light')
    expect(resolveIconTheme('system', true)).toBe('dark')
    expect(iconThemeIsDark('system', true)).toBe(true)
    expect(iconThemeIsDark('system', false)).toBe(false)
  })

  it('lets a manual light/dark choice override the system', () => {
    expect(resolveIconTheme('light', true)).toBe('light')
    expect(iconThemeIsDark('light', true)).toBe(false)
    expect(resolveIconTheme('dark', false)).toBe('dark')
    expect(iconThemeIsDark('dark', false)).toBe(true)
  })

  it('normalizes persisted values and exposes the allowed set', () => {
    expect(ICON_COLOR_SCHEMES).toEqual(['system', 'light', 'dark'])
    expect(isIconColorScheme('dark')).toBe(true)
    expect(isIconColorScheme('auto')).toBe(false)
    expect(normalizeIconColorScheme(undefined)).toBe('system')
    expect(normalizeIconColorScheme('sepia')).toBe('system')
    expect(normalizeIconColorScheme('light')).toBe('light')
  })

  it('redraws on a system flip only while following the system', () => {
    expect(shouldRedrawForSystemTheme('system', false, true)).toBe(true)
    expect(shouldRedrawForSystemTheme('system', true, false)).toBe(true)
    expect(shouldRedrawForSystemTheme('system', true, true)).toBe(false)
    expect(shouldRedrawForSystemTheme('light', false, true)).toBe(false)
    expect(shouldRedrawForSystemTheme('dark', true, false)).toBe(false)
  })
})

describe('inverted toolbar palette', () => {
  it('paints light ink on the dark toolbar and near-black ink on the light one', () => {
    const light = toolbarPalette(false)
    const dark = toolbarPalette(true)
    expect(light.ink).toBe(TOOLBAR_PALETTES.light.ink)
    expect(dark.ink).toBe(TOOLBAR_PALETTES.dark.ink)
    expect(luminance(light.ink)).toBeLessThan(0.02)
    expect(luminance(dark.ink)).toBeGreaterThan(0.9)
    expect(contrast(light.ink, '#FFFFFF')).toBeGreaterThan(10)
    expect(contrast(dark.ink, '#202124')).toBeGreaterThan(10)
  })

  it('flips the bar/ring well: dark low-alpha on light, light low-alpha on dark', () => {
    expect(TOOLBAR_PALETTES.light.track).toMatch(/rgba\(17, 19, 24/)
    expect(TOOLBAR_PALETTES.dark.track).toMatch(/rgba\(247, 248, 250/)
    expect(TOOLBAR_PALETTES.light.track).not.toBe(TOOLBAR_PALETTES.dark.track)
  })

  it('keeps every health fill readable on both toolbars', () => {
    for (const [theme, backdrop] of [
      ['light', '#FFFFFF'],
      ['dark', '#202124'],
    ] as const) {
      const palette = toolbarPalette(theme === 'dark')
      for (const color of [palette.accent, palette.warning, palette.critical]) {
        expect(contrast(color, backdrop)).toBeGreaterThanOrEqual(3)
      }
    }
  })
})
