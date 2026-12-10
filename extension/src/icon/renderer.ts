import { clampPercent } from '../domain/health'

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

const COLORS = {
  light: {
    track: '#DDE1E8',
    ink: '#111318',
    accent: '#0071E3',
    warning: '#D9932E',
    critical: '#E15B5B',
  },
  dark: {
    track: '#3A4049',
    ink: '#F1F3F6',
    accent: '#3B8BF5',
    warning: '#D9932E',
    critical: '#E15B5B',
  },
} as const

export interface IconRenderOptions {
  size: 16 | 32
  style: 'ring' | 'number'
  percent: number
  tone: GaugeTone
  dark: boolean
  /** Pre-formatted numeral, already honoring the hide-units switch. */
  numberText: string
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
  const palette = dark ? COLORS.dark : COLORS.light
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
  const palette = options.dark ? COLORS.dark : COLORS.light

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

  // Neutral, high-contrast numeral. Alert state never floods the tile with red.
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
  // White halo keeps the dark-neutral glyph legible on a dark browser toolbar
  // while remaining invisible against a light one.
  ctx.strokeStyle = '#FFFFFF'
  ctx.lineWidth = Math.max(1.4, fontSize * 0.16)
  ctx.lineJoin = 'round'
  ctx.strokeText(text, size / 2, size / 2 + fontSize * 0.04)
  ctx.fillText(text, size / 2, size / 2 + fontSize * 0.04)
  if (options.tone === 'critical') {
    ctx.strokeStyle = palette.critical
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
