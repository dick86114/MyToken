// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest'
import {
  DEFAULT_WINDOW_MINUTES,
  MAX_WINDOW_MINUTES,
  MIN_WINDOW_MINUTES,
} from '../utils/trends'
import { readStoredWindowMinutes } from './TrendsPage'

const STORAGE_KEY = 'mytoken.trends.windowMinutes.v1'

afterEach(() => {
  window.sessionStorage.clear()
})

describe('TrendsPage window persistence', () => {
  it('defaults when nothing has been stored', () => {
    expect(readStoredWindowMinutes()).toBe(DEFAULT_WINDOW_MINUTES)
  })

  it('restores the last window after a remount', () => {
    window.sessionStorage.setItem(STORAGE_KEY, '360')
    expect(readStoredWindowMinutes()).toBe(360)
  })

  it('clamps invalid values and falls back for garbage', () => {
    window.sessionStorage.setItem(STORAGE_KEY, '1')
    expect(readStoredWindowMinutes()).toBe(MIN_WINDOW_MINUTES)
    window.sessionStorage.setItem(STORAGE_KEY, '999999')
    expect(readStoredWindowMinutes()).toBe(MAX_WINDOW_MINUTES)
    window.sessionStorage.setItem(STORAGE_KEY, 'not-a-number')
    expect(readStoredWindowMinutes()).toBe(DEFAULT_WINDOW_MINUTES)
  })
})
