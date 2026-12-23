import { ApiError } from '../api/errors'
import type {
  TransferImportAction,
  TransferPullPreview,
  TransferPullResult,
} from '../api/types'
import { describeApiError } from './errors'

export type TransferUriParseResult = { ok: true; uri: string } | { ok: false; message: string }

const SESSION_PATTERN = /^[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}$/
const PUBLIC_KEY_PATTERN = /^[A-Za-z0-9_-]{43}$/
const EXPECTED_KEYS = ['session', 'host', 'port', 'publicKey', 'expiry', 'code']

function invalid(message: string): TransferUriParseResult {
  return { ok: false, message }
}

function validHost(host: string): boolean {
  if (!host || host.length > 253) return false
  if (/[^\x21-\x7e]/.test(host) || /[/\\?#@:[\]]/.test(host)) return false
  if (host === 'localhost') return true
  if (/^[0-9.]+$/.test(host)) {
    const labels = host.split('.')
    return (
      labels.length === 4 &&
      labels.every((label) => label !== '' && /^\d{1,3}$/.test(label) && Number(label) <= 255)
    )
  }
  return host
    .split('.')
    .every((label) => /^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?$/.test(label) && label.length <= 63)
}

/**
 * Client-side structural check for a pasted mytoken-transfer://v1 URI. The
 * server performs the authoritative validation; this only drives the inline
 * hint and enables the connect button.
 */
export function parseTransferUriInput(input: string): TransferUriParseResult {
  const raw = input.trim()
  if (!raw) return invalid('')
  let parsed: URL
  try {
    parsed = new URL(raw)
  } catch {
    return invalid('链接格式无效')
  }
  if (parsed.protocol !== 'mytoken-transfer:' || parsed.hostname !== 'v1') {
    return invalid('仅支持 mytoken-transfer://v1 链接')
  }
  if (parsed.username || parsed.password || parsed.hash || parsed.pathname !== '') {
    return invalid('链接格式无效')
  }
  const names = Array.from(parsed.searchParams.keys())
  const uniqueNames = new Set(names)
  if (
    uniqueNames.size !== EXPECTED_KEYS.length ||
    names.some((name) => !EXPECTED_KEYS.includes(name))
  ) {
    return invalid('链接参数不完整')
  }
  if (uniqueNames.size !== names.length) return invalid('链接参数重复')

  if (!SESSION_PATTERN.test(parsed.searchParams.get('session') ?? '')) {
    return invalid('会话 ID 无效')
  }
  if (!validHost(parsed.searchParams.get('host') ?? '')) {
    return invalid('主机地址无效')
  }
  const port = parsed.searchParams.get('port') ?? ''
  if (!/^\d+$/.test(port) || Number(port) < 1 || Number(port) > 65535) {
    return invalid('端口无效')
  }
  if (!PUBLIC_KEY_PATTERN.test(parsed.searchParams.get('publicKey') ?? '')) {
    return invalid('公钥无效')
  }
  const expiry = parsed.searchParams.get('expiry') ?? ''
  const expiresAt = Date.parse(expiry)
  if (!expiry.includes('.') || Number.isNaN(expiresAt)) {
    return invalid('过期时间无效')
  }
  if (expiresAt <= Date.now()) {
    return invalid('链接已过期，请在 Mac 上重新生成')
  }
  const code = parsed.searchParams.get('code') ?? ''
  if (!/^\d{6}$/.test(code) || Number(code) < 100000 || Number(code) > 999999) {
    return invalid('确认码无效')
  }
  return { ok: true, uri: raw }
}

export type TransferPullPhase = 'idle' | 'connecting' | 'confirm' | 'importing' | 'done'

export interface TransferPullState {
  phase: TransferPullPhase
  uri: string
  preview: TransferPullPreview | null
  result: TransferPullResult | null
  error: string | null
}

export const initialTransferPullState: TransferPullState = {
  phase: 'idle',
  uri: '',
  preview: null,
  result: null,
  error: null,
}

export type TransferPullAction =
  | { type: 'edit'; uri: string }
  | { type: 'connect' }
  | { type: 'preview'; preview: TransferPullPreview }
  | { type: 'confirm' }
  | { type: 'imported'; result: TransferPullResult }
  | { type: 'fail'; message: string }
  | { type: 'reset' }

/** Pure state machine behind the LAN pull card. */
export function transferPullReducer(
  state: TransferPullState,
  action: TransferPullAction,
): TransferPullState {
  switch (action.type) {
    case 'edit':
      if (
        state.phase === 'connecting' ||
        state.phase === 'importing' ||
        state.phase === 'confirm'
      ) {
        return state
      }
      return { phase: 'idle', uri: action.uri, preview: null, result: null, error: null }
    case 'connect':
      if (state.phase !== 'idle' && state.phase !== 'done') return state
      return { ...state, phase: 'connecting', preview: null, result: null, error: null }
    case 'preview':
      if (state.phase !== 'connecting') return state
      return { ...state, phase: 'confirm', preview: action.preview, error: null }
    case 'confirm':
      if (state.phase !== 'confirm') return state
      return { ...state, phase: 'importing', error: null }
    case 'imported':
      if (state.phase !== 'importing') return state
      return { ...state, phase: 'done', preview: null, result: action.result, error: null }
    case 'fail':
      if (state.phase !== 'connecting' && state.phase !== 'importing') return state
      return { ...state, phase: 'idle', preview: null, result: null, error: action.message }
    case 'reset':
      return initialTransferPullState
    default:
      return state
  }
}

/** Concise, restrained user-facing messages for the pull error codes. */
export function describeTransferPullError(cause: unknown): string {
  if (cause instanceof ApiError) {
    switch (cause.code) {
      case 'invalid_uri':
        return '链接无效'
      case 'expired':
        return '会话已过期，请在 Mac 上重新生成'
      case 'unreachable':
        return '无法连接 Mac，请确认在同一局域网'
      case 'handshake_rejected':
        return 'Mac 拒绝了连接'
      case 'public_address_rejected':
        return '仅支持局域网地址'
      case 'code_mismatch':
        return '确认码不匹配'
      case 'decrypt_failed':
        return '解密失败，请重新生成链接'
      case 'invalid_payload':
        return '迁移数据无效'
      case 'timeout':
        return '连接 Mac 超时，请确认在同一局域网后重试'
      case 'rate_limited':
        return '操作过于频繁，请稍后再试'
      default:
        break
    }
  }
  return describeApiError(cause)
}

export function transferActionLabel(action: TransferImportAction): string {
  switch (action) {
    case 'add':
      return '新增'
    case 'update':
      return '更新'
    case 'conflict':
      return '冲突'
    case 'skip':
      return '跳过'
  }
}

export function transferSkipReasonLabel(reason?: string | null): string {
  switch (reason) {
    case 'no_secret':
      return '无密钥'
    case 'secret_kind_mismatch':
      return '密钥类型不匹配'
    case 'invalid_secret':
      return '密钥无效'
    case 'invalid_name':
      return '名称无效'
    case 'invalid_metadata':
      return '配置无效'
    case 'provider_conflict':
      return '供应商冲突'
    default:
      return ''
  }
}
