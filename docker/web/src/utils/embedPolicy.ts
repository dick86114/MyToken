export type EmbedFramePreset = 'self' | 'none' | 'custom' | 'all'

export interface EmbedFramePresetOption {
  value: EmbedFramePreset
  label: string
  description: string
}

export const EMBED_FRAME_PRESET_OPTIONS: ReadonlyArray<EmbedFramePresetOption> = [
  {
    value: 'self',
    label: '仅限本站（推荐）',
    description: '仅允许当前站点自身预览，拦截其他网站通过 iframe 嵌套。',
  },
  {
    value: 'none',
    label: '禁止任何网页嵌入',
    description: '完全禁止被任何网页（含本页实时预览）通过 iframe 嵌套。',
  },
  {
    value: 'custom',
    label: '仅允许指定网站',
    description: '仅允许下方填写的站点地址嵌套，同时保留本站实时预览权限。',
  },
  {
    value: 'all',
    label: '允许所有网页嵌入（仅建议内网）',
    description: '允许任意网页通过 iframe 嵌入卡片，公网部署存在被恶意嵌套风险，仅建议受信任内网使用。',
  },
]

export const MAX_FRAME_ANCESTORS_BYTES = 512
export const MAX_FRAME_ANCESTORS_TOKENS = 16

function isValidPort(raw: string): boolean {
  if (!/^\d+$/.test(raw)) return false
  const port = Number(raw)
  return Number.isInteger(port) && port >= 1 && port <= 65535
}

function isValidHost(host: string): boolean {
  if (!host) return false
  if (host === '*') return true
  const trimmed = host.startsWith('*.') ? host.slice(2) : host
  if (!trimmed || trimmed.startsWith('.') || trimmed.endsWith('.') || trimmed.includes('..') || trimmed.includes('*')) {
    return false
  }
  return /^[a-zA-Z0-9.-]+$/.test(trimmed)
}

function normalizeCustomOriginToken(rawToken: string): string | null {
  const token = rawToken.trim()
  if (!token) return null

  // Reject header-injection, path/query/fragment/userinfo or quoted CSP tokens.
  const lower = token.toLowerCase()
  let scheme = ''
  let rest = token
  if (lower.startsWith('https://')) {
    scheme = 'https://'
    rest = token.slice('https://'.length)
  } else if (lower.startsWith('http://')) {
    scheme = 'http://'
    rest = token.slice('http://'.length)
  } else if (lower.includes('://')) {
    return null
  }

  // Strip trailing slashes only when there is no path segment after host/port.
  rest = rest.replace(/\/+$/, '')
  if (!rest || /['"`\\/?#@;\s]/.test(rest)) {
    return null
  }

  if (rest.includes(':')) {
    if (rest.startsWith('[')) {
      const closeIdx = rest.indexOf(']')
      if (closeIdx <= 1) return null
      const ipv6Host = rest.slice(1, closeIdx)
      if (!/^[0-9a-fA-F:.]+$/.test(ipv6Host)) return null
      const after = rest.slice(closeIdx + 1)
      if (after !== '') {
        if (!after.startsWith(':') || !isValidPort(after.slice(1))) return null
      }
      return `${scheme}${rest}`
    }
    const parts = rest.split(':')
    if (parts.length !== 2 || !isValidHost(parts[0]) || !isValidPort(parts[1])) {
      return null
    }
    return `${scheme}${parts[0]}:${parts[1]}`
  }

  if (!isValidHost(rest)) return null
  return `${scheme}${rest}`
}

export function parseFrameAncestorsPolicy(raw?: string | null): {
  preset: EmbedFramePreset
  customOrigins: string[]
} {
  const trimmed = raw?.trim() ?? ''
  if (!trimmed) return { preset: 'self', customOrigins: [] }

  const tokens = trimmed.split(/\s+/).filter(Boolean)
  if (tokens.length === 0) return { preset: 'self', customOrigins: [] }
  if (tokens.length === 1 && tokens[0] === "'self'") {
    return { preset: 'self', customOrigins: [] }
  }
  if (tokens.length === 1 && tokens[0] === "'none'") {
    return { preset: 'none', customOrigins: [] }
  }
  if (tokens.includes('*') && tokens.every((token) => token === '*' || token === "'self'")) {
    return { preset: 'all', customOrigins: [] }
  }

  const seen = new Set<string>()
  const customOrigins: string[] = []
  for (const token of tokens) {
    if (token === "'self'" || token === "'none'") continue
    if (!seen.has(token)) {
      seen.add(token)
      customOrigins.push(token)
    }
  }
  if (customOrigins.length === 0) {
    return { preset: 'self', customOrigins: [] }
  }
  return { preset: 'custom', customOrigins }
}

export function serializeFrameAncestorsPolicy(
  preset: EmbedFramePreset,
  customInput: string,
): { value: string; error: string | null } {
  if (preset === 'self') return { value: "'self'", error: null }
  if (preset === 'none') return { value: "'none'", error: null }
  if (preset === 'all') return { value: '*', error: null }

  const rawTokens = customInput
    .split(/[\s,，]+/)
    .map((token) => token.trim())
    .filter(Boolean)

  const origins: string[] = []
  const seen = new Set<string>()
  for (const token of rawTokens) {
    if (token === "'self'") continue
    if (token === "'none'" || token === '*') {
      return {
        value: '',
        error: '如需禁止或允许所有网页，请直接在上方下拉框选择对应选项。',
      }
    }
    const normalized = normalizeCustomOriginToken(token)
    if (!normalized) {
      return {
        value: '',
        error: `站点地址「${token}」格式无效，请输入如 https://home.example.com 或 http://192.168.31.10:3000（无需路径或单引号）。`,
      }
    }
    if (!seen.has(normalized)) {
      seen.add(normalized)
      origins.push(normalized)
    }
  }

  if (origins.length === 0) {
    return {
      value: '',
      error: '请至少填写一个允许嵌入的站点地址，例如 https://home.example.com',
    }
  }
  if (origins.length + 1 > MAX_FRAME_ANCESTORS_TOKENS) {
    return {
      value: '',
      error: `最多支持填写 ${MAX_FRAME_ANCESTORS_TOKENS - 1} 个网站地址。`,
    }
  }

  const value = ["'self'", ...origins].join(' ')
  if (new TextEncoder().encode(value).length > MAX_FRAME_ANCESTORS_BYTES) {
    return {
      value: '',
      error: '允许的网站地址总长度超出限制，请精简列表后重试。',
    }
  }
  return { value, error: null }
}

export function formatFrameAncestorsSummary(raw?: string | null): string {
  const parsed = parseFrameAncestorsPolicy(raw)
  switch (parsed.preset) {
    case 'self':
      return '仅限本站'
    case 'none':
      return '禁止嵌入'
    case 'all':
      return '允许所有网页'
    case 'custom': {
      const count = parsed.customOrigins.length
      if (count <= 2) {
        return `仅允许指定网站（${parsed.customOrigins.join('、')}）`
      }
      return `仅允许指定网站（${parsed.customOrigins.slice(0, 2).join('、')} 等 ${count} 个站点）`
    }
  }
}
