// @vitest-environment jsdom
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { SupportPage } from './SupportPage'

const SUPPORT_CSS = readFileSync(resolve(process.cwd(), 'src/index.css'), 'utf8')
const SUPPORT_SOURCE = readFileSync(resolve(process.cwd(), 'src/pages/SupportPage.tsx'), 'utf8')
const LIGHT_TOKENS =
  /^:root\s*\{([\s\S]*?)\}/m.exec(SUPPORT_CSS)?.[1] ?? ''
const DARK_TOKENS =
  /html\[data-mode='dark'\]\s*\{([\s\S]*?)\}/.exec(SUPPORT_CSS)?.[1] ?? ''

function tokenValue(block: string, name: string): string | undefined {
  return new RegExp(`${name}:\\s*([^;]+);`).exec(block)?.[1].trim()
}

function ruleBlock(selector: string): string {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const match = new RegExp(`${escaped}\\s*\\{([^}]*)\\}`).exec(SUPPORT_CSS)
  if (!match) throw new Error(`missing rule ${selector}`)
  return match[1]
}

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

async function mount() {
  const fetchSpy = vi.fn()
  vi.stubGlobal('fetch', fetchSpy)
  await act(async () => {
    root.render(<SupportPage />)
  })
  return fetchSpy
}

describe('SupportPage content and actions', () => {
  it('renders the macOS support copy verbatim in order', async () => {
    const fetchSpy = await mount()
    const text = container.textContent ?? ''

    const copy = [
      '帮助 MyToken 继续成长',
      'MyToken完全免费，在本地运行，没有广告。如果它帮到了你，欢迎扫码赞赏支持它的开发。',
      '微信扫码赞赏',
      '在 GitHub 点一颗星能让更多人发现MyToken，也会切实帮助它继续发展。',
      '在 GitHub 为 MyToken 点星',
      '谢谢你的到来。♥',
    ]
    let previous = -1
    for (const entry of copy) {
      const index = text.indexOf(entry)
      expect(index, entry).toBeGreaterThan(previous)
      previous = index
    }
    expect(container.querySelector('h2')?.textContent).toBe('帮助 MyToken 继续成长')
    expect(text).not.toContain('MyToken 完全免费')
    expect(text).not.toContain('发现 MyToken')
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('shows the static QR card with the original asset and no payment controls', async () => {
    await mount()
    const card = container.querySelector('[data-testid="support-qr-card"]')
    expect(card?.className).toContain('support-qr-card')
    const image = card?.querySelector('img') as HTMLImageElement | null
    expect(image).not.toBeNull()
    expect(image?.getAttribute('src')).toBe('/donation-qr-code.png')
    expect(image?.getAttribute('alt')).toBe('微信赞赏二维码')
    expect(image?.getAttribute('width')).toBe('200')
    expect(image?.getAttribute('height')).toBe('200')
    expect(card?.textContent).not.toContain('微信扫码赞赏')
    expect(container.textContent).toContain('微信扫码赞赏')
    expect(container.querySelectorAll('button')).toHaveLength(0)
    expect(container.querySelectorAll('form')).toHaveLength(0)
    expect(container.querySelectorAll('script')).toHaveLength(0)
  })

  it('opens the GitHub repository in a new tab with safe rel attributes as the only link', async () => {
    await mount()
    const links = Array.from(container.querySelectorAll('a'))
    expect(links).toHaveLength(1)
    const link = links[0]
    expect(link.textContent?.trim()).toBe('在 GitHub 为 MyToken 点星')
    expect(link.getAttribute('href')).toBe('https://github.com/dick86114/MyToken')
    expect(link.getAttribute('target')).toBe('_blank')
    expect(link.getAttribute('rel')).toBe('noopener noreferrer')
    expect(link.className).toContain('support-star-button')
  })

  it('renders the badge, star card and footer heart with token-driven styles', async () => {
    await mount()
    const badge = container.querySelector('[data-testid="support-badge"]')
    expect(badge?.className).toContain('support-badge')
    expect(badge?.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true')

    const starCard = container.querySelector('[data-testid="support-star-card"]')
    expect(starCard?.className).toContain('surface-card')
    expect(starCard?.className).toContain('support-star-card')

    const footer = container.querySelector('p[aria-label="谢谢你的到来。"]')
    expect(footer?.textContent).toBe('谢谢你的到来。♥')
    expect(footer?.querySelector('span[aria-hidden="true"]')?.textContent).toBe('♥')

    const markup = container.innerHTML
    for (const token of [
      'var(--mt-support-title)',
      'var(--mt-support-body)',
      'var(--mt-support-secondary)',
      'var(--mt-support-star-bg)',
      'var(--mt-support-star-fg)',
      'var(--mt-support-footer-heart)',
    ]) {
      expect(markup).toContain(token)
    }
  })
})

describe('SupportPage tokens, asset integrity and constraints', () => {
  it('ports the macOS light/dark palette tokens, including the inverted badge and always-white QR card', () => {
    expect(tokenValue(LIGHT_TOKENS, '--mt-support-badge-bg')).toBe('#111214')
    expect(tokenValue(LIGHT_TOKENS, '--mt-support-badge-fg')).toBe('#ffffff')
    expect(tokenValue(DARK_TOKENS, '--mt-support-badge-bg')).toBe('#f2f3f5')
    expect(tokenValue(DARK_TOKENS, '--mt-support-badge-fg')).toBe('#111214')

    expect(tokenValue(LIGHT_TOKENS, '--mt-support-title')).toBe('#14161a')
    expect(tokenValue(LIGHT_TOKENS, '--mt-support-body')).toBe('#5a626e')
    expect(tokenValue(LIGHT_TOKENS, '--mt-support-secondary')).toBe('#636b77')
    expect(tokenValue(DARK_TOKENS, '--mt-support-title')).toBe('#f5f6f8')
    expect(tokenValue(DARK_TOKENS, '--mt-support-body')).toBe('#b8c0cc')
    expect(tokenValue(DARK_TOKENS, '--mt-support-secondary')).toBe('#a5afbd')

    expect(tokenValue(LIGHT_TOKENS, '--mt-support-footer-heart')).toBe('#111214')
    expect(tokenValue(DARK_TOKENS, '--mt-support-footer-heart')).toBe('#f2f3f5')

    expect(tokenValue(LIGHT_TOKENS, '--mt-support-qr-card')).toBe('#ffffff')
    expect(tokenValue(DARK_TOKENS, '--mt-support-qr-card')).toBe('#ffffff')

    expect(tokenValue(LIGHT_TOKENS, '--mt-support-star-bg')).toBe('#ffe066')
    expect(tokenValue(DARK_TOKENS, '--mt-support-star-bg')).toBe('#ffe066')
    expect(tokenValue(LIGHT_TOKENS, '--mt-support-star-fg')).toBe('#9a6700')
    expect(tokenValue(DARK_TOKENS, '--mt-support-star-fg')).toBe('#9a6700')

    const badgeRule = ruleBlock('.support-badge')
    expect(badgeRule).toMatch(/width:\s*104px;/)
    expect(badgeRule).toMatch(/height:\s*104px;/)
    expect(badgeRule).toMatch(/background:\s*var\(--mt-support-badge-bg\);/)
    expect(badgeRule).toMatch(/color:\s*var\(--mt-support-badge-fg\);/)

    const qrRule = ruleBlock('.support-qr-card')
    expect(qrRule).toMatch(/padding:\s*10px;/)
    expect(qrRule).toMatch(/border-radius:\s*14px;/)
    expect(qrRule).toMatch(/background:\s*var\(--mt-support-qr-card\);/)

    const buttonRule = ruleBlock('.support-star-button')
    expect(buttonRule).toMatch(/min-height:\s*40px;/)
    expect(buttonRule).toMatch(/font-size:\s*13\.5px;/)
    expect(buttonRule).toMatch(/border-radius:\s*9999px;/)
  })

  it('ships the exact macOS DonationQRCode asset without recompression', () => {
    const publicPng = readFileSync(resolve(process.cwd(), 'public/donation-qr-code.png'))
    const macPng = readFileSync(
      resolve(
        process.cwd(),
        '../../RoutinUsage/Assets.xcassets/DonationQRCode.imageset/donation-qr-code.png',
      ),
    )
    expect(publicPng.equals(macPng)).toBe(true)
    expect(createHash('sha256').update(publicPng).digest('hex')).toBe(
      '39e369b62ddf71e00d9f00da2c0640fc3d198b909c2b86aafcdf50a9a5eb9e39',
    )
    expect(publicPng.subarray(0, 8).toString('hex')).toBe('89504e470d0a1a0a')
    expect(publicPng.readUInt32BE(16)).toBe(813)
    expect(publicPng.readUInt32BE(20)).toBe(813)
  })

  it('uses token vars only, keeps text at or above the 12px floor and makes no network calls', () => {
    expect(SUPPORT_SOURCE).not.toMatch(/#[0-9a-fA-F]{3,8}\b/)
    expect(SUPPORT_SOURCE).not.toMatch(/\b(?:rgba?|hsla?)\(/)
    expect(SUPPORT_SOURCE).not.toMatch(/\bfetch\s*\(/)
    expect(SUPPORT_SOURCE).not.toMatch(/EventSource|XMLHttpRequest|sendBeacon|navigator\.send/)
    expect(SUPPORT_SOURCE).not.toMatch(/from ['"]\.\.\/api/)
    expect(SUPPORT_SOURCE).not.toMatch(/text-\[(?:[0-9]|1[01])px\]/)

    const pixelSizes = Array.from(
      SUPPORT_SOURCE.matchAll(/text-\[(\d+(?:\.\d+)?)px\]/g),
      (match) => Number(match[1]),
    )
    expect(pixelSizes.length).toBeGreaterThan(0)
    for (const size of pixelSizes) {
      expect(size).toBeGreaterThanOrEqual(12)
    }
  })
})
