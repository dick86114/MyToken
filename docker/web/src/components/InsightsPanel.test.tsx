// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { InsightsResponse } from '../api/types'
import { ThemeProvider } from '../theme/ThemeProvider'
import { InsightsPanel } from './InsightsPanel'

function makeInsights(overrides: Partial<InsightsResponse> = {}): InsightsResponse {
  return {
    enabled: true,
    reason: null,
    provider: 'deepseek',
    model: 'deepseek-chat',
    generatedAt: new Date(2026, 11, 6, 10, 30, 0).getTime() / 1000,
    dataWindow: {
      range: '24h',
      windowMinutes: 1440,
      from: 1765008000,
      to: 1765094400,
      bucketSec: 300,
      historyDays: 3.5,
    },
    summary: 'GLM 主号配额已用 88%，按当前速度约 3 小时后触顶。',
    highlights: [
      {
        tone: 'warning',
        title: 'GLM 主号接近上限',
        detail: '当前 88%，窗口峰值 92%。',
        account: 'GLM 主号',
      },
      { tone: 'good', title: '同步稳定', detail: '可用率 97.6%。', account: null },
    ],
    suggestions: [
      { priority: 'high', text: '暂停非必要批处理。', reason: '按当前消耗 3 小时后触顶。' },
      { priority: 'low', text: '检查无采样账户。', reason: '最近同步超过 6 小时。' },
    ],
    caveats: ['日均消耗为窗口线性折算。'],
    cached: false,
    cacheTtlMinutes: 10,
    stats: null,
    ...overrides,
  }
}

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.location.hash = ''
  window.sessionStorage.clear()
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

async function mount(props: {
  windowMinutes?: number
  scope?: 'all'
  accountId?: string
}) {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <InsightsPanel windowMinutes={props.windowMinutes ?? 1440} scope={props.scope} accountId={props.accountId} />
      </ThemeProvider>,
    )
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

