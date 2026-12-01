export interface ClipboardLike {
  writeText(text: string): Promise<void>
}

export interface CopyOptions {
  clipboard?: ClipboardLike | null
  fallback?: (text: string) => boolean
}

/** Copy text using the async Clipboard API, falling back to execCommand. */
export async function copyText(text: string, options: CopyOptions = {}): Promise<boolean> {
  const clipboard =
    options.clipboard !== undefined
      ? options.clipboard
      : typeof navigator !== 'undefined' && navigator.clipboard
        ? navigator.clipboard
        : null
  if (clipboard) {
    try {
      await clipboard.writeText(text)
      return true
    } catch {
      // Fall through to the legacy path.
    }
  }
  const fallback = options.fallback ?? execCommandFallback
  try {
    return fallback(text)
  } catch {
    return false
  }
}

function execCommandFallback(text: string): boolean {
  if (typeof document === 'undefined' || typeof document.execCommand !== 'function') return false
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.setAttribute('readonly', '')
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  try {
    return document.execCommand('copy')
  } finally {
    document.body.removeChild(textarea)
  }
}
