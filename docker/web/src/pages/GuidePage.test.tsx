// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { SelectionAdviceResponse } from '../api/types'
import {
  MAX_ADVICE_REQUEST_BYTES,
  adviceRequestBytes,
  buildSelectionAdviceRequest,
} from '../selection/advice'
import {
  PLATFORM_AVAILABILITY_CAVEAT,
  recommendModels,
  recommendPlatforms,
} from '../selection/recommend'
import { ThemeProvider } from '../theme/ThemeProvider'
import { GUIDE, GuidePage } from './GuidePage'

const hoisted = vi.hoisted(() => {
  const accounts = [{ providerId: 'glm' }, { providerId: 'newAPI' }]
  return {
    accounts,
    value: {
      summary: { kpis: {}, accounts },
      loading: false,
      error: null,
      streamStatus: 'open',
      lastEventAt: null,
      refreshing: false,
      refreshNotice: null,
      cooldownSeconds: null,
      nextRefreshAt: null,
      nextRefreshSeconds: null,
      reload: async () => undefined,
      refresh: async () => undefined,
    },
  }
})

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => hoisted.value,
}))

const CONNECTED_IDS = ['glm', 'newAPI']

function makeAdvice(overrides: Partial<SelectionAdviceResponse> = {}): SelectionAdviceResponse {
  return {
    enabled: true,
    reason: null,
    provider: 'deepseek',
    model: 'deepseek-chat',
    generatedAt: 1797800000,
    cached: false,
    sections: {
      summary: '基于公开快照的建议：优先试验候选中价格与速度均衡的模型。',
      reasons: ['理由 A：价格分与质量分均衡。', '理由 B：速度满足日常开发。'],
      caveats: ['注意 X：价格以平台实际账单为准。'],
    },
    ...overrides,
  }
}

function disabledAdvice(): SelectionAdviceResponse {
  return {
    enabled: false,
    reason: 'not_configured',
    provider: '',
    model: '',
    generatedAt: null,
    cached: false,
    sections: { summary: '', reasons: [], caveats: [] },
  }
}

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.localStorage.clear()
  window.location.hash = ''
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  window.localStorage.clear()
  delete document.documentElement.dataset.material
  vi.restoreAllMocks()
})

async function mount() {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <GuidePage />
      </ThemeProvider>,
    )
    await Promise.resolve()
    await Promise.resolve()
  })
}

function findButton(label: string): HTMLButtonElement {
  const button = Array.from(container.querySelectorAll('button')).find((item) =>
    item.textContent?.includes(label),
  )
  if (!button) throw new Error(`button ${label} not found`)
  return button as HTMLButtonElement
}

async function clickButton(label: string) {
  await act(async () => {
    findButton(label).click()
    await Promise.resolve()
    await Promise.resolve()
  })
}

function byTestId(id: string): HTMLElement | null {
  return container.querySelector(`[data-testid="${id}"]`)
}

