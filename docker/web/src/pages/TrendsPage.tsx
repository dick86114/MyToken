import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { providerLabel } from '../api/providers'
import type {
  AccountSummary,
  TrendCompareRow,
  TrendRange,
  TrendsResponse,
} from '../api/types'
import { Icon } from '../components/Icons'
import { ProviderBadge } from '../components/ProviderBadge'
import { Segmented } from '../components/Segmented'
import { StatusDot } from '../components/StatusDot'
import { ThemeControls } from '../components/ThemeControls'
import { TrendChart } from '../components/TrendChart'
import { useSummary } from '../data/SummaryProvider'
import type { ResolvedMode, ThemePalette } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatAccountOptionLabel, formatMoney } from '../utils/format'
import { healthColor, isAlerting } from '../utils/health'
import { formatRelativeTime } from '../utils/time'
import {
  COMPARE_ACCOUNT_ID,
  TREND_RANGE_OPTIONS,
  formatAlertWatermark,
  formatBurnRate,
  formatEtaDays,
  formatUptimePercent,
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
    <div className="surface-card min-w-0 rounded-2xl border border-line p-3" style={{ background: palette.card }}>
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

function AccountRail({
  accounts,
  selected,
  onSelect,
  palette,
  mode,
}: {
  accounts: AccountSummary[]
  selected: string
  onSelect: (id: string) => void
  palette: ThemePalette
  mode: ResolvedMode
}) {
  return (
    <div className="surface-card rounded-2xl border border-line p-1.5" style={{ background: palette.card }}>
      <button
        type="button"
        aria-pressed={selected === COMPARE_ACCOUNT_ID}
        onClick={() => onSelect(COMPARE_ACCOUNT_ID)}
        className="flex w-full items-center gap-2 rounded-xl px-2 py-2 text-left text-xs font-semibold transition-colors"
        style={{
          background: selected === COMPARE_ACCOUNT_ID ? palette.accentSoft : 'transparent',
          color: selected === COMPARE_ACCOUNT_ID ? palette.accent : palette.ink,
        }}
      >
        <span
          className="flex h-7 w-7 shrink-0 items-center justify-center rounded-xl border border-line text-xs font-bold"
          style={{ background: palette.tile, color: palette.sub }}
          aria-hidden="true"
        >
          ALL
        </span>
        <span className="min-w-0 flex-1 truncate">全部供应商</span>
      </button>

      {accounts.map((account) => {
        const active = selected === account.id
        const disabled = account.enabled === false || account.healthStatus === 'disabled'
        const metricLabel = account.metrics.find((metric) => metric.semantic === 'usedQuota')?.label
        const subText = [
          providerLabel(account.providerId),
          metricLabel,
          disabled ? '已停用' : null,
        ]
          .filter(Boolean)
          .join(' · ')
        return (
          <button
            key={account.id}
            type="button"
            aria-pressed={active}
            onClick={() => onSelect(account.id)}
            className={`mt-0.5 flex w-full items-center gap-2 rounded-xl px-2 py-2 text-left text-xs transition-colors ${
              disabled ? 'opacity-65' : ''
            }`}
            style={{
              background: active ? palette.accentSoft : 'transparent',
              color: palette.ink,
            }}
          >
            <ProviderBadge providerId={account.providerId} size={28} />
            <span className="min-w-0 flex-1">
              <span className="block truncate font-semibold">{account.name}</span>
              <span className="block truncate text-xs" style={{ color: palette.sub }}>
                {subText}
              </span>
            </span>
            <StatusDot color={healthColor(account.healthStatus, mode)} />
          </button>
        )
      })}
    </div>
  )
}

function CompareList({
  rows,
  palette,
  mode,
}: {
  rows: TrendCompareRow[]
  palette: ThemePalette
  mode: ResolvedMode
}) {
  if (rows.length === 0) {
    return (
      <div
        className="surface-card flex h-48 items-center justify-center rounded-2xl border border-line text-xs"
        style={{ background: palette.card, color: palette.sub }}
      >
        暂无对比数据
      </div>
    )
  }

  return (
    <div className="surface-card overflow-hidden rounded-2xl border border-line" style={{ background: palette.card }}>
      <div
        className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-3 border-b border-line px-3 py-2 text-xs"
        style={{ color: palette.sub }}
      >
        <span>账户</span>
        <span className="text-right">水位</span>
        <span className="text-right">24h 可用率</span>
      </div>
      {rows.map((row) => {
        const watermark =
          row.semantic === 'balance'
            ? formatMoney(row.balance, row.currency)
            : formatAlertWatermark(row.percent)
        return (
          <div
            key={row.accountId}
            className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-3 border-b border-line px-3 py-2.5 last:border-b-0"
          >
            <div className="flex min-w-0 items-center gap-2">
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
            >
              {watermark}
            </span>
            <span
              className="text-right font-mono text-xs tabular-nums"
              style={{ color: palette.sub }}
            >
              {formatUptimePercent(row.uptime24h)}
            </span>
          </div>
        )
      })}
    </div>
  )
}

function EmptyCard({ message, palette }: { message: string; palette: ThemePalette }) {
  return (
    <div
      className="surface-card flex h-64 items-center justify-center rounded-2xl border border-line text-xs"
      style={{ background: palette.card, color: palette.sub }}
    >
      {message}
    </div>
  )
}

export function TrendsPage() {
  const { palette, mode } = useTheme()
  const { summary } = useSummary()
  const allAccounts = summary?.accounts ?? []
  const [showDisabled, setShowDisabled] = useState(false)
  const [selected, setSelected] = useState(COMPARE_ACCOUNT_ID)
  const [range, setRange] = useState<TrendRange>('24h')
  const [metricId, setMetricId] = useState('')
  const [data, setData] = useState<TrendsResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)
  const [reloadKey, setReloadKey] = useState(0)
  const abortRef = useRef<AbortController | null>(null)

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
    if (visibleAccounts.length > 0 && !visibleAccounts.some((account) => account.id === selected)) {
      setSelected(COMPARE_ACCOUNT_ID)
    }
  }, [visibleAccounts, selected])

  useEffect(() => {
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller
    setLoading(true)
    setError(null)
    api
      .getTrends(
        {
          accountId: selected === COMPARE_ACCOUNT_ID ? undefined : selected,
          range,
          metricId: metricId || undefined,
          compare: selected === COMPARE_ACCOUNT_ID,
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
  }, [selected, range, metricId, reloadKey])

  const selectedAccount = allAccounts.find((account) => account.id === selected) ?? null
  const metricOptions = useMemo(
    () =>
      (selectedAccount?.metrics ?? [])
        .filter((metric) => metric.semantic === 'usedQuota' && metric.percent != null)
        .map((metric) => ({ value: metric.id, label: metric.label })),
    [selectedAccount],
  )
  const activeMetricId = metricId || metricOptions[0]?.value || ''

  const compareView = selected === COMPARE_ACCOUNT_ID
  const rows = useMemo(() => {
    const rawRows = data?.compareRows ?? []
    if (showDisabled) return rawRows
    const visibleIds = new Set(visibleAccounts.map((a) => a.id))
    return rawRows.filter((row) => row.healthStatus !== 'disabled' && (visibleIds.size === 0 || visibleIds.has(row.accountId)))
  }, [data, showDisabled, visibleAccounts])

  const chartMode = trendModeFor(
    data?.metric?.semantic,
    data?.points.some((point) => point.balance !== null) ?? false,
  )

  const handleSelect = (id: string) => {
    setSelected(id)
    setMetricId('')
  }

  const handleExport = async () => {
    if (!selectedAccount) return
    setExporting(true)
    setExportError(null)
    try {
      const { blob, filename } = await api.exportTrendsCsv({
        accountId: selectedAccount.id,
        range,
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

  let kpis: Array<{ label: string; value: ReactNode; valueColor?: string }> = []
  if (compareView) {
    const uptimes = rows
      .map((row) => row.uptime24h)
      .filter((ratio): ratio is number => ratio !== null && Number.isFinite(ratio))
    const averageUptime =
      uptimes.length > 0 ? uptimes.reduce((sum, ratio) => sum + ratio, 0) / uptimes.length : null
    kpis = [
      { label: '账户', value: `${rows.length}` },
      { label: '24h 可用率', value: formatUptimePercent(averageUptime) },
      {
        label: '告警',
        value: `${rows.filter((row) => isAlerting(row.healthStatus)).length}`,
        valueColor: rows.some((row) => isAlerting(row.healthStatus)) ? 'var(--mt-warn)' : undefined,
      },
    ]
  } else if (chartMode === 'balance') {
    const currency = data?.eta?.currency || data?.metric?.currency || ''
    const currentBalance = data?.eta?.currentBalance ?? data?.metric?.balanceValue ?? null
    kpis = [
      { label: '当前余额', value: formatMoney(currentBalance, currency) },
      {
        label: '日均消耗',
        value: data?.eta ? formatBurnRate(data.eta.dailyBurn, currency) : '—',
        valueColor: palette.accent,
      },
      { label: '预计可用', value: formatEtaDays(data?.eta?.estimatedRemainingDays) },
      { label: '24h 可用率', value: formatUptimePercent(data?.uptime.ratio) },
    ]
  } else {
    const latestPercent = data?.points[data.points.length - 1]?.percent ?? null
    const current = data?.metric?.usedPercent ?? latestPercent
    kpis = [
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

  const showChart =
    !compareView &&
    data &&
    !trendIsEmpty(data) &&
    data.metric &&
    (data.metric.semantic === 'usedQuota' || data.metric.semantic === 'balance')

  return (
    <div className="flex h-full min-h-0">
      <div className="center-pane min-w-0 flex-1 overflow-y-auto">
        <div className="center-inner space-y-4 px-5 py-5">
          <header className="space-y-2.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h1 className="type-title" style={{ color: palette.ink }}>
                历史趋势
              </h1>
              <div className="flex flex-wrap items-center justify-end gap-1.5">
                {disabledCount > 0 ? (
                  <button
                    type="button"
                    aria-pressed={showDisabled}
                    onClick={() => setShowDisabled((value) => !value)}
                    className="inline-flex h-8 shrink-0 items-center gap-1 rounded-xl border border-line px-2.5 text-xs font-medium"
                    style={{
                      background: showDisabled ? palette.accentSoft : palette.card,
                      borderColor: showDisabled ? palette.accent : palette.border,
                      color: showDisabled ? palette.accent : palette.sub,
                    }}
                  >
                    显示已停用 ({disabledCount})
                  </button>
                ) : null}
                <Segmented
                  ariaLabel="时间范围"
                  value={range}
                  onChange={(value) => setRange(value)}
                  options={TREND_RANGE_OPTIONS}
                />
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
                    {exporting ? '导出中' : 'CSV'}
                  </button>
                ) : null}
                {exportError ? (
                  <span className="text-xs" style={{ color: 'var(--mt-crit)' }}>
                    {exportError}
                  </span>
                ) : null}
              </div>
            </div>
            <select
              aria-label="账户"
              className="h-8 w-full rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink lg:hidden"
              value={selected}
              onChange={(event) => handleSelect(event.target.value)}
            >
              <option value={COMPARE_ACCOUNT_ID}>全部供应商</option>
              {visibleAccounts.map((account) => (
                <option key={account.id} value={account.id}>
                  {formatAccountOptionLabel(account)}
                </option>
              ))}
            </select>
          </header>

          <div className="grid grid-cols-1 gap-3.5 lg:grid-cols-12">
            <aside className="hidden lg:col-span-4 lg:block">
              <AccountRail
                accounts={visibleAccounts}
                selected={selected}
                onSelect={handleSelect}
                palette={palette}
                mode={mode}
              />
            </aside>

            <section className="min-w-0 space-y-3 lg:col-span-8">
              {!compareView && metricOptions.length > 1 ? (
                <Segmented
                  ariaLabel="指标"
                  value={activeMetricId}
                  onChange={(value) => setMetricId(value)}
                  options={metricOptions}
                />
              ) : null}

              <div className="grid grid-cols-2 gap-2.5 min-[1200px]:grid-cols-4">
                {kpis.map((tile) => (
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
              ) : compareView ? (
                <CompareList rows={rows} palette={palette} mode={mode} />
              ) : loading && !data ? (
                <div
                  className="h-72 animate-pulse rounded-2xl border border-line"
                  style={{ background: palette.card }}
                  aria-hidden="true"
                />
              ) : showChart && data ? (
                <div
                  className="surface-card rounded-2xl border border-line p-3"
                  style={{ background: palette.card }}
                >
                  <TrendChart
                    points={data.points}
                    mode={chartMode}
                    referenceLines={data.referenceLines}
                    currency={data.metric?.currency ?? data.eta?.currency ?? ''}
                    burn={data.dailyBurn}
                    from={data.from}
                    to={data.to}
                    height={chartMode === 'balance' ? 360 : 320}
                    palette={palette}
                  />
                </div>
              ) : (
                <EmptyCard message="暂无趋势数据" palette={palette} />
              )}
            </section>
          </div>
        </div>
      </div>
    </div>
  )
}
