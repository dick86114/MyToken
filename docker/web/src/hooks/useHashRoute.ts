import { useCallback, useEffect, useState } from 'react'

export const ROUTES = [
  'dashboard',
  'credentials',
  'trends',
  'guide',
  'mcp',
  'alerts',
  'embed',
  'migration',
  'settings',
  'support',
] as const
export type Route = (typeof ROUTES)[number]

export function routeFromHash(hash: string): Route {
  const cleaned = hash.replace(/^#\/?/, '').split('?')[0]
  if (cleaned === 'credentials') return 'credentials'
  if (cleaned === 'trends') return 'trends'
  if (cleaned === 'guide') return 'guide'
  if (cleaned === 'mcp') return 'mcp'
  if (cleaned === 'alerts') return 'alerts'
  if (cleaned === 'embed') return 'embed'
  if (cleaned === 'migration') return 'migration'
  if (cleaned === 'settings') return 'settings'
  if (cleaned === 'support') return 'support'
  return 'dashboard'
}

export function routeHref(route: Route): string {
  return route === 'dashboard' ? '#/' : `#/${route}`
}

export function navigateTo(route: Route): void {
  const target = routeHref(route)
  if (window.location.hash !== target) window.location.hash = target
}

/** Deep link to the AI analysis block of the settings page. */
export const LLM_SETTINGS_HASH = '#/settings?section=llm'

export function navigateToLLMSettings(): void {
  window.location.hash = LLM_SETTINGS_HASH
}

export function useHashRoute(): Route {
  const [route, setRoute] = useState<Route>(() => routeFromHash(window.location.hash))

  useEffect(() => {
    const listener = () => setRoute(routeFromHash(window.location.hash))
    window.addEventListener('hashchange', listener)
    return () => window.removeEventListener('hashchange', listener)
  }, [])

  return route
}

export function useNavigate(): (route: Route) => void {
  return useCallback((route: Route) => navigateTo(route), [])
}
