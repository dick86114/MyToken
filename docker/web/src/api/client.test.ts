import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './client'
import { ApiError } from './errors'

function jsonResponse(body: unknown, status: number, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('API error handling', () => {
  it('reads the backend nested error code, message and Retry-After', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse(
          { error: { code: 'locked', message: 'too many attempts' } },
          429,
          { 'Retry-After': '120' },
        ),
      ),
    )
    const error = await api.login('wrong').catch((cause: unknown) => cause)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 429,
      code: 'locked',
      message: 'too many attempts',
      retryAfterSeconds: 120,
    })
  })

  it('treats a 401 session check as signed out', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse({ error: { code: 'unauthorized', message: 'no session' } }, 401),
      ),
    )
    await expect(api.getSession()).resolves.toEqual({ authenticated: false })
  })
})
