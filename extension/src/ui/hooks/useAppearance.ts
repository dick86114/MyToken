import { useEffect, useState } from 'react'
import type { Appearance } from '../../domain/types'

export type ResolvedMode = 'light' | 'dark'

function systemPrefersDark(): boolean {
  return typeof window !== 'undefined' && window.matchMedia
    ? window.matchMedia('(prefers-color-scheme: dark)').matches
    : false
}

export function resolveMode(appearance: Appearance, prefersDark: boolean): ResolvedMode {
  if (appearance === 'system') return prefersDark ? 'dark' : 'light'
  return appearance
}

/** Live `prefers-color-scheme` for extension pages (popup/options preview). */
export function useSystemPrefersDark(): boolean {
  const [prefersDark, setPrefersDark] = useState(systemPrefersDark)
  useEffect(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return
    const query = window.matchMedia('(prefers-color-scheme: dark)')
    const listener = (event: MediaQueryListEvent) => setPrefersDark(event.matches)
    query.addEventListener('change', listener)
    return () => query.removeEventListener('change', listener)
  }, [])
  return prefersDark
}

/** Applies `data-mt-mode` and listens to the system color scheme. */
export function useAppearance(appearance: Appearance): ResolvedMode {
  const prefersDark = useSystemPrefersDark()
  const mode = resolveMode(appearance, prefersDark)
  useEffect(() => {
    if (typeof document === 'undefined') return
    document.documentElement.setAttribute('data-mt-mode', mode)
    document.documentElement.style.colorScheme = mode
  }, [mode])
  return mode
}
