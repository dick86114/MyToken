import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { SelectionAdviceResponse } from '../api/types'
import { Icon } from '../components/Icons'
import { ProviderBadge } from '../components/ProviderBadge'
import { Segmented } from '../components/Segmented'
import guideJson from '../data/selection-guide.json'
import { useSummary } from '../data/SummaryProvider'
import { navigateToLLMSettings } from '../hooks/useHashRoute'
import { buildSelectionAdviceRequest } from '../selection/advice'
import {
  NEUTRAL_SCORE,
  PLATFORM_AVAILABILITY_CAVEAT,
  connectedProviderIdsFromAccounts,
  recommendModels,
  recommendPlatforms,
  type PlatformAdvice,
  type Recommendation,
} from '../selection/recommend'
import type {
  PlatformCategory,
  SelectionGuide,
  SelectionSource,
  SelectionTierId,
} from '../selection/types'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatDateTime } from '../utils/time'

export const GUIDE = guideJson as unknown as SelectionGuide

const CATEGORY_LABELS: Record<PlatformCategory, string> = {
  relay: '中转 / 聚合',
  official: '官方直连',
  plan: '订阅套餐',
}

const TASK_OPTIONS = GUIDE.taskProfiles.map((profile) => ({
  value: profile.id,
  label: profile.label,
}))

const TIER_OPTIONS: ReadonlyArray<{ value: SelectionTierId; label: string }> = (
  ['economy', 'balanced', 'quality'] as const
).map((id) => ({ value: id, label: GUIDE.tiers[id]?.label ?? id }))

/** Maps backend llm_* codes to short panel headings, matching InsightsPanel. */
const ADVICE_ERROR_TITLES: Record<string, string> = {
  request_too_large: '请求内容过大',
  invalid_request: '请求参数无效',
  invalid_json: '请求格式无效',
  llm_invalid_model: '模型配置有误',
  llm_unauthorized: '模型认证失败',
  llm_rate_limited: '模型触发限流',
  llm_unreachable: '无法连接模型服务',
  llm_timeout: '模型响应超时',
  llm_invalid_response: '模型返回内容异常',
  llm_unavailable: 'AI 建议暂时不可用',
}

function adviceErrorTitle(code?: string | null): string {
  return (code && ADVICE_ERROR_TITLES[code]) || 'AI 建议暂时不可用'
}

export type AdviceState =
  | { kind: 'loading' }
  | { kind: 'not_configured' }
  | { kind: 'error'; message: string; code?: string | null }
  | { kind: 'success'; data: SelectionAdviceResponse }

function currencySymbol(currency: string): string {
  if (currency.toUpperCase() === 'USD') return '$'
  if (currency.toUpperCase() === 'CNY') return '¥'
  return `${currency} `
}

function formatPrice(value: number): string {
  if (!Number.isFinite(value)) return '—'
  return value
    .toFixed(4)
    .replace(/\.0+$/, '')
    .replace(/(\.\d*?)0+$/, '$1')
}

function SourceLabel({ source }: { source: SelectionSource }) {
  if (!source.url) return <>{source.name}</>
  return (
    <a
      href={source.url}
      target="_blank"
      rel="noreferrer"
      className="underline decoration-dotted underline-offset-2 hover:decoration-solid"
      style={{ color: 'var(--mt-accent)' }}
    >
      {source.name}
    </a>
  )
}

function CategoryBadge({ category }: { category: PlatformCategory }) {
  const { palette } = useTheme()
  return (
    <span
      className="rounded-full px-2 py-0.5 text-xs font-medium"
      style={
        category === 'relay'
          ? { background: 'var(--mt-warn-soft)', color: 'var(--mt-warn)' }
          : category === 'plan'
            ? { background: palette.accentSoft, color: palette.accent }
            : { background: 'var(--mt-ok-soft)', color: 'var(--mt-ok)' }
      }
    >
      {CATEGORY_LABELS[category]}
    </span>
  )
}

