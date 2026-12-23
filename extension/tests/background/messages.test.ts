import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../../src/providers/registry', () => ({
  fetchCredentialSnapshot: vi.fn(),
}))

import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { handleMessage } from '../../src/background/index'
import { parseBackup } from '../../src/domain/backup'
import type {
  BackgroundResponse,
  ExportBackupResult,
  ImportBackupResult,
} from '../../src/domain/messages'
import { DEFAULT_SETTINGS, type AccountSnapshot, type Credential } from '../../src/domain/types'
import {
  DOCKER_SECRET_ID,
  clearMemoryStorage,
  defaultConfig,
  loadConfig,
  saveConfig,
  saveSnapshots,
} from '../../src/storage/localStore'
import { secretVault } from '../../src/storage/secretVault'

const INVALID_ENVELOPE = {
  v: 1 as const,
  algorithm: 'AES-256-GCM' as const,
  iv: 'AAAAAAAAAAAAAAAA',
  ct: 'AAAA',
}

function credential(id: string, overrides: Partial<Credential> = {}): Credential {
  return {
    id,
    name: `凭证 ${id.slice(0, 4)}`,
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    isEnabled: true,
    sortOrder: 0,
    metadata: {},
    keySuffix: 'test',
    ...overrides,
  }
}

function snapshotFor(credentialId: string, overrides: Partial<AccountSnapshot> = {}): AccountSnapshot {
  return {
    credentialId,
    providerId: 'deepseek',
    kind: 'balance',
    planName: 'API 余额',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 1_797_000_000,
    allowedModels: [],
    metrics: [],
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
    retryCount: 0,
    ...overrides,
  }
}

function dataOf<T>(response: BackgroundResponse): T {
  expect(response.ok).toBe(true)
  if (!response.ok) throw new Error(response.error)
  return response.data as T
}

function credentialInput(target: Credential): Omit<Credential, 'keySuffix'> {
  const { keySuffix: _keySuffix, ...rest } = target
  return rest
}

beforeAll(async () => {
  // Let the module-level boot() finish before tests reset memory storage.
  await new Promise((resolve) => setTimeout(resolve, 25))
})

beforeEach(() => {
  clearMemoryStorage()
  vi.mocked(fetchCredentialSnapshot).mockReset()
})

