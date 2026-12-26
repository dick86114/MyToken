import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { THEME_IDS, THEMES, type ThemePalette } from '../../theme/palettes'

const css = readFileSync(resolve(process.cwd(), 'src/index.css'), 'utf8')
const rootBlock = /^:root\s*\{([\s\S]*?)\}/m.exec(css)?.[1] ?? ''
const darkBlock = /html\[data-mode='dark'\]\s*\{([\s\S]*?)\}/.exec(css)?.[1] ?? ''
const ledgerCss = css.slice(
  css.indexOf('/* Ledger usage list'),
  css.indexOf('/* Chrome-less embed/share board. */'),
)

type RGB = [number, number, number]
type RGBA = [number, number, number, number]
interface ResolveContext {
  tokens: Record<string, string>
}

function tokenMap(block: string): Record<string, string> {
  const map: Record<string, string> = {}
  for (const match of block.matchAll(/--([a-z0-9-]+):\s*([^;]+);/gi)) {
    map[`--${match[1]}`] = match[2].trim()
  }
  return map
}

function paletteTokens(palette: ThemePalette): Record<string, string> {
  return {
    '--mt-bg': palette.bg,
    '--mt-card': palette.card,
    '--mt-tile': palette.tile,
    '--mt-ink': palette.ink,
    '--mt-sub': palette.sub,
    '--mt-muted': palette.muted,
    '--mt-accent': palette.accent,
    '--mt-accent-soft': palette.accentSoft,
  }
}

function parseHex(value: string): RGBA {
  const hex = /^#([0-9a-f]{6})$/i.exec(value.trim())
  if (!hex) throw new Error(`unsupported hex color ${value}`)
  const n = Number.parseInt(hex[1], 16)
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255, 1]
}

function parseRgba(value: string): RGBA {
  const match = /^rgba?\(([^)]+)\)$/i.exec(value.trim())
  if (!match) throw new Error(`unsupported color ${value}`)
  const parts = match[1].split(',').map((part) => Number(part.trim()))
  return [parts[0], parts[1], parts[2], parts[3] ?? 1]
}

