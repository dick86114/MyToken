import { describe, expect, it } from 'vitest'
import { ApiError } from '../api/errors'
import type { TransferPullPreview, TransferPullResult } from '../api/types'
import {
  describeTransferPullError,
  initialTransferPullState,
  parseTransferUriInput,
  transferActionLabel,
  transferPullReducer,
  transferSkipReasonLabel,
  type TransferPullState,
} from './transferPull'

const SESSION = '5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30'
const PUBLIC_KEY = 'A'.repeat(43)

function futureExpiry(seconds = 300): string {
  return new Date(Date.now() + seconds * 1000).toISOString()
}

function transferUri(overrides: Record<string, string | null> = {}): string {
  const params = new URLSearchParams({
    session: SESSION,
    host: '192.168.1.20',
    port: '53210',
    publicKey: PUBLIC_KEY,
    expiry: futureExpiry(),
    code: '482193',
  })
  for (const [key, value] of Object.entries(overrides)) {
    if (value === null) params.delete(key)
    else params.set(key, value)
  }
  return `mytoken-transfer://v1?${params.toString()}`
}

const PREVIEW: TransferPullPreview = {
  sessionId: SESSION,
  confirmCode: '482193',
  expiresAt: futureExpiry(),
  summary: {
    total: 3,
    importable: 2,
    added: 2,
    updated: 0,
    conflicts: 0,
    skipped: 1,
    skippedWithoutSecret: 1,
    credentials: [],
  },
}
const RESULT: TransferPullResult = {
  imported: 2,
  added: 2,
  updated: 0,
  conflicts: 0,
  skipped: 1,
  skippedWithoutSecret: 1,
}

describe('parseTransferUriInput', () => {
  it('accepts a canonical v1 URI and trims surrounding whitespace', () => {
    const raw = transferUri()
    expect(parseTransferUriInput(`  ${raw}\n`)).toEqual({ ok: true, uri: raw })
  })

  it('stays quiet for an empty input', () => {
    expect(parseTransferUriInput('   ')).toEqual({ ok: false, message: '' })
  })

  it.each([
    ['not a URL', 'not a url', '链接格式无效'],
    ['https link', 'https://v1?session=x', '仅支持 mytoken-transfer://v1 链接'],
    ['v2 link', transferUri().replace('://v1?', '://v2?'), '仅支持 mytoken-transfer://v1 链接'],
    ['path', transferUri().replace('://v1?', '://v1/import?'), '链接格式无效'],
    ['missing key', transferUri({ code: null }), '链接参数不完整'],
    ['extra key', `${transferUri()}&extra=1`, '链接参数不完整'],
    ['duplicate key', `${transferUri()}&code=482193`, '链接参数重复'],
    ['lowercase session', transferUri({ session: SESSION.toLowerCase() }), '会话 ID 无效'],
    ['bad session', transferUri({ session: 'abc' }), '会话 ID 无效'],
    ['bad host', transferUri({ host: 'bad host' }), '主机地址无效'],
    ['bad ipv4', transferUri({ host: '192.168.1.999' }), '主机地址无效'],
    ['bad port', transferUri({ port: '0' }), '端口无效'],
    ['bad public key', transferUri({ publicKey: 'short' }), '公钥无效'],
    ['bad expiry', transferUri({ expiry: 'soon' }), '过期时间无效'],
    ['expired', transferUri({ expiry: new Date(Date.now() - 1000).toISOString() }), '链接已过期，请在 Mac 上重新生成'],
    ['bad code', transferUri({ code: '12345' }), '确认码无效'],
  ])('rejects %s', (_name, raw, message) => {
    expect(parseTransferUriInput(raw)).toEqual({ ok: false, message })
  })
})

