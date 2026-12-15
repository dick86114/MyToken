import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { ProviderLogoSvg } from '../../src/ui/assets/ProviderLogos'

describe('ProviderLogoSvg', () => {
  it('draws the official MiniMax mark with its brand colors', () => {
    // 官方 SVG 留档于 docs/brand/minimax-color.svg，内联 path 必须与之逐字一致。
    const official = readFileSync(
      resolve(process.cwd(), '../docs/brand/minimax-color.svg'),
      'utf8',
    )
    const officialPath = /<path[^>]*\sd="([^"]*)"/.exec(official)?.[1]
    expect(officialPath).toBeTruthy()

    const html = renderToStaticMarkup(<ProviderLogoSvg providerId="minimax" />)
    expect(html).toContain('data-provider-logo="minimax"')
    expect(html).toContain(`d="${officialPath}"`)
    expect(html).toContain('fill-rule="nonzero"')
    expect(html).toContain('stop-color="#E2167E"')
    expect(html).toContain('stop-color="#FE603C"')
    expect(html).not.toContain('#F2545B')
  })

  it('keeps MiniMax gradient ids unique next to other gradient logos', () => {
    const html = renderToStaticMarkup(
      <>
        <ProviderLogoSvg providerId="minimax" />
        <ProviderLogoSvg providerId="MiniMaxi" />
        <ProviderLogoSvg providerId="newapi" />
        <ProviderLogoSvg providerId="routin" />
      </>,
    )
    const ids = [...html.matchAll(/<linearGradient id="([^"]+)"/g)].map((match) => match[1])
    const references = [...html.matchAll(/url\(#([^)]+)\)/g)].map((match) => match[1])

    expect(ids.filter((id) => id.endsWith('-mm'))).toHaveLength(2)
    expect(new Set(ids).size).toBe(ids.length)
    for (const reference of references) expect(ids).toContain(reference)
  })

  it('draws the OpenDesign placeholder glyph with its placeholder color', () => {
    const html = renderToStaticMarkup(<ProviderLogoSvg providerId="opendesign" />)
    expect(html).toContain('data-provider-logo="opendesign"')
    expect(html).toContain('stroke="#734D33"')
    expect(html).not.toContain('#475569')
  })
})