function resolveColor(value: string, ctx: ResolveContext, seen = new Set<string>()): RGBA {
  const trimmed = value.trim()
  if (trimmed === 'transparent') return [0, 0, 0, 0]
  if (trimmed.startsWith('#')) return parseHex(trimmed)
  if (/^rgba?\(/i.test(trimmed)) return parseRgba(trimmed)
  if (trimmed.startsWith('var(')) {
    const name = /^var\(\s*(--[a-z0-9-]+)\s*\)$/i.exec(trimmed)?.[1]
    if (!name) throw new Error(`unsupported var reference ${value}`)
    if (seen.has(name)) throw new Error(`cyclic var ${name}`)
    const referenced = ctx.tokens[name]
    if (!referenced) throw new Error(`missing token ${name}`)
    const next = new Set(seen)
    next.add(name)
    return resolveColor(referenced, ctx, next)
  }
  const mixMatch =
    /^color-mix\(\s*in srgb,\s*(.+?)\s+(\d+(?:\.\d+)?)%?,\s*(.+?)(?:\s+(\d+(?:\.\d+)?)%)?\s*\)$/i.exec(
      trimmed,
    )
  if (mixMatch) {
    const first = resolveColor(mixMatch[1], ctx, seen)
    const firstWeight = Number(mixMatch[2]) / 100
    const second = resolveColor(mixMatch[3], ctx, seen)
    const secondWeight = mixMatch[4]
      ? Number(mixMatch[4]) / 100
      : 1 - firstWeight
    return [
      first[0] * firstWeight + second[0] * secondWeight,
      first[1] * firstWeight + second[1] * secondWeight,
      first[2] * firstWeight + second[2] * secondWeight,
      first[3] * firstWeight + second[3] * secondWeight,
    ]
  }
  throw new Error(`unsupported color ${value}`)
}

function composite(foreground: RGBA, background: RGB): RGB {
  const alpha = foreground[3]
  return [
    foreground[0] * alpha + background[0] * (1 - alpha),
    foreground[1] * alpha + background[1] * (1 - alpha),
    foreground[2] * alpha + background[2] * (1 - alpha),
  ]
}

function luminance([r, g, b]: RGB): number {
  const channel = (value: number) => {
    const scaled = value / 255
    return scaled <= 0.03928 ? scaled / 12.92 : ((scaled + 0.055) / 1.055) ** 2.4
  }
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
}

function contrast(foreground: RGBA, background: RGB): number {
  const resolved = foreground[3] === 1 ? foreground.slice(0, 3) : composite(foreground, background)
  const light = Math.max(luminance(resolved as RGB), luminance(background))
  const dark = Math.min(luminance(resolved as RGB), luminance(background))
  return (light + 0.05) / (dark + 0.05)
}

function braceBlock(source: string, startIndex: number): string {
  const open = source.indexOf('{', startIndex)
  if (open < 0) throw new Error(`no block at ${startIndex}`)
  let depth = 0
  for (let index = open; index < source.length; index += 1) {
    if (source[index] === '{') depth += 1
    if (source[index] === '}') {
      depth -= 1
      if (depth === 0) return source.slice(open + 1, index)
    }
  }
  throw new Error('unbalanced CSS block')
}

function ruleBlock(selector: string): string {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const match = new RegExp(`${escaped}\\s*\\{([^}]*)\\}`).exec(css)
  if (!match) throw new Error(`missing rule ${selector}`)
  return match[1]
}

interface ModeContext {
  label: string
  cssTokens: Record<string, string>
  ctx: ResolveContext
  palette: ThemePalette
}

function modeContexts(): ModeContext[] {
  return THEME_IDS.flatMap((themeId) =>
    (['light', 'dark'] as const).map((mode) => {
      const palette = THEMES[themeId][mode]
      const cssTokens = tokenMap(mode === 'light' ? rootBlock : darkBlock)
      return {
        label: `${themeId} ${mode}`,
        cssTokens,
        ctx: {
          tokens: {
            ...tokenMap(rootBlock),
            ...cssTokens,
            ...paletteTokens(palette),
          },
        },
        palette,
      }
    }),
  )
}

function surfaces(mode: ModeContext): Record<string, RGB> {
  const { ctx } = mode
  const card = resolveColor('var(--mt-card)', ctx)
  const cardRgb = card.slice(0, 3) as RGB
  const selected = composite(resolveColor('var(--mt-row-selected)', ctx), cardRgb)
  return {
    bg: resolveColor('var(--mt-bg)', ctx).slice(0, 3) as RGB,
    card: cardRgb,
    tile: resolveColor('var(--mt-tile)', ctx).slice(0, 3) as RGB,
    head: resolveColor('var(--mt-ledger-head)', ctx).slice(0, 3) as RGB,
    hover: composite(resolveColor('var(--mt-row-hover)', ctx), cardRgb),
    selected,
    disabledHead: resolveColor('var(--mt-ledger-head)', ctx).slice(0, 3) as RGB,
    disabledSelected: selected,
  }
}

const PILL_FAMILIES = [
  { tone: 'ok', text: 'ok-text', soft: 'ok-soft' },
  { tone: 'warn', text: 'warn-text', soft: 'warn-soft' },
  { tone: 'crit', text: 'crit-text', soft: 'crit-soft' },
  { tone: 'grey', text: 'neutral-text', soft: 'neutral-soft' },
] as const

describe('ledger design tokens and AA contrast', () => {
  it('defines AA status text tokens for pills over every actual ledger row surface in light and dark modes', () => {
    for (const mode of modeContexts()) {
      const rows = surfaces(mode)
      for (const family of PILL_FAMILIES) {
        const text = resolveColor(`var(--mt-${family.text})`, mode.ctx)
        const soft = resolveColor(`var(--mt-${family.soft})`, mode.ctx)
        for (const [surfaceName, surface] of Object.entries(rows)) {
          expect(
            contrast(text, surface),
            `${mode.label} ${family.tone} text on ${surfaceName}`,
          ).toBeGreaterThanOrEqual(4.5)
          expect(
            contrast(text, composite(soft, surface)),
            `${mode.label} ${family.tone} pill on ${surfaceName}`,
          ).toBeGreaterThanOrEqual(4.5)
        }
      }

      // Inline reason callouts reuse the same soft/text pairs over card surfaces.
      for (const family of PILL_FAMILIES.slice(0, 3)) {
        const text = resolveColor(`var(--mt-${family.text})`, mode.ctx)
        const soft = resolveColor(`var(--mt-${family.soft})`, mode.ctx)
        expect(
          contrast(text, composite(soft, rows.hover)),
          `${mode.label} ${family.tone} callout on hover`,
        ).toBeGreaterThanOrEqual(4.5)
        expect(
          contrast(text, composite(soft, rows.selected)),
          `${mode.label} ${family.tone} callout on selected`,
        ).toBeGreaterThanOrEqual(4.5)
      }
    }

    // Status pills use the readable text tokens rather than raw status accents.
    for (const tone of ['ok', 'warn', 'crit', 'grey']) {
      expect(css).toContain(`.status-pill[data-tone='${tone}']`)
    }
    expect(css).toMatch(/\.status-pill\[data-tone='warn'\]\s*\{\s*color:\s*var\(--mt-warn-text\)/)
    expect(css).toMatch(/\.status-pill\[data-tone='crit'\]\s*\{\s*color:\s*var\(--mt-crit-text\)/)
    expect(css).toMatch(/\.status-pill\[data-tone='grey'\]\s*\{\s*color:\s*var\(--mt-neutral-text\)/)
  })

  it('keeps all ledger 12px/secondary text at AA on card, tile, head, hover, selected and disabled surfaces', () => {
    for (const mode of modeContexts()) {
      const rows = surfaces(mode)
      for (const textToken of ['--mt-sub', '--mt-ink', '--mt-accent-text'] as const) {
        const foreground = resolveColor(`var(${textToken})`, mode.ctx)
        for (const [surfaceName, surface] of Object.entries(rows)) {
          expect(
            contrast(foreground, surface),
            `${mode.label} ${textToken} on ${surfaceName}`,
          ).toBeGreaterThanOrEqual(4.5)
        }
      }

      const accentText = resolveColor('var(--mt-accent-text)', mode.ctx)
      const accentSoft = resolveColor('var(--mt-accent-soft)', mode.ctx)
      expect(
        contrast(accentText, composite(accentSoft, rows.card)),
        `${mode.label} accent text on accent-soft over card`,
      ).toBeGreaterThanOrEqual(4.5)
      expect(
        contrast(accentText, composite(accentSoft, rows.disabledHead)),
        `${mode.label} accent text on accent-soft over disabled head`,
      ).toBeGreaterThanOrEqual(4.5)
    }

    // Ledger styles must no longer use the legacy muted token at 12px.
    expect(ledgerCss).not.toContain('var(--mt-muted)')
    expect(ruleBlock('.ledger-head')).toMatch(/color:\s*var\(--mt-sub\)/)
    expect(ruleBlock('.ledger-dis-note')).toMatch(/color:\s*var\(--mt-sub\)/)
    expect(ruleBlock('.usage-meter-detail')).toMatch(/color:\s*var\(--mt-sub\)/)
    expect(ruleBlock('.usage-meter-reset')).toMatch(/color:\s*var\(--mt-sub\)/)
    expect(ruleBlock('.ledger-tiny')).toMatch(/color:\s*var\(--mt-sub\)/)
  })

  it('downgrades disabled rows via an opaque surface token instead of opacity', () => {
    const disabledBlock = ruleBlock('.ledger-row.is-disabled')
    expect(disabledBlock).not.toMatch(/opacity\s*:/)
    expect(disabledBlock).toMatch(/background:\s*var\(--mt-ledger-head\)/)
    expect(css).toMatch(
      /\.ledger-row\.is-disabled\.is-selected[^{]*\{[^}]*background:\s*var\(--mt-row-selected\)/,
    )
    expect(css).not.toMatch(/\.ledger-row\.is-disabled\s*\{[^}]*opacity/)

    // Actual disabled surfaces (opaque head and selected color-mix) meet AA for
    // the 12px note and the grey status pill, including under selected.
    for (const mode of modeContexts()) {
      const rows = surfaces(mode)
      const sub = resolveColor('var(--mt-sub)', mode.ctx)
      const neutralText = resolveColor('var(--mt-neutral-text)', mode.ctx)
      const neutralSoft = resolveColor('var(--mt-neutral-soft)', mode.ctx)
      for (const surfaceName of ['disabledHead', 'disabledSelected'] as const) {
        const surface = rows[surfaceName]
        expect(
          contrast(sub, surface),
          `${mode.label} disabled note on ${surfaceName}`,
        ).toBeGreaterThanOrEqual(4.5)
        expect(
          contrast(neutralText, composite(neutralSoft, surface)),
          `${mode.label} disabled pill on ${surfaceName}`,
        ).toBeGreaterThanOrEqual(4.5)
      }
    }
  })
})

describe('ledger meter, responsive and accessibility CSS contracts', () => {
  it('keeps the 6px meter bar as an explicit height and semantic warning/critical thresholds', () => {
    const trackBlock = ruleBlock('.usage-meter .metric-progress-track')
    expect(trackBlock).toMatch(/height:\s*6px;/)
    expect(trackBlock).toMatch(/margin-top:\s*6px;/)
    expect(css).toContain(".usage-meter[data-tone='warning'] .usage-meter-value")
    expect(css).toContain(".usage-meter[data-tone='critical'] .usage-meter-value")
    expect(css).toContain('var(--mt-warn-text)')
    expect(css).toContain('var(--mt-crit-text)')
  })

  it('drives ledger tiers from the center container instead of viewport media cliffs', () => {
    expect(css).not.toContain('@media (min-width: 1024px) and (max-width: 1279px)')
    expect(css).not.toContain('@media (min-width: 720px) and (max-width: 1023px)')
    expect(css).not.toContain('@media (max-width: 719px)')

    const fiveCol = '@container center (width >= 916px) and (width < 1140px)'
    const twoLine = '@container center (width >= 720px) and (width < 916px)'
    const single = '@container center (width < 720px)'
    expect(css.split(fiveCol).length - 1).toBe(1)
    expect(css.split(twoLine).length - 1).toBe(1)
    expect(css.split(single).length - 1).toBe(1)
    expect(css).toContain(fiveCol)
    expect(css).toContain(twoLine)
    expect(css).toContain(single)
    // Range syntax keeps the tiers contiguous at fractional container widths.
    expect(ledgerCss).not.toContain('.98px')
    expect(ledgerCss).not.toMatch(/@container center[^{]*max-width/)
    // Narrow 5-column panes (1024 default = 916px) give meter tracks a little
    // extra room so 3-meter labels stay intact.
    expect(ledgerCss).toMatch(
      /@container center \(width >= 916px\) and \(width < 960px\)\s*\{\s*\.ledger-meters\s*\{[^}]*gap:\s*14px;/,
    )
    expect(ledgerCss).toMatch(
      /@container center \(width >= 1140px\) and \(width < 1160px\)\s*\{\s*\.ledger-meters\s*\{[^}]*gap:\s*14px;\s*\}\s*\.usage-meter-top\s*\{[^}]*gap:\s*6px;/,
    )
    expect(ruleBlock('.ledger-num-line')).toMatch(/gap:\s*4px;/)
    expect(ruleBlock('.ledger-num-line b')).toMatch(/max-width:\s*74%;/)
    expect(ruleBlock('.ledger-reason > span')).toMatch(/white-space:\s*normal/)

    // Base full-width tier: header keeps six columns, while each row is a plain
    // container whose selectable body and action column are siblings.
    expect(ruleBlock('.ledger-head')).toMatch(
      /grid-template-columns:\s*236px 102px minmax\(0, 1fr\) 214px 66px 32px;/,
    )
    expect(ruleBlock('.ledger-head')).toMatch(
      /grid-template-areas:\s*'ident status usage other sync actions';/,
    )
    expect(ruleBlock('.ledger-row-main')).toMatch(
      /grid-template-columns:\s*236px 102px minmax\(0, 1fr\) 214px 66px;/,
    )
    expect(ruleBlock('.ledger-row-main')).toMatch(
      /grid-template-areas:\s*'ident status usage other sync';/,
    )
    expect(ruleBlock('.ledger-row-main')).toMatch(/padding-right:\s*50px;/)
    expect(ruleBlock('.ledger-row-main:focus-visible')).toMatch(
      /outline:\s*2px solid var\(--mt-accent\)/,
    )
    expect(css).not.toContain('.ledger-row:focus-visible')
    expect(ruleBlock('.ledger-actions')).toMatch(/position:\s*absolute;/)
    expect(ruleBlock('.ledger-actions')).toMatch(/right:\s*18px;/)
    expect(ledgerCss).toContain("grid-template-areas: 'ident status usage sync actions';")
    expect(ledgerCss).toContain("grid-template-areas: 'ident status usage sync';")
    expect(ledgerCss).toContain("'ident status sync'")
    expect(ledgerCss).toContain("'usage usage other'")
    expect(ledgerCss).toContain("'ident ident'")
    expect(ledgerCss).toContain('.ledger-move-btn')
    expect(ruleBlock('.ledger-move-btn')).toMatch(/width:\s*24px;/)
    expect(ruleBlock('.ledger-move-btn')).toMatch(/height:\s*24px;/)
    expect(
      ruleBlock(".ledger-move-btn[aria-disabled='true']"),
    ).toMatch(/opacity:\s*0\.38;/)
    expect(css).toContain(".ledger-move-btn:hover:not([aria-disabled='true'])")
  })

  it('wraps cross-day sync labels rather than clipping them inside the sync column', () => {
    const syncTimeBlock = ruleBlock('.ledger-sync-time')
    expect(syncTimeBlock).toMatch(/white-space:\s*normal/)
    expect(syncTimeBlock).toMatch(/overflow-wrap:\s*anywhere/)
    expect(syncTimeBlock).not.toMatch(/white-space:\s*nowrap/)
    expect(syncTimeBlock).not.toMatch(/text-overflow:\s*ellipsis/)
  })

  it('keeps a static expanded/collapsed chevron indicator under reduced motion', () => {
    const mediaStart = css.indexOf('@media (prefers-reduced-motion: reduce)')
    expect(mediaStart).toBeGreaterThan(-1)
    const reducedBlock = braceBlock(css, mediaStart)
    expect(reducedBlock).toMatch(
      /\.ledger-disabled-head \.ledger-chevron\s*\{\s*transition:\s*none !important;/,
    )
    expect(reducedBlock).not.toMatch(
      /\.ledger-disabled-head \.ledger-chevron[^{]*\{[^}]*transform:\s*none/,
    )
    expect(css).toMatch(
      /\.ledger-disabled-head\[aria-expanded='true'\] \.ledger-chevron\s*\{[^}]*transform:\s*rotate\(90deg\)/,
    )
  })

  it('removes unused legacy status bar tokens', () => {
    expect(css).not.toContain('--mt-warn-bar')
    expect(css).not.toContain('--mt-crit-bar')
  })

  it('keeps the ledger panel opaque on liquid glass so row contrast stays backed', () => {
    expect(css).toMatch(
      /html\[data-material='liquidGlass'\] \.ledger-panel\s*\{[^}]*background:\s*var\(--mt-card\)/,
    )
  })
})
