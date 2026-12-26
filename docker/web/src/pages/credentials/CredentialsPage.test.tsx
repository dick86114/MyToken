// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/client'
import type { Credential } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { CredentialsPage } from './CredentialsPage'

const reloadSummaryMock = vi.fn(async () => {})

vi.mock('../../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: null,
    loading: false,
    error: null,
    streamStatus: 'open',
    lastEventAt: null,
    refreshing: false,
    refreshNotice: null,
    cooldownSeconds: null,
    nextRefreshAt: null,
    nextRefreshSeconds: null,
    reload: reloadSummaryMock,
    refresh: vi.fn(async () => {}),
  }),
}))

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
  reloadSummaryMock.mockClear()
})

const seedCredentials: Credential[] = [
  {
    id: 'cred-a',
    name: 'DeepSeek A',
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    keySuffix: '1111',
    maskedSecret: 'sk-****1111',
    metadata: {},
    sortOrder: 0,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 900,
    createdAt: 100,
    updatedAt: 100,
  },
  {
    id: 'cred-b',
    name: 'New API B',
    providerId: 'newapi',
    credentialKind: 'apiKey',
    keySuffix: '2222',
    maskedSecret: 'sk-****2222',
    metadata: { baseURL: 'https://newapi.example.com', userID: '42' },
    sortOrder: 1,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 1800,
    createdAt: 200,
    updatedAt: 200,
  },
]

describe('CredentialsPage subtitle provider count', () => {
  it('derives the provider count from the provider catalogue instead of the old hardcoded 8', async () => {
    vi.spyOn(api, 'listCredentials').mockResolvedValue(seedCredentials)
    await act(async () => {
      root.render(
        <ThemeProvider>
          <CredentialsPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('12 家供应商密钥')
    expect(container.textContent).not.toContain('8 家供应商')
  })
})

describe('CredentialsPage atomic reorder and edit switching', () => {
  it('calls single atomic reorderCredentials and rolls back cleanly on failure', async () => {
    vi.spyOn(api, 'listCredentials').mockResolvedValue(seedCredentials)
    const reorderSpy = vi
      .spyOn(api, 'reorderCredentials')
      .mockResolvedValueOnce([
        { ...seedCredentials[1], sortOrder: 0 },
        { ...seedCredentials[0], sortOrder: 1 },
      ])
      .mockRejectedValueOnce(new Error('reorder failed'))

    await act(async () => {
      root.render(
        <ThemeProvider>
          <CredentialsPage />
        </ThemeProvider>,
      )
    })

    const handleA = container.querySelector(
      'button[aria-label="拖动排序 DeepSeek A"]',
    ) as HTMLButtonElement | null
    expect(handleA).not.toBeNull()
    expect(container.querySelector('button[aria-label^="下移"]')).toBeNull()
    expect(container.querySelector('button[aria-label^="上移"]')).toBeNull()

    await act(async () => {
      handleA?.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }))
    })

    expect(reorderSpy).toHaveBeenCalledTimes(1)
    expect(reorderSpy).toHaveBeenCalledWith(['cred-b', 'cred-a'])
    expect(reloadSummaryMock).toHaveBeenCalledTimes(1)

    const itemsAfterSuccess = Array.from(container.querySelectorAll('li')).map((li) => li.textContent ?? '')
    expect(itemsAfterSuccess[0]).toContain('New API B')
    expect(itemsAfterSuccess[1]).toContain('DeepSeek A')

    const handleAAfterMove = container.querySelector(
      'button[aria-label="拖动排序 DeepSeek A"]',
    ) as HTMLButtonElement | null
    expect(handleAAfterMove).not.toBeNull()

    await act(async () => {
      handleAAfterMove?.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true }))
    })

    expect(reorderSpy).toHaveBeenCalledTimes(2)
    expect(reorderSpy).toHaveBeenLastCalledWith(['cred-a', 'cred-b'])

    // Optimistic state must roll back when the atomic reorder call fails.
    const itemsAfterFailure = Array.from(container.querySelectorAll('li')).map((li) => li.textContent ?? '')
    expect(itemsAfterFailure[0]).toContain('New API B')
    expect(itemsAfterFailure[1]).toContain('DeepSeek A')
    expect(container.querySelector('[role="alert"]')?.textContent).toBeTruthy()
  })

  it('persists pointer drag reorder via atomic reorderCredentials', async () => {
    vi.spyOn(api, 'listCredentials').mockResolvedValue(seedCredentials)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValueOnce([
      { ...seedCredentials[1], sortOrder: 0 },
      { ...seedCredentials[0], sortOrder: 1 },
    ])

    await act(async () => {
      root.render(
        <ThemeProvider>
          <CredentialsPage />
        </ThemeProvider>,
      )
    })

    const rows = Array.from(container.querySelectorAll('li'))
    rows.forEach((row, idx) => {
      vi.spyOn(row, 'getBoundingClientRect').mockReturnValue({
        top: idx * 90,
        bottom: idx * 90 + 80,
        height: 80,
        left: 0,
        right: 600,
        width: 600,
        x: 0,
        y: idx * 90,
        toJSON: () => ({}),
      })
    })

    const handle = container.querySelector(
      'button[aria-label="拖动排序 DeepSeek A"]',
    ) as HTMLButtonElement
    expect(handle).not.toBeNull()

    const mkEvt = (type: string, clientY: number) => {
      const evt = new MouseEvent(type, { bubbles: true, cancelable: true, clientY, button: 0 })
      Object.defineProperty(evt, 'pointerId', { value: 7 })
      Object.defineProperty(evt, 'pointerType', { value: 'mouse' })
      return evt
    }

    await act(async () => {
      handle.dispatchEvent(mkEvt('pointerdown', 40))
      window.dispatchEvent(mkEvt('pointermove', 140))
      window.dispatchEvent(mkEvt('pointerup', 140))
    })

    expect(reorderSpy).toHaveBeenCalledTimes(1)
    expect(reorderSpy).toHaveBeenCalledWith(['cred-b', 'cred-a'])
    const reorderedRows = Array.from(container.querySelectorAll('li')).map((li) => li.textContent ?? '')
    expect(reorderedRows[0]).toContain('New API B')
    expect(reorderedRows[1]).toContain('DeepSeek A')
  })
})
