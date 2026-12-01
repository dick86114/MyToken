export const MIN_PASSWORD_CHARS = 8
export const MAX_PASSWORD_BYTES = 72

export interface PasswordChangeDraft {
  currentPassword: string
  newPassword: string
  confirmation: string
}

/** UTF-8 byte length, matching the backend's bcrypt limit. */
export function passwordByteLength(value: string): number {
  return new TextEncoder().encode(value).length
}

/** Code-point length, so a multi-byte character counts once for the minimum. */
export function passwordCharLength(value: string): number {
  return Array.from(value).length
}

/**
 * Validates the change-password form before it reaches the API. Returns the
 * first human-readable problem, or null when the draft is submittable.
 */
export function validatePasswordChange(draft: PasswordChangeDraft): string | null {
  if (!draft.currentPassword) return '请输入当前密码'
  if (passwordCharLength(draft.newPassword) < MIN_PASSWORD_CHARS) return '新密码至少 8 个字符'
  if (passwordByteLength(draft.newPassword) > MAX_PASSWORD_BYTES) return '新密码最多 72 字节'
  if (draft.newPassword === draft.currentPassword) return '新密码不能与当前密码相同'
  if (draft.newPassword !== draft.confirmation) return '两次输入的新密码不一致'
  return null
}