describe('InsightsPanel', () => {
  it('shows a loading skeleton while the request is pending', async () => {
    vi.spyOn(api, 'getInsights').mockImplementation(
      () => new Promise<InsightsResponse>(() => {}),
    )
    await mount({ windowMinutes: 1440 })
    expect(container.textContent).toContain('AI 分析')
    expect(container.querySelector('[aria-busy="true"]')).not.toBeNull()
  })

  it('links to the settings page when the backend reports not_configured', async () => {
    vi.spyOn(api, 'getInsights').mockResolvedValue({
      ...makeInsights(),
      enabled: false,
      reason: 'not_configured',
      summary: '',
    })
    await mount({ windowMinutes: 1440 })
    expect(container.textContent).toContain('AI 分析尚未启用')
    expect(container.textContent).toContain('系统设置 → AI 分析')
    expect(container.textContent).toContain('API Key 只加密保存在服务器端')

    await act(async () => {
      findButton('去设置').click()
    })
    expect(window.location.hash).toBe('#/settings?section=llm')
  })

  it('renders a readable error and retries successfully', async () => {
    const spy = vi
      .spyOn(api, 'getInsights')
      .mockRejectedValueOnce(
        new ApiError(502, 'AI 分析服务暂时不可用，请稍后重试', { code: 'llm_unavailable' }),
      )
      .mockResolvedValueOnce(makeInsights())

    await mount({ windowMinutes: 1440 })
    expect(container.textContent).toContain('AI 分析暂时不可用')
    expect(container.textContent).toContain('AI 分析服务暂时不可用，请稍后重试')

    await act(async () => {
      findButton('重试').click()
      await Promise.resolve()
    })
    expect(container.textContent).toContain('GLM 主号配额已用 88%')
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][0]).toMatchObject({ windowMinutes: 1440, refresh: false })
  })

  it('shows the specific reason and a retry for an invalid model', async () => {
    const message =
      '模型不存在或不可用：deepseek-flash；请在「系统设置 → AI 分析」中获取可用模型'
    vi.spyOn(api, 'getInsights').mockRejectedValue(
      new ApiError(502, message, { code: 'llm_invalid_model' }),
    )

    await mount({ windowMinutes: 1440 })

    const text = container.textContent ?? ''
    expect(text).toContain('模型配置有误')
    expect(text).toContain('模型不存在或不可用：deepseek-flash')
    expect(text).toContain('获取可用模型')
    expect(text).not.toContain('可用模型：deepseek-chat')
    expect(text).not.toContain('AI 分析服务暂时不可用，请稍后重试')
    expect(findButton('重试')).toBeTruthy()
  })

  it('maps unreachable, timeout, rate limit and auth failures to distinct headings', async () => {
    const cases = [
      ['llm_unreachable', '无法连接 Base URL（地址或网络问题）', '无法连接模型服务'],
      [
        'llm_timeout',
        '模型响应超时（超过 120 秒），请稍后重试或换用更快的模型',
        '模型响应超时',
      ],
      ['llm_rate_limited', '触发限流，请稍后重试', '模型触发限流'],
      ['llm_unauthorized', 'API Key 无效或无权限', '模型认证失败'],
    ] as const
    for (const [code, message, title] of cases) {
      vi.spyOn(api, 'getInsights').mockRejectedValueOnce(new ApiError(502, message, { code }))
      await mount({ windowMinutes: 1440 })
      expect(container.textContent).toContain(title)
      expect(container.textContent).toContain(message)
      expect(findButton('重试')).toBeTruthy()
      act(() => root.unmount())
      root = createRoot(container)
    }
  })

  it('renders the full analysis contract with tones, priorities and caveats', async () => {
    vi.spyOn(api, 'getInsights').mockResolvedValue(makeInsights())
    await mount({ windowMinutes: 1440 })

    const text = container.textContent ?? ''
    expect(text).toContain('GLM 主号配额已用 88%')
    expect(text).toContain('关键要点')
    expect(text).toContain('注意')
    expect(text).toContain('GLM 主号接近上限')
    expect(text).toContain('可执行建议')
    expect(text).toContain('高优先')
    expect(text).toContain('依据：按当前消耗 3 小时后触顶。')
    expect(text).toContain('数据局限')
    expect(text).toContain('deepseek · deepseek-chat')
    expect(text).toContain('AI 生成，仅供参考')
    expect(text).not.toContain('缓存结果')
  })

  it('shows the cached marker and refreshes with refresh=1', async () => {
    const spy = vi
      .spyOn(api, 'getInsights')
      .mockResolvedValueOnce(makeInsights())
      .mockResolvedValueOnce(makeInsights({ cached: true, summary: '刷新后的分析。' }))

    await mount({ windowMinutes: 1440 })
    await act(async () => {
      findButton('刷新').click()
      await Promise.resolve()
    })

    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][0]).toMatchObject({ windowMinutes: 1440, refresh: true })
    expect(container.textContent).toContain('刷新后的分析。')
    expect(container.textContent).toContain('缓存 ·')
    expect(container.textContent).toContain('生成')
  })

  it('reloads when the window, scope or account filter changes', async () => {
    const spy = vi.spyOn(api, 'getInsights').mockResolvedValue(makeInsights())
    await mount({ windowMinutes: 1440 })
    expect(spy.mock.calls[0][0]).toMatchObject({ windowMinutes: 1440, refresh: false })

    await act(async () => {
      root.render(
        <ThemeProvider>
          <InsightsPanel windowMinutes={360} scope="all" />
        </ThemeProvider>,
      )
      await Promise.resolve()
    })
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][0]).toMatchObject({ windowMinutes: 360, scope: 'all' })

    await act(async () => {
      root.render(
        <ThemeProvider>
          <InsightsPanel windowMinutes={360} accountId="cred-glm" />
        </ThemeProvider>,
      )
      await Promise.resolve()
    })
    expect(spy).toHaveBeenCalledTimes(3)
    expect(spy.mock.calls[2][0]).toMatchObject({ windowMinutes: 360, accountId: 'cred-glm' })
  })

  it('renders generation stats in the footer', async () => {
    const generatedAt = Math.floor(Date.now() / 1000) - 120
    vi.spyOn(api, 'getInsights').mockResolvedValue(
      makeInsights({
        generatedAt,
        stats: {
          durationMs: 2450,
          inputTokens: 900,
          outputTokens: 300,
          totalTokens: 1200,
          provider: 'deepseek',
          model: 'deepseek-chat',
          cached: false,
          generatedAt,
        },
      }),
    )
    await mount({ windowMinutes: 1440 })

    const text = container.textContent ?? ''
    expect(text).toContain('耗时 2.5 s')
    expect(text).toContain('tokens 1200（输入 900 / 输出 300）')
    expect(text).toContain('deepseek · deepseek-chat')
  })

  it('restores the last result from sessionStorage on remount without refetching within TTL', async () => {
    const spy = vi.spyOn(api, 'getInsights').mockResolvedValue(
      makeInsights({ generatedAt: Math.floor(Date.now() / 1000) - 60 }),
    )
    await mount({ windowMinutes: 1440 })
    expect(spy).toHaveBeenCalledTimes(1)
    expect(container.textContent).toContain('GLM 主号配额已用 88%')

    act(() => root.unmount())
    root = createRoot(container)
    await mount({ windowMinutes: 1440 })

    expect(spy).toHaveBeenCalledTimes(1)
    expect(container.textContent).toContain('GLM 主号配额已用 88%')
    expect(container.textContent).toContain('缓存 · 1 分钟前生成')
  })

  it('revalidates a stale sessionStorage result in the background', async () => {
    const spy = vi.spyOn(api, 'getInsights').mockResolvedValue(
      makeInsights({ generatedAt: Math.floor(Date.now() / 1000) - 3600 }),
    )
    await mount({ windowMinutes: 1440 })
    expect(spy).toHaveBeenCalledTimes(1)

    act(() => root.unmount())
    root = createRoot(container)
    await mount({ windowMinutes: 1440 })

    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][0]).toMatchObject({ windowMinutes: 1440, refresh: false })
  })

  it('does not revalidate in manual mode until the user refreshes', async () => {
    const spy = vi.spyOn(api, 'getInsights').mockResolvedValue(
      makeInsights({
        generatedAt: Math.floor(Date.now() / 1000) - 48 * 3600,
        cacheTtlMinutes: 0,
      }),
    )
    await mount({ windowMinutes: 1440 })
    expect(spy).toHaveBeenCalledTimes(1)

    act(() => root.unmount())
    root = createRoot(container)
    await mount({ windowMinutes: 1440 })
    expect(spy).toHaveBeenCalledTimes(1)

    await act(async () => {
      findButton('刷新').click()
      await Promise.resolve()
    })
    expect(spy).toHaveBeenCalledTimes(2)
    expect(spy.mock.calls[1][0]).toMatchObject({ windowMinutes: 1440, refresh: true })
  })

  it('renders model text as plain text, preserving newlines without HTML injection', async () => {
    const summary = '第一行\n第二行 <script>window.__leak = true</script>'
    vi.spyOn(api, 'getInsights').mockResolvedValue(makeInsights({ summary }))
    await mount({ windowMinutes: 1440 })

    expect(container.querySelector('script')).toBeNull()
    expect(container.textContent).toContain('第一行')
    expect(container.textContent).toContain('<script>window.__leak = true</script>')
    expect((globalThis as { __leak?: boolean }).__leak).toBeUndefined()
  })
})
