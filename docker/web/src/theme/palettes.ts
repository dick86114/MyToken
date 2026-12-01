/**
 * Seven cross-platform palettes shared with the macOS app.
 *
 * Surface hierarchy uses neutral Soft White (light) and Carbon Gray (dark)
 * canvases so theme accents tint controls, gauges and active indicators
 * without washing the background in saturated colour. Theme ids reuse
 * AppThemeFamily.rawValue so a ConfigurationBackupV1 import maps 1:1.
 */

export const THEME_IDS = [
  'default',
  'amber',
  'obsidian',
  'fjord',
  'celadon',
  'sand',
  'iris',
] as const

export type ThemeId = (typeof THEME_IDS)[number]

export type Appearance = 'system' | 'light' | 'dark'
export type ResolvedMode = 'light' | 'dark'
export type CardDensity = 'full' | 'compact'

export interface ThemePalette {
  bg: string
  sidebar: string
  washTop: string
  washBot: string
  card: string
  tile: string
  /** Opaque tile colour used under the FocusRingGauge bezel. */
  tileSolid: string
  popover: string
  border: string
  borderStrong: string
  ink: string
  sub: string
  muted: string
  chrome: string
  chromePanel: string
  accent: string
  accentSoft: string
  accentFg: string
  badgeBg: string
  badgeFg: string
}

export interface ThemeDefinition {
  id: ThemeId
  name: string
  light: ThemePalette
  dark: ThemePalette
}

export const THEME_TOKEN_KEYS = [
  'bg',
  'sidebar',
  'washTop',
  'washBot',
  'card',
  'tile',
  'tileSolid',
  'popover',
  'border',
  'borderStrong',
  'ink',
  'sub',
  'muted',
  'chrome',
  'chromePanel',
  'accent',
  'accentSoft',
  'accentFg',
  'badgeBg',
  'badgeFg',
] as const satisfies ReadonlyArray<keyof ThemePalette>

const LIGHT_SURFACES = {
  bg: '#F5F6F8',
  sidebar: '#F9FAFB',
  washTop: '#F5F6F8',
  washBot: '#F5F6F8',
  card: '#FFFFFF',
  tile: '#F2F4F7',
  tileSolid: '#F2F4F7',
  popover: '#FFFFFF',
  border: 'rgba(17,19,24,0.085)',
  borderStrong: 'rgba(17,19,24,0.16)',
  ink: '#111318',
  sub: '#5A6270',
  muted: '#6E7785',
  chrome: 'rgba(249,250,251,0.78)',
  chromePanel: 'rgba(255,255,255,0.86)',
} as const

const DARK_SURFACES = {
  bg: '#121418',
  sidebar: '#15181E',
  washTop: '#121418',
  washBot: '#121418',
  card: '#1B1E24',
  tile: '#20242C',
  tileSolid: '#20242C',
  popover: '#252931',
  border: 'rgba(230,232,236,0.085)',
  borderStrong: 'rgba(230,232,236,0.16)',
  ink: '#E6E8EC',
  sub: '#939BA8',
  muted: '#828B99',
  chrome: 'rgba(21,24,30,0.78)',
  chromePanel: 'rgba(37,41,49,0.86)',
} as const

interface AccentSpec {
  accent: string
  accentSoft: string
  accentFg: string
}

function makeTheme(
  id: ThemeId,
  name: string,
  light: AccentSpec,
  dark: AccentSpec,
): ThemeDefinition {
  return {
    id,
    name,
    light: {
      ...LIGHT_SURFACES,
      ...light,
      badgeBg: light.accent,
      badgeFg: light.accentFg,
    },
    dark: {
      ...DARK_SURFACES,
      ...dark,
      badgeBg: dark.accent,
      badgeFg: dark.accentFg,
    },
  }
}

