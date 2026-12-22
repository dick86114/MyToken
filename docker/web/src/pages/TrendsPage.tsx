import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { providerLabel } from '../api/providers'
import type {
  TrendAccountSeries,
  TrendCompareRow,
  TrendsResponse,
} from '../api/types'
import { Icon } from '../components/Icons'
import { InsightsPanel } from '../components/InsightsPanel'
import { MultiTrendChart, type MultiTrendSeriesItem } from '../components/MultiTrendChart'
import { ProviderBadge } from '../components/ProviderBadge'
import { Segmented } from '../components/Segmented'
import { StatusDot } from '../components/StatusDot'
import { ThemeControls } from '../components/ThemeControls'
import { TimeRangeScrubber } from '../components/TimeRangeScrubber'
import { TrendChart } from '../components/TrendChart'
import { useSummary } from '../data/SummaryProvider'
import { useViewportProfile } from '../hooks/useViewportProfile'
import type { ResolvedMode, ThemePalette } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatMoney, formatMoneyExact, isKnownCurrency } from '../utils/format'
import { healthColor, isAlerting } from '../utils/health'
import { formatDateTime, formatRelativeTime } from '../utils/time'
import {
  COMPARE_ACCOUNT_ID,
  DEFAULT_WINDOW_MINUTES,
  clampWindowMinutes,
  formatAlertWatermark,
  formatBurnRate,
  formatEtaDays,
  formatUptimePercent,
  formatWindowLabel,
  seriesColorFor,
  trendIsEmpty,
  trendModeFor,
} from '../utils/trends'

function KpiTile({
  label,
  value,
  valueColor,
}: {
  label: string
  value: ReactNode
  valueColor?: string
}) {
  const { palette } = useTheme()
  return (
    <div
      className="surface-card min-w-0 rounded-2xl border border-line p-3"
      style={{ background: palette.card }}
    >
      <div className="truncate text-xs" style={{ color: palette.sub }}>
        {label}
      </div>
      <div
        className="mt-0.5 truncate font-mono text-sm font-bold tabular-nums"
        style={{ color: valueColor ?? palette.ink }}
      >
        {value}
      </div>
    </div>
  )
}

function BalanceSparkCard({
  item,
  palette,
  mode,
  onInspect,
}: {
  item: TrendAccountSeries
  palette: ThemePalette
  mode: ResolvedMode
  onInspect: () => void
}) {
  const valid = item.points.filter((pt) => pt.balance !== null)
  let linePath = ''
  if (valid.length > 1) {
    const vals = valid.map((pt) => pt.balance ?? 0)
    const min = Math.min(...vals)
    const max = Math.max(...vals)
    const spanY = Math.max(1e-6, max - min)
    linePath = valid
      .map((pt, idx) => {
        const x = (idx / (valid.length - 1)) * 96 + 2
        const y = 26 - (((pt.balance ?? 0) - min) / spanY) * 20
        return `${idx === 0 ? 'M' : 'L'}${x.toFixed(1)} ${y.toFixed(1)}`
      })
      .join(' ')
  }

  const balanceAmount = item.latestBalance ?? item.metric?.balanceValue
  const balanceExactLabel = isKnownCurrency(item.currency)
    ? undefined
    : formatMoneyExact(balanceAmount, item.currency)

  return (
    <button
      type="button"
      onClick={onInspect}
      className="flex min-w-0 items-center justify-between gap-3 rounded-xl border border-line px-3 py-2.5 text-left transition-colors hover:border-line-strong"
      style={{ background: palette.tile }}
    >
      <div className="flex min-w-0 items-center gap-2.5">
        <ProviderBadge providerId={item.account.providerId} size={28} />
        <div className="min-w-0">
          <div className="flex items-center gap-1.5">
            <span className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
              {item.account.name}
            </span>
            <StatusDot color={healthColor(item.account.healthStatus, mode)} size={6} />
          </div>
          <div
            className="truncate font-mono text-sm font-bold tabular-nums"
            style={{ color: palette.ink }}
            title={balanceExactLabel}
            aria-label={balanceExactLabel}
          >
            {formatMoney(balanceAmount, item.currency)}
          </div>
        </div>
      </div>

      <div className="flex shrink-0 items-center gap-2">
        {linePath ? (
          <svg width="100" height="30" viewBox="0 0 100 30" aria-hidden="true">
            <path
              d={linePath}
              fill="none"
              stroke={palette.accent}
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
        ) : null}
        <span className="text-xs font-semibold" style={{ color: palette.accent }}>
          详情 →
        </span>
      </div>
    </button>
  )
}

