#!/usr/bin/env node
// Generates static PNG fallbacks for the manifest icon slots without any
// native dependency: a dark squircle with the electric-blue M wing and the
// white chamfered T from the product mark.

import { deflateSync } from 'node:zlib'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const outDir = resolve(root, 'public/icons')
mkdirSync(outDir, { recursive: true })

const SIZES = [16, 32, 48, 128]

function crc32(buffer) {
  let crc = 0xffffffff
  for (const byte of buffer) {
    crc ^= byte
    for (let bit = 0; bit < 8; bit += 1) {
      crc = crc & 1 ? (crc >>> 1) ^ 0xedb88320 : crc >>> 1
    }
  }
  return (crc ^ 0xffffffff) >>> 0
}

function chunk(type, data) {
  const typeBuffer = Buffer.from(type, 'ascii')
  const length = Buffer.alloc(4)
  length.writeUInt32BE(data.length, 0)
  const crcBuffer = Buffer.alloc(4)
  crcBuffer.writeUInt32BE(crc32(Buffer.concat([typeBuffer, data])), 0)
  return Buffer.concat([length, typeBuffer, data, crcBuffer])
}

function encodePNG(width, height, pixels) {
  const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 6 // RGBA
  const raw = Buffer.alloc((width * 4 + 1) * height)
  for (let y = 0; y < height; y += 1) {
    raw[y * (width * 4 + 1)] = 0
    pixels.copy(raw, y * (width * 4 + 1) + 1, y * width * 4, (y + 1) * width * 4)
  }
  return Buffer.concat([
    signature,
    chunk('IHDR', ihdr),
    chunk('IDAT', deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

function mix(a, b, t) {
  return a + (b - a) * t
}

function drawIcon(size) {
  const pixels = Buffer.alloc(size * size * 4)
  const radius = size * 0.24
  const blueTop = [29, 187, 255]
  const blueBottom = [12, 107, 255]
  const bgTop = [38, 46, 59]
  const bgBottom = [26, 33, 43]

  const insideRounded = (x, y) => {
    const left = radius
    const right = size - radius
    const top = radius
    const bottom = size - radius
    if (x >= left && x <= right) return y >= 0 && y <= size
    if (y >= top && y <= bottom) return x >= 0 && x <= size
    const cx = x < left ? left : right
    const cy = y < top ? top : bottom
    return (x - cx) ** 2 + (y - cy) ** 2 <= radius ** 2
  }

  // Blue M wing: thick diagonal from lower-left to center.
  const inBlueWing = (x, y) => {
    const nx = x / size
    const ny = y / size
    const along = nx > 0.24 && nx < 0.56 && ny > 0.22 && ny < 0.76
    const diagonal = Math.abs(ny - (0.22 + (nx - 0.24) * 2.2)) < 0.13
    return along && diagonal
  }
  // White chamfered T.
  const inWhiteT = (x, y) => {
    const nx = x / size
    const ny = y / size
    const horizontal = nx > 0.44 && nx < 0.76 && ny > 0.42 && ny < 0.57
    const vertical = nx > 0.57 && nx < 0.7 && ny > 0.42 && ny < 0.8
    return horizontal || vertical
  }

  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) {
      const index = (y * size + x) * 4
      if (!insideRounded(x + 0.5, y + 0.5)) {
        pixels[index + 3] = 0
        continue
      }
      const t = y / Math.max(1, size - 1)
      let r = mix(bgTop[0], bgBottom[0], t)
      let g = mix(bgTop[1], bgBottom[1], t)
      let b = mix(bgTop[2], bgBottom[2], t)
      if (inBlueWing(x, y)) {
        r = mix(blueTop[0], blueBottom[0], t)
        g = mix(blueTop[1], blueBottom[1], t)
        b = mix(blueTop[2], blueBottom[2], t)
      }
      if (inWhiteT(x, y)) {
        r = 244
        g = 246
        b = 249
      }
      pixels[index] = Math.round(r)
      pixels[index + 1] = Math.round(g)
      pixels[index + 2] = Math.round(b)
      pixels[index + 3] = 255
    }
  }
  return encodePNG(size, size, pixels)
}

for (const size of SIZES) {
  const file = resolve(outDir, `icon-${size}.png`)
  writeFileSync(file, drawIcon(size))
  console.log(`generated ${file}`)
}
