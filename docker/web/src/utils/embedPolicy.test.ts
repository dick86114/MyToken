import { describe, expect, it } from 'vitest'
import {
  formatFrameAncestorsSummary,
  parseFrameAncestorsPolicy,
  serializeFrameAncestorsPolicy,
} from './embedPolicy'

describe('embedPolicy helpers', () => {
  it('maps backend frameAncestors strings to plain presets and strips internal self token', () => {
    expect(parseFrameAncestorsPolicy(undefined)).toEqual({ preset: 'self', customOrigins: [] })
    expect(parseFrameAncestorsPolicy("'self'")).toEqual({ preset: 'self', customOrigins: [] })
    expect(parseFrameAncestorsPolicy("'none'")).toEqual({ preset: 'none', customOrigins: [] })
    expect(parseFrameAncestorsPolicy('*')).toEqual({ preset: 'all', customOrigins: [] })
    expect(parseFrameAncestorsPolicy("'self' *")).toEqual({ preset: 'all', customOrigins: [] })
    expect(
      parseFrameAncestorsPolicy("'self' https://home.example.com http://192.168.31.10:3000"),
    ).toEqual({
      preset: 'custom',
      customOrigins: ['https://home.example.com', 'http://192.168.31.10:3000'],
    })
    expect(parseFrameAncestorsPolicy('https://dash.example.com https://dash.example.com')).toEqual({
      preset: 'custom',
      customOrigins: ['https://dash.example.com'],
    })
  })

  it('serializes presets and validates custom site origins with automatic self inclusion', () => {
    expect(serializeFrameAncestorsPolicy('self', '')).toEqual({ value: "'self'", error: null })
    expect(serializeFrameAncestorsPolicy('none', '')).toEqual({ value: "'none'", error: null })
    expect(serializeFrameAncestorsPolicy('all', '')).toEqual({ value: '*', error: null })

    expect(serializeFrameAncestorsPolicy('custom', '')).toMatchObject({
      value: '',
      error: expect.stringContaining('请至少填写一个'),
    })
    expect(serializeFrameAncestorsPolicy('custom', "'self'")).toMatchObject({
      value: '',
      error: expect.stringContaining('请至少填写一个'),
    })
    expect(serializeFrameAncestorsPolicy('custom', '*')).toMatchObject({
      value: '',
      error: expect.stringContaining('下拉框'),
    })
    expect(serializeFrameAncestorsPolicy('custom', 'https://bad.example/path')).toMatchObject({
      value: '',
      error: expect.stringContaining('格式无效'),
    })
    expect(serializeFrameAncestorsPolicy('custom', 'javascript:alert(1)')).toMatchObject({
      value: '',
      error: expect.stringContaining('格式无效'),
    })

    expect(
      serializeFrameAncestorsPolicy(
        'custom',
        "https://home.example.com/\nhttp://192.168.31.10:3000, 'self' *.internal.local",
      ),
    ).toEqual({
      value: "'self' https://home.example.com http://192.168.31.10:3000 *.internal.local",
      error: null,
    })
  })

  it('formats human-readable Chinese summaries without exposing CSP syntax', () => {
    expect(formatFrameAncestorsSummary(undefined)).toBe('仅限本站')
    expect(formatFrameAncestorsSummary("'self'")).toBe('仅限本站')
    expect(formatFrameAncestorsSummary("'none'")).toBe('禁止嵌入')
    expect(formatFrameAncestorsSummary('*')).toBe('允许所有网页')
    expect(formatFrameAncestorsSummary("'self' https://home.example.com")).toBe(
      '仅允许指定网站（https://home.example.com）',
    )
    expect(
      formatFrameAncestorsSummary("'self' https://a.example.com https://b.example.com"),
    ).toBe('仅允许指定网站（https://a.example.com、https://b.example.com）')
    expect(
      formatFrameAncestorsSummary(
        "'self' https://a.example.com https://b.example.com https://c.example.com",
      ),
    ).toBe('仅允许指定网站（https://a.example.com、https://b.example.com 等 3 个站点）')
  })
})