describe('background message security and backup behavior', () => {
  it('redacts the submitted secret in testCredential errors', async () => {
    const secret = 'custom-admin-key-123'
    vi.mocked(fetchCredentialSnapshot).mockRejectedValueOnce(new Error(`echo ${secret}`))
    const response = await handleMessage({
      type: 'testCredential',
      credential: credentialInput(credential('11111111-1111-4111-8111-111111111111')),
      secret,
    })
    const data = dataOf<{ ok: boolean; error: string }>(response)
    expect(data.ok).toBe(false)
    expect(data.error).not.toContain(secret)
    expect(data.error).toContain('••••-123')
  })

  it('redacts the saved secret in testSavedCredential errors', async () => {
    const secret = 'saved-nonstandard-key-9876'
    const target = credential('11111111-1111-4111-8111-111111111111')
    const envelope = await secretVault.encrypt(secret)
    await saveConfig({
      ...defaultConfig(),
      settings: { ...DEFAULT_SETTINGS, mode: 'standalone' },
      credentials: [target],
      displayOrder: [target.id],
      secrets: { [target.id]: envelope },
    })
    vi.mocked(fetchCredentialSnapshot).mockRejectedValueOnce(new Error(`upstream said ${secret}`))
    const response = await handleMessage({ type: 'testSavedCredential', id: target.id })
    const data = dataOf<{ ok: boolean; error: string }>(response)
    expect(data.ok).toBe(false)
    expect(data.error).not.toContain(secret)
    expect(data.error).toContain('••••9876')
  })

  it('skips undecryptable credentials in full exports with an explicit warning', async () => {
    const good = credential('11111111-1111-4111-8111-111111111111', { name: 'Good' })
    const broken = credential('22222222-2222-4222-8222-222222222222', { name: 'Broken' })
    await saveConfig({
      ...defaultConfig(),
      settings: { ...DEFAULT_SETTINGS, mode: 'standalone' },
      credentials: [good, broken],
      displayOrder: [good.id, broken.id],
      secrets: {
        [good.id]: await secretVault.encrypt('sk-good-secret'),
        [broken.id]: INVALID_ENVELOPE,
      },
    })

    const response = await handleMessage({ type: 'exportBackup', masked: false })
    const result = dataOf<ExportBackupResult>(response)
    expect(result.skippedCredentials).toBe(1)
    expect(result.warnings).toHaveLength(1)
    expect(result.warnings[0]).toContain('Broken')
    const document = JSON.parse(result.json) as {
      credentials: Array<{ id: string; secret: string }>
    }
    expect(document.credentials).toHaveLength(1)
    expect(document.credentials[0].secret).toBe('sk-good-secret')
    expect(document.credentials.some((row) => row.secret === '')).toBe(false)
    expect(parseBackup(result.json).credentials).toHaveLength(1)

    const masked = dataOf<ExportBackupResult>(await handleMessage({ type: 'exportBackup', masked: true }))
    expect(masked.skippedCredentials).toBe(0)
    expect(masked.warnings).toEqual([])
  })

  it('preserves the Docker token and removes only replaced credentials on overwrite import', async () => {
    const dockerToken = 'docker-companion-token-123'
    const oldCredential = credential('33333333-3333-4333-8333-333333333333', { name: 'Old' })
    const newCredential = credential('44444444-4444-4444-8444-444444444444', { name: 'New' })
    await saveConfig({
      ...defaultConfig(),
      settings: { ...DEFAULT_SETTINGS, mode: 'docker', dockerBaseUrl: 'https://docker.example' },
      credentials: [oldCredential],
      displayOrder: [oldCredential.id],
      secrets: {
        [DOCKER_SECRET_ID]: await secretVault.encrypt(dockerToken),
        [oldCredential.id]: await secretVault.encrypt('sk-old-secret'),
      },
    })
    const backup = {
      schemaVersion: 1,
      exportedAt: '2026-12-01T00:00:00Z',
      settings: {},
      credentials: [
        {
          id: newCredential.id.toUpperCase(),
          name: 'New',
          secret: 'sk-new-secret',
          sortOrder: 0,
          isEnabled: true,
          providerID: 'deepseek',
          credentialKind: 'apiKey',
          metadata: {},
        },
      ],
    }
    const response = await handleMessage({
      type: 'importBackup',
      json: JSON.stringify(backup),
      mode: 'overwrite',
      dryRun: false,
    })
    const result = dataOf<ImportBackupResult>(response)
    expect(result.applied).toBe(true)

    const config = await loadConfig()
    expect(config.settings.mode).toBe('docker')
    expect(config.credentials.map((item) => item.id)).toEqual([newCredential.id])
    expect(config.secrets[oldCredential.id]).toBeUndefined()
    expect(config.secrets[DOCKER_SECRET_ID]).toBeDefined()
    expect(await secretVault.decrypt(config.secrets[DOCKER_SECRET_ID])).toBe(dockerToken)
    expect(await secretVault.decrypt(config.secrets[newCredential.id])).toBe('sk-new-secret')
  })

  it('treats the popup refresh message as a force refresh that bypasses 429 cooldown', async () => {
    const target = credential('55555555-5555-4555-8555-555555555555')
    const cooldownUntil = Math.floor(Date.now() / 1000) + 10_000
    await saveConfig({
      ...defaultConfig(),
      settings: { ...DEFAULT_SETTINGS, mode: 'standalone' },
      credentials: [target],
      displayOrder: [target.id],
      secrets: { [target.id]: await secretVault.encrypt('sk-cooldown-secret') },
    })
    await saveSnapshots({
      [target.id]: snapshotFor(target.id, { cooldownUntil, healthStatus: 'stale' }),
    })
    vi.mocked(fetchCredentialSnapshot).mockResolvedValueOnce(
      snapshotFor(target.id, { fetchedAt: 1_797_000_555 }),
    )

    const response = await handleMessage({ type: 'refresh' })
    expect(response.ok).toBe(true)
    expect(fetchCredentialSnapshot).toHaveBeenCalledTimes(1)
    expect(fetchCredentialSnapshot).toHaveBeenCalledWith(target, 'sk-cooldown-secret')
    const state = dataOf<{ credentials: Credential[] }>(await handleMessage({ type: 'getState' }))
    expect(state.credentials).toHaveLength(1)
  })
})
