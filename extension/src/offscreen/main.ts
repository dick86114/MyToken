import type {
  SystemThemeChangedMessage,
  SystemThemeQueryMessage,
  SystemThemeQueryResult,
} from '../domain/messages'
import { isTrustedSender } from '../domain/messages'
import { saveSystemTheme } from '../storage/localStore'

/**
 * Offscreen document: the only extension context with `matchMedia` access
 * that exists for the whole browser session. It caches the OS color scheme in
 * `chrome.storage.local` (survives service-worker restarts) and messages the
 * worker on every change so the toolbar icon can be repainted immediately.
 */

const query = window.matchMedia('(prefers-color-scheme: dark)')

async function publish(dark: boolean): Promise<void> {
  await saveSystemTheme({ dark, updatedAt: Date.now() })
  const message: SystemThemeChangedMessage = { type: 'systemThemeChanged', dark }
  try {
    await chrome.runtime.sendMessage(message)
  } catch {
    // The worker may be asleep; storage already holds the new value.
  }
}

query.addEventListener('change', (event) => {
  void publish(event.matches)
})

chrome.runtime.onMessage.addListener(
  (
    message: SystemThemeQueryMessage,
    sender: chrome.runtime.MessageSender,
    sendResponse: (reply: SystemThemeQueryResult) => void,
  ) => {
    if (!isTrustedSender(sender, chrome.runtime.id)) return false
    if (message?.type !== 'querySystemTheme') return false
    sendResponse({ dark: query.matches })
    return false
  },
)

void publish(query.matches)
