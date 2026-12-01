import { describe, expect, it } from 'vitest'
import {
  THEMES,
  THEME_IDS,
  THEME_TOKEN_KEYS,
  isAppearance,
  isDensity,
  isThemeId,
  paletteFor,
  paletteVariables,
  resolveMode,
} from './palettes'
import { blendHex, hexToRgba, parseHexColor } from '../utils/color'

const COLOR_PATTERN = /^(#[0-9a-fA-F]{3,8}|rgba?\([^)]*\))$/

describe('seven cross-platform themes', () => {
  it('contains exactly the seven AppThemeFamily ids', () => {
    expect(THEME_IDS).toEqual([
      'default',
      'amber',
      'obsidian',
      'fjord',
      'celadon',
      'sand',
      'iris',
    ])
    expect(Object.keys(THEMES)).toHaveLength(7)
  })

  it.each(THEME_IDS)('%s exposes complete light and dark tokens', (themeId) => {
    const theme = THEMES[themeId]
    for (const mode of ['light', 'dark'] as const) {
      const palette = theme[mode]
      for (const key of THEME_TOKEN_KEYS) {
        expect(palette[key], `${themeId}.${mode}.${key}`).toBeTruthy()
        expect(palette[key], `${themeId}.${mode}.${key}`).toMatch(COLOR_PATTERN)
      }
    }
    expect(theme.light.accent).not.toBe(theme.dark.accent)
    expect(theme.light.bg).not.toBe(theme.dark.bg)
  })

  it('matches the locked design tokens', () => {
    expect(THEMES.default.light.bg).toBe('#F4F6FA')
    expect(THEMES.default.light.accent).toBe('#0A7AFF')
    expect(THEMES.default.dark.card).toBe('#121821')
    expect(THEMES.default.dark.accent).toBe('#3B82F6')
    expect(THEMES.amber.light.accent).toBe('#D49A2A')
    expect(THEMES.amber.dark.accent).toBe('#E2B960')
    expect(THEMES.obsidian.light.accent).toBe('#1F232B')
    expect(THEMES.fjord.light.accent).toBe('#265894')
    expect(THEMES.fjord.dark.tileSolid).toBe('#192B40')
    expect(THEMES.celadon.light.accent).toBe('#266D55')
    expect(THEMES.sand.dark.accent).toBe('#C89E6E')
    expect(THEMES.iris.light.accent).toBe('#54479C')
  })

  it('keeps light cards white and dark cards theme-specific', () => {
    for (const themeId of THEME_IDS) {
      expect(THEMES[themeId].light.card).toBe('#FFFFFF')
      expect(THEMES[themeId].dark.card).toMatch(/^#[0-9A-F]{6}$/)
    }
  })

  it('maps every token to a CSS custom property', () => {
    const variables = paletteVariables(THEMES.fjord.light)
    expect(Object.keys(variables)).toHaveLength(THEME_TOKEN_KEYS.length)
    expect(variables['--mt-bg']).toBe('#EDF3FA')
    expect(variables['--mt-washTop']).toBe('#D8E5F5')
    expect(variables['--mt-badgeFg']).toBe('#FFFFFF')
  })
})

describe('appearance resolution', () => {
  it('resolves system/light/dark', () => {
    expect(resolveMode('system', true)).toBe('dark')
    expect(resolveMode('system', false)).toBe('light')
    expect(resolveMode('light', true)).toBe('light')
    expect(resolveMode('dark', false)).toBe('dark')
  })

  it('validates stored values', () => {
    expect(isThemeId('iris')).toBe(true)
    expect(isThemeId('unknown')).toBe(false)
    expect(isAppearance('system')).toBe(true)
    expect(isAppearance('auto')).toBe(false)
    expect(isDensity('compact')).toBe(true)
    expect(isDensity('dense')).toBe(false)
    expect(paletteFor('sand', 'dark').accent).toBe('#C89E6E')
  })
})

describe('gauge tick colour', () => {
  it('composites the accent at 42% over the card colour', () => {
    expect(blendHex('#0A7AFF', '#FFFFFF', 0.42)).toBe('rgb(152,199,255)')
    expect(blendHex('#3B82F6', '#121821', 0.42)).toBe('rgb(35,69,122)')
  })

  it('returns opaque rgb so decals do not tint unlit ticks', () => {
    expect(blendHex('#265894', '#FFFFFF', 0.42)).toMatch(/^rgb\(\d+,\d+,\d+\)$/)
  })

  it('parses hex and rgba helpers', () => {
    expect(parseHexColor('#abc')).toEqual({ r: 170, g: 187, b: 204 })
    expect(parseHexColor('rgba(0,0,0,0.1)')).toBeNull()
    expect(hexToRgba('#0A7AFF', 0.12)).toBe('rgba(10,122,255,0.12)')
  })
})