function CompareTable({
  rows,
  peaksById,
  palette,
  mode,
  onSelect,
}: {
  rows: TrendCompareRow[]
  peaksById: Map<string, number>
  palette: ThemePalette
  mode: ResolvedMode
  onSelect: (accountId: string) => void
}) {
  if (rows.length === 0) {
    return (
      <div
        className="surface-card flex h-40 items-center justify-center rounded-2xl border border-line text-xs"
        style={{ background: palette.card, color: palette.sub }}
      >
        暂无凭证对比数据
      </div>
    )
  }

  return (
    <div
      className="surface-card overflow-hidden rounded-2xl border border-line"
      style={{ background: palette.card }}
    >
      <div
        className="grid grid-cols-[minmax(0,1fr)_auto_auto_auto] items-center gap-3 border-b border-line px-3.5 py-2.5 text-xs font-medium"
        style={{ color: palette.sub }}
      >
        <span>在用凭证</span>
        <span className="text-right">当前水位</span>
        <span className="hidden text-right sm:block">窗口峰值</span>
        <span className="text-right">24h 可用率</span>
      </div>
      {rows.map((row) => {
        const watermark =
          row.semantic === 'balance'
            ? formatMoney(row.balance, row.currency)
            : formatAlertWatermark(row.percent)
        const watermarkExactLabel =
          row.semantic === 'balance' && !isKnownCurrency(row.currency)
            ? formatMoneyExact(row.balance, row.currency)
            : undefined
        const peak = peaksById.get(row.accountId)
        return (
          <button
            key={row.accountId}
            type="button"
            onClick={() => onSelect(row.accountId)}
            className="grid w-full grid-cols-[minmax(0,1fr)_auto_auto_auto] items-center gap-3 border-b border-line px-3.5 py-2.5 text-left transition-colors last:border-b-0 hover:bg-tile"
          >
            <div className="flex min-w-0 items-center gap-2.5">
              <ProviderBadge providerId={row.providerId} size={28} />
              <div className="min-w-0">
                <div className="flex items-center gap-1.5">
                  <span className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
                    {row.name}
                  </span>
                  <StatusDot color={healthColor(row.healthStatus, mode)} />
                </div>
                <div className="truncate text-xs" style={{ color: palette.sub }}>
                  {providerLabel(row.providerId)}
                  {row.metricLabel ? ` · ${row.metricLabel}` : ''}
                </div>
              </div>
            </div>
            <span
              className="text-right font-mono text-xs font-semibold tabular-nums"
              style={{ color: healthColor(row.healthStatus, mode) }}
              title={watermarkExactLabel}
              aria-label={watermarkExactLabel}
            >
              {watermark}
            </span>
            <span
              className="hidden text-right font-mono text-xs tabular-nums sm:block"
              style={{ color: palette.sub }}
            >
              {row.semantic === 'balance'
                ? '—'
                : peak !== undefined
                  ? `${Math.round(peak)}%`
                  : '—'}
            </span>
            <span
              className="text-right font-mono text-xs tabular-nums"
              style={{ color: palette.sub }}
            >
              {formatUptimePercent(row.uptime24h)}
            </span>
          </button>
        )
      })}
    </div>
  )
}

function EmptyCard({ message, palette }: { message: string; palette: ThemePalette }) {
  return (
    <div
      className="surface-card flex h-72 items-center justify-center rounded-2xl border border-line text-xs"
      style={{ background: palette.card, color: palette.sub }}
    >
      {message}
    </div>
  )
}

/**
 * Remembers the trend window across route/tab remounts so returning to
 * 「历史趋势」 keeps the filter the user picked. Keeping the same window also
 * keeps the AI analysis cache key stable, so the panel does not regenerate a
 * different analysis just because the page was reopened.
 */
const TRENDS_WINDOW_STORAGE_KEY = 'mytoken.trends.windowMinutes.v1'

export function readStoredWindowMinutes(): number {
  try {
    const raw = window.sessionStorage.getItem(TRENDS_WINDOW_STORAGE_KEY)
    if (!raw) return DEFAULT_WINDOW_MINUTES
    const value = Number.parseInt(raw, 10)
    if (!Number.isFinite(value)) return DEFAULT_WINDOW_MINUTES
    return clampWindowMinutes(value)
  } catch {
    return DEFAULT_WINDOW_MINUTES
  }
}

