/**
 * Seven cross-platform palettes shared with the macOS app.
 *
 * Values are transcribed from docs/docker/mytoken-docker-ui-design.html
 * (the locked visual reference) and cross-checked against
 * RoutinUsage/Models/AppTheme.swift. Theme ids reuse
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
  border: string
  ink: string
  sub: string
  accent: string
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
  'border',
  'ink',
  'sub',
  'accent',
  'badgeBg',
  'badgeFg',
] as const satisfies ReadonlyArray<keyof ThemePalette>

export const THEMES: Record<ThemeId, ThemeDefinition> = {
  default: {
    id: 'default',
    name: '默认',
    light: {
      bg: '#F4F6FA',
      sidebar: '#FFFFFF',
      washTop: '#FFFFFF',
      washBot: '#F3F5F8',
      card: '#FFFFFF',
      tile: '#F5F6F8',
      tileSolid: '#F5F6F8',
      border: 'rgba(15,23,42,0.09)',
      ink: '#0F172A',
      sub: '#475569',
      accent: '#0A7AFF',
      badgeBg: '#0F172A',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#0B0F14',
      sidebar: '#11161E',
      washTop: '#20242B',
      washBot: '#0F1319',
      card: '#121821',
      tile: 'rgba(26,34,48,0.68)',
      tileSolid: '#1A2230',
      border: 'rgba(255,255,255,0.10)',
      ink: '#F8FAFC',
      sub: '#94A3B8',
      accent: '#3B82F6',
      badgeBg: '#2563EB',
      badgeFg: '#FFFFFF',
    },
  },
  amber: {
    id: 'amber',
    name: '经典琥珀',
    light: {
      bg: '#F7F4EC',
      sidebar: '#FFFDF8',
      washTop: '#F3CB73',
      washBot: '#F7F4EC',
      card: '#FFFFFF',
      tile: '#FAF6EC',
      tileSolid: '#FAF6EC',
      border: 'rgba(120,83,16,0.12)',
      ink: '#17181A',
      sub: '#5C4B26',
      accent: '#D49A2A',
      badgeBg: '#B7791F',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#0E0D0A',
      sidebar: '#17140F',
      washTop: '#3C311B',
      washBot: '#110F0B',
      card: '#1A1610',
      tile: 'rgba(46,38,23,0.68)',
      tileSolid: '#2E2617',
      border: 'rgba(226,185,96,0.18)',
      ink: '#FFF6DF',
      sub: '#CBB88E',
      accent: '#E2B960',
      badgeBg: '#D49A2A',
      badgeFg: '#17181A',
    },
  },
  obsidian: {
    id: 'obsidian',
    name: '曜石钛灰',
    light: {
      bg: '#ECEEF2',
      sidebar: '#F8F9FB',
      washTop: '#2D333F',
      washBot: '#ECEEF2',
      card: '#FFFFFF',
      tile: '#F1F3F6',
      tileSolid: '#F1F3F6',
      border: 'rgba(30,41,59,0.12)',
      ink: '#111827',
      sub: '#4B5563',
      accent: '#1F232B',
      badgeBg: '#1F232B',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#0B0D11',
      sidebar: '#13161D',
      washTop: '#242934',
      washBot: '#0E1117',
      card: '#151922',
      tile: 'rgba(34,40,52,0.72)',
      tileSolid: '#222834',
      border: 'rgba(255,255,255,0.11)',
      ink: '#F8FAFC',
      sub: '#9CA3AF',
      accent: '#E2E6EE',
      badgeBg: '#334155',
      badgeFg: '#F8FAFC',
    },
  },
  fjord: {
    id: 'fjord',
    name: '峡湾雾蓝',
    light: {
      bg: '#EDF3FA',
      sidebar: '#F9FBFE',
      washTop: '#D8E5F5',
      washBot: '#EDF3FA',
      card: '#FFFFFF',
      tile: '#F1F6FC',
      tileSolid: '#F1F6FC',
      border: 'rgba(38,88,148,0.13)',
      ink: '#0F223A',
      sub: '#3B597C',
      accent: '#265894',
      badgeBg: '#265894',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#09111B',
      sidebar: '#101B29',
      washTop: '#1A2D44',
      washBot: '#0B141F',
      card: '#111E2D',
      tile: 'rgba(25,43,64,0.68)',
      tileSolid: '#192B40',
      border: 'rgba(91,152,220,0.20)',
      ink: '#EFF6FF',
      sub: '#93B4D8',
      accent: '#5B98DC',
      badgeBg: '#265894',
      badgeFg: '#FFFFFF',
    },
  },
  celadon: {
    id: 'celadon',
    name: '松烟青瓷',
    light: {
      bg: '#ECF4F0',
      sidebar: '#F8FCFA',
      washTop: '#D8E9E1',
      washBot: '#ECF4F0',
      card: '#FFFFFF',
      tile: '#F0F7F4',
      tileSolid: '#F0F7F4',
      border: 'rgba(38,109,85,0.13)',
      ink: '#0E281F',
      sub: '#386152',
      accent: '#266D55',
      badgeBg: '#266D55',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#091310',
      sidebar: '#0F1E19',
      washTop: '#193028',
      washBot: '#0B1612',
      card: '#11211B',
      tile: 'rgba(24,46,38,0.68)',
      tileSolid: '#182E26',
      border: 'rgba(79,168,134,0.20)',
      ink: '#ECFDF5',
      sub: '#8EC5AE',
      accent: '#4FA886',
      badgeBg: '#266D55',
      badgeFg: '#FFFFFF',
    },
  },
  sand: {
    id: 'sand',
    name: '燕麦暖砂',
    light: {
      bg: '#F4F0E8',
      sidebar: '#FCFBF8',
      washTop: '#E8E0D2',
      washBot: '#F4F0E8',
      card: '#FFFFFF',
      tile: '#F7F4ED',
      tileSolid: '#F7F4ED',
      border: 'rgba(124,89,53,0.13)',
      ink: '#29221A',
      sub: '#695B4A',
      accent: '#7C5935',
      badgeBg: '#7C5935',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#13100C',
      sidebar: '#1C1712',
      washTop: '#2E271F',
      washBot: '#15120E',
      card: '#1F1A14',
      tile: 'rgba(46,39,31,0.68)',
      tileSolid: '#2E271F',
      border: 'rgba(200,158,110,0.18)',
      ink: '#FAF5ED',
      sub: '#BCAE9B',
      accent: '#C89E6E',
      badgeBg: '#7C5935',
      badgeFg: '#FFFFFF',
    },
  },
  iris: {
    id: 'iris',
    name: '暮雾丁香',
    light: {
      bg: '#F1EFF9',
      sidebar: '#FBFAFE',
      washTop: '#E3DFF3',
      washBot: '#F1EFF9',
      card: '#FFFFFF',
      tile: '#F4F2FB',
      tileSolid: '#F4F2FB',
      border: 'rgba(84,71,156,0.13)',
      ink: '#1E1838',
      sub: '#52497A',
      accent: '#54479C',
      badgeBg: '#54479C',
      badgeFg: '#FFFFFF',
    },
    dark: {
      bg: '#0E0D17',
      sidebar: '#161423',
      washTop: '#242038',
      washBot: '#100F1B',
      card: '#181526',
      tile: 'rgba(36,32,56,0.68)',
      tileSolid: '#242038',
      border: 'rgba(142,128,226,0.20)',
      ink: '#F5F3FF',
      sub: '#ACA3D6',
      accent: '#8E80E2',
      badgeBg: '#54479C',
      badgeFg: '#FFFFFF',
    },
  },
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
    '--mt-border': palette.border,
    '--mt-ink': palette.ink,
    '--mt-sub': palette.sub,
    '--mt-accent': palette.accent,
    '--mt-badgeBg': palette.badgeBg,
    '--mt-badgeFg': palette.badgeFg,
  }
}
