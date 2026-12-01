export interface Rgb {
  r: number
  g: number
  b: number
}

export function parseHexColor(value: string): Rgb | null {
  const match = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(value.trim())
  if (!match) return null
  const raw = match[1]
  const hex = raw.length === 3 ? raw.split('').map((char) => char + char).join('') : raw
  const numeric = Number.parseInt(hex, 16)
  return {
    r: (numeric >> 16) & 0xff,
    g: (numeric >> 8) & 0xff,
    b: numeric & 0xff,
  }
}

/**
 * AppTheme.gaugeTickColor / the UI design's blendHex: the accent at 42%
 * composited over the card colour, returned opaque so overlapping bezel
 * strokes cannot tint the unlit ticks.
 */
export function blendHex(fg: string, bg: string, alpha: number): string {
  const foreground = parseHexColor(fg)
  const background = parseHexColor(bg)
  if (!foreground || !background) return fg
  const clamped = Math.min(1, Math.max(0, alpha))
  const mix = (a: number, b: number) => Math.round(a * clamped + b * (1 - clamped))
  return `rgb(${mix(foreground.r, background.r)},${mix(foreground.g, background.g)},${mix(foreground.b, background.b)})`
}

export function hexToRgba(hex: string, alpha: number): string {
  const rgb = parseHexColor(hex)
  if (!rgb) return hex
  return `rgba(${rgb.r},${rgb.g},${rgb.b},${alpha})`
}
