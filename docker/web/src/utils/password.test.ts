import { describe, expect, it } from 'vitest'
import { passwordByteLength, validatePasswordChange } from './password'

function draft(currentPassword: string, newPassword: string, confirmation = newPassword) {
  return { currentPassword, newPassword, confirmation }
}

describe('passwordByteLength', () => {
  it('counts UTF-8 bytes rather than characters', () => {
    expect(passwordByteLength('abc')).toBe(3)
    expect(passwordByteLength('密码')).toBe(6)
  })
})

describe('validatePasswordChange', () => {
  it('accepts a complete draft', () => {
    expect(validatePasswordChange(draft('old-password', 'new-password'))).toBeNull()
  })

  it('accepts exactly eight characters and exactly 72 bytes', () => {
    expect(validatePasswordChange(draft('old-password', '12345678'))).toBeNull()
    expect(validatePasswordChange(draft('old-password', 'a'.repeat(72)))).toBeNull()
  })

  it('requires the current password', () => {
    expect(validatePasswordChange(draft('', 'new-password'))).toBe('请输入当前密码')
  })

  it('rejects fewer than eight characters', () => {
    expect(validatePasswordChange(draft('old-password', '1234567'))).toBe('新密码至少 8 个字符')
  })

  it('rejects more than 72 bytes, including multi-byte characters', () => {
    expect(validatePasswordChange(draft('old-password', 'a'.repeat(73)))).toBe('新密码最多 72 字节')
    expect(validatePasswordChange(draft('old-password', '密'.repeat(25)))).toBe('新密码最多 72 字节')
  })

  it('rejects reusing the current password', () => {
    expect(validatePasswordChange(draft('old-password', 'old-password'))).toBe('新密码不能与当前密码相同')
  })

  it('rejects a mismatched confirmation', () => {
    expect(validatePasswordChange(draft('old-password', 'new-password', 'other-password'))).toBe(
      '两次输入的新密码不一致',
    )
  })
})
