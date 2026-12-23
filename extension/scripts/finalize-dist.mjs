#!/usr/bin/env node
// Copies and validates manifest.json after the Vite build, then enforces the
// V1 permission red lines before a dist/ can be packaged.

import { copyFileSync, existsSync, readFileSync, statSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const dist = resolve(root, 'dist')
const manifestSource = resolve(root, 'manifest.json')
const manifestTarget = resolve(dist, 'manifest.json')

if (!existsSync(dist)) {
  console.error('dist/ does not exist; run `vite build` first')
  process.exit(1)
}
copyFileSync(manifestSource, manifestTarget)

const manifest = JSON.parse(readFileSync(manifestTarget, 'utf8'))
const pkg = JSON.parse(readFileSync(resolve(root, 'package.json'), 'utf8'))

const requiredFiles = [
  'popup.html',
  'options.html',
  'offscreen.html',
  'background.js',
  'icons/icon-16.png',
  'icons/icon-32.png',
  'icons/icon-48.png',
  'icons/icon-128.png',
]

const errors = []
for (const file of requiredFiles) {
  const target = resolve(dist, file)
  if (!existsSync(target) || statSync(target).size === 0) {
    errors.push(`missing or empty dist/${file}`)
  }
}

if (manifest.manifest_version !== 3) errors.push('manifest_version must be 3')
if (manifest.version !== pkg.version) {
  errors.push(`manifest version ${manifest.version} does not match package.json ${pkg.version}`)
}
if (!/^\d+\.\d+\.\d+$/.test(manifest.version)) {
  errors.push('manifest version must be SemVer X.Y.Z')
}
if (manifest.side_panel || manifest.sidePanel) errors.push('V1 must not declare a side panel')
if (manifest.permissions?.includes('tabs')) errors.push('the tabs permission is forbidden')
if (manifest.permissions?.includes('sidePanel')) errors.push('the sidePanel permission is forbidden')
const hostPermissions = manifest.host_permissions ?? []
if (hostPermissions.some((pattern) => pattern.includes('<all_urls>') || pattern === '*://*/*')) {
  errors.push('<all_urls> is forbidden')
}
if (manifest.content_scripts) errors.push('content_scripts are forbidden')
if (manifest.action?.default_popup !== 'popup.html') errors.push('action.default_popup must be popup.html')
if (manifest.options_page !== 'options.html') errors.push('options_page must be options.html')
if (manifest.background?.service_worker !== 'background.js') {
  errors.push('background.service_worker must be background.js')
}
for (const host of hostPermissions) {
  if (!/^https:\/\//.test(host)) errors.push(`host_permissions must be https: ${host}`)
}

const optionalHostPermissions = manifest.optional_host_permissions ?? []
for (const optional of optionalHostPermissions) {
  if (optional.includes('<all_urls>') || optional === '*://*/*') {
    errors.push(`optional_host_permissions must not be a blanket permission: ${optional}`)
  }
  if (!/^https?:\/\//.test(optional)) {
    errors.push(`optional_host_permissions must be http(s): ${optional}`)
  }
}

// Every provider default origin must be requestable from the manifest, either
// already granted via host_permissions or available for on-demand requests.
const capabilitiesSource = readFileSync(resolve(root, 'src/domain/capabilities.ts'), 'utf8')
const requestable = [...hostPermissions, ...optionalHostPermissions]
for (const match of capabilitiesSource.matchAll(
  /providerId:\s*'([^']+)'[\s\S]*?defaultBaseURL:\s*'([^']*)'/g,
)) {
  const [, providerId, defaultBaseURL] = match
  if (!defaultBaseURL) continue
  let parsed
  try {
    parsed = new URL(defaultBaseURL)
  } catch {
    errors.push(`PROVIDERS.${providerId}.defaultBaseURL is not a valid URL: ${defaultBaseURL}`)
    continue
  }
  const originPattern = `${parsed.origin}/*`
  const wildcardPattern = `${parsed.protocol}//*/*`
  if (!requestable.includes(originPattern) && !requestable.includes(wildcardPattern)) {
    errors.push(
      `PROVIDERS.${providerId} default origin ${originPattern} is not covered by host_permissions or optional_host_permissions`,
    )
  }
}

if (errors.length) {
  console.error('finalize-dist validation failed:')
  for (const error of errors) console.error(` - ${error}`)
  process.exit(1)
}

const backgroundSize = statSync(resolve(dist, 'background.js')).size
console.log(
  `finalize-dist ok · MyToken v${manifest.version} · background.js ${(backgroundSize / 1024).toFixed(1)} KiB`,
)
