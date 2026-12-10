import { clampPercent } from '../domain/health'
import type { MenuBarDisplayStyle } from '../domain/types'

/**
 * Shared 270° focus-ring / neutral numeral icon renderer. The same code runs
 * on OffscreenCanvas in the MV3 service worker and on `<canvas>` in the
 * Options live preview.
 */

export const FOCUS_RING = {
  viewBox: 64,
  center: 32,
  segmentCount: 12,
  arcStartAngle: 135,
  arcSweepAngle: 270,
  segmentSweepAngle: 18.1,
  segmentGapDegrees: 2.2,
  minPartialSweepAngle: 1.5,
  segmentRadius: 26,
  segmentStroke: 6,
} as const

export type GaugeTone = 'normal' | 'warning' | 'critical'

export interface RingFill {
  fullSegments: number
  partialSweepDegrees: number
}

export function ringFill(percent: number | null | undefined): RingFill {
  const value = (clampPercent(percent ?? 0) / 100) * FOCUS_RING.segmentCount
  const fullSegments = Math.min(FOCUS_RING.segmentCount, Math.max(0, Math.floor(value)))
  const fraction = value - fullSegments
  const partialSweepDegrees =
    fullSegments < FOCUS_RING.segmentCount && fraction > 0
      ? Math.min(
          FOCUS_RING.segmentSweepAngle,
          Math.max(FOCUS_RING.minPartialSweepAngle, fraction * FOCUS_RING.segmentSweepAngle),
        )
      : 0
  return { fullSegments, partialSweepDegrees }
}

export function segmentStartAngle(index: number): number {
  return (
    FOCUS_RING.arcStartAngle +
    index * (FOCUS_RING.arcSweepAngle / FOCUS_RING.segmentCount) +
    FOCUS_RING.segmentGapDegrees
  )
}

/** Continuous unlit track starts where the partial arc ends. */
export function unlitTrackStartAngle(fill: RingFill): number {
  return segmentStartAngle(fill.fullSegments) + fill.partialSweepDegrees
}

/** Runs to the last cell's end angle (402.8°); 0 when all twelve are lit. */
export function unlitTrackSweep(fill: RingFill): number {
  if (fill.fullSegments >= FOCUS_RING.segmentCount) return 0
  return (
    FOCUS_RING.arcStartAngle +
    FOCUS_RING.arcSweepAngle -
    FOCUS_RING.segmentGapDegrees -
    unlitTrackStartAngle(fill)
  )
}

export function toneForPercent(percent: number, warning = 80, critical = 95): GaugeTone {
  if (percent >= critical) return 'critical'
  if (percent >= warning) return 'warning'
  return 'normal'
}

/**
 * Toolbar palette keyed by the *toolbar* theme, not the popup theme:
 * - light toolbar → near-black ink, dark low-opacity track, deeper health hues;
 * - dark toolbar → near-white ink, light low-opacity track, brighter health hues.
 *
 * Numerals stay monochrome in every tone (macOS menu-bar alert behavior); only
 * the progress/ring fills carry the health color.
 */
export interface ToolbarPalette {
  /** Unlit ring segment / vertical-bar well, translucent so it reads on any toolbar. */
  track: string
  /** Solid numeral ink. */
  ink: string
  accent: string
  warning: string
  critical: string
}

export const TOOLBAR_PALETTES: Record<'light' | 'dark', ToolbarPalette> = {
  light: {
    track: 'rgba(17, 19, 24, 0.22)',
    ink: '#111318',
    accent: '#0071E3',
    warning: '#B26A0E',
    critical: '#C93A3A',
  },
  dark: {
    track: 'rgba(247, 248, 250, 0.32)',
    ink: '#F7F8FA',
    accent: '#5AA7FF',
    warning: '#F0B45B',
    critical: '#FF7B7B',
  },
}

export function toolbarPalette(dark: boolean): ToolbarPalette {
  return dark ? TOOLBAR_PALETTES.dark : TOOLBAR_PALETTES.light
}

export interface IconRenderOptions {
  size: 16 | 32
  style: MenuBarDisplayStyle
  percent: number
  tone: GaugeTone
  dark: boolean
  /** Pre-formatted numeral, already honoring the hide-units switch. */
  numberText: string
}

export interface VerticalBarGeometry {
  x: number
  y: number
  width: number
  height: number
  radius: number
  /** Lit portion measured from the bottom edge; 0 at 0%. */
  fillHeight: number
}

/**
 * macOS-menu-bar-style vertical capsule: a rounded track filled from the
 * bottom up in proportion to the used percentage. Pure geometry so the icon
 * can be asserted without a canvas.
 */
export function verticalBarGeometry(size: number, percent: number): VerticalBarGeometry {
  const width = Math.max(4, Math.round(size * 0.4))
  const height = Math.max(6, Math.round(size * 0.82))
  const x = Math.round((size - width) / 2)
  const y = Math.round((size - height) / 2)
  const radius = width / 2
  const ratio = clampPercent(percent) / 100
  let fillHeight = Math.round(height * ratio)
  if (ratio > 0 && fillHeight < 2) fillHeight = 2
  return { x, y, width, height, radius, fillHeight: Math.min(height, fillHeight) }
}

function roundedRectPath(
  ctx: CanvasRenderingContext2D | OffscreenCanvasRenderingContext2D,
  x: number,
  y: number,
  width: number,
  height: number,
  radius: number,
): void {
  const r = Math.min(radius, width / 2, height / 2)
  ctx.beginPath()
  if (typeof ctx.roundRect === 'function') {
    ctx.roundRect(x, y, width, height, r)
    return
  }
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + width, y, x + width, y + height, r)
  ctx.arcTo(x + width, y + height, x, y + height, r)
  ctx.arcTo(x, y + height, x, y, r)
  ctx.arcTo(x, y, x + width, y, r)
  ctx.closePath()
}

