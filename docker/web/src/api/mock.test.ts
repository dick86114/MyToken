import { describe, expect, it } from 'vitest'
import { ApiError } from './errors'
import {
  mockAddWorkspaceMember,
  mockAdminUsers,
  mockBackupBlob,
  mockChangePassword,
  mockCreateAdminUser,
  mockRemoveWorkspaceMember,
  mockResetAdminUserPassword,
  mockSummary,
  mockSwitchWorkspace,
  mockUpdateAdminUser,
  mockUpdateWorkspaceMemberRole,
  mockWorkspaceMembers,
} from './mock'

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


describe('mock Grsai fixtures', () => {
  it('shows the pure balance Grsai account in credits with a key-remaining detail', () => {
    const accounts = mockSummary().accounts.filter((account) => account.providerId === 'grsai')
    expect(accounts).toHaveLength(1)
    const [account] = accounts
    expect(account.kind).toBe('balance')
    expect(account.balance).toMatchObject({ amount: 3800, currency: '积分' })
    expect(account.statusText).toBeNull()
    expect(account.allowedModels).toEqual([])
    expect(account.metadata?.balanceWarningThreshold).toBe('500')
    expect(account.metrics.map((metric) => metric.id)).toEqual(['balance', 'key-remaining'])
    expect(account.metrics[0]).toMatchObject({
      label: '剩余积分',
      semantic: 'balance',
      balance: 3800,
      currency: '积分',
    })
    expect(account.metrics[1]).toMatchObject({
      label: '本 Key 剩余积分',
      semantic: 'value',
      value: 1200,
    })
    expect(account.metrics.some((metric) => metric.percent != null)).toBe(false)
  })

  it('keeps the balanceWarningThreshold metadata in a masked backup export without secrets', async () => {
    const blob = mockBackupBlob('masked')
    const payload = JSON.parse(await blob.text()) as {
      credentials: Array<{
        providerID: string
        secret: string
        metadata: Record<string, string>
      }>
    }
    const grsai = payload.credentials.filter((credential) => credential.providerID === 'grsai')
    expect(grsai).toHaveLength(1)
    expect(grsai[0].metadata.balanceWarningThreshold).toBe('500')
    expect(grsai[0].secret).toBe('')
  })
})

describe('mock multi-account management', () => {
  it('simulates instance user creation, updates and errors', () => {
    expectApiError(
      () => mockCreateAdminUser({ username: 'a', password: 'password-1' }),
      400,
      'invalid_username',
    )
    expectApiError(
      () => mockCreateAdminUser({ username: 'ADMIN', password: 'password-1' }),
      409,
      'username_taken',
    )
    expectApiError(
      () => mockCreateAdminUser({ username: 'carol', password: 'short' }),
      400,
      'weak_password',
    )

    const created = mockCreateAdminUser({
      username: 'carol',
      password: 'password-1',
      displayName: 'Carol',
    })
    expect(created).toMatchObject({ username: 'carol', displayName: 'Carol', isDisabled: false })
    expect(mockAdminUsers().some((user) => user.username === 'carol')).toBe(true)

    mockUpdateAdminUser(created.id, { isDisabled: true })
    expect(mockAdminUsers().find((user) => user.id === created.id)?.isDisabled).toBe(true)

    expectApiError(
      () => mockUpdateAdminUser('mock-user-admin', { isDisabled: true }),
      400,
      'invalid_operation',
    )
    expectApiError(
      () => mockResetAdminUserPassword('missing', 'password-1'),
      404,
      'user_not_found',
    )
    expectApiError(
      () => mockResetAdminUserPassword(created.id, 'short'),
      400,
      'weak_password',
    )
    mockResetAdminUserPassword(created.id, 'new-password')
  })

  it('simulates workspace membership and owner protection', () => {
    const session = mockSwitchWorkspace('00000000-0000-4000-8000-000000000002')
    expect(session.workspace?.name).toBe('团队空间')
    expect(mockWorkspaceMembers()).toHaveLength(1)

    expectApiError(() => mockAddWorkspaceMember('ghost', 'member'), 404, 'user_not_found')
    const added = mockAddWorkspaceMember('member', 'member')
    expect(added).toMatchObject({ username: 'member', role: 'member' })
    expectApiError(() => mockAddWorkspaceMember('member', 'viewer'), 409, 'already_member')

    expectApiError(
      () => mockUpdateWorkspaceMemberRole('mock-user-admin', 'member'),
      400,
      'last_owner',
    )
    expectApiError(() => mockRemoveWorkspaceMember('mock-user-admin'), 400, 'last_owner')

    expect(mockUpdateWorkspaceMemberRole(added.userId, 'viewer').role).toBe('viewer')
    mockRemoveWorkspaceMember(added.userId)
    expect(mockWorkspaceMembers()).toHaveLength(1)

    expectApiError(() => mockSwitchWorkspace('unknown'), 404, 'not_found')
    mockSwitchWorkspace('00000000-0000-4000-8000-000000000001')
  })
})
