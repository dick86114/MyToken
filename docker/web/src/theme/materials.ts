import type { CSSProperties } from 'react'
import { parseHexColor } from '../utils/color'
import type { ResolvedMode } from './palettes'

export const BACKGROUND_MATERIALS = [
  'solid',
  'cottonPaper',
  'brushedAluminum',
  'liquidGlass',
  'crumpledPaper',
] as const

export type BackgroundMaterial = (typeof BACKGROUND_MATERIALS)[number]

export const DEFAULT_BACKGROUND_MATERIAL: BackgroundMaterial = 'solid'

export interface MaterialDefinition {
  id: BackgroundMaterial
  name: string
  caption: string
}

export const MATERIAL_DEFINITIONS: ReadonlyArray<MaterialDefinition> = [
  {
    id: 'solid',
    name: '纯色',
    caption: '克制中性 Soft White / Carbon Gray 纯色画布',
  },
  {
    id: 'cottonPaper',
    name: '棉纸',
    caption: '短纤维散落于底面，带柔润纸浆压纹质感',
  },
  {
    id: 'brushedAluminum',
    name: '拉丝铝',
    caption: '细密横向拉丝发丝纹配克制冷调金属光泽',
  },
  {
    id: 'liquidGlass',
    name: '液态玻璃',
    caption: '柔光环境色晕底面叠加轻透磨砂玻璃卡片与高光折光边',
  },
  {
    id: 'crumpledPaper',
    name: '纸张褶皱',
    caption: '低对比度舒展折痕，一侧受光、一侧落下柔影',
  },
]

const LEGACY_DECORATION_MAP: Record<string, BackgroundMaterial> = {
  none: 'solid',
  paper: 'cottonPaper',
  metal: 'brushedAluminum',
  liquidGlass: 'liquidGlass',
  crease: 'crumpledPaper',
}

export function isBackgroundMaterial(value: unknown): value is BackgroundMaterial {
  return typeof value === 'string' && (BACKGROUND_MATERIALS as readonly string[]).includes(value)
}

export function normalizeBackgroundMaterial(value: unknown): BackgroundMaterial | undefined {
  if (typeof value !== 'string') return undefined
  if (isBackgroundMaterial(value)) return value
  return LEGACY_DECORATION_MAP[value]
}

/** Deterministic 32-bit LCG aligned with macOS PopoverMaterialRenderer (seed 9173). */
function createLcg(seed = 9173): () => number {
  let state = seed >>> 0
  return () => {
    state = (Math.imul(state, 1_664_525) + 1_013_904_223) >>> 0
    return state / 4_294_967_296
  }
}

function svgDataUri(svg: string): string {
  return `url("data:image/svg+xml,${encodeURIComponent(svg.replace(/\s+/g, ' ').trim())}")`
}

function round1(value: number): string {
  return value.toFixed(1)
}

