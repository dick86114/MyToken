/* Phase 1 service worker: cache the static shell only. Never cache /api, SSE or /mcp. */
const CACHE_NAME = 'mytoken-shell-v2'
const SHELL_ASSETS = ['/', '/theme-init.js', '/manifest.webmanifest', '/icon.svg']

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(SHELL_ASSETS))
      .then(() => self.skipWaiting()),
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(keys.filter((key) => key !== CACHE_NAME).map((key) => caches.delete(key))),
      )
      .then(() => self.clients.claim()),
  )
})

self.addEventListener('fetch', (event) => {
  const request = event.request
  if (request.method !== 'GET') return

  const url = new URL(request.url)
  if (url.origin !== self.location.origin) return
  if (url.pathname.startsWith('/api/') || url.pathname === '/mcp' || url.pathname === '/healthz') {
    return
  }

  if (request.mode === 'navigate') {
    // Embed and share documents carry per-request config (and a share token);
    // never cache them as the app shell.
    if (url.pathname === '/embed' || url.pathname.startsWith('/share/')) {
      return
    }
    event.respondWith(
      fetch(request)
        .then((response) => {
          const copy = response.clone()
          caches.open(CACHE_NAME).then((cache) => cache.put('/', copy))
          return response
        })
        .catch(() =>
          caches.match('/').then((hit) => hit || new Response('', { status: 503 })),
        ),
    )
    return
  }

  if (url.pathname.startsWith('/assets/') || url.pathname.startsWith('/icon')) {
    event.respondWith(
      caches.match(request).then(
        (hit) =>
          hit ||
          fetch(request).then((response) => {
            const copy = response.clone()
            caches.open(CACHE_NAME).then((cache) => cache.put(request, copy))
            return response
          }),
      ),
    )
  }
})
