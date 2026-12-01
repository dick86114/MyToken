import { describe, expect, it } from 'vitest'
import {
  buildCreateTokenInput,
  emptyTokenForm,
  formatTokenExpiry,
  formatTokenLastUsed,
  toggleAccount,
  toggleScope,
  type TokenFormState,
} from './tokenForm'

describe('token form', () => {
  it('starts with a read scope and no expiry', () => {
    const form = emptyTokenForm()
    expect(form.name).toBe('')
    expect(form.scopes).toEqual(['read'])
    expect(form.expiryDays).toBeNull()
    expect(form.restrictAccounts).toBe(false)
  })

  it('toggles scopes without duplicates', () => {
    let form = emptyTokenForm()
    form = toggleScope(form, 'mcp')
    form = toggleScope(form, 'metrics')
    expect(form.scopes).toEqual(['read', 'mcp', 'metrics'])
    form = toggleScope(form, 'mcp')
    expect(form.scopes).toEqual(['read', 'metrics'])
  })

  it('requires a name and at least one scope', () => {
    let form = emptyTokenForm()
    expect(buildCreateTokenInput(form)).toEqual({ ok: false, error: '请输入名称' })

    form = { ...form, name: '  Grafana  ' }
    form = toggleScope(form, 'read')
    expect(buildCreateTokenInput(form)).toEqual({ ok: false, error: '请选择至少一个 scope' })
  })

  it('builds the create request with expiry and account limits', () => {
    let form: TokenFormState = { ...emptyTokenForm(), name: ' Claude Code ', expiryDays: 30 }
    form = toggleScope(form, 'mcp')
    form = toggleScope(form, 'refresh')
    form = { ...form, restrictAccounts: true }
    form = toggleAccount(form, 'cred-a')
    form = toggleAccount(form, 'cred-b')
    expect(buildCreateTokenInput(form)).toEqual({
      ok: true,
      input: {
        name: 'Claude Code',
        scopes: ['read', 'mcp', 'refresh'],
        expiresInDays: 30,
        allowedCredentialIds: ['cred-a', 'cred-b'],
      },
    })
  })

  it('requires an account when restriction is enabled', () => {
    const form = {
      ...emptyTokenForm(),
      name: 'Restricted',
      restrictAccounts: true,
    }
    expect(buildCreateTokenInput(form)).toEqual({ ok: false, error: '请选择至少一个账户' })
  })

  it('omits expiresInDays for a non-expiring token', () => {
    const form = { ...emptyTokenForm(), name: 'Forever' }
    const result = buildCreateTokenInput(form)
    expect(result.ok).toBe(true)
    if (result.ok) {
      expect('expiresInDays' in result.input).toBe(false)
      expect(result.input.allowedCredentialIds).toEqual([])
    }
  })

  it('formats expiry and last used deterministically', () => {
    const now = Date.UTC(2026, 11, 1, 10, 0, 0) / 1000
    expect(formatTokenExpiry(null, now)).toBe('永久')
    expect(formatTokenExpiry(now - 1, now)).toBe('已过期')
    expect(formatTokenExpiry(now + 86400, now)).toBe('2026-12-02')
    expect(formatTokenLastUsed(null, now)).toBe('从未')
    const local = new Date(now * 1000)
    const pad = (value: number) => String(value).padStart(2, '0')
    const expected = `${local.getFullYear()}-${pad(local.getMonth() + 1)}-${pad(
      local.getDate(),
    )} ${pad(local.getHours())}:${pad(local.getMinutes())}`
    expect(formatTokenLastUsed(now, now)).toBe(expected)
  })
})
