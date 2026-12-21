export const USERNAME_MIN_CHARS = 3
export const USERNAME_MAX_CHARS = 32

/** Mirrors the backend rule: 3–32 characters of [A-Za-z0-9._-]. */
export const USERNAME_PATTERN = /^[A-Za-z0-9._-]{3,32}$/

export const USERNAME_RULE_MESSAGE = '用户名需为 3–32 位字母、数字、点、下划线或连字符'

/**
 * Validates a username before it reaches the API. Returns the first
 * human-readable problem, or null when the value is acceptable.
 */
export function validateUsername(value: string): string | null {
  const trimmed = value.trim()
  if (!trimmed) return '请输入用户名'
  if (!USERNAME_PATTERN.test(trimmed)) return USERNAME_RULE_MESSAGE
  return null
}