describe('GuidePage', () => {
  it('renders the disclaimer, sources and full platform profiles with connected badges', async () => {
    vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(makeAdvice())
    await mount()

    const text = container.textContent ?? ''
    expect(text).toContain('选型指南')
    expect(text).toContain('数据更新于 2026-12-21')
    expect(text).toContain('价格为公开数据快照，以平台实际账单为准')
    expect(text).toContain('schema v1')
    expect(text).toContain('MyToken 编辑整理')
    expect(text).toContain('OpenRouter Models API')
    expect(text).toContain('Artificial Analysis')

    const disclaimer = byTestId('guide-disclaimer')
    expect(disclaimer?.querySelector('a[href="https://openrouter.ai/api/v1/models"]')).not.toBeNull()
    expect(disclaimer?.querySelector('a[href="https://artificialanalysis.ai/models"]')).not.toBeNull()

    const cards = container.querySelectorAll('[data-testid^="platform-card-"]')
    expect(cards).toHaveLength(GUIDE.platforms.length)
    for (const platform of GUIDE.platforms) {
      const card = byTestId(`platform-card-${platform.id}`)
      expect(card, platform.id).not.toBeNull()
      const cardText = card?.textContent ?? ''
      expect(cardText).toContain(platform.name)
      expect(cardText).toContain(platform.tagline)
      expect(cardText).toContain(platform.billing)
      expect(cardText).toContain(platform.pros[0])
      expect(cardText).toContain(platform.cons[0])
      expect(cardText).toContain(platform.bestFor[0])
      expect(cardText).toContain(platform.updatedAt)
      expect(card?.querySelector(`a[href="${platform.website}"]`)).not.toBeNull()
      if (platform.pricingUrl) {
        expect(card?.querySelector(`a[href="${platform.pricingUrl}"]`)).not.toBeNull()
      }
    }

    // Connected badges derive from SummaryProvider accounts (providerIds match).
    expect(byTestId('connected-badge-glm')?.textContent).toContain('你已对接')
    expect(byTestId('connected-badge-newAPI')?.textContent).toContain('你已对接')
    expect(byTestId('connected-badge-deepseek')).toBeNull()
    // Connected platform cards sort first.
    const orderedIds = Array.from(cards).map((card) =>
      card.getAttribute('data-testid')?.replace('platform-card-', ''),
    )
    expect(orderedIds.indexOf('glm')).toBeLessThan(orderedIds.indexOf('deepseek'))
    expect(orderedIds.indexOf('newAPI')).toBeLessThan(orderedIds.indexOf('deepseek'))
  })

  it('switches task and tier, updating recommendations and refetching AI advice', async () => {
    const spy = vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(makeAdvice())
    await mount()

    const codingBalanced = recommendModels(GUIDE, { task: 'coding', tier: 'balanced' })
    expect(byTestId('recommendation-1')?.textContent).toContain(codingBalanced[0].name)
    expect(byTestId('recommendation-1')?.textContent).toContain('权重（均衡）')
    expect(byTestId('recommendation-1')?.textContent).toContain('推荐理由')
    expect(byTestId('recommendation-1')?.textContent).toContain('综合分')
    expect(spy.mock.calls[0][0]).toMatchObject({ task: 'coding', tier: 'balanced' })

    await clickButton('写代码')
    // no-op on same task
    await clickButton('经济')
    const codingEconomy = recommendModels(GUIDE, { task: 'coding', tier: 'economy' })
    expect(byTestId('recommendation-1')?.textContent).toContain(codingEconomy[0].name)
    expect(byTestId('recommendation-1')?.textContent).toContain('权重（经济）')
    expect(spy.mock.calls.at(-1)?.[0]).toMatchObject({ task: 'coding', tier: 'economy' })

    await clickButton('图像生成')
    const imageEconomy = recommendModels(GUIDE, { task: 'image', tier: 'economy' })
    expect(container.textContent).toContain('图像生成：')
    expect(byTestId('recommendation-1')?.textContent).toContain(imageEconomy[0].name)
    // Image models have no public speed/quality snapshot: no fabricated numbers.
    expect(byTestId('recommendation-1')?.textContent).toContain('数据不足')
    expect(spy.mock.calls.at(-1)?.[0]).toMatchObject({ task: 'image', tier: 'economy' })
  })

  it('adds connected-platform context and caveat when 只看我已对接的平台 is enabled', async () => {
    const spy = vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(makeAdvice())
    await mount()

    const defaultRecs = recommendModels(GUIDE, { task: 'coding', tier: 'balanced' })
    expect(byTestId('recommendation-1')?.textContent).not.toContain(PLATFORM_AVAILABILITY_CAVEAT)

    const toggle = byTestId('only-connected-toggle') as HTMLButtonElement
    expect(toggle.getAttribute('aria-checked')).toBe('false')
    await act(async () => {
      toggle.click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(toggle.getAttribute('aria-checked')).toBe('true')
    expect(container.textContent).toContain(PLATFORM_AVAILABILITY_CAVEAT)
    expect(container.textContent).toContain('已对接平台：')
    expect(byTestId('recommendation-1')?.textContent).toContain(PLATFORM_AVAILABILITY_CAVEAT)

    // All models remain eligible; only connected platform facts are sent.
    const recs = recommendModels(GUIDE, {
      task: 'coding',
      tier: 'balanced',
      connectedProviderIds: CONNECTED_IDS,
    })
    expect(recs.map((item) => item.modelId)).toEqual(defaultRecs.map((item) => item.modelId))
    const lastRequest = spy.mock.calls.at(-1)?.[0]
    expect(lastRequest).toMatchObject({
      task: 'coding',
      tier: 'balanced',
      modelIds: recs.map((item) => item.modelId),
    })
    expect(lastRequest?.platformFacts.map((fact) => fact.name)).toEqual(['智谱 GLM', 'New API'])
  })

  it('shows the disabled state and links to the LLM settings section', async () => {
    vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(disabledAdvice())
    await mount()

    const panel = byTestId('guide-ai-advice')
    expect(panel?.textContent).toContain('AI 个性化建议尚未启用')
    expect(panel?.textContent).toContain('系统设置 → AI 分析')
    expect(panel?.textContent).toContain('API Key 只加密保存在服务器端')

    await clickButton('去设置')
    expect(window.location.hash).toBe('#/settings?section=llm')
  })

  it('shows a loading skeleton while the AI advice request is pending', async () => {
    vi.spyOn(api, 'getSelectionAdvice').mockImplementation(
      () => new Promise<SelectionAdviceResponse>(() => {}),
    )
    await mount()
    const panel = byTestId('guide-ai-advice')
    expect(panel?.textContent).toContain('AI 个性化建议')
    expect(panel?.querySelector('[aria-busy="true"]')).not.toBeNull()
  })

  it('renders the AI success response with reasons, caveats, disclaimer and source echo', async () => {
    const spy = vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(
      makeAdvice({ cached: true }),
    )
    await mount()

    const success = byTestId('advice-success')
    const text = success?.textContent ?? ''
    expect(text).toContain('基于公开快照的建议')
    expect(text).toContain('推荐理由')
    expect(text).toContain('理由 A：价格分与质量分均衡。')
    expect(text).toContain('注意 X：价格以平台实际账单为准。')
    expect(text).toContain('deepseek · deepseek-chat')
    expect(text).toContain('AI 生成，仅供参考')
    expect(text).toContain('缓存')
    expect(text).toContain('生成于')

    const sources = byTestId('advice-sources')?.textContent ?? ''
    expect(sources).toContain('来源回显：')
    expect(sources).toContain('openrouter-models')
    expect(sources).toContain('artificial-analysis')
    expect(sources).toContain('数据包更新于 2026-12-21')

    expect(spy).toHaveBeenCalledTimes(1)
    const request = spy.mock.calls[0][0]
    const expectedRequest = buildSelectionAdviceRequest(GUIDE, {
      task: 'coding',
      tier: 'balanced',
      recommendations: recommendModels(GUIDE, { task: 'coding', tier: 'balanced' }),
      platforms: recommendPlatforms(GUIDE, {
        connectedProviderIds: CONNECTED_IDS,
        task: 'coding',
      }),
      onlyConnected: false,
    })
    expect(request).toEqual(expectedRequest)
    expect(request.modelIds.length).toBe(3)
    expect(request.platformFacts.length).toBe(GUIDE.platforms.length)
    expect(adviceRequestBytes(request)).toBeLessThan(MAX_ADVICE_REQUEST_BYTES)

    expect(spy.mock.calls[0][1]).toMatchObject({ refresh: false })
    await clickButton('重新生成')
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][1]).toMatchObject({ refresh: true })
  })

  it('shows a readable AI error and retries successfully', async () => {
    const spy = vi
      .spyOn(api, 'getSelectionAdvice')
      .mockRejectedValueOnce(
        new ApiError(502, 'AI 建议服务暂时不可用，请稍后重试', { code: 'llm_unavailable' }),
      )
      .mockResolvedValueOnce(makeAdvice())

    await mount()
    expect(container.textContent).toContain('AI 建议暂时不可用')
    expect(container.textContent).toContain('AI 建议服务暂时不可用，请稍后重试')
    expect(byTestId('advice-success')).toBeNull()

    await clickButton('重试')
    expect(spy).toHaveBeenCalledTimes(2)
    expect(byTestId('advice-success')?.textContent).toContain('基于公开快照的建议')
  })

  it('maps specific llm_* error codes to distinct headings', async () => {
    vi.spyOn(api, 'getSelectionAdvice').mockRejectedValue(
      new ApiError(502, '模型不存在或不可用：deepseek-flash', { code: 'llm_invalid_model' }),
    )
    await mount()
    const text = container.textContent ?? ''
    expect(text).toContain('模型配置有误')
    expect(text).toContain('模型不存在或不可用：deepseek-flash')
    expect(findButton('重试')).toBeTruthy()
  })

  it('renders AI text as plain text without HTML injection', async () => {
    const summary = '第一行\n第二行 <script>window.__guideLeak = true</script>'
    vi.spyOn(api, 'getSelectionAdvice').mockResolvedValue(
      makeAdvice({ sections: { summary, reasons: [], caveats: [] } }),
    )
    await mount()
    expect(container.querySelector('script')).toBeNull()
    expect(byTestId('advice-success')?.textContent).toContain(
      '<script>window.__guideLeak = true</script>',
    )
    expect((globalThis as { __guideLeak?: boolean }).__guideLeak).toBeUndefined()
  })
})
