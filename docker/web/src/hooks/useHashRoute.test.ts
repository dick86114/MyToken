import { describe, expect, it } from 'vitest'
import {
  LLM_SETTINGS_HASH,
  ROUTES,
  routeFromHash,
  routeHref,
} from './useHashRoute'

describe('useHashRoute route table', () => {
  it('includes the guide route', () => {
    expect(ROUTES).toContain('guide')
  })

  it('maps #/guide (with or without query/trailing slash) to guide', () => {
    expect(routeFromHash('#/guide')).toBe('guide')
    expect(routeFromHash('#/guide?foo=bar')).toBe('guide')
    expect(routeFromHash('#guide')).toBe('guide')
  })

  it('keeps existing routes and falls back to dashboard for unknown hashes', () => {
    expect(routeFromHash('#/')).toBe('dashboard')
    expect(routeFromHash('#/dashboard')).toBe('dashboard')
    expect(routeFromHash('#/trends')).toBe('trends')
    expect(routeFromHash('#/credentials')).toBe('credentials')
    expect(routeFromHash('#/settings?section=llm')).toBe('settings')
    expect(routeFromHash('#/unknown')).toBe('dashboard')
    expect(routeFromHash('')).toBe('dashboard')
  })

  it('builds hrefs and keeps the LLM settings deep link', () => {
    expect(routeHref('dashboard')).toBe('#/')
    expect(routeHref('guide')).toBe('#/guide')
    expect(LLM_SETTINGS_HASH).toBe('#/settings?section=llm')
  })
})