/** Static 240x240 seamless vector cotton paper tile (soft radial pulp clouds + micro grain + curved fibers). */
function buildCottonPaperTileUri(mode: ResolvedMode): string {
  const dark = mode === 'dark'
  const size = 240
  const rand = createLcg(9173)
  const mottleTone = dark ? '#FFFFFF' : '#3A3228'
  const mottleAlt = dark ? '#000000' : '#FFFFFF'
  const pulpAlphaA = dark ? '0.022' : '0.026'
  const pulpAlphaB = dark ? '0.028' : '0.032'
  const nodes: string[] = [
    `<defs>`,
    `<radialGradient id="pulp-a" cx="50%" cy="50%" r="50%">`,
    `<stop offset="0%" stop-color="${mottleTone}" stop-opacity="${pulpAlphaA}"/>`,
    `<stop offset="60%" stop-color="${mottleTone}" stop-opacity="${dark ? '0.008' : '0.010'}"/>`,
    `<stop offset="100%" stop-color="${mottleTone}" stop-opacity="0"/>`,
    `</radialGradient>`,
    `<radialGradient id="pulp-b" cx="50%" cy="50%" r="50%">`,
    `<stop offset="0%" stop-color="${mottleAlt}" stop-opacity="${pulpAlphaB}"/>`,
    `<stop offset="60%" stop-color="${mottleAlt}" stop-opacity="${dark ? '0.010' : '0.012'}"/>`,
    `<stop offset="100%" stop-color="${mottleAlt}" stop-opacity="0"/>`,
    `</radialGradient>`,
    `</defs>`,
  ]

  for (let i = 0; i < 16; i += 1) {
    const cx = rand() * size
    const cy = rand() * size
    const r = 34 + rand() * 32
    const fill = i % 2 === 0 ? 'url(#pulp-a)' : 'url(#pulp-b)'
    for (const dx of [-size, 0, size]) {
      for (const dy of [-size, 0, size]) {
        const x = cx + dx
        const y = cy + dy
        if (x + r < 0 || x - r > size || y + r < 0 || y - r > size) continue
        nodes.push(`<circle cx="${round1(x)}" cy="${round1(y)}" r="${round1(r)}" fill="${fill}"/>`)
      }
    }
  }

  const speckColor = dark ? '#F4F3EF' : '#26211B'
  for (let i = 0; i < 180; i += 1) {
    const cx = rand() * size
    const cy = rand() * size
    const r = 0.35 + rand() * 0.45
    const alpha = dark ? 0.028 + rand() * 0.032 : 0.03 + rand() * 0.04
    nodes.push(
      `<circle cx="${round1(cx)}" cy="${round1(cy)}" r="${r.toFixed(2)}" fill="${speckColor}" fill-opacity="${alpha.toFixed(3)}"/>`,
    )
  }

  const fiberStroke = dark ? '#F4F3EF' : '#1E1A16'
  for (let i = 0; i < 240; i += 1) {
    const x = rand() * size
    const y = rand() * size
    const angle = rand() * Math.PI
    const length = 1.4 + rand() * 3.1
    const width = 0.36 + rand() * 0.36
    const alpha = dark ? 0.048 + rand() * 0.042 : 0.058 + rand() * 0.055
    const x2 = x + Math.cos(angle) * length
    const y2 = y + Math.sin(angle) * length
    const cx = x + Math.cos(angle) * length * 0.5 + 0.55
    const cy = y + Math.sin(angle) * length * 0.5
    const span = length + 2
    for (const dx of [-size, 0, size]) {
      for (const dy of [-size, 0, size]) {
        const sx = x + dx
        const sy = y + dy
        if (sx < -span || sx > size + span || sy < -span || sy > size + span) continue
        nodes.push(
          `<path d="M${round1(sx)} ${round1(sy)} Q${round1(cx + dx)} ${round1(cy + dy)} ${round1(x2 + dx)} ${round1(y2 + dy)}" fill="none" stroke="${fiberStroke}" stroke-opacity="${alpha.toFixed(3)}" stroke-width="${width.toFixed(2)}" stroke-linecap="round"/>`,
        )
      }
    }
  }

  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">${nodes.join('')}</svg>`
  return svgDataUri(svg)
}

/** Static 320x120 seamless horizontal brushed aluminum hairline tile. */
function buildBrushedAluminumTileUri(mode: ResolvedMode): string {
  const dark = mode === 'dark'
  const w = 320
  const h = 120
  const rand = createLcg(9173)
  const nodes: string[] = []

  for (let i = 0; i < 240; i += 1) {
    const x = rand() * w
    const y = rand() * h
    const len = 28 + rand() * 116
    const isHighlight = rand() > 0.44
    const stroke = isHighlight ? '#FFFFFF' : dark ? '#05070B' : '#2E3744'
    const alpha = isHighlight
      ? dark
        ? 0.025 + rand() * 0.035
        : 0.24 + rand() * 0.24
      : dark
        ? 0.14 + rand() * 0.16
        : 0.035 + rand() * 0.045
    const width = 0.45 + rand() * 0.55
    for (const dx of [-w, 0]) {
      const sx = x + dx
      if (sx + len < 0 || sx > w) continue
      nodes.push(
        `<line x1="${round1(sx)}" y1="${round1(y)}" x2="${round1(sx + len)}" y2="${round1(y)}" stroke="${stroke}" stroke-opacity="${alpha.toFixed(3)}" stroke-width="${width.toFixed(2)}"/>`,
      )
    }
  }

  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">${nodes.join('')}</svg>`
  return svgDataUri(svg)
}

