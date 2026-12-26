import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { PROVIDERS, PROVIDER_ORDER } from '../api/providers'
import { ThemeProvider } from '../theme/ThemeProvider'
import { ProviderBadge, providerBadgeTone, type ProviderBadgeSize } from './ProviderBadge'
import { normalizeProviderLogoKey, ProviderLogoSvg } from './ProviderLogos'

describe('ProviderBadge & real SVG provider logos', () => {
  it('normalizes provider IDs case-insensitively across all 12 providers', () => {
    expect(normalizeProviderLogoKey('glm')).toBe('glm')
    expect(normalizeProviderLogoKey('newapi')).toBe('newAPI')
    expect(normalizeProviderLogoKey('newAPI')).toBe('newAPI')
    expect(normalizeProviderLogoKey('commandcode')).toBe('commandCode')
    expect(normalizeProviderLogoKey('commandCode')).toBe('commandCode')
    expect(normalizeProviderLogoKey('stepfun')).toBe('stepfun')
    expect(normalizeProviderLogoKey('step')).toBe('stepfun')
    expect(normalizeProviderLogoKey('minimax')).toBe('minimax')
    expect(normalizeProviderLogoKey('MiniMax')).toBe('minimax')
    expect(normalizeProviderLogoKey('opendesign')).toBe('opendesign')
    expect(normalizeProviderLogoKey('OpenDesign')).toBe('opendesign')
    expect(normalizeProviderLogoKey('grsai')).toBe('grsai')
    expect(normalizeProviderLogoKey('GRSAI')).toBe('grsai')
    expect(normalizeProviderLogoKey('unknown-provider')).toBeNull()
  })

  it('renders distinct provider SVG graphics for all 12 providers across 20px, 28px and 34px', () => {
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
    expect(seen.size).toBe(12)
  })

  it('gives stepfun its own brand badge tone instead of the grey fallback', () => {
    expect(PROVIDERS.stepfun.color).toBe('#0F3DB8')
    expect(providerBadgeTone('stepfun', 'light')).toEqual({
      bg: 'rgba(15,61,184,0.11)',
      border: 'rgba(15,61,184,0.22)',
      fg: '#0F3DB8',
    })
    expect(providerBadgeTone('stepfun', 'dark').fg).toBe('#60A5FA')
    expect(providerBadgeTone('stepfun', 'light').fg).not.toBe(
      providerBadgeTone('unknown-provider', 'light').fg,
    )
  })

  it('embeds the official OpenDesign PNG byte-identical to the archived source', () => {
    // 官方 PNG 留档于 docs/brand/opendesign.png，内嵌 data URI 必须与之逐字节一致。
    // 源为位图，选 base64 内嵌而非描摹 SVG：描摹会引入像素偏差、无法逐字节对账。
    const official = readFileSync(resolve(process.cwd(), '../../docs/brand/opendesign.png'))
    const expected = `data:image/png;base64,${official.toString('base64')}`

    const html = renderToStaticMarkup(<ProviderLogoSvg providerId="opendesign" />)
    expect(html).toContain('data-provider-logo="opendesign"')
    expect(html).toContain(expected)
    expect(html).not.toContain('#734D33')
    expect(html).not.toContain('#475569')
    expect(PROVIDERS.opendesign.color).toBe('#26251E')
    expect(providerBadgeTone('opendesign', 'light').fg).toBe('#26251E')
    expect(providerBadgeTone('opendesign', 'dark').fg).toBe('#9D9C9A')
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

  it('embeds the official Grsai logo PNG with brand metadata and badge tones', () => {
    const html = renderToStaticMarkup(<ProviderLogoSvg providerId="grsai" />)
    expect(html).toContain('data-provider-logo="grsai"')
    expect(html).toContain('data:image/png;base64,iVBORw0KGgo')
    expect(html).toContain('width="32"')
    expect(html).not.toContain('#475569')
    expect(PROVIDERS.grsai.name).toBe('Grsai')
    expect(PROVIDERS.grsai.website).toBe('https://grsai.com')
    expect(PROVIDERS.grsai.color).toBe('#111111')
    expect(providerBadgeTone('grsai', 'light').fg).toBe('#111111')
    expect(providerBadgeTone('grsai', 'dark').fg).toBe('#E5E5E5')
  })

  it('draws the official MiniMax mark with its brand colors', () => {
    // 官方 SVG 留档于 docs/brand/minimax-color.svg，内联 path 必须与之逐字一致。
    const official = readFileSync(
      resolve(process.cwd(), '../../docs/brand/minimax-color.svg'),
      'utf8',
    )
    const officialPath = /<path[^>]*\sd="([^"]*)"/.exec(official)?.[1]
    expect(officialPath).toBeTruthy()

    const html = renderToStaticMarkup(<ProviderLogoSvg providerId="minimax" />)
    expect(html).toContain(`d="${officialPath}"`)
    expect(html).toContain('fill-rule="nonzero"')
    expect(html).toContain('stop-color="#E2167E"')
    expect(html).toContain('stop-color="#FE603C"')
    expect(html).not.toContain('#B87326')
    expect(PROVIDERS.minimax.color).toBe('#E2167E')
  })

  it('keeps MiniMax gradient ids unique next to other gradient logos', () => {
    const html = renderToStaticMarkup(
      <>
        {PROVIDER_ORDER.map((providerId) => (
          <ProviderLogoSvg key={providerId} providerId={providerId} />
        ))}
        <ProviderLogoSvg providerId="MiniMax" />
      </>,
    )
    const ids = [...html.matchAll(/<linearGradient id="([^"]+)"/g)].map((match) => match[1])
    const references = [...html.matchAll(/url\(#([^)]+)\)/g)].map((match) => match[1])

    expect(ids.filter((id) => id.endsWith('-mm'))).toHaveLength(2)
    expect(new Set(ids).size).toBe(ids.length)
    for (const reference of references) expect(ids).toContain(reference)
  })
})
