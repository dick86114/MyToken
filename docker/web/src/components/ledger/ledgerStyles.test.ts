import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const css = readFileSync(resolve(process.cwd(), 'src/index.css'), 'utf8')
const rootBlock = /^:root\s*\{([\s\S]*?)\}/m.exec(css)?.[1] ?? ''
const darkBlock = /html\[data-mode='dark'\]\s*\{([\s\S]*?)\}/.exec(css)?.[1] ?? ''

function token(block: string, name: string): string {
  const match = new RegExp(`--${name}:\\s*([^;]+);`).exec(block)
  if (!match) throw new Error(`missing token --${name}`)
  return match[1].trim()
}

function parseColor(value: string): [number, number, number] | [number, number, number, number] {
  const hex = /^#([0-9a-f]{6})$/i.exec(value.trim())
  if (hex) {
    const n = Number.parseInt(hex[1], 16)
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255]
  }
  const rgba = /^rgba?\(([^)]+)\)$/i.exec(value.trim())
  if (rgba) {
    const parts = rgba[1].split(',').map((part) => Number(part.trim()))
    return [parts[0], parts[1], parts[2], parts[3] ?? 1]
  }
  throw new Error(`unsupported color ${value}`)
}

function composite(
  foreground: [number, number, number] | [number, number, number, number],
  background: [number, number, number],
): [number, number, number] {
  if (foreground.length === 3) return foreground
  const alpha = foreground[3]
  return [
    foreground[0] * alpha + background[0] * (1 - alpha),
    foreground[1] * alpha + background[1] * (1 - alpha),
    foreground[2] * alpha + background[2] * (1 - alpha),
  ]
}

function luminance([r, g, b]: [number, number, number]): number {
  const channel = (value: number) => {
    const scaled = value / 255
    return scaled <= 0.03928 ? scaled / 12.92 : ((scaled + 0.055) / 1.055) ** 2.4
  }
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
}

function contrast(
  foreground: [number, number, number] | [number, number, number, number],
  background: [number, number, number] | [number, number, number, number],
): number {
  const bg = background.length === 3 ? background : composite(background, [255, 255, 255])
  const fg = foreground.length === 3 ? foreground : composite(foreground, bg as [number, number, number])
  const light = Math.max(luminance(fg as [number, number, number]), luminance(bg as [number, number, number]))
  const dark = Math.min(luminance(fg as [number, number, number]), luminance(bg as [number, number, number]))
  return (light + 0.05) / (dark + 0.05)
}

describe('ledger design tokens', () => {
  it('defines semantic text tokens for status pills with AA contrast in light and dark modes', () => {
    for (const block of [rootBlock, darkBlock]) {
      const card = parseColor(token(block, 'mt-card')) as [number, number, number]
      for (const tone of ['ok', 'warn', 'crit']) {
        const text = parseColor(token(block, `mt-${tone}-text`))
        const soft = parseColor(token(block, `mt-${tone}-soft`)) as [number, number, number, number]
        expect(contrast(text, card)).toBeGreaterThanOrEqual(4.5)
        expect(contrast(text, composite(soft, card))).toBeGreaterThanOrEqual(4.5)
      }
      const neutralText = parseColor(token(block, 'mt-neutral-text'))
      const neutralSoft = parseColor(token(block, 'mt-neutral-soft')) as [
        number,
        number,
        number,
        number,
      ]
      expect(contrast(neutralText, card)).toBeGreaterThanOrEqual(4.5)
      expect(contrast(neutralText, composite(neutralSoft, card))).toBeGreaterThanOrEqual(4.5)
    }

    // Status pills use the readable text tokens rather than the raw status accent.
    for (const tone of ['ok', 'warn', 'crit', 'grey']) {
      expect(css).toContain(`.status-pill[data-tone='${tone}']`)
    }
    expect(css).toMatch(/\.status-pill\[data-tone='warn'\]\s*\{\s*color:\s*var\(--mt-warn-text\)/)
    expect(css).toMatch(/\.status-pill\[data-tone='crit'\]\s*\{\s*color:\s*var\(--mt-crit-text\)/)
    expect(css).toMatch(/\.status-pill\[data-tone='grey'\]\s*\{\s*color:\s*var\(--mt-neutral-text\)/)
  })

  it('keeps the 6px meter bar and semantic warning/critical thresholds in CSS', () => {
    expect(css).toMatch(/\.usage-meter \.metric-progress-track\s*\{\s*margin-top:\s*6px;/)
    expect(css).toContain(".usage-meter[data-tone='warning'] .usage-meter-value")
    expect(css).toContain('.usage-meter[data-tone=\'critical\'] .usage-meter-value')
    expect(css).toContain('var(--mt-warn-text)')
    expect(css).toContain('var(--mt-crit-text)')
  })

  it('ships the plan viewport breakpoints plus container guards for a narrowed pane', () => {
    expect(css).toContain('@media (min-width: 1024px) and (max-width: 1279px)')
    expect(css).toContain('@media (min-width: 720px) and (max-width: 1023px)')
    expect(css).toContain('@media (max-width: 719px)')
    expect(css).toContain('@container center (min-width: 720px) and (max-width: 899.98px)')
    expect(css).toContain('@container center (max-width: 719.98px)')
  })
})