function PlatformCard({ platform }: { platform: PlatformAdvice }) {
  const { palette } = useTheme()
  return (
    <article
      className="surface-card flex min-w-0 flex-col gap-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
      data-testid={`platform-card-${platform.id}`}
    >
      <header className="flex items-start gap-2.5">
        <ProviderBadge providerId={platform.providerIds[0] ?? platform.id} size={32} />
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-1.5">
            <h3 className="type-h3" style={{ color: palette.ink }}>
              {platform.name}
            </h3>
            <CategoryBadge category={platform.category} />
            {platform.connected ? (
              <span
                className="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-semibold"
                style={{ background: 'var(--mt-ok-soft)', color: 'var(--mt-ok)' }}
                data-testid={`connected-badge-${platform.id}`}
              >
                <Icon name="check" size={12} />
                <span>你已对接</span>
              </span>
            ) : null}
          </div>
          <p className="mt-0.5 text-xs leading-relaxed" style={{ color: palette.sub }}>
            {platform.tagline}
          </p>
        </div>
      </header>

      <div
        className="rounded-xl border border-line p-2.5 text-xs leading-relaxed"
        style={{ background: palette.tile, color: palette.sub }}
      >
        <span className="font-semibold" style={{ color: palette.ink }}>
          计费：
        </span>
        {platform.billing}
      </div>

      <div className="grid gap-2 sm:grid-cols-2">
        <section aria-label={`${platform.name} 优点`}>
          <h4 className="text-xs font-semibold" style={{ color: 'var(--mt-ok)' }}>
            优点
          </h4>
          <ul className="mt-1 space-y-1">
            {platform.pros.map((item) => (
              <li key={item} className="text-xs leading-relaxed" style={{ color: palette.sub }}>
                + {item}
              </li>
            ))}
          </ul>
        </section>
        <section aria-label={`${platform.name} 缺点`}>
          <h4 className="text-xs font-semibold" style={{ color: 'var(--mt-warn)' }}>
            缺点
          </h4>
          <ul className="mt-1 space-y-1">
            {platform.cons.map((item) => (
              <li key={item} className="text-xs leading-relaxed" style={{ color: palette.sub }}>
                − {item}
              </li>
            ))}
          </ul>
        </section>
      </div>

      <div>
        <h4 className="text-xs font-semibold" style={{ color: palette.ink }}>
          适合场景
        </h4>
        <div className="mt-1 flex flex-wrap gap-1.5">
          {platform.bestFor.map((item) => (
            <span
              key={item}
              className="rounded-full border border-line px-2 py-0.5 text-xs"
              style={{ background: palette.tile, color: palette.sub }}
            >
              {item}
            </span>
          ))}
        </div>
      </div>

      <footer
        className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-line pt-2.5 text-xs"
        style={{ color: palette.sub }}
      >
        <a
          href={platform.website}
          target="_blank"
          rel="noreferrer"
          className="inline-flex items-center gap-1 font-medium underline decoration-dotted underline-offset-2 hover:decoration-solid"
          style={{ color: palette.accent }}
        >
          <Icon name="link" size={13} />
          <span>官网</span>
        </a>
        {platform.pricingUrl ? (
          <a
            href={platform.pricingUrl}
            target="_blank"
            rel="noreferrer"
            className="inline-flex items-center gap-1 font-medium underline decoration-dotted underline-offset-2 hover:decoration-solid"
            style={{ color: palette.accent }}
          >
            <Icon name="link" size={13} />
            <span>价格说明</span>
          </a>
        ) : null}
        <span className="font-mono" style={{ color: palette.muted }}>
          更新于 {platform.updatedAt}
        </span>
      </footer>
    </article>
  )
}

function MetricRow({
  label,
  value,
  source,
}: {
  label: string
  value: ReactNode
  source?: string | null
}) {
  const { palette } = useTheme()
  return (
    <div className="flex flex-wrap items-baseline justify-between gap-x-2 gap-y-0.5 text-xs">
      <span style={{ color: palette.sub }}>{label}</span>
      <span className="text-right" style={{ color: palette.ink }}>
        <span className="font-mono font-semibold tabular-nums">{value}</span>
        {source ? (
          <span className="ml-1 font-mono" style={{ color: palette.muted }}>
            {source}
          </span>
        ) : null}
      </span>
    </div>
  )
}

