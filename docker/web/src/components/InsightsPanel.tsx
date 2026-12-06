import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type {
  InsightPriority,
  InsightsResponse,
  InsightTone,
} from '../api/types'
import { navigateToLLMSettings } from '../hooks/useHashRoute'
import { Icon } from './Icons'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatDateTime } from '../utils/time'

export type InsightsPanelState =
  | { kind: 'loading' }
  | { kind: 'not_configured' }
  | { kind: 'error'; message: string; code?: string | null }
  | { kind: 'success'; data: InsightsResponse }

export interface InsightsPanelProps {
  /** Current continuous trend window (30–43200 minutes). */
  windowMinutes: number
  /** Set to "all" in the cross-account comparison view. */
  scope?: 'all'
  accountId?: string
}

export interface InsightsPanelViewProps {
  state: InsightsPanelState
  onRefresh: () => void
  onRetry: () => void
}

const TONE_LABELS: Record<InsightTone, string> = {
  good: '正向',
  info: '信息',
  warning: '注意',
  critical: '严重',
}

const PRIORITY_LABELS: Record<InsightPriority, string> = {
  high: '高',
  medium: '中',
  low: '低',
}

/** Maps a backend llm_* code to a short, specific panel heading. */
const ERROR_TITLES: Record<string, string> = {
  llm_invalid_model: '模型配置有误',
  llm_unauthorized: '模型认证失败',
  llm_rate_limited: '模型触发限流',
  llm_unreachable: '无法连接模型服务',
  llm_timeout: '模型响应超时',
  llm_invalid_response: '模型返回内容异常',
  llm_unavailable: 'AI 分析暂时不可用',
}

function insightErrorTitle(code?: string | null): string {
  return (code && ERROR_TITLES[code]) || 'AI 分析暂时不可用'
}

function PanelHeader({
  palette,
  tone,
  chips,
  action,
}: {
  palette: ReturnType<typeof useTheme>['palette']
  tone: 'accent' | 'muted'
  chips?: ReactNode
  action?: ReactNode
}) {
  return (
    <header className="flex flex-wrap items-start justify-between gap-2">
      <div className="flex min-w-0 items-start gap-2.5">
        <span
          className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-xl"
          style={{
            background: tone === 'accent' ? palette.accentSoft : palette.tile,
            color: tone === 'accent' ? palette.accent : palette.sub,
          }}
          aria-hidden="true"
        >
          <Icon name="trends" size={16} />
        </span>
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-1.5">
            <h2 className="type-h3" style={{ color: palette.ink }}>
              AI 分析
            </h2>
            <span
              className="rounded-full border border-line px-2 py-0.5 text-xs font-medium"
              style={{ background: palette.tile, color: palette.sub }}
            >
              只读建议
            </span>
            {chips}
          </div>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            基于当前筛选窗口的聚合数据生成，不会修改任何配置或切换账号。
          </p>
        </div>
      </div>
      {action ? <div className="flex shrink-0 items-center gap-2">{action}</div> : null}
    </header>
  )
}

function Skeleton() {
  return (
    <div className="space-y-2.5" aria-busy="true" aria-label="AI 分析加载中">
      <div className="h-4 w-4/5 animate-pulse rounded-md bg-tile" />
      <div className="h-4 w-3/5 animate-pulse rounded-md bg-tile" />
      <div className="grid gap-2 pt-1 md:grid-cols-2">
        <div className="h-24 animate-pulse rounded-xl bg-tile" />
        <div className="h-24 animate-pulse rounded-xl bg-tile" />
      </div>
    </div>
  )
}