describe('transfer pull state machine', () => {
  function reduce(
    actions: Parameters<typeof transferPullReducer>[1][],
    start: TransferPullState = initialTransferPullState,
  ): TransferPullState {
    return actions.reduce(transferPullReducer, start)
  }

  it('runs connect → preview → confirm → imported', () => {
    const confirming = reduce([
      { type: 'edit', uri: transferUri() },
      { type: 'connect' },
      { type: 'preview', preview: PREVIEW },
    ])
    expect(confirming.phase).toBe('confirm')
    expect(confirming.preview?.confirmCode).toBe('482193')

    const importing = transferPullReducer(confirming, { type: 'confirm' })
    expect(importing.phase).toBe('importing')
    expect(importing.error).toBeNull()

    const done = transferPullReducer(importing, { type: 'imported', result: RESULT })
    expect(done.phase).toBe('done')
    expect(done.result).toEqual(RESULT)
    expect(done.preview).toBeNull()
  })

  it('cancels a preview without touching the typed URI', () => {
    const state = reduce([
      { type: 'edit', uri: transferUri() },
      { type: 'connect' },
      { type: 'preview', preview: PREVIEW },
      { type: 'reset' },
    ])
    expect(state).toEqual(initialTransferPullState)
  })

  it('returns to idle with a message on connect failure', () => {
    const state = reduce([
      { type: 'edit', uri: transferUri() },
      { type: 'connect' },
      { type: 'fail', message: '无法连接 Mac，请确认在同一局域网' },
    ])
    expect(state.phase).toBe('idle')
    expect(state.uri).not.toBe('')
    expect(state.error).toBe('无法连接 Mac，请确认在同一局域网')
    expect(state.preview).toBeNull()
  })

  it('clears the held preview when confirm fails', () => {
    const state = reduce([
      { type: 'edit', uri: transferUri() },
      { type: 'connect' },
      { type: 'preview', preview: PREVIEW },
      { type: 'confirm' },
      { type: 'fail', message: '确认码不匹配' },
    ])
    expect(state.phase).toBe('idle')
    expect(state.preview).toBeNull()
    expect(state.error).toBe('确认码不匹配')
  })

  it('ignores edits and duplicate actions while busy', () => {
    const connecting = transferPullReducer(
      { ...initialTransferPullState, uri: transferUri() },
      { type: 'connect' },
    )
    expect(transferPullReducer(connecting, { type: 'edit', uri: 'x' })).toBe(connecting)
    expect(transferPullReducer(connecting, { type: 'confirm' })).toBe(connecting)
    const preview = transferPullReducer(connecting, { type: 'preview', preview: PREVIEW })
    expect(transferPullReducer(preview, { type: 'preview', preview: PREVIEW })).toBe(preview)
    expect(transferPullReducer(preview, { type: 'edit', uri: 'x' })).toBe(preview)
  })
})

describe('transfer pull error messages', () => {
  it.each([
    ['invalid_uri', '链接无效'],
    ['expired', '会话已过期，请在 Mac 上重新生成'],
    ['unreachable', '无法连接 Mac，请确认在同一局域网'],
    ['handshake_rejected', 'Mac 拒绝了连接'],
    ['public_address_rejected', '仅支持局域网地址'],
    ['code_mismatch', '确认码不匹配'],
    ['decrypt_failed', '解密失败，请重新生成链接'],
    ['invalid_payload', '迁移数据无效'],
    ['timeout', '连接 Mac 超时，请确认在同一局域网后重试'],
    ['rate_limited', '操作过于频繁，请稍后再试'],
  ])('maps %s', (code, message) => {
    const error = new ApiError(400, 'server message', { code })
    expect(describeTransferPullError(error)).toBe(message)
  })

  it('falls back to the generic API error description', () => {
    expect(describeTransferPullError(new TypeError('fetch failed'))).toBe('无法连接服务')
    expect(describeTransferPullError(new ApiError(500, 'boom', { code: 'internal_error' }))).toBe(
      '服务暂时不可用',
    )
  })

  it('labels actions and skip reasons', () => {
    expect(transferActionLabel('add')).toBe('新增')
    expect(transferActionLabel('update')).toBe('更新')
    expect(transferActionLabel('conflict')).toBe('冲突')
    expect(transferActionLabel('skip')).toBe('跳过')
    expect(transferSkipReasonLabel('no_secret')).toBe('无密钥')
    expect(transferSkipReasonLabel('provider_conflict')).toBe('供应商冲突')
    expect(transferSkipReasonLabel(undefined)).toBe('')
  })
})