/** Static full-canvas SVG translating the 7 Mac PopoverMaterialRenderer folds. */
function buildCrumpledPaperUri(mode: ResolvedMode): string {
  const dark = mode === 'dark'
  const folds = [
    { x: 100, y: 210, angle: -0.91, length: 330, width: 16, bend: 0.24, weight: 1.0 },
    { x: 690, y: 120, angle: 0.69, length: 360, width: 14, bend: -0.19, weight: 0.95 },
    { x: 940, y: 380, angle: 1.14, length: 330, width: 17, bend: 0.25, weight: 0.85 },
    { x: 130, y: 580, angle: 0.81, length: 380, width: 19, bend: -0.25, weight: 1.02 },
    { x: 790, y: 690, angle: -0.65, length: 350, width: 16, bend: 0.21, weight: 0.94 },
    { x: 380, y: 940, angle: -0.53, length: 490, width: 18, bend: 0.21, weight: 1.0 },
    { x: 80, y: 910, angle: 1.0, length: 190, width: 13, bend: -0.18, weight: 0.65 },
  ]

  const lightStroke = dark ? '#FFFFFF' : '#FFFFFF'
  const shadowStroke = dark ? '#000000' : '#4C525C'
  const facetOpacity = dark ? 0.032 : 0.042

  const nodes: string[] = [
    `<defs><filter id="c-blur"><feGaussianBlur stdDeviation="8"/></filter><filter id="c-tight"><feGaussianBlur stdDeviation="2.5"/></filter></defs>`,
    `<polygon points="0,0 440,0 260,460 0,340" fill="${lightStroke}" fill-opacity="${facetOpacity}"/>`,
    `<polygon points="440,0 1000,0 1000,320 640,420 260,460" fill="${shadowStroke}" fill-opacity="${(facetOpacity * 0.85).toFixed(3)}"/>`,
    `<polygon points="0,340 260,460 480,1000 0,1000" fill="${shadowStroke}" fill-opacity="${(facetOpacity * 0.72).toFixed(3)}"/>`,
    `<polygon points="640,420 1000,320 1000,1000 480,1000" fill="${lightStroke}" fill-opacity="${(facetOpacity * 0.8).toFixed(3)}"/>`,
  ]

  for (const fold of folds) {
    const cos = Math.cos(fold.angle)
    const sin = Math.sin(fold.angle)
    const nx = -sin
    const ny = cos

    const x0 = fold.x - cos * fold.length
    const y0 = fold.y - sin * fold.length
    const x1 = fold.x + cos * fold.length
    const y1 = fold.y + sin * fold.length
    const bendOffset = fold.bend * fold.length * 0.45
    const cx = fold.x + nx * bendOffset
    const cy = fold.y + ny * bendOffset

    const shadowOffset = fold.width * 0.72
    const sx0 = x0 + nx * shadowOffset
    const sy0 = y0 + ny * shadowOffset
    const scx = cx + nx * shadowOffset
    const scy = cy + ny * shadowOffset
    const sx1 = x1 + nx * shadowOffset
    const sy1 = y1 + ny * shadowOffset

    const litOffset = -fold.width * 0.34
    const lx0 = x0 + nx * litOffset
    const ly0 = y0 + ny * litOffset
    const lcx = cx + nx * litOffset
    const lcy = cy + ny * litOffset
    const lx1 = x1 + nx * litOffset
    const ly1 = y1 + ny * litOffset

    const shadowAlpha = (dark ? 0.22 : 0.085) * fold.weight
    const litAlpha = (dark ? 0.075 : 0.42) * fold.weight

    nodes.push(
      `<path d="M${round1(sx0)} ${round1(sy0)} Q${round1(scx)} ${round1(scy)} ${round1(sx1)} ${round1(sy1)}" fill="none" stroke="${shadowStroke}" stroke-opacity="${shadowAlpha.toFixed(3)}" stroke-width="${(fold.width * 1.45).toFixed(1)}" stroke-linecap="round" filter="url(#c-blur)"/>`,
    )
    nodes.push(
      `<path d="M${round1(lx0)} ${round1(ly0)} Q${round1(lcx)} ${round1(lcy)} ${round1(lx1)} ${round1(ly1)}" fill="none" stroke="${lightStroke}" stroke-opacity="${litAlpha.toFixed(3)}" stroke-width="${(fold.width * 0.65).toFixed(1)}" stroke-linecap="round" filter="url(#c-tight)"/>`,
    )
  }

  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 1000" preserveAspectRatio="none">${nodes.join('')}</svg>`
  return svgDataUri(svg)
}

