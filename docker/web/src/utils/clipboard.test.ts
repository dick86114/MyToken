import { describe, expect, it, vi } from 'vitest'
import { copyText } from './clipboard'

describe('copyText', () => {
  it('uses the clipboard API when available', async () => {
    const writeText = vi.fn(async () => {})
    await expect(copyText('mt_abc', { clipboard: { writeText } })).resolves.toBe(true)
    expect(writeText).toHaveBeenCalledWith('mt_abc')
  })

  it('falls back when the clipboard API rejects', async () => {
    const writeText = vi.fn(async () => {
      throw new Error('denied')
    })
    const fallback = vi.fn(() => true)
    await expect(copyText('value', { clipboard: { writeText }, fallback })).resolves.toBe(true)
    expect(fallback).toHaveBeenCalledWith('value')
  })

  it('returns false when no copy path exists', async () => {
    await expect(copyText('value', { clipboard: null, fallback: () => false })).resolves.toBe(
      false,
    )
  })
})
