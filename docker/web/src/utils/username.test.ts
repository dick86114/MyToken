import { describe, expect, it } from 'vitest'
import { USERNAME_RULE_MESSAGE, validateUsername } from './username'

describe('validateUsername', () => {
  it('accepts 3–32 characters of letters, digits, dot, underscore and hyphen', () => {
    expect(validateUsername('admin')).toBeNull()
    expect(validateUsername('a.b_c-1')).toBeNull()
    expect(validateUsername('  alice  ')).toBeNull()
    expect(validateUsername('a'.repeat(32))).toBeNull()
  })

  it('rejects blank, short, long and disallowed characters', () => {
    expect(validateUsername('   ')).toBe('请输入用户名')
    expect(validateUsername('ab')).toBe(USERNAME_RULE_MESSAGE)
    expect(validateUsername('a'.repeat(33))).toBe(USERNAME_RULE_MESSAGE)
    expect(validateUsername('bad name')).toBe(USERNAME_RULE_MESSAGE)
    expect(validateUsername('bad@name')).toBe(USERNAME_RULE_MESSAGE)
  })
})
