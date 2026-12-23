import { describe, expect, it } from 'vitest'
import { isTrustedSender } from '../../src/domain/messages'

describe('extension message sender trust', () => {
  it('accepts only messages whose sender id matches the extension runtime id', () => {
    const runtimeId = 'abcdefghijklmnopabcdefghijklmnop'
    expect(isTrustedSender({ id: runtimeId }, runtimeId)).toBe(true)
    expect(isTrustedSender({ id: 'other-extension-id' }, runtimeId)).toBe(false)
    expect(isTrustedSender({}, runtimeId)).toBe(false)
    expect(isTrustedSender(undefined, runtimeId)).toBe(false)
    expect(isTrustedSender({ id: runtimeId }, undefined)).toBe(false)
    expect(isTrustedSender({ id: runtimeId }, '')).toBe(false)
  })
})
