// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/client'
import type { EmbedOptions, SummaryResponse } from '../../api/types'
import { EmbedStandalone } from './EmbedStandalone'

const emptySummary: SummaryResponse = {
  kpis: { totalAccounts: 0, balances: [] },
  accounts: [],
}

const container = document.createElement('div')

let root: Root | null = null

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  document.body.appendChild(container)
  root = createRoot(container)
  delete window.__MYTOKEN_EMBED__
})

afterEach(() => {
  if (root) {
    act(() => root?.unmount())
    root = null
  }
  container.remove()
  vi.restoreAllMocks()
  window.history.replaceState({}, '', '/')
})

async function renderStandalone() {
  await act(async () => {
    root?.render(<EmbedStandalone />)
    await Promise.resolve()
  })
}

describe('EmbedStandalone requireToken flow', () => {
  it('forwards ?token= from the /embed shell to getEmbedSummary', async () => {
    window.history.replaceState({}, '', '/embed?theme=fjord&mode=dark&token=mt_embed_shell')
    const getEmbedSummary = vi.spyOn(api, 'getEmbedSummary').mockResolvedValue(emptySummary)

    await renderStandalone()

    expect(getEmbedSummary).toHaveBeenCalled()
    const [options, , token] = getEmbedSummary.mock.calls[0]
    expect(options).toMatchObject<Partial<EmbedOptions>>({ theme: 'fjord', mode: 'dark' })
    expect(token).toBe('mt_embed_shell')
  })

  it('prefers injected options and still reads the token from the query string', async () => {
    window.history.replaceState({}, '', '/embed?token=mt_injected&theme=celadon')
    window.__MYTOKEN_EMBED__ = {
      options: { theme: 'obsidian', mode: 'light', density: 'compact', cols: 1 },
    }
    const getEmbedSummary = vi.spyOn(api, 'getEmbedSummary').mockResolvedValue(emptySummary)

    await renderStandalone()

    const [options, , token] = getEmbedSummary.mock.calls[0]
    expect(options).toMatchObject({ theme: 'obsidian', mode: 'light', density: 'compact', cols: 1 })
    expect(token).toBe('mt_injected')
  })

  it('passes an empty token when the shell has no ?token=', async () => {
    window.history.replaceState({}, '', '/embed?theme=celadon')
    const getEmbedSummary = vi.spyOn(api, 'getEmbedSummary').mockResolvedValue(emptySummary)

    await renderStandalone()

    const [, , token] = getEmbedSummary.mock.calls[0]
    expect(token).toBe('')
  })
})
