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

describe('changePassword', () => {
  it('posts both passwords and returns the fresh session', async () => {
    const fetchMock = vi.fn(async () =>
      jsonResponse({ authenticated: true, needsSetup: false }, 200),
    )
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.changePassword('old-password', 'new-password')).resolves.toMatchObject({
      authenticated: true,
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/v1/auth/password')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('include')
    expect(JSON.parse(String(init.body))).toEqual({
      currentPassword: 'old-password',
      newPassword: 'new-password',
    })
  })

  it('surfaces a wrong current password without signing the user out', async () => {
    const dispatch = vi.fn()
    vi.stubGlobal('window', { dispatchEvent: dispatch })
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse({ error: { code: 'invalid_credentials', message: 'invalid password' } }, 401),
      ),
    )

    await expect(api.changePassword('wrong-password', 'new-password')).rejects.toMatchObject({
      status: 401,
      code: 'invalid_credentials',
    })
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('surfaces a weak new password', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse(
          { error: { code: 'weak_password', message: 'password must be at least 8 characters' } },
          400,
        ),
      ),
    )

    await expect(api.changePassword('old-password', 'short')).rejects.toMatchObject({
      status: 400,
      code: 'weak_password',
    })
  })
})
