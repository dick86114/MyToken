/**
 * Global redaction. Every error, log line and snapshot that leaves the
 * background must pass through here; UI only ever receives `keySuffix` or a
 * mask. Known secrets are scrubbed literally first, then vendor-shaped tokens
 * are caught by pattern so a leaked value cannot survive a rename.
 */

const MIN_SECRET_LENGTH = 4
export const MAX_UPSTREAM_MESSAGE_LENGTH = 200

const TOKEN_PATTERNS: Array<[RegExp, string]> = [
  [/(Bearer\s+)([A-Za-z0-9._~+/=-]{8,})/gi, '$1[pinned]'],
  [/\b(sk-[A-Za-z0-9_-]{4,})/g, 'sk-••••'],
  [/\b(plan-[A-Za-z0-9_-]{4,})/g, 'plan-••••'],
  [/\b(tp-[A-Za-z0-9_-]{4,})/g, 'tp-••••'],
  [/\b(mt_[A-Za-z0-9_-]{8,})/g, 'mt_••••'],
  [/(Authorization["']?\s*[:=]\s*["']?)([^"',\s}]+)/gi, '$1[pinned]'],
  [/((?:secret|token|api[_-]?key|access[_-]?key)["']?\s*[:=]\s*["']?)([^"',\s}]+)/gi, '$1[pinned]'],
  [/(Cookie["']?\s*[:=]\s*["']?)([^"',\s}]+)/gi, '$1[pinned]'],
]

export function maskKnownSecret(secret: string): string {
  const value = (secret ?? '').trim()
  if (!value) return ''
  if (value.length <= 4) return '••••'
  return `••••${value.slice(-4)}`
}

export function redactSecret(text: string, knownSecrets: Iterable<string> = []): string {
  let output = String(text ?? '')
  for (const secret of knownSecrets) {
    const value = String(secret ?? '').trim()
    if (value.length < MIN_SECRET_LENGTH) continue
    output = output.split(value).join(maskKnownSecret(value))
  }
  for (const [pattern, replacement] of TOKEN_PATTERNS) {
    output = output.replace(pattern, replacement)
  }
  return output
}

export function redactError(error: unknown, knownSecrets: Iterable<string> = []): string {
  const message =
    error instanceof Error ? error.message : typeof error === 'string' ? error : '未知错误'
  return redactSecret(message, knownSecrets)
}

/**
 * Normalizes a raw provider error message before it is surfaced to the user:
 * strips the known credential literally, caps the length and gives empty
 * messages a stable fallback. Providers must use this for any upstream text.
 */
export function sanitizeMessage(
  raw: unknown,
  secret: string,
  maxLength = MAX_UPSTREAM_MESSAGE_LENGTH,
): string {
  let text = typeof raw === 'string' ? raw.trim() : ''
  const value = (secret ?? '').trim()
  if (value) text = text.split(value).join('***')
  const characters = Array.from(text)
  if (characters.length > maxLength) {
    text = `${characters.slice(0, maxLength).join('')}…`
  }
  return text || '请求失败'
}

export function redactObject<T>(value: T, knownSecrets: Iterable<string> = []): T {
  const secrets = Array.from(knownSecrets)
  const walk = (node: unknown): unknown => {
    if (typeof node === 'string') return redactSecret(node, secrets)
    if (Array.isArray(node)) return node.map(walk)
    if (node && typeof node === 'object') {
      const result: Record<string, unknown> = {}
      for (const [key, child] of Object.entries(node as Record<string, unknown>)) {
        if (/secret|token|authorization|api.?key|cookie/i.test(key)) {
          result[key] = child ? '[pinned]' : child
          continue
        }
        result[key] = walk(child)
      }
      return result
    }
    return node
  }
  return walk(value) as T
}

/** Structured, redacted console output used by the service worker. */
export function safeLog(
  scope: string,
  message: string,
  details?: Record<string, unknown>,
  knownSecrets: Iterable<string> = [],
): void {
  const parts = [`[MyToken:${scope}]`, redactSecret(message, knownSecrets)]
  if (details) {
    const safe = redactObject(details, knownSecrets)
    parts.push(JSON.stringify(safe))
  }
  console.log(parts.join(' '))
}