function RecommendationCard({ item }: { item: Recommendation }) {
  const { palette } = useTheme()
  const symbol = item.price ? currencySymbol(item.price.currency) : '$'
  return (
    <article
      className="flex min-w-0 flex-col gap-2.5 rounded-2xl border border-line p-3.5"
      style={{ background: palette.tile }}
      data-testid={`recommendation-${item.rank}`}
    >
      <header className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-1.5">
            <span
              className="rounded-full px-2 py-0.5 font-mono text-xs font-semibold"
              style={{ background: palette.accentSoft, color: palette.accent }}
            >
              #{item.rank}
            </span>
            <h3 className="truncate text-sm font-semibold" style={{ color: palette.ink }}>
              {item.name}
            </h3>
          </div>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            {item.vendor} · 上下文 {item.contextK}K
          </p>
        </div>
        <div className="shrink-0 text-right">
          <div className="font-mono text-sm font-bold tabular-nums" style={{ color: palette.accent }}>
            {item.score.total}
          </div>
          <div className="text-xs" style={{ color: palette.muted }}>
            综合分
          </div>
        </div>
      </header>

      {item.notes ? (
        <p className="text-xs leading-relaxed" style={{ color: palette.sub }}>
          {item.notes}
        </p>
      ) : null}

      <div
        className="space-y-1 rounded-xl border border-line p-2.5"
        style={{ background: palette.card }}
      >
        <MetricRow
          label="价格（每百万 tokens）"
          value={
            item.price
              ? `${symbol}${formatPrice(item.price.inputPerM)} 输入 / ${symbol}${formatPrice(item.price.outputPerM)} 输出`
              : '价格未知'
          }
          source={item.price ? `${item.price.sourceRef} · ${item.price.asOf}` : null}
        />
        <MetricRow
          label="速度"
          value={item.speed ? `约 ${item.speed.tokensPerSecond} tok/s` : `数据不足（中性分 ${NEUTRAL_SCORE}）`}
          source={item.speed ? `${item.speed.sourceRef} · ${item.speed.asOf}` : null}
        />
        <MetricRow
          label="质量分"
          value={item.quality ? `${item.quality.score}/100` : `数据不足（中性分 ${NEUTRAL_SCORE}）`}
          source={item.quality ? `${item.quality.sourceRef} · ${item.quality.asOf}` : null}
        />
        <div className="flex flex-wrap gap-x-3 gap-y-0.5 border-t border-line pt-1 font-mono text-xs tabular-nums" style={{ color: palette.muted }}>
          <span>价格分 {item.score.price}</span>
          <span>速度分 {item.score.speed}</span>
          <span>质量分 {item.score.quality}</span>
        </div>
      </div>

      <section aria-label={`${item.name} 推荐理由`}>
        <h4 className="text-xs font-semibold" style={{ color: palette.ink }}>
          推荐理由
        </h4>
        <ul className="mt-1 space-y-1">
          {item.reasons.map((reason, index) => (
            <li key={`${item.modelId}-reason-${index}`} className="text-xs leading-relaxed" style={{ color: palette.sub }}>
              · {reason}
            </li>
          ))}
        </ul>
      </section>

      {item.dataGaps.length > 0 ? (
        <p className="text-xs" style={{ color: 'var(--mt-warn)' }}>
          数据不足：{item.dataGaps.join('、')}
        </p>
      ) : null}

      <footer className="mt-auto border-t border-line pt-2 font-mono text-xs" style={{ color: palette.muted }}>
        来源：{item.sourceRefs.join('、')}
      </footer>
    </article>
  )
}

function AdviceSkeleton() {
  return (
    <div className="space-y-2.5" aria-busy="true" aria-label="AI 个性化建议加载中">
      <div className="h-4 w-4/5 animate-pulse rounded-md bg-tile" />
      <div className="h-4 w-3/5 animate-pulse rounded-md bg-tile" />
      <div className="h-24 animate-pulse rounded-xl bg-tile" />
    </div>
  )
}

