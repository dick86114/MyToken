import { describe, expect, it } from 'vitest'
import { ApiError } from './errors'
import { mockChangePassword } from './mock'

function expectApiError(run: () => unknown, status: number, code: string) {
  try {
    run()
  } catch (error) {
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status, code })
    return
  }
  throw new Error('expected an ApiError')
}

describe('mockChangePassword', () => {
  it('accepts the first change, then tracks the new password', () => {
    expect(mockChangePassword('anything', 'first-new-password')).toMatchObject({
      authenticated: true,
      mock: true,
    })

    expectApiError(
      () => mockChangePassword('anything', 'second-new-password'),
      401,
      'invalid_credentials',
    )
    expectApiError(
      () => mockChangePassword('first-new-password', 'first-new-password'),
      400,
      'weak_password',
    )
    expectApiError(() => mockChangePassword('first-new-password', 'short'), 400, 'weak_password')
    expectApiError(
      () => mockChangePassword('first-new-password', 'a'.repeat(73)),
      400,
      'weak_password',
    )

    expect(mockChangePassword('first-new-password', 'second-new-password')).toMatchObject({
      authenticated: true,
    })
  })
})