const CACHED_SURFACES = {
  cottonPaper: {
    light: buildCottonPaperTileUri('light'),
    dark: buildCottonPaperTileUri('dark'),
  },
  brushedAluminum: {
    light: buildBrushedAluminumTileUri('light'),
    dark: buildBrushedAluminumTileUri('dark'),
  },
  crumpledPaper: {
    light: buildCrumpledPaperUri('light'),
    dark: buildCrumpledPaperUri('dark'),
  },
} as const

function accentRgbString(accentHex: string, mode: ResolvedMode): string {
  const rgb = parseHexColor(accentHex)
  if (rgb) return `${rgb.r}, ${rgb.g}, ${rgb.b}`
  return mode === 'dark' ? '59, 139, 245' : '0, 113, 227'
}

export function materialCanvasVariables(
  material: BackgroundMaterial,
  mode: ResolvedMode,
  accentHex: string,
): Record<string, string> {
  const dark = mode === 'dark'
  const accentRgb = accentRgbString(accentHex, mode)

  switch (material) {
    case 'cottonPaper':
      return {
        '--mt-accent-rgb': accentRgb,
        '--mt-canvas-bg': dark ? '#141519' : '#F3F0E9',
        '--mt-canvas-image': `${CACHED_SURFACES.cottonPaper[mode]}, ${
          dark
            ? 'linear-gradient(180deg, #17181C 0%, #121317 100%)'
            : 'linear-gradient(180deg, #F7F5F0 0%, #ECE8E0 100%)'
        }`,
        '--mt-canvas-size': '240px 240px, 100% 100%',
        '--mt-canvas-repeat': 'repeat, no-repeat',
      }
    case 'brushedAluminum':
      return {
        '--mt-accent-rgb': accentRgb,
        '--mt-canvas-bg': dark ? '#14171D' : '#E9ECF1',
        '--mt-canvas-image': `${CACHED_SURFACES.brushedAluminum[mode]}, ${
          dark
            ? 'linear-gradient(128deg, rgba(255,255,255,0.05) 0%, rgba(0,0,0,0) 38%, rgba(255,255,255,0.028) 70%, rgba(0,0,0,0.10) 100%)'
            : 'linear-gradient(128deg, rgba(255,255,255,0.48) 0%, rgba(255,255,255,0) 38%, rgba(190,200,214,0.20) 68%, rgba(255,255,255,0.34) 100%)'
        }`,
        '--mt-canvas-size': '320px 120px, 100% 100%',
        '--mt-canvas-repeat': 'repeat, no-repeat',
      }
    case 'liquidGlass': {
      const primaryAlpha = dark ? 0.26 : 0.2
      const secondaryAlpha = dark ? 0.16 : 0.14
      const skyOrb = dark ? 'rgba(92, 138, 224, 0.18)' : 'rgba(116, 174, 244, 0.24)'
      const violetOrb = dark ? 'rgba(136, 114, 214, 0.14)' : 'rgba(180, 164, 236, 0.18)'
      const baseWash = dark
        ? 'linear-gradient(180deg, #10141C 0%, #0B0E14 100%)'
        : 'linear-gradient(180deg, #F1F5FC 0%, #E7EEF8 100%)'
      return {
        '--mt-accent-rgb': accentRgb,
        '--mt-canvas-bg': dark ? '#0D1017' : '#ECF1F9',
        '--mt-canvas-image': [
          `radial-gradient(62% 56% at 14% 12%, rgba(${accentRgb}, ${primaryAlpha}) 0%, transparent 66%)`,
          `radial-gradient(54% 50% at 86% 18%, ${skyOrb} 0%, transparent 64%)`,
          `radial-gradient(58% 52% at 74% 86%, rgba(${accentRgb}, ${secondaryAlpha}) 0%, transparent 66%)`,
          `radial-gradient(50% 48% at 16% 84%, ${violetOrb} 0%, transparent 64%)`,
          baseWash,
        ].join(', '),
        '--mt-canvas-size': '100% 100%',
        '--mt-canvas-repeat': 'no-repeat',
      }
    }
    case 'crumpledPaper':
      return {
        '--mt-accent-rgb': accentRgb,
        '--mt-canvas-bg': dark ? '#14161A' : '#EFEFED',
        '--mt-canvas-image': `${CACHED_SURFACES.crumpledPaper[mode]}, ${
          dark
            ? 'linear-gradient(180deg, #17191E 0%, #111317 100%)'
            : 'linear-gradient(180deg, #F4F4F1 0%, #E9E9E5 100%)'
        }`,
        '--mt-canvas-size': '100% 100%, 100% 100%',
        '--mt-canvas-repeat': 'no-repeat, no-repeat',
      }
    case 'solid':
    default:
      return {
        '--mt-accent-rgb': accentRgb,
        '--mt-canvas-bg': 'var(--mt-bg)',
        '--mt-canvas-image': 'none',
        '--mt-canvas-size': 'auto',
        '--mt-canvas-repeat': 'repeat',
      }
  }
}