export function InsightsPanelView({ state, onRefresh, onRetry }: InsightsPanelViewProps) {
  const { palette } = useTheme()

  const toneMeta: Record<InsightTone, { color: string; soft: string }> = {
    good: { color: 'var(--mt-ok)', soft: 'var(--mt-ok-soft)' },
    info: { color: palette.accent, soft: palette.accentSoft },
    warning: { color: 'var(--mt-warn)', soft: 'var(--mt-warn-soft)' },
    critical: { color: 'var(--mt-crit)', soft: 'var(--mt-crit-soft)' },
  }
  const priorityMeta: Record<InsightPriority, { color: string; soft: string }> = {
    high: { color: 'var(--mt-crit)', soft: 'var(--mt-crit-soft)' },
    medium: { color: 'var(--mt-warn)', soft: 'var(--mt-warn-soft)' },
    low: { color: palette.accent, soft: palette.accentSoft },
  }

  let body: ReactNode
  if (state.kind === 'loading') {
    body = <Skeleton />
  } else if (state.kind === 'not_configured') {
    body = (
      <div
        className="space-y-2 rounded-xl border border-dashed border-line p-3"
        style={{ background: palette.tile }}
      >
        <p className="text-sm font-semibold" style={{ color: palette.ink }}>
          AI 分析尚未启用
        </p>
        <p className="whitespace-pre-wrap break-words text-xs leading-relaxed" style={{ color: palette.sub }}>
          在「系统设置 → AI 分析」中配置供应商、模型与 API Key，保存后立即生效，无需重启容器。
        </p>
        <button
          type="button"
          onClick={() => navigateToLLMSettings()}
          className="inline-flex h-8 items-center gap-1.5 rounded-xl px-3 text-xs font-semibold"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          <Icon name="settings" size={14} />
          <span>去设置</span>
        </button>
        <p className="break-words text-xs" style={{ color: palette.sub }}>
          支持 openai、deepseek、glm、moonshot、qwen、anthropic、gemini、ollama、custom。
          API Key 只加密保存在服务器端，不会返回浏览器或写入日志。
        </p>
      </div>
    )
  } else if (state.kind === 'error') {
    body = (
      <div
        className="flex flex-col items-start gap-2 rounded-xl border border-line p-3"
        style={{ background: palette.tile }}
      >
        <p className="text-sm font-semibold" style={{ color: palette.ink }}>
          {insightErrorTitle(state.code)}
        </p>
        <p className="whitespace-pre-wrap break-words text-xs" style={{ color: 'var(--mt-crit)' }}>
          {state.message}
        </p>
        <button
          type="button"
          onClick={onRetry}
          className="rounded-xl px-3 py-1.5 text-xs font-semibold"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          重试
        </button>
      </div>
    )
  } else {
    const data = state.data
    body = (
      <div className="space-y-3">
        <p
          className="whitespace-pre-wrap break-words text-sm font-medium leading-relaxed"
          style={{ color: palette.ink }}
        >
          {data.summary}
        </p>

        <div className="grid gap-3 lg:grid-cols-2">
          {data.highlights.length > 0 ? (
            <section className="space-y-2" aria-label="关键要点">
              <h3 className="text-xs font-semibold" style={{ color: palette.sub }}>
                关键要点
              </h3>
              <ul className="space-y-2">
                {data.highlights.map((item, index) => {
                  const meta = toneMeta[item.tone]
                  return (
                    <li
                      key={`${item.title}-${index}`}
                      className="rounded-xl border border-line p-2.5"
                      style={{ background: palette.tile, borderLeft: `3px solid ${meta.color}` }}
                    >
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span
                          className="rounded-full px-1.5 py-0.5 text-xs font-semibold"
                          style={{ background: meta.soft, color: meta.color }}
                        >
                          {TONE_LABELS[item.tone]}
                        </span>
                        <span className="break-words text-xs font-semibold" style={{ color: palette.ink }}>
                          {item.title}
                        </span>
                        {item.account ? (
                          <span
                            className="rounded-full border border-line px-1.5 py-0.5 text-xs"
                            style={{ color: palette.sub }}
                          >
                            {item.account}
                          </span>
                        ) : null}
                      </div>
                      {item.detail ? (
                        <p
                          className="mt-1 whitespace-pre-wrap break-words text-xs leading-relaxed"
                          style={{ color: palette.sub }}
                        >
                          {item.detail}
                        </p>
                      ) : null}
                    </li>
                  )
                })}
              </ul>
            </section>
          ) : null}

          {data.suggestions.length > 0 ? (
            <section className="space-y-2" aria-label="可执行建议">
              <h3 className="text-xs font-semibold" style={{ color: palette.sub }}>
                可执行建议
              </h3>
              <ol className="space-y-2">
                {data.suggestions.map((item, index) => {
                  const meta = priorityMeta[item.priority]
                  return (
                    <li
                      key={`${item.text}-${index}`}
                      className="rounded-xl border border-line p-2.5"
                      style={{ background: palette.tile }}
                    >
                      <div className="flex items-start gap-2">
                        <span
                          className="mt-0.5 shrink-0 rounded-full px-1.5 py-0.5 text-xs font-semibold"
                          style={{ background: meta.soft, color: meta.color }}
                        >
                          {PRIORITY_LABELS[item.priority]}优先
                        </span>
                        <div className="min-w-0">
                          <p
                            className="whitespace-pre-wrap break-words text-xs font-medium leading-relaxed"
                            style={{ color: palette.ink }}
                          >
                            {item.text}
                          </p>
                          {item.reason ? (
                            <p
                              className="mt-1 whitespace-pre-wrap break-words text-xs leading-relaxed"
                              style={{ color: palette.sub }}
                            >
                              依据：{item.reason}
                            </p>
                          ) : null}
                        </div>
                      </div>
                    </li>
                  )
                })}
              </ol>
            </section>
          ) : null}
        </div>

        {data.caveats.length > 0 ? (
          <section className="space-y-1" aria-label="数据局限">
            <h3 className="text-xs font-semibold" style={{ color: palette.sub }}>
              数据局限
            </h3>
            <ul className="space-y-0.5">
              {data.caveats.map((caveat, index) => (
                <li
                  key={`${caveat}-${index}`}
                  className="whitespace-pre-wrap break-words text-xs leading-relaxed"
                  style={{ color: palette.muted }}
                >
                  · {caveat}
                </li>
              ))}
            </ul>
          </section>
        ) : null}

        <footer
          className="flex flex-wrap items-center gap-x-2 gap-y-1 border-t border-line pt-2 text-xs"
          style={{ color: palette.sub }}
        >
          <span className="font-mono">
            {data.provider || 'AI'}
            {data.model ? ` · ${data.model}` : ''}
          </span>
          {data.generatedAt ? <span>生成于 {formatDateTime(data.generatedAt)}</span> : null}
          {data.cached ? <span>缓存结果</span> : null}
          <span style={{ color: palette.muted }}>AI 生成，仅供参考</span>
        </footer>
      </div>
    )
  }

  return (
    <section
      className="surface-card space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
      aria-label="AI 分析"
      data-testid="insights-panel"
    >
      <PanelHeader
        palette={palette}
        tone={state.kind === 'success' ? 'accent' : 'muted'}
        chips={
          state.kind === 'success' && state.data.cached ? (
            <span
              className="rounded-full border border-line px-2 py-0.5 text-xs"
              style={{ color: palette.sub }}
            >
              缓存
            </span>
          ) : null
        }
        action={
          state.kind === 'success' ? (
            <button
              type="button"
              onClick={onRefresh}
              className="inline-flex h-8 items-center gap-1.5 rounded-xl border border-line px-2.5 text-xs font-medium"
              style={{ background: palette.tile, color: palette.ink }}
            >
              <Icon name="refresh" size={14} />
              <span>刷新</span>
            </button>
          ) : null
        }
      />
      {body}
    </section>
  )
}

