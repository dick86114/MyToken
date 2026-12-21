import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { PopupView } from '../../src/popup/PopupApp'
import {
  DEFAULT_RUNTIME_STATE,
  type Credential,
  type RuntimeState,
} from '../../src/domain/types'
import type { RuntimeStateHook } from '../../src/ui/hooks/useRuntimeState'

function credential(
  id: string,
  providerId: Credential['providerId'],
  overrides: Partial<Credential> = {},
): Credential {
  return {
    id,
    name: `凭证-${id}`,
    providerId,
    credentialKind: 'apiKey',
    isEnabled: true,
    sortOrder: 0,
    metadata: {},
    keySuffix: '7c1d',
    ...overrides,
  }
}

function hookFor(state: RuntimeState): RuntimeStateHook {
  return {
    state,
    loading: false,
    error: '',
    reload: async () => undefined,
    updateSettings: async () => undefined,
    request: async () => null,
  }
}

function standaloneState(overrides: Partial<RuntimeState> = {}): RuntimeState {
  return {
    ...DEFAULT_RUNTIME_STATE,
    mode: 'standalone',
    ...overrides,
  }
}

function draggableCount(html: string): number {
  return html.match(/draggable="true"/g)?.length ?? 0
}

describe('extension popup drag reorder rendering', () => {
  it('binds draggable to whole cards in standalone mode with the all filter and 2+ cards', () => {
    const state = standaloneState({
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'glm', { sortOrder: 1 }),
      ],
      displayOrder: ['a', 'b'],
    })
    const html = renderToStaticMarkup(<PopupView hook={hookFor(state)} />)

    expect(html).toContain('mt-popup-card-drag')
    expect(html).toContain('data-dragging="false"')
    expect(html).toContain('data-drop="false"')
    expect(draggableCount(html)).toBe(2)
    expect(html).toContain('凭证-a')
    expect(html).toContain('凭证-b')
  })

  it('keeps persisted displayOrder when rendering cards', () => {
    const state = standaloneState({
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'glm', { sortOrder: 1 }),
      ],
      displayOrder: ['b', 'a'],
    })
    const html = renderToStaticMarkup(<PopupView hook={hookFor(state)} />)

    expect(draggableCount(html)).toBe(2)
    expect(html.indexOf('凭证-b')).toBeLessThan(html.indexOf('凭证-a'))
  })

  it('does not bind draggable in docker mode', () => {
    const state: RuntimeState = {
      ...DEFAULT_RUNTIME_STATE,
      mode: 'docker',
      docker: {
        ...DEFAULT_RUNTIME_STATE.docker,
        configured: true,
        connected: true,
        baseUrl: 'http://127.0.0.1:8787',
      },
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'glm', { sortOrder: 1 }),
      ],
      displayOrder: ['a', 'b'],
    }
    const html = renderToStaticMarkup(<PopupView hook={hookFor(state)} />)

    expect(html).toContain('凭证-a')
    expect(html).toContain('凭证-b')
    expect(html).not.toContain('draggable')
    expect(draggableCount(html)).toBe(0)
  })

  it('does not bind draggable when the provider filter is not all', () => {
    const state = standaloneState({
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'deepseek', { sortOrder: 1 }),
      ],
      displayOrder: ['a', 'b'],
    })
    const html = renderToStaticMarkup(
      <PopupView hook={hookFor(state)} initialFilter="deepseek" />,
    )

    expect(html).toContain('凭证-a')
    expect(html).toContain('凭证-b')
    expect(html).not.toContain('draggable')
  })

  it('does not bind draggable when fewer than two enabled cards are rendered', () => {
    const state = standaloneState({
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'glm', { sortOrder: 1, isEnabled: false }),
      ],
      displayOrder: ['a', 'b'],
    })
    const html = renderToStaticMarkup(<PopupView hook={hookFor(state)} />)

    expect(html).toContain('凭证-a')
    expect(html).not.toContain('凭证-b')
    expect(html).not.toContain('draggable')
  })

  it('does not render cards or draggable bindings in unconfigured mode', () => {
    const state: RuntimeState = {
      ...DEFAULT_RUNTIME_STATE,
      mode: 'unconfigured',
      credentials: [
        credential('a', 'deepseek', { sortOrder: 0 }),
        credential('b', 'glm', { sortOrder: 1 }),
      ],
      displayOrder: ['a', 'b'],
    }
    const html = renderToStaticMarkup(<PopupView hook={hookFor(state)} />)

    expect(html).not.toContain('mt-popup-card-drag')
    expect(html).not.toContain('凭证-a')
    expect(html).not.toContain('draggable')
  })
})
