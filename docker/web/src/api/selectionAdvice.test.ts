import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './client'
import { ApiError } from './errors'
import {
  mockGetLLMSettings,
  mockSaveLLMSettings,
  mockSelectionAdvice,
} from './mock'
import { normalizeSelectionAdvice } from './normalize'
import { describeApiError } from '../utils/errors'
import type { SelectionAdviceRequest, SelectionAdviceResponse } from './types'

function jsonResponse(body: unknown, status: number) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

const REQUEST: SelectionAdviceRequest = {
  task: 'coding',
  tier: 'balanced',
  modelIds: ['anthropic/claude-sonnet-5.5'],
  platformFacts: [{ name: 'DeepSeek', pros: ['官方直连'], cons: ['无窗口'], billing: '按量计费' }],
  modelFacts: [
    {
      name: 'Claude Sonnet 5.5',
      vendor: 'Anthropic',
      priceText: '输入 $2/M、输出 $10/M（USD）',
      speedText: '约 153 tok/s',
      qualityText: '质量分 52/100',
      sourceText: 'openrouter-models（2026-12-21）',
    },
  ],
}

function makeSuccess(overrides: Partial<SelectionAdviceResponse> = {}): SelectionAdviceResponse {
  return {
    enabled: true,
    reason: null,
    provider: 'deepseek',
    model: 'deepseek-chat',
    generatedAt: 1797800000,
    cached: false,
    sections: {
      summary: '优先试用 Claude Sonnet 5.5。',
      reasons: ['价格与速度均衡。'],
      caveats: ['公开数据快照，以实际账单为准。'],
    },
    ...overrides,
  }
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('normalizeSelectionAdvice', () => {
  it('normalizes the disabled contract', () => {
    const response = normalizeSelectionAdvice({ enabled: false, reason: 'not_configured' })
    expect(response.enabled).toBe(false)
    expect(response.reason).toBe('not_configured')
    expect(response.sections).toEqual({ summary: '', reasons: [], caveats: [] })
    expect(response.cached).toBe(false)
  })

  it('normalizes success and clamps model output', () => {
    const response = normalizeSelectionAdvice({
      enabled: true,
      provider: 'glm',
      model: 'glm-plan-model',
      generatedAt: 1797800000,
      cached: true,
      sections: {
        summary: '总'.repeat(1200),
        reasons: [''.trim(), ...Array.from({ length: 7 }, (_, index) => `理由 ${index}`)],
        caveats: ['注意', '', ...Array.from({ length: 6 }, (_, index) => `补充 ${index}`)],
      },
    })
    expect(response.enabled).toBe(true)
    expect(response.provider).toBe('glm')
    expect(response.cached).toBe(true)
    expect(response.sections.summary).toHaveLength(1000)
    expect(response.sections.reasons).toHaveLength(5)
    expect(response.sections.caveats).toHaveLength(5)
    expect(response.sections.caveats[0]).toBe('注意')
  })

  it('unwraps data envelopes and tolerates garbage', () => {
    expect(
      normalizeSelectionAdvice({
        data: { enabled: true, sections: { summary: '包起来的结果', reasons: ['理由'] } },
      }).sections.summary,
    ).toBe('包起来的结果')
    const garbage = normalizeSelectionAdvice('not-json')
    expect(garbage.enabled).toBe(false)
    expect(garbage.sections.reasons).toEqual([])
  })
})

describe('api.getSelectionAdvice', () => {
  it('POSTs the structured request and normalizes the response', async () => {
    const fetchMock = vi.fn(async () => jsonResponse(makeSuccess({ cached: true }), 200))
    vi.stubGlobal('fetch', fetchMock)

    const result = await api.getSelectionAdvice(REQUEST)

    expect(result.cached).toBe(true)
    expect(result.sections.summary).toBe('优先试用 Claude Sonnet 5.5。')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/v1/selection/advice')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('include')
    expect(JSON.parse(String(init.body))).toEqual(REQUEST)
  })

  it('passes refresh=1 to bypass the backend cache', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      jsonResponse(makeSuccess(), 200),
    )
    vi.stubGlobal('fetch', fetchMock)

    await api.getSelectionAdvice(REQUEST, { refresh: true })

    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/v1/selection/advice?refresh=1')
  })

  it('surfaces 413/400 request validation codes with readable messages', async () => {
    const cases = [
      ['request_too_large', 413, '请求体超过 32 KiB 上限'],
      ['invalid_request', 400, 'platformFacts 超过 30 条'],
      ['invalid_json', 400, 'JSON 格式或类型错误'],
    ] as const
    for (const [code, status, message] of cases) {
      vi.stubGlobal(
        'fetch',
        vi.fn(async () => jsonResponse({ error: { code, message } }, status)),
      )
      const error = await api.getSelectionAdvice(REQUEST).catch((cause: unknown) => cause)
      expect(error).toMatchObject({ status, code, message })
      expect(describeApiError(error)).toBe(message)
      vi.unstubAllGlobals()
    }
    // Even without a backend message, the client maps the codes to readable copy.
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => jsonResponse({ error: { code: 'request_too_large' } }, 413)),
    )
    const error = await api.getSelectionAdvice(REQUEST).catch((cause: unknown) => cause)
    expect(describeApiError(error)).toBe('请求内容过大，请缩小范围后重试')
  })

  it('normalizes a 502 llm_* failure through the standard error shape', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse(
          { error: { code: 'llm_unavailable', message: 'AI 建议服务暂时不可用，请稍后重试' } },
          502,
        ),
      ),
    )

    const error = await api.getSelectionAdvice(REQUEST).catch((cause: unknown) => cause)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 502,
      code: 'llm_unavailable',
      message: 'AI 建议服务暂时不可用，请稍后重试',
    })
  })
})

describe('mockSelectionAdvice', () => {
  const original = mockGetLLMSettings()

  afterEach(() => {
    mockSaveLLMSettings({
      enabled: original.enabled,
      provider: original.provider,
      baseUrl: original.baseUrl,
      model: original.model,
      apiKey: 'sk-mock-restore',
      cacheTtlMinutes: original.cacheTtlMinutes,
    })
  })

  it('returns enabled:false when the demo LLM is disabled', () => {
    mockSaveLLMSettings({
      enabled: false,
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
      model: 'deepseek-chat',
      apiKey: 'sk-mock-demo',
    })
    const response = mockSelectionAdvice(REQUEST)
    expect(response.enabled).toBe(false)
    expect(response.reason).toBe('not_configured')
    expect(response.sections.summary).toBe('')
  })

  it('echoes the submitted facts in demo mode', () => {
    mockSaveLLMSettings({
      enabled: true,
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
      model: 'deepseek-chat',
      apiKey: 'sk-mock-demo',
    })
    const response = mockSelectionAdvice(REQUEST)
    expect(response.enabled).toBe(true)
    expect(response.provider).toBe('deepseek')
    expect(response.sections.summary).toContain('Claude Sonnet 5.5')
    expect(response.sections.summary).toContain('DeepSeek')
    expect(response.sections.reasons.length).toBeGreaterThan(0)
    expect(response.sections.caveats.length).toBeGreaterThan(0)
  })

  it('reproduces the invalid model failure in demo mode', () => {
    mockSaveLLMSettings({
      enabled: true,
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
      model: 'deepseek-flash',
      apiKey: 'sk-mock-demo',
    })
    expect(() => mockSelectionAdvice(REQUEST)).toThrowError(ApiError)
    try {
      mockSelectionAdvice(REQUEST)
    } catch (error) {
      expect(error).toMatchObject({ code: 'llm_invalid_model', status: 502 })
    }
  })
})