/**
 * Fetches the AI analysis for the current trend filter. Query changes abort the
 * in-flight request and reload; refresh bypasses the server-side 10-minute
 * cache. Nothing rendered here is ever interpreted as HTML.
 */
export function InsightsPanel({ windowMinutes, scope, accountId }: InsightsPanelProps) {
  const [state, setState] = useState<InsightsPanelState>({ kind: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const refreshRef = useRef(false)

  useEffect(() => {
    const controller = new AbortController()
    setState({ kind: 'loading' })
    api
      .getInsights(
        {
          windowMinutes,
          scope,
          accountId,
          refresh: refreshRef.current,
        },
        controller.signal,
      )
      .then((data) => {
        if (controller.signal.aborted) return
        if (!data.enabled) {
          setState({ kind: 'not_configured' })
          return
        }
        setState({ kind: 'success', data })
      })
      .catch((cause) => {
        if (controller.signal.aborted) return
        setState({
          kind: 'error',
          message: describeApiError(cause),
          code: cause instanceof ApiError ? cause.code : null,
        })
      })
      .finally(() => {
        refreshRef.current = false
      })

    return () => controller.abort()
  }, [windowMinutes, scope, accountId, reloadKey])

  const refresh = useCallback(() => {
    refreshRef.current = true
    setReloadKey((key) => key + 1)
  }, [])
  const retry = useCallback(() => {
    refreshRef.current = false
    setReloadKey((key) => key + 1)
  }, [])

  return <InsightsPanelView state={state} onRefresh={refresh} onRetry={retry} />
}
