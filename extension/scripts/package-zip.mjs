#!/usr/bin/env node
// Packs dist/ with the *contents* at the archive root (no dist/ prefix), so the
// produced zip can be extracted and loaded directly as an unpacked extension.

import { createHash } from 'node:crypto'
import { createWriteStream, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import archiver from 'archiver'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const dist = resolve(root, 'dist')
const releaseDir = resolve(root, 'release')
const dryRun = process.argv.includes('--dry-run')

const manifestPath = resolve(dist, 'manifest.json')
if (!existsSync(dist) || !existsSync(manifestPath)) {
  console.error('dist/manifest.json is missing; run `pnpm build` first')
  process.exit(1)
}

const required = ['popup.html', 'options.html', 'background.js', 'icons/icon-128.png']
for (const file of required) {
  const target = resolve(dist, file)
  if (!existsSync(target) || statSync(target).size === 0) {
    console.error(`dist/${file} is missing or empty`)
    process.exit(1)
  }
}

const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'))
const version = manifest.version
const filename = `mytoken-chrome-v${version}.zip`
const zipPath = resolve(releaseDir, filename)

if (dryRun) {
  console.log(`package-zip dry-run ok · would produce ${filename} from dist/ contents`)
  process.exit(0)
}

mkdirSync(releaseDir, { recursive: true })

await new Promise((resolvePromise, rejectPromise) => {
  const output = createWriteStream(zipPath)
  const archive = archiver('zip', { zlib: { level: 9 } })
  output.on('close', resolvePromise)
  output.on('error', rejectPromise)
  archive.on('error', rejectPromise)
  archive.pipe(output)
  archive.directory(dist, false)
  void archive.finalize()
})

const bytes = readFileSync(zipPath)
const digest = createHash('sha256').update(bytes).digest('hex')
const sums = `${digest}  ${filename}\n`
writeFileSync(resolve(releaseDir, 'SHA256SUMS.txt'), sums)
console.log(`packed ${zipPath} (${(bytes.length / 1024).toFixed(1)} KiB)`)
console.log(sums.trim())
