import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import {
  DEFAULT_BACKGROUND_MATERIAL,
  materialCanvasVariables,
  normalizeBackgroundMaterial,
  type BackgroundMaterial,
} from './materials'
import {
  DEFAULT_THEME_ID,
  THEMES,
  isAppearance,
  isDensity,
  isThemeId,
  paletteFor,
  paletteVariables,
  resolveMode,
  type Appearance,
  type CardDensity,
  type ResolvedMode,
  type ThemeId,
  type ThemePalette,
} from './palettes'
import type { AppSettings } from '../api/types'

const STORAGE_KEYS = {
  theme: 'mytoken.theme',
  appearance: 'mytoken.appearance',
  density: 'mytoken.density',
  backgroundMaterial: 'mytoken.backgroundMaterial',
  inspector: 'mytoken.inspectorOpen',
} as const

interface UrlOverrides {
  theme?: ThemeId
  appearance?: Appearance
  density?: CardDensity
  backgroundMaterial?: BackgroundMaterial
}

function readUrlOverrides(): UrlOverrides {
  if (typeof window === 'undefined') return {}
  const params = new URLSearchParams(window.location.search)
  const overrides: UrlOverrides = {}
  const theme = params.get('theme')
  if (isThemeId(theme)) overrides.theme = theme
  const mode = params.get('mode')
  if (mode === 'light' || mode === 'dark') overrides.appearance = mode
  else if (mode === 'system' || mode === 'auto') overrides.appearance = 'system'
  const density = params.get('density')
  if (isDensity(density)) overrides.density = density
  const material = normalizeBackgroundMaterial(params.get('material'))
  if (material) overrides.backgroundMaterial = material
  return overrides
}

function readStorage(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // Storage may be blocked in private modes; the in-memory state still works.
  }
}

function initialThemeId(overrides: UrlOverrides): ThemeId {
  if (overrides.theme) return overrides.theme
  const stored = readStorage(STORAGE_KEYS.theme)
  return isThemeId(stored) ? stored : DEFAULT_THEME_ID
}

function initialAppearance(overrides: UrlOverrides): Appearance {
  if (overrides.appearance) return overrides.appearance
  const stored = readStorage(STORAGE_KEYS.appearance)
  return isAppearance(stored) ? stored : 'system'
}

function initialDensity(overrides: UrlOverrides): CardDensity {
  if (overrides.density) return overrides.density
  const stored = readStorage(STORAGE_KEYS.density)
  return isDensity(stored) ? stored : 'full'
}

function initialBackgroundMaterial(overrides: UrlOverrides): BackgroundMaterial {
  if (overrides.backgroundMaterial) return overrides.backgroundMaterial
  const stored = normalizeBackgroundMaterial(readStorage(STORAGE_KEYS.backgroundMaterial))
  return stored ?? DEFAULT_BACKGROUND_MATERIAL
}

function initialInspectorOpen(): boolean {
  // The wide-screen Inspector now defaults to collapsed; only an explicit
  // stored '1' keeps a previously expanded inspector open.
  return readStorage(STORAGE_KEYS.inspector) === '1'
}

function hasStoredPreferences(): boolean {
  return Boolean(
    readStorage(STORAGE_KEYS.theme) ||
      readStorage(STORAGE_KEYS.appearance) ||
      readStorage(STORAGE_KEYS.density) ||
      readStorage(STORAGE_KEYS.backgroundMaterial),
  )
}

function systemPrefersDark(): boolean {
  if (typeof window === 'undefined' || !window.matchMedia) return false
  return window.matchMedia('(prefers-color-scheme: dark)').matches
}

export interface ThemeContextValue {
  themeId: ThemeId
  themeName: string
  appearance: Appearance
  mode: ResolvedMode
  palette: ThemePalette
  density: CardDensity
  backgroundMaterial: BackgroundMaterial
  inspectorOpen: boolean
  setThemeId: (id: ThemeId) => void
  setAppearance: (appearance: Appearance) => void
  setDensity: (density: CardDensity) => void
  setBackgroundMaterial: (material: BackgroundMaterial) => void
  setInspectorOpen: (open: boolean) => void
  toggleInspector: () => void
  applyRemoteSettings: (settings: Partial<AppSettings>, options?: { force?: boolean }) => void
}

const ThemeContext = createContext<ThemeContextValue | null>(null)

export interface ThemeProviderProps {
  children: ReactNode
  /** Standalone embed/share pages pin the theme from their own config. */
  forcedTheme?: ThemeId
  forcedMode?: 'light' | 'dark' | 'auto'
  forcedDensity?: CardDensity
  forcedBackgroundMaterial?: BackgroundMaterial
  /** Embed/share boards must not overwrite the admin's stored preferences. */
  persist?: boolean
}

function forcedAppearance(mode: 'light' | 'dark' | 'auto' | undefined): Appearance | undefined {
  if (!mode) return undefined
  return mode === 'auto' ? 'system' : mode
}

