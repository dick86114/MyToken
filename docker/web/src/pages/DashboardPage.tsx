import { useEffect, useMemo, useState, type ReactNode } from 'react'
import type { AccountSummary, SummaryBalance } from '../api/types'
import { PROVIDER_ORDER } from '../api/providers'
import { AccountCard } from '../components/AccountCard'
import { InspectorDrawer } from '../components/InspectorDrawer'
import { InspectorPanel } from '../components/InspectorPanel'
import { TopBar } from '../components/TopBar'
import { useSummary } from '../data/SummaryProvider'
import { useMediaQuery } from '../hooks/useMediaQuery'
import { useTheme } from '../theme/ThemeProvider'
import { formatMoney, normalizeRatioPercent } from '../utils/format'
import { isAlerting } from '../utils/health'
import { formatClockTime, toMillis, type Timestamp } from '../utils/time'

const CURRENCY_ORDER = ['CNY', 'USD']

function deriveBalances(accounts: AccountSummary[]): SummaryBalance[] {
  const totals = new Map<string, number>()
  for (const account of accounts) {
    if (!account.balance) continue
    const currency = account.balance.currency
    totals.set(currency, (totals.get(currency) ?? 0) + account.balance.amount)
  }
  return Array.from(totals.entries())
    .map(([currency, amount]) => ({ currency, amount }))
    .filter((entry) => entry.amount !== 0)
    .sort((a, b) => {
      const indexA = CURRENCY_ORDER.indexOf(a.currency)
      const indexB = CURRENCY_ORDER.indexOf(b.currency)
      return (indexA < 0 ? 99 : indexA) - (indexB < 0 ? 99 : indexB)
    })
}

function latestFetchedAt(accounts: AccountSummary[]): Timestamp {
  let latest: number | null = null
  for (const account of accounts) {
    const millis = toMillis(account.fetchedAt)
    if (millis !== null && (latest === null || millis > latest)) latest = millis
  }
  return latest
}

function KpiTile({
  label,
  value,
  trailing,
  valueColor,
}: {
  label: string
  value: ReactNode
  trailing?: ReactNode
  valueColor?: string
}) {
  const { palette } = useTheme()
  return (
    <div
      className="min-w-0 rounded-xl border border-line p-3"
      style={{ background: palette.card }}
    >
      <div className="truncate text-xs" style={{ color: palette.sub }}>
        {label}
      </div>
      <div className="mt-0.5 flex items-baseline justify-between gap-1">
        <span
          className="truncate font-mono text-xs font-bold tabular-nums min-[360px]:text-sm min-[400px]:text-base sm:text-lg"
          style={{ color: valueColor ?? palette.ink }}
        >
          {value}
        </span>
        {trailing ? <span className="shrink-0 text-xs font-semibold">{trailing}</span> : null}
      </div>
    </div>
  )
}

function SkeletonCards() {
  const { palette } = useTheme()
  return (
    <div className="card-grid">
      {Array.from({ length: 6 }, (_, index) => (
        <div
          key={index}
          className="h-40 animate-pulse rounded-2xl border border-line"
          style={{ background: palette.card }}
          aria-hidden="true"
        />
      ))}
    </div>
  )
}