export const THEMES: Record<ThemeId, ThemeDefinition> = {
  default: makeTheme(
    'default',
    '默认',
    { accent: '#0071E3', accentSoft: 'rgba(0,113,227,0.10)', accentFg: '#FFFFFF' },
    { accent: '#3B8BF5', accentSoft: 'rgba(59,139,245,0.16)', accentFg: '#FFFFFF' },
  ),
  amber: makeTheme(
    'amber',
    '经典琥珀',
    { accent: '#B57816', accentSoft: 'rgba(181,120,22,0.11)', accentFg: '#FFFFFF' },
    { accent: '#DFA946', accentSoft: 'rgba(223,169,70,0.16)', accentFg: '#121418' },
  ),
  obsidian: makeTheme(
    'obsidian',
    '曜石钛灰',
    { accent: '#1F242D', accentSoft: 'rgba(31,36,45,0.09)', accentFg: '#FFFFFF' },
    { accent: '#D6DBE4', accentSoft: 'rgba(214,219,228,0.14)', accentFg: '#121418' },
  ),
  fjord: makeTheme(
    'fjord',
    '峡湾雾蓝',
    { accent: '#235A96', accentSoft: 'rgba(35,90,150,0.10)', accentFg: '#FFFFFF' },
    { accent: '#5D9EE2', accentSoft: 'rgba(93,158,226,0.16)', accentFg: '#121418' },
  ),
  celadon: makeTheme(
    'celadon',
    '松烟青瓷',
    { accent: '#1F6E54', accentSoft: 'rgba(31,110,84,0.10)', accentFg: '#FFFFFF' },
    { accent: '#4FB58F', accentSoft: 'rgba(79,181,143,0.16)', accentFg: '#121418' },
  ),
  sand: makeTheme(
    'sand',
    '燕麦暖砂',
    { accent: '#825A34', accentSoft: 'rgba(130,90,52,0.10)', accentFg: '#FFFFFF' },
    { accent: '#CFA270', accentSoft: 'rgba(207,162,112,0.16)', accentFg: '#121418' },
  ),
  iris: makeTheme(
    'iris',
    '暮雾丁香',
    { accent: '#5949A6', accentSoft: 'rgba(89,73,166,0.10)', accentFg: '#FFFFFF' },
    { accent: '#988AE8', accentSoft: 'rgba(152,138,232,0.16)', accentFg: '#121418' },
  ),
}

export const DEFAULT_THEME_ID: ThemeId = 'default'

export function isThemeId(value: unknown): value is ThemeId {
  return typeof value === 'string' && (THEME_IDS as readonly string[]).includes(value)
}

export function isAppearance(value: unknown): value is Appearance {
  return value === 'system' || value === 'light' || value === 'dark'
}

export function isDensity(value: unknown): value is CardDensity {
  return value === 'full' || value === 'compact'
}

export function resolveMode(appearance: Appearance, systemPrefersDark: boolean): ResolvedMode {
  if (appearance === 'system') return systemPrefersDark ? 'dark' : 'light'
  return appearance
}

export function paletteFor(themeId: ThemeId, mode: ResolvedMode): ThemePalette {
  return THEMES[themeId][mode]
}

/** CSS custom properties injected on <html>. */
export function paletteVariables(palette: ThemePalette): Record<string, string> {
  return {
    '--mt-bg': palette.bg,
    '--mt-sidebar': palette.sidebar,
    '--mt-washTop': palette.washTop,
    '--mt-washBot': palette.washBot,
    '--mt-card': palette.card,
    '--mt-tile': palette.tile,
    '--mt-tileSolid': palette.tileSolid,
    '--mt-popover': palette.popover,
    '--mt-border': palette.border,
    '--mt-border-strong': palette.borderStrong,
    '--mt-ink': palette.ink,
    '--mt-sub': palette.sub,
    '--mt-muted': palette.muted,
    '--mt-chrome': palette.chrome,
    '--mt-chrome-panel': palette.chromePanel,
    '--mt-accent': palette.accent,
    '--mt-accent-soft': palette.accentSoft,
    '--mt-accent-fg': palette.accentFg,
    '--mt-badgeBg': palette.badgeBg,
    '--mt-badgeFg': palette.badgeFg,
  }
}
