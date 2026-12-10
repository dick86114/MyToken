import type { IconColorScheme } from '../domain/types'

/**
 * Toolbar color-scheme resolution.
 *
 * Chrome gives extensions no API for the toolbar's real light/dark background
 * and no `matchMedia` inside the MV3 service worker. We approximate with the
 * OS color scheme read from an offscreen document, and let the user pin light
 * or dark artwork when the approximation is wrong. Pure functions here so the
 * mapping and redraw decision are testable without a browser.
 */

export const ICON_COLOR_SCHEMES: readonly IconColorScheme[] = ['system', 'light', 'dark']

export type ResolvedIconTheme = 'light' | 'dark'

export function isIconColorScheme(value: unknown): value is IconColorScheme {
  return value === 'system' || value === 'light' || value === 'dark'
}

/** Normalizes persisted/imported data, falling back to follow-the-system. */
export function normalizeIconColorScheme(value: unknown): IconColorScheme {
  return isIconColorScheme(value) ? value : 'system'
}

/** The scheme actually painted; an explicit choice always wins. */
export function resolveIconTheme(
  preference: IconColorScheme,
  systemPrefersDark: boolean,
): ResolvedIconTheme {
  if (preference === 'light') return 'light'
  if (preference === 'dark') return 'dark'
  return systemPrefersDark ? 'dark' : 'light'
}

export function iconThemeIsDark(
  preference: IconColorScheme,
  systemPrefersDark: boolean,
): boolean {
  return resolveIconTheme(preference, systemPrefersDark) === 'dark'
}

/**
 * A system color-scheme event only matters while the icon follows the system;
 * with a manual override the change must not repaint the toolbar.
 */
export function shouldRedrawForSystemTheme(
  preference: IconColorScheme,
  previousSystemDark: boolean,
  nextSystemDark: boolean,
): boolean {
  if (preference !== 'system') return false
  return previousSystemDark !== nextSystemDark
}