/** Compact 40px-tall swatch styling in Settings -> Appearance. */
export function materialThumbnailStyle(
  material: BackgroundMaterial,
  mode: ResolvedMode,
  accentHex: string,
): CSSProperties {
  const dark = mode === 'dark'
  if (material === 'liquidGlass') {
    return {
      backgroundColor: dark ? '#10192E' : '#DCEEFF',
      backgroundImage: dark
        ? 'linear-gradient(135deg, rgba(56,189,248,0.48) 0%, rgba(192,132,252,0.42) 52%, rgba(45,212,191,0.40) 100%), linear-gradient(180deg, #0D1628 0%, #141B2D 100%)'
        : 'linear-gradient(135deg, rgba(56,189,248,0.72) 0%, rgba(244,114,182,0.58) 52%, rgba(250,204,21,0.56) 100%)',
      backgroundSize: '100% 100%',
      backgroundRepeat: 'no-repeat',
    }
  }
  const vars = materialCanvasVariables(material, mode, accentHex)
  if (material === 'cottonPaper') {
    return {
      backgroundColor: vars['--mt-canvas-bg'],
      backgroundImage: vars['--mt-canvas-image'],
      backgroundSize: '120px 120px, 100% 100%',
      backgroundRepeat: 'repeat, no-repeat',
    }
  }
  if (material === 'brushedAluminum') {
    return {
      backgroundColor: vars['--mt-canvas-bg'],
      backgroundImage: vars['--mt-canvas-image'],
      backgroundSize: '160px 60px, 100% 100%',
      backgroundRepeat: 'repeat, no-repeat',
    }
  }
  if (material === 'solid') {
    return {
      backgroundColor: dark ? '#121418' : '#F5F6F8',
    }
  }
  return {
    backgroundColor: vars['--mt-canvas-bg'],
    backgroundImage: vars['--mt-canvas-image'],
    backgroundSize: vars['--mt-canvas-size'],
    backgroundRepeat: vars['--mt-canvas-repeat'],
  }
}
