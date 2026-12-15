import { describe, expect, it } from 'vitest'
import { ApiError } from './errors'
import { mockBackupBlob, mockChangePassword, mockSummary } from './mock'

function expectApiError(run: () => unknown, status: number, code: string) {
  try {
    run()
  } catch (error) {
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status, code })
    return
  }
  throw new Error('expected an ApiError')
}

describe('mockChangePassword', () => {
  it('accepts the first change, then tracks the new password', () => {
    expect(mockChangePassword('anything', 'first-new-password')).toMatchObject({
      authenticated: true,
      mock: true,
    })

    expectApiError(
      () => mockChangePassword('anything', 'second-new-password'),
      401,
      'invalid_credentials',
    )
    expectApiError(
      () => mockChangePassword('first-new-password', 'first-new-password'),
      400,
      'weak_password',
    )
    expectApiError(() => mockChangePassword('first-new-password', 'short'), 400, 'weak_password')
    expectApiError(
      () => mockChangePassword('first-new-password', 'a'.repeat(73)),
      400,
      'weak_password',
    )

    expect(mockChangePassword('first-new-password', 'second-new-password')).toMatchObject({
      authenticated: true,
    })
  })
})

describe('mock MiniMax fixtures', () => {
  it('shows both MiniMax billing modes in the summary', () => {
    const accounts = mockSummary().accounts.filter(
      (account) => account.providerId === 'minimax',
    )
    expect(accounts).toHaveLength(2)
    expect(accounts.map((account) => account.metadata?.usageKind).sort()).toEqual(['api', 'plan'])
    expect(accounts.find((account) => account.metadata?.usageKind === 'plan')?.kind).toBe(
      'progress',
    )
    expect(accounts.find((account) => account.metadata?.usageKind === 'api')?.kind).toBe(
      'balance',
    )
  })

  it('keeps providerId and usageKind in a masked backup export without secrets', async () => {
    const blob = mockBackupBlob('masked')
    const payload = JSON.parse(await blob.text()) as {
      credentials: Array<{
        providerID: string
        secret: string
        metadata: Record<string, string>
      }>
    }
    const minimax = payload.credentials.filter(
      (credential) => credential.providerID === 'minimax',
    )
    expect(minimax).toHaveLength(2)
    expect(minimax.map((credential) => credential.metadata.usageKind).sort()).toEqual([
      'api',
      'plan',
    ])
    expect(minimax.every((credential) => credential.secret === '')).toBe(true)
  })
})

describe('mock OpenDesign fixtures', () => {
  it('shows the OpenDesign Coding Plan account with dual windows and USD balance', () => {
    const accounts = mockSummary().accounts.filter((account) => account.providerId === 'opendesign')
    expect(accounts).toHaveLength(1)
    const [account] = accounts
    expect(account.kind).toBe('progress')
    expect(account.metadata?.workspaceId).toBe('ws-demo')
    expect(account.metrics.map((metric) => metric.id)).toEqual(['five-hour', 'weekly', 'balance'])
    expect(account.metrics[2]).toMatchObject({
      semantic: 'balance',
      currency: 'USD',
      balance: 0.64,
    })
  })

  it('keeps workspaceId metadata in a masked backup export without secrets', async () => {
    const blob = mockBackupBlob('masked')
    const payload = JSON.parse(await blob.text()) as {
      credentials: Array<{
        providerID: string
        secret: string
        metadata: Record<string, string>
      }>
    }
    const opendesign = payload.credentials.filter(
      (credential) => credential.providerID === 'opendesign',
    )
    expect(opendesign).toHaveLength(1)
    expect(opendesign[0].metadata.workspaceId).toBe('ws-demo')
    expect(opendesign[0].secret).toBe('')
  })
})