export function formatIconNumber(percent: number, hideUnits: boolean): string {
  return `${Math.round(clampPercent(percent))}${hideUnits ? '' : '%'}`
}

function createCanvas(size: number): {
  canvas: OffscreenCanvas | HTMLCanvasElement
  ctx: CanvasRenderingContext2D | OffscreenCanvasRenderingContext2D
} {
  if (typeof OffscreenCanvas !== 'undefined') {
    const canvas = new OffscreenCanvas(size, size)
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('OffscreenCanvas 2D context unavailable')
    return { canvas, ctx }
  }
  if (typeof document !== 'undefined') {
    const canvas = document.createElement('canvas')
    canvas.width = size
    canvas.height = size
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('canvas 2D context unavailable')
    return { canvas, ctx }
  }
  throw new Error('no canvas implementation available')
}

function arcPath(
  ctx: CanvasRenderingContext2D | OffscreenCanvasRenderingContext2D,
  startDegrees: number,
  sweepDegrees: number,
): void {
  const start = (startDegrees * Math.PI) / 180
  const end = ((startDegrees + sweepDegrees) * Math.PI) / 180
  ctx.beginPath()
  ctx.arc(FOCUS_RING.center, FOCUS_RING.center, FOCUS_RING.segmentRadius, start, end)
  ctx.stroke()
}

function litColor(tone: GaugeTone, dark: boolean): string {
  const palette = toolbarPalette(dark)
  if (tone === 'critical') return palette.critical
  if (tone === 'warning') return palette.warning
  return palette.accent
}

/** Draws the icon into a canvas sized `size × size`. */
export function drawIcon(
  ctx: CanvasRenderingContext2D | OffscreenCanvasRenderingContext2D,
  options: IconRenderOptions,
): void {
  const { size } = options
  ctx.clearRect(0, 0, size, size)
  const palette = toolbarPalette(options.dark)

  if (options.style === 'ring') {
    const scale = size / FOCUS_RING.viewBox
    ctx.save()
    ctx.scale(scale, scale)
    ctx.lineWidth = FOCUS_RING.segmentStroke
    ctx.lineCap = 'round'
    const fill = ringFill(options.percent)
    if (unlitTrackSweep(fill) > 0) {
      ctx.strokeStyle = palette.track
      arcPath(ctx, unlitTrackStartAngle(fill), unlitTrackSweep(fill))
    }
    ctx.strokeStyle = litColor(options.tone, options.dark)
    for (let index = 0; index < fill.fullSegments; index += 1) {
      arcPath(ctx, segmentStartAngle(index), FOCUS_RING.segmentSweepAngle)
    }
    if (fill.partialSweepDegrees > 0) {
      arcPath(ctx, segmentStartAngle(fill.fullSegments), fill.partialSweepDegrees)
    }
    ctx.restore()
    return
  }

  if (options.style === 'bar') {
    const bar = verticalBarGeometry(size, options.percent)
    ctx.save()
    roundedRectPath(ctx, bar.x, bar.y, bar.width, bar.height, bar.radius)
    ctx.fillStyle = palette.track
    ctx.fill()
    if (bar.fillHeight > 0) {
      ctx.save()
      roundedRectPath(ctx, bar.x, bar.y, bar.width, bar.height, bar.radius)
      ctx.clip()
      ctx.fillStyle = litColor(options.tone, options.dark)
      ctx.fillRect(
        bar.x,
        bar.y + bar.height - bar.fillHeight,
        bar.width,
        bar.fillHeight,
      )
      ctx.restore()
    }
    ctx.restore()
    return
  }

  // Solid numeral: the glyph is filled edge to edge, never stroked or hollowed.
  const text = options.numberText || formatIconNumber(options.percent, false)
  let fontSize = size * (text.length >= 3 ? 0.54 : 0.64)
  ctx.save()
  ctx.fillStyle = palette.ink
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.font = `700 ${fontSize}px ui-monospace, 'SF Mono', Menlo, monospace`
  const width = ctx.measureText(text).width
  const maxWidth = size - 1.5
  if (width > maxWidth) {
    fontSize = Math.max(6, fontSize * (maxWidth / width))
    ctx.font = `700 ${fontSize}px ui-monospace, 'SF Mono', Menlo, monospace`
  }
  ctx.fillText(text, size / 2, size / 2 + fontSize * 0.04)
  // Alert numerals stay monochrome (macOS menu-bar convention): a neutral
  // underline marks the critical tone without recoloring the digits.
  if (options.tone === 'critical') {
    ctx.strokeStyle = palette.ink
    ctx.lineWidth = Math.max(1, size * 0.075)
    ctx.lineCap = 'round'
    ctx.beginPath()
    ctx.moveTo(size * 0.24, size * 0.84)
    ctx.lineTo(size * 0.76, size * 0.84)
    ctx.stroke()
  }
  ctx.restore()
}

export function renderIconImageData(options: IconRenderOptions): ImageData {
  const { canvas, ctx } = createCanvas(options.size)
  drawIcon(ctx, options)
  const context2d = ctx as CanvasRenderingContext2D
  if (typeof context2d.getImageData === 'function') {
    return context2d.getImageData(0, 0, options.size, options.size)
  }
  const offscreen = canvas as OffscreenCanvas
  const image = offscreen.getContext('2d') as OffscreenCanvasRenderingContext2D
  return image.getImageData(0, 0, options.size, options.size)
}

export function renderIconToCanvas(
  canvas: HTMLCanvasElement,
  options: IconRenderOptions,
): void {
  canvas.width = options.size
  canvas.height = options.size
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  drawIcon(ctx, options)
}