export function ThemeProvider({
  children,
  forcedTheme,
  forcedMode,
  forcedDensity,
  forcedBackgroundMaterial,
  persist = true,
}: ThemeProviderProps) {
  const urlOverridesRef = useRef<UrlOverrides>(readUrlOverrides())
  const hasStoredPreferencesRef = useRef<boolean>(hasStoredPreferences())
  const [themeId, setThemeId] = useState<ThemeId>(
    () => forcedTheme ?? initialThemeId(urlOverridesRef.current),
  )
  const [appearance, setAppearance] = useState<Appearance>(
    () => forcedAppearance(forcedMode) ?? initialAppearance(urlOverridesRef.current),
  )
  const [density, setDensity] = useState<CardDensity>(
    () => forcedDensity ?? initialDensity(urlOverridesRef.current),
  )
  const [backgroundMaterial, setBackgroundMaterial] = useState<BackgroundMaterial>(
    () => forcedBackgroundMaterial ?? initialBackgroundMaterial(urlOverridesRef.current),
  )
  const [inspectorOpen, setInspectorOpen] = useState<boolean>(initialInspectorOpen)
  const [prefersDark, setPrefersDark] = useState<boolean>(systemPrefersDark)

  useEffect(() => {
    if (!window.matchMedia) return
    const query = window.matchMedia('(prefers-color-scheme: dark)')
    const listener = (event: MediaQueryListEvent) => setPrefersDark(event.matches)
    query.addEventListener('change', listener)
    return () => query.removeEventListener('change', listener)
  }, [])

  const mode = resolveMode(appearance, prefersDark)
  const palette = paletteFor(themeId, mode)

  useEffect(() => {
    const root = document.documentElement
    const variables = {
      ...paletteVariables(palette),
      ...materialCanvasVariables(backgroundMaterial, mode, palette.accent),
    }
    for (const [name, value] of Object.entries(variables)) {
      root.style.setProperty(name, value)
    }
    root.dataset.theme = themeId
    root.dataset.mode = mode
    root.dataset.material = backgroundMaterial
    root.style.colorScheme = mode
    const meta = document.querySelector('meta[name="theme-color"]')
    if (meta) meta.setAttribute('content', palette.bg)
  }, [palette, themeId, mode, backgroundMaterial])

  useEffect(() => {
    if (persist) writeStorage(STORAGE_KEYS.theme, themeId)
  }, [persist, themeId])
  useEffect(() => {
    if (persist) writeStorage(STORAGE_KEYS.appearance, appearance)
  }, [persist, appearance])
  useEffect(() => {
    if (persist) writeStorage(STORAGE_KEYS.density, density)
  }, [persist, density])
  useEffect(() => {
    if (persist) writeStorage(STORAGE_KEYS.backgroundMaterial, backgroundMaterial)
  }, [persist, backgroundMaterial])
  useEffect(() => {
    if (persist) writeStorage(STORAGE_KEYS.inspector, inspectorOpen ? '1' : '0')
  }, [persist, inspectorOpen])

  useEffect(() => {
    if (forcedTheme) setThemeId(forcedTheme)
  }, [forcedTheme])
  useEffect(() => {
    const next = forcedAppearance(forcedMode)
    if (next) setAppearance(next)
  }, [forcedMode])
  useEffect(() => {
    if (forcedDensity) setDensity(forcedDensity)
  }, [forcedDensity])
  useEffect(() => {
    if (forcedBackgroundMaterial) setBackgroundMaterial(forcedBackgroundMaterial)
  }, [forcedBackgroundMaterial])

  const toggleInspector = useCallback(() => setInspectorOpen((open) => !open), [])

  const applyRemoteSettings = useCallback(
    (settings: Partial<AppSettings>, options: { force?: boolean } = {}) => {
      // Once this browser has a stored preference, keep it instead of
      // clobbering it from every summary reload (the settings page persists to
      // both localStorage and the backend). A successful backup import forces
      // the imported settings through.
      if (hasStoredPreferencesRef.current && !options.force) return
      hasStoredPreferencesRef.current = true
      const overrides = urlOverridesRef.current
      if (settings.theme && !overrides.theme && !forcedTheme) setThemeId(settings.theme)
      if (settings.appearance && !overrides.appearance && !forcedMode) {
        setAppearance(settings.appearance)
      }
      if (settings.density && !overrides.density && !forcedDensity) setDensity(settings.density)
      if (
        settings.backgroundMaterial &&
        !overrides.backgroundMaterial &&
        !forcedBackgroundMaterial
      ) {
        setBackgroundMaterial(settings.backgroundMaterial)
      }
    },
    [forcedTheme, forcedMode, forcedDensity, forcedBackgroundMaterial],
  )

  const value = useMemo<ThemeContextValue>(
    () => ({
      themeId,
      themeName: THEMES[themeId].name,
      appearance,
      mode,
      palette,
      density,
      backgroundMaterial,
      inspectorOpen,
      setThemeId,
      setAppearance,
      setDensity,
      setBackgroundMaterial,
      setInspectorOpen,
      toggleInspector,
      applyRemoteSettings,
    }),
    [
      themeId,
      appearance,
      mode,
      palette,
      density,
      backgroundMaterial,
      inspectorOpen,
      toggleInspector,
      applyRemoteSettings,
    ],
  )

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>
}

export function useTheme(): ThemeContextValue {
  const context = useContext(ThemeContext)
  if (!context) throw new Error('useTheme must be used inside ThemeProvider')
  return context
}

export { STORAGE_KEYS }