export function TrendsPage() {
  const { palette, mode } = useTheme()
  const { summary } = useSummary()
  const profile = useViewportProfile()
  const allAccounts = summary?.accounts ?? []

  const [showDisabled, setShowDisabled] = useState(false)
  const [selected, setSelected] = useState(COMPARE_ACCOUNT_ID)
  const [windowMinutes, setWindowMinutes] = useState(readStoredWindowMinutes)
  const [liveWindowMinutes, setLiveWindowMinutes] = useState(readStoredWindowMinutes)
  const [focusedIds, setFocusedIds] = useState<string[]>([])
  const [hoveredId, setHoveredId] = useState<string | null>(null)
  const [metricId, setMetricId] = useState('')
  const [data, setData] = useState<TrendsResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)
  const abortRef = useRef<AbortController | null>(null)

  useEffect(() => {
    try {
      window.sessionStorage.setItem(TRENDS_WINDOW_STORAGE_KEY, String(windowMinutes))
    } catch {
      // Storage can be blocked; the page still works with the in-memory window.
    }
  }, [windowMinutes])

  const disabledCount = useMemo(
    () =>
      allAccounts.filter(
        (account) => account.enabled === false || account.healthStatus === 'disabled',
      ).length,
    [allAccounts],
  )

  const visibleAccounts = useMemo(() => {
    if (showDisabled || disabledCount === allAccounts.length) return allAccounts
    return allAccounts.filter(
      (account) => account.enabled !== false && account.healthStatus !== 'disabled',
    )
  }, [allAccounts, showDisabled, disabledCount])

  useEffect(() => {
    if (selected === COMPARE_ACCOUNT_ID) return
    if (allAccounts.length > 0 && !allAccounts.some((account) => account.id === selected)) {
      setSelected(COMPARE_ACCOUNT_ID)
    }
  }, [allAccounts, selected])

  const compareView = selected === COMPARE_ACCOUNT_ID

  useEffect(() => {
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller
    setLoading(true)
    setError(null)

    api
      .getTrends(
        compareView
          ? {
              scope: 'all',
              windowMinutes,
              compare: true,
            }
          : {
              accountId: selected,
              windowMinutes,
              metricId: metricId || undefined,
              compare: true,
            },
        controller.signal,
      )
      .then((response) => {
        if (controller.signal.aborted) return
        setData(response)
        setLoading(false)
      })
      .catch((cause) => {
        if (controller.signal.aborted) return
        setError(describeApiError(cause))
        setLoading(false)
      })

    return () => controller.abort()
  }, [compareView, selected, windowMinutes, metricId, reloadKey])

  const activeSeriesList = data?.accounts ?? []

  useEffect(() => {
    if (focusedIds.length === 0) return
    const valid = new Set(activeSeriesList.map((item) => item.account.id))
    const pruned = focusedIds.filter((id) => valid.has(id))
    if (pruned.length !== focusedIds.length) {
      setFocusedIds(pruned)
    }
  }, [activeSeriesList, focusedIds])

  const quotaSeriesItems = useMemo<MultiTrendSeriesItem[]>(
    () =>
      activeSeriesList
        .map((series, index) => ({ series, colorIndex: index }))
        .filter((item) => item.series.metric?.semantic !== 'balance'),
    [activeSeriesList],
  )

  const balanceSeriesItems = useMemo<MultiTrendSeriesItem[]>(
    () =>
      activeSeriesList
        .map((series, index) => ({ series, colorIndex: index }))
        .filter((item) => item.series.metric?.semantic === 'balance'),
    [activeSeriesList],
  )

  const heroChartItems = quotaSeriesItems.length > 0 ? quotaSeriesItems : balanceSeriesItems

  const peaksById = useMemo(() => {
    const map = new Map<string, number>()
    for (const item of activeSeriesList) {
      if (item.peakPercent !== null && item.peakPercent !== undefined) {
        map.set(item.account.id, item.peakPercent)
      }
    }
    return map
  }, [activeSeriesList])

  const selectedAccount = allAccounts.find((account) => account.id === selected) ?? null
  const metricOptions = useMemo(
    () =>
      (selectedAccount?.metrics ?? [])
        .filter((metric) => metric.semantic === 'usedQuota' && metric.percent != null)
        .map((metric) => ({ value: metric.id, label: metric.label })),
    [selectedAccount],
  )
  const activeMetricId = metricId || metricOptions[0]?.value || ''

  const rows = useMemo(() => {
    const rawRows = data?.compareRows ?? []
    if (showDisabled) return rawRows
    const visibleIds = new Set(visibleAccounts.map((account) => account.id))
    return rawRows.filter(
      (row) =>
        row.healthStatus !== 'disabled' && (visibleIds.size === 0 || visibleIds.has(row.accountId)),
    )
  }, [data, showDisabled, visibleAccounts])

  const chartMode = trendModeFor(
    data?.metric?.semantic,
    data?.points.some((point) => point.balance !== null) ?? false,
  )

  const handleSelectAccount = (id: string) => {
    setSelected(id)
    setMetricId('')
    setHoveredId(null)
  }

  const handleToggleFocus = (id: string) => {
    setFocusedIds((current) =>
      current.includes(id) ? current.filter((item) => item !== id) : [...current, id],
    )
  }

  const handleExport = async () => {
    if (!selectedAccount) return
    setExporting(true)
    setExportError(null)
    try {
      const { blob, filename } = await api.exportTrendsCsv({
        accountId: selectedAccount.id,
        windowMinutes,
        metricId: activeMetricId || undefined,
      })
      const url = URL.createObjectURL(blob)
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = filename
      anchor.click()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (cause) {
      setExportError(describeApiError(cause))
    } finally {
      setExporting(false)
    }
  }

  const averageUptime = useMemo(() => {
    const values = activeSeriesList
      .map((item) => item.uptime24h)
      .filter((ratio): ratio is number => ratio !== null && Number.isFinite(ratio))
    if (values.length > 0) {
      return values.reduce((sum, ratio) => sum + ratio, 0) / values.length
    }
    const rowUptimes = rows
      .map((row) => row.uptime24h)
      .filter((ratio): ratio is number => ratio !== null && Number.isFinite(ratio))
    return rowUptimes.length > 0
      ? rowUptimes.reduce((sum, ratio) => sum + ratio, 0) / rowUptimes.length
      : null
  }, [activeSeriesList, rows])

  const windowPeak = useMemo(() => {
    let best: number | null = null
    for (const item of quotaSeriesItems) {
      const candidate = item.series.peakPercent ?? item.series.latestPercent
      if (candidate !== null && candidate !== undefined && (best === null || candidate > best)) {
        best = candidate
      }
    }
    return best
  }, [quotaSeriesItems])

  let singleKpis: Array<{ label: string; value: ReactNode; valueColor?: string }> = []
  if (!compareView) {
    if (chartMode === 'balance') {
      const currency = data?.eta?.currency || data?.metric?.currency || ''
      const unknownCurrency = !isKnownCurrency(currency)
      const currentBalance = data?.eta?.currentBalance ?? data?.metric?.balanceValue ?? null
      const currentBalanceText = formatMoney(currentBalance, currency)
      const currentBalanceExact = unknownCurrency
        ? formatMoneyExact(currentBalance, currency)
        : undefined
      const dailyBurn = data?.eta?.dailyBurn
      const dailyBurnExact =
        unknownCurrency && dailyBurn !== null && dailyBurn !== undefined && Number.isFinite(dailyBurn)
          ? `${formatMoneyExact(dailyBurn, currency)}/天`
          : undefined
      singleKpis = [
        {
          label: '当前余额',
          value: (
            <span title={currentBalanceExact} aria-label={currentBalanceExact}>
              {currentBalanceText}
            </span>
          ),
        },
        {
          label: '日均消耗',
          value: data?.eta ? (
            <span title={dailyBurnExact} aria-label={dailyBurnExact}>
              {formatBurnRate(dailyBurn, currency)}
            </span>
          ) : (
            '—'
          ),
          valueColor: palette.accent,
        },
        { label: '预计可用', value: formatEtaDays(data?.eta?.estimatedRemainingDays) },
        { label: '24h 可用率', value: formatUptimePercent(data?.uptime.ratio) },
      ]
    } else {
      const latestPercent = data?.points[data.points.length - 1]?.percent ?? null
      const current = data?.metric?.usedPercent ?? latestPercent
      singleKpis = [
        { label: '当前水位', value: formatAlertWatermark(current) },
        { label: '近 7 天触顶', value: `${data?.hitCount ?? 0} 次` },
        { label: '24h 可用率', value: formatUptimePercent(data?.uptime.ratio) },
        {
          label: '最近异常',
          value: data?.anomalies[0] ? formatRelativeTime(data.anomalies[0].at) : '—',
          valueColor: data?.anomalies[0] ? 'var(--mt-warn)' : undefined,
        },
      ]
    }
  }

  const showSingleChart =
    !compareView &&
    data &&
    !trendIsEmpty(data) &&
    data.metric &&
    (data.metric.semantic === 'usedQuota' || data.metric.semantic === 'balance')

  const chartHeight = profile === '9:16' ? 276 : 356
  const unknownEtaCurrency = data?.eta ? !isKnownCurrency(data.eta.currency) : false
  const etaConsumedExact =
    unknownEtaCurrency && data?.eta
      ? formatMoneyExact(data.eta.consumed7d, data.eta.currency)
      : undefined
  const etaRechargeExact =
    unknownEtaCurrency && data?.eta
      ? formatMoneyExact(data.eta.rechargeDelta7d, data.eta.currency)
      : undefined

  return (
    <div className="flex h-full min-h-0">
      <div className="center-pane min-w-0 flex-1 overflow-y-auto">
        <div
          className={`center-inner space-y-4 ${
            profile === '9:16' ? 'px-3.5 pb-5 pt-3.5' : 'px-5 py-5'
          }`}
        >
          {/* Page Header */}
          <header className="flex flex-wrap items-center justify-between gap-2.5">
            <div className="flex min-w-0 flex-wrap items-center gap-2.5">
              {!compareView ? (
                <button
                  type="button"
                  onClick={() => handleSelectAccount(COMPARE_ACCOUNT_ID)}
                  className="inline-flex h-8 shrink-0 items-center gap-1 rounded-xl border border-line px-2.5 text-xs font-semibold transition-colors hover:bg-tile"
                  style={{ background: palette.card, color: palette.ink }}
                >
                  <Icon name="chevronLeft" size={14} />
                  <span>全部在用</span>
                </button>
              ) : null}
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <h1 className="type-title" style={{ color: palette.ink }}>
                    {compareView ? '历史趋势' : (data?.account?.name ?? selectedAccount?.name ?? '历史趋势')}
                  </h1>
                  <span
                    className="rounded-full border border-line px-2 py-0.5 font-mono text-xs font-medium tabular-nums"
                    style={{ background: palette.tile, color: palette.sub }}
                  >
                    {formatWindowLabel(liveWindowMinutes)}
                  </span>
                </div>
              </div>
            </div>

            <div className="flex flex-wrap items-center justify-end gap-2">
              {compareView ? (
                <div className="hidden items-center gap-1.5 md:flex">
                  <span
                    className="rounded-full border border-line px-2.5 py-1 font-mono text-xs tabular-nums"
                    style={{ background: palette.card, color: palette.sub }}
                  >
                    在用 <strong style={{ color: palette.ink }}>{activeSeriesList.length}</strong>
                  </span>
                  <span
                    className="rounded-full border border-line px-2.5 py-1 font-mono text-xs tabular-nums"
                    style={{ background: palette.card, color: palette.sub }}
                  >
                    峰值{' '}
                    <strong style={{ color: palette.ink }}>
                      {windowPeak !== null ? `${Math.round(windowPeak)}%` : '—'}
                    </strong>
                  </span>
                  <span
                    className="rounded-full border border-line px-2.5 py-1 font-mono text-xs tabular-nums"
                    style={{ background: palette.card, color: palette.sub }}
                  >
                    可用率{' '}
                    <strong style={{ color: palette.ink }}>{formatUptimePercent(averageUptime)}</strong>
                  </span>
                </div>
              ) : null}

              <span className="hidden sm:block">
                <ThemeControls />
              </span>

              {!compareView ? (
                <button
                  type="button"
                  onClick={() => void handleExport()}
                  disabled={exporting}
                  className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl border border-line bg-card px-2.5 text-xs font-medium disabled:opacity-50"
                  style={{ color: palette.ink }}
                >
                  <Icon name="download" size={14} />
                  <span>{exporting ? '导出中' : 'CSV'}</span>
                </button>
              ) : null}
            </div>
          </header>

          {exportError ? (
            <div className="text-xs" style={{ color: 'var(--mt-crit)' }}>
              {exportError}
            </div>
          ) : null}

          {/* Read-only AI analysis follows the page's current filter. */}
          <InsightsPanel
            windowMinutes={windowMinutes}
            scope={compareView ? 'all' : undefined}
            accountId={compareView ? undefined : selected}
          />

          {compareView ? (
            <>
              {/* Hero Multi-Series Card */}
              <section
                className="surface-card space-y-3 rounded-2xl border border-line p-4"
                style={{ background: palette.card }}
              >
                {/* Filter & Legend Pill Strip */}
                <div className="flex flex-wrap items-center gap-1.5">
                  <button
                    type="button"
                    aria-pressed={focusedIds.length === 0}
                    onClick={() => setFocusedIds([])}
                    className="inline-flex h-8 items-center gap-1.5 rounded-full border px-3 text-xs font-semibold transition-colors"
                    style={{
                      background: focusedIds.length === 0 ? palette.accent : palette.tile,
                      borderColor: focusedIds.length === 0 ? palette.accent : palette.border,
                      color: focusedIds.length === 0 ? palette.accentFg : palette.ink,
                    }}
                  >
                    <span>全部在用</span>
                    <span className="font-mono tabular-nums">({activeSeriesList.length})</span>
                  </button>

                  {activeSeriesList.map((item, idx) => {
                    const id = item.account.id
                    const color = seriesColorFor(idx, mode)
                    const isBalance = item.metric?.semantic === 'balance'
                    const focused = focusedIds.includes(id)
                    const active = focusedIds.length === 0 || focused
                    const pillAmount = item.latestBalance ?? item.metric?.balanceValue
                    const pillValue = isBalance
                      ? formatMoney(pillAmount, item.currency, {
                          trimZero: true,
                        })
                      : formatAlertWatermark(item.latestPercent ?? item.metric?.usedPercent)
                    const pillExactLabel =
                      isBalance && !isKnownCurrency(item.currency)
                        ? formatMoneyExact(pillAmount, item.currency)
                        : undefined

                    return (
                      <div
                        key={id}
                        className="inline-flex h-8 items-center overflow-hidden rounded-full border transition-opacity"
                        style={{
                          background: focused ? palette.accentSoft : palette.tile,
                          borderColor: focused ? color : palette.border,
                          opacity: active ? 1 : 0.56,
                        }}
                        onMouseEnter={() => {
                          if (!isBalance || quotaSeriesItems.length === 0) setHoveredId(id)
                        }}
                        onMouseLeave={() => setHoveredId((cur) => (cur === id ? null : cur))}
                      >
                        <button
                          type="button"
                          onClick={() => {
                            if (isBalance && quotaSeriesItems.length > 0) {
                              handleSelectAccount(id)
                            } else {
                              handleToggleFocus(id)
                            }
                          }}
                          aria-pressed={focused}
                          className="inline-flex h-full items-center gap-1.5 pl-1.5 pr-2 text-xs font-medium"
                          style={{ color: palette.ink }}
                        >
                          <span
                            aria-hidden="true"
                            className="h-2 w-2 shrink-0 rounded-full"
                            style={{ background: color }}
                          />
                          <ProviderBadge providerId={item.account.providerId} size={20} />
                          <span className="max-w-[120px] truncate">{item.account.name}</span>
                          <span
                            className="font-mono text-xs font-semibold tabular-nums"
                            style={{ color: isAlerting(item.account.healthStatus) ? 'var(--mt-warn)' : palette.sub }}
                            title={pillExactLabel}
                            aria-label={pillExactLabel}
                          >
                            {pillValue}
                          </span>
                        </button>
                        <button
                          type="button"
                          onClick={() => handleSelectAccount(id)}
                          aria-label={`查看 ${item.account.name} 详情`}
                          title={`进入 ${item.account.name} 单凭证分析`}
                          className="inline-flex h-full items-center border-l border-line px-2 text-xs transition-colors hover:bg-card"
                          style={{ color: palette.sub }}
                        >
                          <Icon name="chevronRight" size={12} />
                        </button>
                      </div>
                    )
                  })}
                </div>

                {/* Main Multi-Series Canvas */}
                {error ? (
                  <div className="flex h-64 flex-col items-center justify-center gap-2 text-center">
                    <div className="text-sm font-bold" style={{ color: palette.ink }}>
                      加载失败
                    </div>
                    <div className="break-words text-xs" style={{ color: palette.sub }}>
                      {error}
                    </div>
                    <button
                      type="button"
                      onClick={() => setReloadKey((k) => k + 1)}
                      className="mt-1 rounded-xl px-3 py-1.5 text-xs font-semibold"
                      style={{ background: palette.accent, color: palette.accentFg }}
                    >
                      重试
                    </button>
                  </div>
                ) : loading && !data ? (
                  <div
                    className="h-[340px] animate-pulse rounded-xl"
                    style={{ background: palette.tile }}
                    aria-hidden="true"
                  />
                ) : heroChartItems.length === 0 ? (
                  <div
                    className="flex h-64 items-center justify-center rounded-xl border border-line text-xs"
                    style={{ background: palette.tile, color: palette.sub }}
                  >
                    暂无在用凭证采样数据，采集后将自动绘出历史趋势曲线
                  </div>
                ) : (
                  <MultiTrendChart
                    items={heroChartItems}
                    referenceLines={data?.referenceLines ?? []}
                    from={data?.from ?? 0}
                    to={data?.to ?? 0}
                    height={chartHeight}
                    hoveredId={hoveredId}
                    focusedIds={focusedIds}
                    palette={palette}
                    mode={mode}
                    onSelectAccount={handleSelectAccount}
                  />
                )}

                {/* Companion Balance Accounts Strip */}
                {quotaSeriesItems.length > 0 && balanceSeriesItems.length > 0 ? (
                  <div className="space-y-2 border-t border-line pt-3">
                    <div className="flex items-center justify-between text-xs" style={{ color: palette.sub }}>
                      <span className="font-medium">余额型在用凭证</span>
                      <span>点击查看净消耗与可用天数</span>
                    </div>
                    <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
                      {balanceSeriesItems.map(({ series }) => (
                        <BalanceSparkCard
                          key={series.account.id}
                          item={series}
                          palette={palette}
                          mode={mode}
                          onInspect={() => handleSelectAccount(series.account.id)}
                        />
                      ))}
                    </div>
                  </div>
                ) : null}

                {/* Continuous 30m - 30d Time Range Scrubber */}
                <div className="border-t border-line pt-2.5">
                  <TimeRangeScrubber
                    value={windowMinutes}
                    onChange={setWindowMinutes}
                    onLiveChange={setLiveWindowMinutes}
                  />
                </div>
              </section>

              {/* Bottom Comparison Overview */}
              <section className="space-y-2.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h2 className="type-h3" style={{ color: palette.ink }}>
                    在用凭证对比总览
                  </h2>
                  {disabledCount > 0 ? (
                    <button
                      type="button"
                      aria-pressed={showDisabled}
                      onClick={() => setShowDisabled((value) => !value)}
                      className="inline-flex h-7 items-center gap-1 rounded-full border border-line px-2.5 text-xs font-medium"
                      style={{
                        background: showDisabled ? palette.accentSoft : palette.card,
                        borderColor: showDisabled ? palette.accent : palette.border,
                        color: showDisabled ? palette.accent : palette.sub,
                      }}
                    >
                      显示已停用 ({disabledCount})
                    </button>
                  ) : null}
                </div>
                <CompareTable
                  rows={rows}
                  peaksById={peaksById}
                  palette={palette}
                  mode={mode}
                  onSelect={handleSelectAccount}
                />
              </section>
            </>
          ) : (
            /* Single-Credential Deep-Dive Mode */
            <div className="space-y-3.5">
              {/* Quick account switcher bar */}
              <div className="flex items-center gap-1.5 overflow-x-auto pb-0.5" style={{ scrollbarWidth: 'none' }}>
                {visibleAccounts.map((account) => {
                  const active = account.id === selected
                  return (
                    <button
                      key={account.id}
                      type="button"
                      aria-pressed={active}
                      onClick={() => handleSelectAccount(account.id)}
                      className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-full border pl-1.5 pr-3 text-xs font-medium transition-colors"
                      style={{
                        background: active ? palette.accentSoft : palette.card,
                        borderColor: active ? palette.accent : palette.border,
                        color: active ? palette.accent : palette.ink,
                        fontWeight: active ? 600 : 500,
                      }}
                    >
                      <ProviderBadge providerId={account.providerId} size={20} />
                      <span>{account.name}</span>
                    </button>
                  )
                })}
              </div>

              {metricOptions.length > 1 ? (
                <Segmented
                  ariaLabel="指标"
                  value={activeMetricId}
                  onChange={(value) => setMetricId(value)}
                  options={metricOptions}
                />
              ) : null}

              <div className="grid grid-cols-2 gap-2.5 min-[900px]:grid-cols-4">
                {singleKpis.map((tile) => (
                  <KpiTile
                    key={tile.label}
                    label={tile.label}
                    value={tile.value}
                    valueColor={tile.valueColor}
                  />
                ))}
              </div>

              {error ? (
                <div
                  className="surface-card flex flex-col items-center gap-2 rounded-2xl border border-line p-8 text-center"
                  style={{ background: palette.card }}
                >
                  <div className="text-sm font-bold" style={{ color: palette.ink }}>
                    加载失败
                  </div>
                  <div className="break-words text-xs" style={{ color: palette.sub }}>
                    {error}
                  </div>
                  <button
                    type="button"
                    onClick={() => setReloadKey((key) => key + 1)}
                    className="mt-1 rounded-xl px-3 py-1.5 text-xs font-semibold"
                    style={{ background: palette.accent, color: palette.accentFg }}
                  >
                    重试
                  </button>
                </div>
              ) : loading && !data ? (
                <div
                  className="h-80 animate-pulse rounded-2xl border border-line"
                  style={{ background: palette.card }}
                  aria-hidden="true"
                />
              ) : showSingleChart && data ? (
                <section
                  className="surface-card space-y-3 rounded-2xl border border-line p-4"
                  style={{ background: palette.card }}
                >
                  {chartMode === 'balance' && data.eta ? (
                    <div className="flex flex-wrap items-center justify-between gap-2 border-b border-line pb-2 text-xs">
                      <span style={{ color: palette.sub }}>
                        7 日净消耗{' '}
                        <strong
                          className="font-mono tabular-nums"
                          style={{ color: palette.ink }}
                          title={etaConsumedExact}
                          aria-label={etaConsumedExact}
                        >
                          {formatMoney(data.eta.consumed7d, data.eta.currency)}
                        </strong>
                        {data.eta.rechargeDelta7d > 0 ? (
                          <>
                            {' · '}充值{' '}
                            <strong
                              className="font-mono tabular-nums"
                              style={{ color: 'var(--mt-ok)' }}
                              title={etaRechargeExact}
                              aria-label={etaRechargeExact}
                            >
                              +{formatMoney(data.eta.rechargeDelta7d, data.eta.currency)}
                            </strong>
                          </>
                        ) : null}
                      </span>
                      <span className="font-mono tabular-nums" style={{ color: palette.sub }}>
                        数据层：{data.dataSource || 'raw'}
                      </span>
                    </div>
                  ) : null}

                  <TrendChart
                    points={data.points}
                    mode={chartMode}
                    referenceLines={data.referenceLines}
                    currency={data.metric?.currency ?? data.eta?.currency ?? ''}
                    burn={data.dailyBurn}
                    from={data.from}
                    to={data.to}
                    height={chartMode === 'balance' ? 370 : 330}
                    palette={palette}
                  />

                  <div className="border-t border-line pt-2.5">
                    <TimeRangeScrubber
                      value={windowMinutes}
                      onChange={setWindowMinutes}
                      onLiveChange={setLiveWindowMinutes}
                    />
                  </div>
                </section>
              ) : (
                <section
                  className="surface-card space-y-3 rounded-2xl border border-line p-4"
                  style={{ background: palette.card }}
                >
                  <EmptyCard message="该时间跨度内暂无趋势采样点" palette={palette} />
                  <TimeRangeScrubber
                    value={windowMinutes}
                    onChange={setWindowMinutes}
                    onLiveChange={setLiveWindowMinutes}
                  />
                </section>
              )}

              {data?.anomalies && data.anomalies.length > 0 ? (
                <section
                  className="surface-card space-y-2 rounded-2xl border border-line p-4"
                  style={{ background: palette.card }}
                >
                  <h3 className="text-xs font-semibold" style={{ color: palette.ink }}>
                    近 24 小时同步异常记录
                  </h3>
                  <div className="divide-y divide-line">
                    {data.anomalies.map((anomaly, index) => (
                      <div
                        key={`${anomaly.at}-${index}`}
                        className="flex items-center justify-between gap-3 py-2 text-xs first:pt-0 last:pb-0"
                      >
                        <span className="font-medium" style={{ color: 'var(--mt-warn)' }}>
                          {anomaly.status}
                          {anomaly.httpStatus ? ` (HTTP ${anomaly.httpStatus})` : ''}
                        </span>
                        <span className="font-mono tabular-nums" style={{ color: palette.sub }}>
                          {formatDateTime(anomaly.at)}
                        </span>
                      </div>
                    ))}
                  </div>
                </section>
              ) : null}

              {rows.length > 0 ? (
                <CompareTable
                  rows={rows}
                  peaksById={peaksById}
                  palette={palette}
                  mode={mode}
                  onSelect={handleSelectAccount}
                />
              ) : null}
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
