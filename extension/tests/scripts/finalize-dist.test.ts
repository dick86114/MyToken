import { spawnSync } from 'node:child_process'
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { afterEach, describe, expect, it } from 'vitest'

const scriptSource = readFileSync(resolve(process.cwd(), 'scripts/finalize-dist.mjs'), 'utf8')
const tempRoots: string[] = []

afterEach(() => {
  for (const root of tempRoots.splice(0)) rmSync(root, { recursive: true, force: true })
})

const BASE_MANIFEST = {
  manifest_version: 3,
  name: 'MyToken',
  version: '1.0.0',
  action: { default_popup: 'popup.html' },
  options_page: 'options.html',
  background: { service_worker: 'background.js', type: 'module' },
  permissions: ['storage', 'alarms', 'notifications', 'activeTab', 'offscreen'],
  host_permissions: ['https://api.deepseek.com/*'],
  optional_host_permissions: ['https://api.stepfun.com/*', 'http://*/*', 'https://*/*'],
}

interface ProjectOptions {
  capabilities?: string
  skipFile?: string
  packageVersion?: string
}

function createProject(
  manifestOverrides: Record<string, unknown> = {},
  options: ProjectOptions = {},
): string {
  const root = mkdtempSync(join(tmpdir(), 'mytoken-finalize-'))
  tempRoots.push(root)
  mkdirSync(join(root, 'scripts'), { recursive: true })
  writeFileSync(join(root, 'scripts', 'finalize-dist.mjs'), scriptSource)
  mkdirSync(join(root, 'dist'), { recursive: true })
  for (const file of [
    'popup.html',
    'options.html',
    'offscreen.html',
    'background.js',
    'icons/icon-16.png',
    'icons/icon-32.png',
    'icons/icon-48.png',
    'icons/icon-128.png',
  ]) {
    if (file === options.skipFile) continue
    const target = join(root, 'dist', file)
    mkdirSync(dirname(target), { recursive: true })
    writeFileSync(target, 'fixture')
  }
  writeFileSync(
    join(root, 'package.json'),
    JSON.stringify({ version: options.packageVersion ?? '1.0.0' }),
  )
  writeFileSync(
    join(root, 'manifest.json'),
    JSON.stringify({ ...BASE_MANIFEST, ...manifestOverrides }),
  )
  mkdirSync(join(root, 'src', 'domain'), { recursive: true })
  writeFileSync(
    join(root, 'src', 'domain', 'capabilities.ts'),
    options.capabilities ??
      "export const PROVIDERS = {\n  deepseek: {\n    providerId: 'deepseek',\n    defaultBaseURL: 'https://api.deepseek.com',\n  },\n}\n",
  )
  return root
}

function runFinalize(root: string) {
  return spawnSync(process.execPath, [join(root, 'scripts', 'finalize-dist.mjs')], {
    encoding: 'utf8',
  })
}

function expectFailure(
  overrides: Record<string, unknown>,
  expected: string,
  options: ProjectOptions = {},
) {
  const result = runFinalize(createProject(overrides, options))
  expect(result.status).not.toBe(0)
  expect(result.stderr).toContain(expected)
}

describe('finalize-dist V1 manifest red lines', () => {
  it('accepts a valid manifest with the current provider origins', () => {
    const result = runFinalize(createProject())
    expect(result.status).toBe(0)
    expect(result.stdout).toContain('finalize-dist ok')
  })

  it('rejects externally_connectable, web_accessible_resources and unknown permissions', () => {
    expectFailure({ externally_connectable: { matches: ['https://example.com/*'] } }, 'externally_connectable')
    expectFailure(
      {
        web_accessible_resources: [
          { resources: ['popup.html'], matches: ['<all_urls>'] },
        ],
      },
      'web_accessible_resources resource is not allowlisted',
    )
    expectFailure({ permissions: [...BASE_MANIFEST.permissions, 'cookies'] }, 'V1 allowlist')
    expectFailure({ permissions: [...BASE_MANIFEST.permissions, 'tabs'] }, 'tabs permission is forbidden')
    expectFailure({ optional_permissions: ['cookies'] }, 'optional_permissions are forbidden')
  })

  it('limits optional_host_permissions to https origins and the two blanket patterns', () => {
    expectFailure({ optional_host_permissions: ['<all_urls>'] }, 'blanket permission')
    expectFailure(
      { optional_host_permissions: ['http://example.com/*'] },
      'optional_host_permissions must be',
    )
    const explicitHttps = runFinalize(
      createProject({
        optional_host_permissions: [
          'https://api.stepfun.com/*',
          'https://new.example.com/*',
          'http://*/*',
          'https://*/*',
        ],
      }),
    )
    expect(explicitHttps.status).toBe(0)
  })

  it('validates content_security_policy branches', () => {
    expectFailure(
      { content_security_policy: "script-src 'self' 'unsafe-inline'" },
      'unsafe script sources',
    )
    expectFailure(
      { content_security_policy: 'script-src https://evil.example' },
      'must restrict script-src',
    )
    expectFailure(
      { content_security_policy: "default-src 'none'" },
      "must restrict script-src/default-src to 'self'",
    )
    const safe = runFinalize(
      createProject({
        content_security_policy: {
          extension_pages: "script-src 'self'; object-src 'self'",
        },
      }),
    )
    expect(safe.status).toBe(0)
  })

  it('rejects uncovered provider origins, version mismatches and missing files', () => {
    expectFailure(
      { optional_host_permissions: ['https://api.stepfun.com/*', 'https://*/*'] },
      'is not covered by host_permissions or optional_host_permissions',
      {
        capabilities:
          "export const PROVIDERS = {\n  missing: {\n    providerId: 'missing',\n    defaultBaseURL: 'http://api.missing.example',\n  },\n}\n",
      },
    )
    expectFailure({ version: '2.0.0' }, 'does not match package.json')
    expectFailure({}, 'missing or empty dist/popup.html', { skipFile: 'popup.html' })
  })
})
