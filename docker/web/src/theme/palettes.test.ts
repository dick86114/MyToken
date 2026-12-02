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
import {
  BACKGROUND_MATERIALS,
  MATERIAL_DEFINITIONS,
  isBackgroundMaterial,
  materialCanvasVariables,
  materialThumbnailStyle,
  normalizeBackgroundMaterial,
} from './materials'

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
    expect(THEMES.default.name).toBe('默认')
    expect(THEMES.default.light.bg).toBe('#F5F6F8')
    expect(THEMES.default.light.card).toBe('#FFFFFF')
    expect(THEMES.default.light.accent).toBe('#0071E3')
    expect(THEMES.default.dark.bg).toBe('#121418')
    expect(THEMES.default.dark.card).toBe('#1B1E24')
    expect(THEMES.default.dark.popover).toBe('#252931')
    expect(THEMES.default.dark.ink).toBe('#E6E8EC')
    expect(THEMES.default.dark.accent).toBe('#3B8BF5')
    expect(THEMES.amber.light.accent).toBe('#B57816')
    expect(THEMES.amber.dark.accent).toBe('#DFA946')
    expect(THEMES.obsidian.light.accent).toBe('#1F242D')
    expect(THEMES.obsidian.dark.accent).toBe('#D6DBE4')
    expect(THEMES.fjord.light.accent).toBe('#235A96')
    expect(THEMES.fjord.dark.tileSolid).toBe('#20242C')
    expect(THEMES.fjord.dark.accent).toBe('#5D9EE2')
    expect(THEMES.celadon.light.accent).toBe('#1F6E54')
    expect(THEMES.celadon.dark.accent).toBe('#4FB58F')
    expect(THEMES.sand.light.accent).toBe('#825A34')
    expect(THEMES.sand.dark.accent).toBe('#CFA270')
    expect(THEMES.iris.light.accent).toBe('#5949A6')
    expect(THEMES.iris.dark.accent).toBe('#988AE8')
  })

  it('keeps light cards white and dark cards theme-specific', () => {
    for (const themeId of THEME_IDS) {
      expect(THEMES[themeId].light.card).toBe('#FFFFFF')
      expect(THEMES[themeId].dark.card).toMatch(/^#[0-9A-F]{6}$/)
    }
  })

  it('maps every token to a CSS custom property', () => {
    const variables = paletteVariables(THEMES.fjord.light)
    expect(THEME_TOKEN_KEYS).toHaveLength(20)
    expect(Object.keys(variables)).toHaveLength(THEME_TOKEN_KEYS.length)
    expect(variables['--mt-bg']).toBe('#F5F6F8')
    expect(variables['--mt-washTop']).toBe('#F5F6F8')
    expect(variables['--mt-badgeFg']).toBe('#FFFFFF')
    expect(variables['--mt-accent-fg']).toBe('#FFFFFF')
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
    expect(paletteFor('sand', 'dark').accent).toBe('#CFA270')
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

describe('background materials', () => {
  it('defines all five supported materials and validates/migrates values', () => {
    expect(BACKGROUND_MATERIALS).toEqual([
      'solid',
      'cottonPaper',
      'brushedAluminum',
      'liquidGlass',
      'crumpledPaper',
    ])
    expect(MATERIAL_DEFINITIONS.map((m) => m.name)).toEqual([
      '纯色',
      '棉纸',
      '拉丝铝',
      '液态玻璃',
      '纸张褶皱',
    ])
    expect(isBackgroundMaterial('liquidGlass')).toBe(true)
    expect(isBackgroundMaterial('glass')).toBe(false)
    expect(normalizeBackgroundMaterial('paper')).toBe('cottonPaper')
    expect(normalizeBackgroundMaterial('metal')).toBe('brushedAluminum')
    expect(normalizeBackgroundMaterial('crease')).toBe('crumpledPaper')
    expect(normalizeBackgroundMaterial('unknown')).toBeUndefined()
  })

  it.each(BACKGROUND_MATERIALS)('produces valid light and dark styles for %s', (material) => {
    for (const mode of ['light', 'dark'] as const) {
      const vars = materialCanvasVariables(material, mode, '#0071E3')
      expect(vars['--mt-canvas-bg']).toBeTruthy()
      expect(vars['--mt-accent-rgb']).toBe('0, 113, 227')
      const thumb = materialThumbnailStyle(material, mode, '#0071E3')
      expect(thumb.backgroundColor || thumb.backgroundImage).toBeTruthy()
    }
  })
})
