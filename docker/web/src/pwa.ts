/**
 * Phase 1 PWA shell: cache only static assets. API and SSE requests are never
 * cached by the service worker.
 */
export function registerServiceWorker(): void {
  if (!import.meta.env.PROD) return
  if (!('serviceWorker' in navigator)) return
  if (import.meta.env.VITE_DISABLE_SW === '1') return
  window.addEventListener('load', () => {
    void navigator.serviceWorker.register('/sw.js').catch(() => {
      // A missing or blocked service worker must not break the app.
    })
  })
}