export function DashboardPage() {
  const { palette, mode, density, inspectorOpen, toggleInspector } = useTheme()
  const { summary, loading, error, reload } = useSummary()
  const isDesktop = useMediaQuery('(min-width: 1024px)')
  const [providerFilter, setProviderFilter] = useState('all')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [drawerOpen, setDrawerOpen] = useState(false)

  const accounts = summary?.accounts ?? []

  const providerIds = useMemo(() => {
    const order = new Map<string, number>(PROVIDER_ORDER.map((id, index) => [id, index]))
    return Array.from(new Set(accounts.map((account) => account.providerId))).sort((a, b) => {
      const indexA = order.get(a) ?? 99
      const indexB = order.get(b) ?? 99
      return indexA - indexB || a.localeCompare(b)
    })
  }, [accounts])

  useEffect(() => {
    if (providerFilter !== 'all' && !providerIds.includes(providerFilter)) {
      setProviderFilter('all')
    }
  }, [providerFilter, providerIds])

  useEffect(() => {
    if (accounts.length === 0) return
    if (!selectedId || !accounts.some((account) => account.id === selectedId)) {
      setSelectedId(accounts[0].id)
    }
  }, [accounts, selectedId])

  useEffect(() => {
    if (isDesktop) setDrawerOpen(false)
  }, [isDesktop])

  const filteredAccounts =
    providerFilter === 'all'
      ? accounts
      : accounts.filter((account) => account.providerId === providerFilter)
  const selectedAccount =
    accounts.find((account) => account.id === selectedId) ?? accounts[0] ?? null

  const total = summary?.kpis.totalAccounts ?? accounts.length
  const enabled =
    summary?.kpis.enabledAccounts ?? accounts.filter((account) => account.enabled !== false).length
  const alertCount =
    summary?.kpis.alertCount ?? accounts.filter((account) => isAlerting(account.healthStatus)).length
  const balances =
    summary?.kpis.balances && summary.kpis.balances.length > 0
      ? summary.kpis.balances
      : deriveBalances(accounts)
  const balanceLabel =
    balances.length === 0
      ? '—'
      : balances
          .map((entry) => formatMoney(entry.amount, entry.currency, { trimZero: true }))
          .join(' / ')
  const cacheHit = normalizeRatioPercent(summary?.kpis.cacheHitRate)
  const lastSyncAt = summary?.kpis.lastSyncAt ?? latestFetchedAt(accounts)

  const handleSelect = (account: AccountSummary) => {
    setSelectedId(account.id)
    if (!isDesktop) setDrawerOpen(true)
  }

  return (
    <div className="flex h-full min-h-0">
      <div className="center-pane min-w-0 flex-1 overflow-y-auto">
        <TopBar
          title="总览"
          providerIds={providerIds}
          providerFilter={providerFilter}
          onProviderFilter={setProviderFilter}
          showInspectorToggle={isDesktop}
          inspectorOpen={inspectorOpen}
          onToggleInspector={toggleInspector}
        />

        <div className="space-y-3.5 px-4 pb-4">
          <div className="grid grid-cols-2 gap-2.5 min-[1400px]:grid-cols-4">
            <KpiTile
              label="监控凭证"
              value={`${enabled} / ${total}`}
              trailing={
                <span style={{ color: alertCount > 0 ? '#D9932E' : palette.sub }}>
                  {alertCount} 告警
                </span>
              }
            />
            <KpiTile label="聚合余额" value={balanceLabel} />
            <KpiTile
              label="缓存拦截"
              value={cacheHit === null ? '—' : `${cacheHit.toFixed(1)}%`}
              valueColor={palette.accent}
            />
            <KpiTile label="最近同步" value={formatClockTime(lastSyncAt)} />
          </div>

          {error && !summary ? (
            <div
              className="flex flex-col items-center gap-2 rounded-2xl border border-line p-8 text-center"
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
                onClick={() => void reload()}
                className="mt-1 rounded-xl px-3 py-1.5 text-xs font-semibold text-white"
                style={{ background: palette.accent }}
              >
                重试
              </button>
            </div>
          ) : loading && !summary ? (
            <SkeletonCards />
          ) : filteredAccounts.length === 0 ? (
            <div
              className="rounded-2xl border border-line p-8 text-center text-xs"
              style={{ background: palette.card, color: palette.sub }}
            >
              暂无凭证
            </div>
          ) : (
            <div className={`card-grid ${inspectorOpen && isDesktop ? '' : 'can-three'}`}>
              {filteredAccounts.map((account) => (
                <AccountCard
                  key={account.id}
                  account={account}
                  palette={palette}
                  mode={mode}
                  density={density}
                  selected={isDesktop && selectedAccount?.id === account.id}
                  onSelect={handleSelect}
                />
              ))}
            </div>
          )}
        </div>
      </div>

      {isDesktop && inspectorOpen ? (
        <InspectorPanel
          account={selectedAccount}
          className="w-[300px] shrink-0 border-l"
        />
      ) : null}

      {!isDesktop ? (
        <InspectorDrawer open={drawerOpen} onClose={() => setDrawerOpen(false)}>
          <InspectorPanel
            account={selectedAccount}
            onClose={() => setDrawerOpen(false)}
            className="h-full"
          />
        </InspectorDrawer>
      ) : null}
    </div>
  )
}
