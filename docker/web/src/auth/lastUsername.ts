export const LAST_USERNAME_KEY = 'mytoken.lastUsername'

/** Last successfully used account name, remembered per browser for login prefill. */
export function loadLastUsername(): string {
  if (typeof window === 'undefined') return ''
  try {
    return window.localStorage.getItem(LAST_USERNAME_KEY) ?? ''
  } catch {
    return ''
  }
}

export function saveLastUsername(username: string): void {
  if (typeof window === 'undefined') return
  const trimmed = username.trim()
  if (!trimmed) return
  try {
    window.localStorage.setItem(LAST_USERNAME_KEY, trimmed)
  } catch {
    // Storage may be unavailable (private mode); prefill is best-effort.
  }
}
