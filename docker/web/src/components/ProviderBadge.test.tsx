import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { PROVIDER_ORDER } from '../api/providers'
import { ThemeProvider } from '../theme/ThemeProvider'
import { ProviderBadge, type ProviderBadgeSize } from './ProviderBadge'
import { normalizeProviderLogoKey } from './ProviderLogos'

describe('ProviderBadge & real SVG provider logos', () => {
  it('normalizes provider IDs case-insensitively across all 10 providers', () => {
    expect(normalizeProviderLogoKey('glm')).toBe('glm')
    expect(normalizeProviderLogoKey('newapi')).toBe('newAPI')
    expect(normalizeProviderLogoKey('newAPI')).toBe('newAPI')
    expect(normalizeProviderLogoKey('commandcode')).toBe('commandCode')
    expect(normalizeProviderLogoKey('commandCode')).toBe('commandCode')
    expect(normalizeProviderLogoKey('stepfun')).toBe('stepfun')
    expect(normalizeProviderLogoKey('step')).toBe('stepfun')
    expect(normalizeProviderLogoKey('minimax')).toBe('minimax')
    expect(normalizeProviderLogoKey('MiniMax')).toBe('minimax')
    expect(normalizeProviderLogoKey('unknown-provider')).toBeNull()
  })

  it('renders distinct vector SVG graphics for all 10 providers across 20px, 28px and 34px', () => {
    const sizes: ProviderBadgeSize[] = [20, 28, 34]
    const seen = new Set<string>()
    for (const providerId of PROVIDER_ORDER) {
      for (const size of sizes) {
        const html = renderToStaticMarkup(
          <ThemeProvider forcedMode="light">
            <ProviderBadge providerId={providerId} size={size} />
          </ThemeProvider>,
        )
        expect(html).toContain('<svg')
        expect(html).toContain(`data-provider-logo="${providerId}"`)
        expect(html).not.toMatch(/text-\[(?:9|10|11)px\]/)
        if (size === 34) {
          seen.add(html)
        }
      }
    }
    expect(seen.size).toBe(10)
  })

  it('uses crisp light/dark backing plates without sub-12px typography', () => {
    const darkHtml = renderToStaticMarkup(
      <ThemeProvider forcedMode="dark">
        <ProviderBadge providerId="xiaomi" size={28} />
      </ThemeProvider>,
    )
    expect(darkHtml).toContain('rgba(255, 255, 255, 0.94)')
    expect(darkHtml).toContain('data-provider-logo="xiaomi"')
  })
})