function AdviceBody({
  state,
  onRetry,
  sourcesText,
}: {
  state: AdviceState
  onRetry: () => void
  sourcesText: string
}) {
  const { palette } = useTheme()

  if (state.kind === 'loading') return <AdviceSkeleton />

  if (state.kind === 'not_configured') {
    return (
      <div
        className="space-y-2 rounded-xl border border-dashed border-line p-3"
        style={{ background: palette.tile }}
        data-testid="advice-not-configured"
      >
        <p className="text-sm font-semibold" style={{ color: palette.ink }}>
          AI 个性化建议尚未启用
        </p>
        <p className="text-xs leading-relaxed" style={{ color: palette.sub }}>
          在「系统设置 → AI 分析」中配置供应商、模型与 API Key，保存后立即生效，无需重启容器。未配置时，上方确定性推荐仍可离线使用。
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
        <p className="text-xs leading-relaxed" style={{ color: palette.sub }}>
          仅会把本页的任务、预算档、候选模型与平台摘要发送给服务器端已配置的 LLM；不会上传账户名称、密钥或用量数据。API Key 只加密保存在服务器端，不会返回浏览器或写入日志。
        </p>
      </div>
    )
  }

  if (state.kind === 'error') {
    return (
      <div
        className="flex flex-col items-start gap-2 rounded-xl border border-line p-3"
        style={{ background: palette.tile }}
        data-testid="advice-error"
      >
        <p className="text-sm font-semibold" style={{ color: palette.ink }}>
          {adviceErrorTitle(state.code)}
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
  }

  const data = state.data
  return (
    <div className="space-y-3" data-testid="advice-success">
      <p className="whitespace-pre-wrap break-words text-sm font-medium leading-relaxed" style={{ color: palette.ink }}>
        {data.sections.summary}
      </p>

      {data.sections.reasons.length > 0 ? (
        <section className="space-y-1.5" aria-label="AI 推荐理由">
          <h3 className="text-xs font-semibold" style={{ color: palette.sub }}>
            推荐理由
          </h3>
          <ol className="space-y-1.5">
            {data.sections.reasons.map((reason, index) => (
              <li
                key={`advice-reason-${index}`}
                className="whitespace-pre-wrap break-words rounded-xl border border-line p-2.5 text-xs leading-relaxed"
                style={{ background: palette.tile, color: palette.ink }}
              >
                {index + 1}. {reason}
              </li>
            ))}
          </ol>
        </section>
      ) : null}

      {data.sections.caveats.length > 0 ? (
        <section className="space-y-1" aria-label="AI 注意事项">
          <h3 className="text-xs font-semibold" style={{ color: palette.sub }}>
            注意事项
          </h3>
          <ul className="space-y-0.5">
            {data.sections.caveats.map((caveat, index) => (
              <li
                key={`advice-caveat-${index}`}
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
        {data.cached ? (
          <span className="rounded-full border border-line px-2 py-0.5" style={{ color: palette.accent }}>
            缓存
          </span>
        ) : null}
        <span style={{ color: palette.muted }}>AI 生成，仅供参考</span>
        <span className="w-full font-mono" style={{ color: palette.muted }} data-testid="advice-sources">
          来源回显：{sourcesText}
        </span>
      </footer>
    </div>
  )
}

export function GuidePage() {
  const { palette } = useTheme()
  const { summary } = useSummary()
  const connectedIds = useMemo(
    () => connectedProviderIdsFromAccounts(summary?.accounts),
    [summary?.accounts],
  )
  const [task, setTask] = useState<string>(GUIDE.taskProfiles[0]?.id ?? 'coding')
  const [tier, setTier] = useState<SelectionTierId>('balanced')
  const [onlyConnected, setOnlyConnected] = useState(false)
  const [adviceReload, setAdviceReload] = useState(0)
  const [advice, setAdvice] = useState<AdviceState>({ kind: 'loading' })
  const adviceRefreshRef = useRef(false)

  const platforms = useMemo(
    () => recommendPlatforms(GUIDE, { connectedProviderIds: connectedIds, task }),
    [connectedIds, task],
  )
  const recommendations = useMemo(
    () =>
      recommendModels(GUIDE, {
        task,
        tier,
        connectedProviderIds: onlyConnected ? connectedIds : [],
      }),
    [task, tier, onlyConnected, connectedIds],
  )
  const taskProfile = GUIDE.taskProfiles.find((profile) => profile.id === task) ?? null
  const connectedPlatformCount = platforms.filter((platform) => platform.connected).length

  const adviceRequest = useMemo(
    () =>
      buildSelectionAdviceRequest(GUIDE, {
        task,
        tier,
        recommendations,
        platforms,
        onlyConnected,
      }),
    [task, tier, recommendations, platforms, onlyConnected],
  )

  useEffect(() => {
    const controller = new AbortController()
    const refresh = adviceRefreshRef.current
    adviceRefreshRef.current = false
    setAdvice({ kind: 'loading' })
    api
      .getSelectionAdvice(adviceRequest, { signal: controller.signal, refresh })
      .then((data) => {
        if (controller.signal.aborted) return
        if (!data.enabled) {
          setAdvice({ kind: 'not_configured' })
          return
        }
        setAdvice({ kind: 'success', data })
      })
      .catch((cause) => {
        if (controller.signal.aborted) return
        if (cause instanceof DOMException && cause.name === 'AbortError') return
        setAdvice({
          kind: 'error',
          message: describeApiError(cause),
          code: cause instanceof ApiError ? cause.code : null,
        })
      })
    return () => controller.abort()
  }, [adviceRequest, adviceReload])

  const sourcesText = useMemo(() => {
    const used = new Set<string>(['editorial'])
    for (const rec of recommendations) {
      for (const ref of rec.sourceRefs) used.add(ref)
    }
    const labels = GUIDE.sources
      .filter((source) => used.has(source.id))
      .map((source) => `${source.id}（${source.accessedAt}）`)
    return `${labels.join('、')} · 数据包更新于 ${GUIDE.updatedAt}`
  }, [recommendations])

  return (
    <div className="h-full overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <header>
          <h1 className="type-title" style={{ color: palette.ink }}>
            选型指南
          </h1>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            平台优缺点档案、按任务与预算档的确定性模型推荐，以及可选的 AI 个性化建议
          </p>
        </header>

        {/* 1. 数据说明条 */}
        <section
          className="surface-card space-y-2 rounded-2xl border border-line p-4"
          style={{ background: palette.card }}
          aria-label="数据说明"
          data-testid="guide-disclaimer"
        >
          <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
            <span
              className="inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-xs font-semibold"
              style={{ background: palette.accentSoft, color: palette.accent }}
            >
              <Icon name="compass" size={13} />
              <span>数据更新于 {GUIDE.updatedAt}</span>
            </span>
            <span className="text-xs" style={{ color: palette.sub }}>
              版本 schema v{GUIDE.schemaVersion} · 数据打包内置、离线可用，不进行在线抓取
            </span>
          </div>
          <p className="text-xs leading-relaxed" style={{ color: palette.sub }}>
            价格为公开数据快照，以平台实际账单为准；不含实时在线数据。推荐结果由确定性规则基于公开快照计算，缺失的速度/质量数据不编造，仅按中性分参与计算。
          </p>
          <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs" style={{ color: palette.muted }}>
            <span className="font-semibold" style={{ color: palette.sub }}>
              来源：
            </span>
            {GUIDE.sources.map((source) => (
              <span key={source.id} className="inline-flex items-center gap-1">
                <SourceLabel source={source} />
                <span className="font-mono">（{source.accessedAt}）</span>
              </span>
            ))}
          </div>
        </section>

        {/* 2. 平台档案 */}
        <section className="space-y-3" aria-label="平台档案" data-testid="guide-platforms">
          <div className="flex flex-wrap items-baseline justify-between gap-2">
            <div>
              <h2 className="type-h3" style={{ color: palette.ink }}>
                平台档案
              </h2>
              <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
                共 {platforms.length} 个平台 · 已对接 {connectedPlatformCount} 个；已对接凭证对应的平台优先展示
              </p>
            </div>
          </div>
          <div className="grid grid-cols-1 gap-3 lg:grid-cols-2">
            {platforms.map((platform) => (
              <PlatformCard key={platform.id} platform={platform} />
            ))}
          </div>
        </section>

        {/* 3. 模型选型 */}
        <section
          className="surface-card space-y-3 rounded-2xl border border-line p-4"
          style={{ background: palette.card }}
          aria-label="模型选型"
          data-testid="guide-models"
        >
          <div>
            <h2 className="type-h3" style={{ color: palette.ink }}>
              模型选型
            </h2>
            <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
              按任务 × 预算档给出 Top 3 可解释推荐；价格为公开快照，速度与质量数据缺失时按中性分处理
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <div className="min-w-0 max-w-full overflow-x-auto">
              <Segmented
                ariaLabel="任务"
                options={TASK_OPTIONS}
                value={task}
                onChange={setTask}
              />
            </div>
            <Segmented
              ariaLabel="预算档"
              options={TIER_OPTIONS}
              value={tier}
              onChange={setTier}
            />
            <button
              type="button"
              role="switch"
              aria-checked={onlyConnected}
              data-testid="only-connected-toggle"
              onClick={() => setOnlyConnected((value) => !value)}
              className="inline-flex h-8 items-center gap-2 rounded-xl border border-line px-2.5 text-xs font-medium"
              style={{
                background: onlyConnected ? palette.accentSoft : palette.tile,
                color: onlyConnected ? palette.accent : palette.sub,
              }}
            >
              <span
                aria-hidden="true"
                className="relative inline-flex h-4 w-7 items-center rounded-full transition-colors"
                style={{ background: onlyConnected ? palette.accent : palette.borderStrong }}
              >
                <span
                  className="absolute h-3 w-3 rounded-full bg-white transition-all"
                  style={{ left: onlyConnected ? 14 : 2 }}
                />
              </span>
              <span>只看我已对接的平台</span>
            </button>
          </div>

          {taskProfile ? (
            <p className="text-xs leading-relaxed" style={{ color: palette.sub }}>
              {taskProfile.label}：{taskProfile.description}
            </p>
          ) : null}

          {onlyConnected ? (
            <div
              className="space-y-1 rounded-xl border border-dashed border-line p-2.5 text-xs leading-relaxed"
              style={{ background: palette.tile, color: palette.sub }}
            >
              {connectedIds.length === 0 ? (
                <p>
                  当前汇总数据中没有已对接凭证，以下仍展示全部公开推荐；在「凭证管理」中添加或连接凭证后，这里会优先参考你已对接的平台。
                </p>
              ) : (
                <p>
                  已对接平台：{platforms.filter((p) => p.connected).map((p) => p.name).join('、')}。{PLATFORM_AVAILABILITY_CAVEAT}
                </p>
              )}
            </div>
          ) : null}

          {recommendations.length === 0 ? (
            <p className="text-xs" style={{ color: palette.sub }} data-testid="recommendation-empty">
              当前任务暂无可用模型数据，请切换任务或稍后更新数据包。
            </p>
          ) : (
            <div className="grid grid-cols-1 gap-3 lg:grid-cols-3">
              {recommendations.map((item) => (
                <RecommendationCard key={item.modelId} item={item} />
              ))}
            </div>
          )}
        </section>

        {/* 4. AI 个性化建议 */}
        <section
          className="surface-card space-y-3 rounded-2xl border border-line p-4"
          style={{ background: palette.card }}
          aria-label="AI 个性化建议"
          data-testid="guide-ai-advice"
        >
          <header className="flex flex-wrap items-start justify-between gap-2">
            <div className="flex min-w-0 items-start gap-2.5">
              <span
                className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-xl"
                style={{
                  background: advice.kind === 'success' ? palette.accentSoft : palette.tile,
                  color: advice.kind === 'success' ? palette.accent : palette.sub,
                }}
                aria-hidden="true"
              >
                <Icon name="trends" size={16} />
              </span>
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-1.5">
                  <h2 className="type-h3" style={{ color: palette.ink }}>
                    AI 个性化建议
                  </h2>
                  <span
                    className="rounded-full border border-line px-2 py-0.5 text-xs font-medium"
                    style={{ background: palette.tile, color: palette.sub }}
                  >
                    只读建议
                  </span>
                  {advice.kind === 'success' && advice.data.cached ? (
                    <span
                      className="rounded-full border border-line px-2 py-0.5 text-xs"
                      style={{ color: palette.sub }}
                    >
                      缓存
                    </span>
                  ) : null}
                </div>
                <p className="mt-0.5 text-xs leading-relaxed" style={{ color: palette.sub }}>
                  使用服务器端已配置的 LLM，基于当前任务、预算档、推荐候选与平台摘要生成解读；不会上传账户名称或密钥。
                </p>
              </div>
            </div>
            {advice.kind === 'success' ? (
              <button
                type="button"
                onClick={() => {
                  adviceRefreshRef.current = true
                  setAdviceReload((value) => value + 1)
                }}
                className="inline-flex h-8 items-center gap-1.5 rounded-xl border border-line px-2.5 text-xs font-medium"
                style={{ background: palette.tile, color: palette.ink }}
              >
                <Icon name="refresh" size={14} />
                <span>重新生成</span>
              </button>
            ) : null}
          </header>

          <AdviceBody state={advice} onRetry={() => setAdviceReload((value) => value + 1)} sourcesText={sourcesText} />
        </section>
      </div>
    </div>
  )
}
