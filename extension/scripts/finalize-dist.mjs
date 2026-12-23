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
const ALLOWED_PERMISSIONS = new Set(['storage', 'alarms', 'notifications', 'activeTab', 'offscreen'])
const WEB_ACCESSIBLE_ALLOWLIST = new Set([])

if (manifest.side_panel || manifest.sidePanel) errors.push('V1 must not declare a side panel')
const permissions = Array.isArray(manifest.permissions) ? manifest.permissions : []
if (manifest.permissions !== undefined && !Array.isArray(manifest.permissions)) {
  errors.push('manifest.permissions must be an array')
}
if (permissions.includes('tabs')) errors.push('the tabs permission is forbidden')
if (permissions.includes('sidePanel')) errors.push('the sidePanel permission is forbidden')
for (const permission of permissions) {
  if (
    permission !== 'tabs' &&
    permission !== 'sidePanel' &&
    !ALLOWED_PERMISSIONS.has(permission)
  ) {
    errors.push(`permission is not in the V1 allowlist: ${String(permission)}`)
  }
}
if (manifest.optional_permissions !== undefined) {
  const optionalPermissions = manifest.optional_permissions
  if (!Array.isArray(optionalPermissions) || optionalPermissions.length > 0) {
    errors.push('optional_permissions are forbidden in V1')
  }
}
if (manifest.externally_connectable !== undefined) {
  errors.push('externally_connectable is forbidden in V1')
}
if (manifest.web_accessible_resources !== undefined) {
  const resources = manifest.web_accessible_resources
  if (!Array.isArray(resources)) {
    errors.push('web_accessible_resources must be an array when present')
  } else {
    for (const entry of resources) {
      if (!entry || typeof entry !== 'object' || !Array.isArray(entry.resources)) {
        errors.push('web_accessible_resources entries must declare a resources array')
        continue
      }
      for (const resource of entry.resources) {
        if (typeof resource !== 'string' || !WEB_ACCESSIBLE_ALLOWLIST.has(resource)) {
          errors.push(`web_accessible_resources resource is not allowlisted in V1: ${String(resource)}`)
        }
      }
      const matches = Array.isArray(entry.matches) ? entry.matches : []
      if (matches.some((match) => match === '<all_urls>' || match === '*://*/*')) {
        errors.push('web_accessible_resources must not match <all_urls> or *://*/*')
      }
    }
  }
}

function validateCspPolicy(policy, label) {
  if (typeof policy !== 'string' || !policy.trim()) {
    errors.push(`content_security_policy ${label} must be a non-empty string`)
    return
  }
  const normalized = policy.toLowerCase()
  if (/unsafe-eval|unsafe-inline|wasm-unsafe-eval/.test(normalized)) {
    errors.push(`content_security_policy ${label} must not allow unsafe script sources`)
  }
  let restrictsScriptsToSelf = false
  for (const rawDirective of normalized.split(';')) {
    const directive = rawDirective.trim()
    if (!directive) continue
    const [name, ...sources] = directive.split(/\s+/)
    if (name !== 'script-src' && name !== 'default-src') continue
    for (const source of sources) {
      if (source === "'self'") {
        restrictsScriptsToSelf = true
        continue
      }
      if (source === "'none'") continue
      if (
        source === '*' ||
        source.startsWith('http:') ||
        source.startsWith('https:') ||
        source.startsWith('data:') ||
        source.startsWith('blob:') ||
        source.includes('://')
      ) {
        errors.push(
          `content_security_policy ${label} must restrict ${name} to 'self': ${source}`,
        )
      }
    }
  }
  if (!restrictsScriptsToSelf) {
    errors.push(`content_security_policy ${label} must restrict script-src/default-src to 'self'`)
  }
}

if (manifest.content_security_policy !== undefined) {
  const csp = manifest.content_security_policy
  if (typeof csp === 'string') {
    validateCspPolicy(csp, 'extension_pages')
  } else if (csp && typeof csp === 'object') {
    if (csp.extension_pages === undefined) {
      errors.push('content_security_policy object must declare extension_pages')
    } else {
      validateCspPolicy(csp.extension_pages, 'extension_pages')
    }
    if (csp.sandbox !== undefined && typeof csp.sandbox !== 'string') {
      errors.push('content_security_policy sandbox must be a string')
    }
  } else {
    errors.push('content_security_policy must be a string or an object')
  }
}
const hostPermissions = Array.isArray(manifest.host_permissions) ? manifest.host_permissions : []
if (manifest.host_permissions !== undefined && !Array.isArray(manifest.host_permissions)) {
  errors.push('host_permissions must be an array')
}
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

const optionalHostPermissions = Array.isArray(manifest.optional_host_permissions)
  ? manifest.optional_host_permissions
  : []
if (
  manifest.optional_host_permissions !== undefined &&
  !Array.isArray(manifest.optional_host_permissions)
) {
  errors.push('optional_host_permissions must be an array')
}
const OPTIONAL_BLANKET = new Set(['http://*/*', 'https://*/*'])
const OPTIONAL_HTTPS_ORIGIN = /^https:\/\/[A-Za-z0-9.-]+(?::\d+)?\/\*$/
for (const optional of optionalHostPermissions) {
  if (typeof optional !== 'string') {
    errors.push(`optional_host_permissions entries must be strings: ${String(optional)}`)
    continue
  }
  if (optional.includes('<all_urls>') || optional === '*://*/*') {
    errors.push(`optional_host_permissions must not be a blanket permission: ${optional}`)
    continue
  }
  if (!OPTIONAL_BLANKET.has(optional) && !OPTIONAL_HTTPS_ORIGIN.test(optional)) {
    errors.push(
      `optional_host_permissions must be https://<host>/*, http://*/* or https://*/*: ${optional}`,
    )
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
