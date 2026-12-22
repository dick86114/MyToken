import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent, type ReactNode } from 'react'
import { api } from '../api/client'
import type { AccountSummary, SummaryBalance } from '../api/types'
import { PROVIDER_ORDER } from '../api/providers'
import { AccountCard, type AccountCardDragProps } from '../components/AccountCard'
import { Icon } from '../components/Icons'
import { InspectorDrawer } from '../components/InspectorDrawer'
import { InspectorPanel } from '../components/InspectorPanel'
import { MasonryGrid } from '../components/MasonryGrid'
import { SpringBottomSheet } from '../components/SpringBottomSheet'
import { TopBar } from '../components/TopBar'
import { useSummary } from '../data/SummaryProvider'
import { useMediaQuery } from '../hooks/useMediaQuery'
import { useViewportProfile } from '../hooks/useViewportProfile'
import { useTheme } from '../theme/ThemeProvider'
import {
  applyItemOrder,
  dropPositionForPoint,
  moveIdToTarget,
  sameIdOrder,
  sameIdSet,
  type CardDropPosition,
} from '../utils/cardReorder'
import { describeApiError } from '../utils/errors'
import {
  formatMoney,
  formatMoneyExact,
  formatSyncSuccessRate,
  isKnownCurrency,
  syncSuccessTone,
} from '../utils/format'
import { isAlerting } from '../utils/health'
import { estimateAccountCardHeight } from '../utils/masonry'
import { formatClockTime, toMillis, type Timestamp } from '../utils/time'

const CURRENCY_ORDER = ['CNY', 'USD']

interface CardDragState {
  draggedId: string | null
  overId: string | null
  overPosition: CardDropPosition | null
}

const EMPTY_CARD_DRAG: CardDragState = {
  draggedId: null,
  overId: null,
  overPosition: null,
}

function deriveBalances(accounts: AccountSummary[]): SummaryBalance[] {
  const totals = new Map<string, number>()
  for (const account of accounts) {
    if (account.enabled === false || account.healthStatus === 'disabled' || !account.balance) {
      continue
    }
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
  subtitle,
  valueColor,
}: {
  label: string
  value: ReactNode
  trailing?: ReactNode
  subtitle?: ReactNode
  valueColor?: string
}) {
  const { palette } = useTheme()
  return (
    <div
      className="surface-card min-w-0 rounded-2xl border border-line px-3.5 py-3"
      style={{ background: palette.card }}
    >
      <div className="truncate text-xs" style={{ color: palette.sub }}>
        {label}
      </div>
      <div className="mt-0.5 flex items-baseline justify-between gap-2">
        <span
          className="truncate font-mono text-base font-bold tracking-[-0.02em] tabular-nums sm:text-[18px]"
          style={{ color: valueColor ?? palette.ink }}
        >
          {value}
        </span>
        {trailing ? <span className="shrink-0 text-xs font-semibold">{trailing}</span> : null}
      </div>
      {subtitle ? (
        <div className="mt-0.5 truncate text-xs tabular-nums" style={{ color: palette.sub }}>
          {subtitle}
        </div>
      ) : null}
    </div>
  )
}

function SkeletonCards() {
  const { palette } = useTheme()
  return (
    <div className="card-grid can-three">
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
  const profile = useViewportProfile()
  const isWide16x9 = profile === '16:9'
  const [providerFilter, setProviderFilter] = useState('all')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [showDisabled, setShowDisabled] = useState(false)
  const pointerFine = useMediaQuery('(pointer:fine)')
  const [localOrder, setLocalOrder] = useState<string[] | null>(null)
  const [dragState, setDragState] = useState<CardDragState>(EMPTY_CARD_DRAG)
  const dragStateRef = useRef<CardDragState>(EMPTY_CARD_DRAG)
  const reorderInFlightRef = useRef(false)
  const [reorderNotice, setReorderNotice] = useState<string | null>(null)

  const accounts = useMemo(() => summary?.accounts ?? [], [summary])
  const orderedAccounts = useMemo(
    () => applyItemOrder(accounts, localOrder),
    [accounts, localOrder],
  )

  // Drop the optimistic order once the server reflects it, or when the account
  // set changed underneath us so the server list wins.
  useEffect(() => {
    if (!localOrder) return
    const serverIds = accounts.map((account) => account.id)
    if (sameIdOrder(serverIds, localOrder) || !sameIdSet(serverIds, localOrder)) {
      setLocalOrder(null)
    }
  }, [accounts, localOrder])

  const dragReorderEnabled =
    pointerFine && providerFilter === 'all' && accounts.length > 1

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
      const firstActive = accounts.find(
        (account) => account.enabled !== false && account.healthStatus !== 'disabled',
      )
      setSelectedId((firstActive ?? accounts[0]).id)
    }
  }, [accounts, selectedId])

  useEffect(() => {
    if (isWide16x9) setDrawerOpen(false)
  }, [isWide16x9])

  const filteredAccounts =
    providerFilter === 'all'
      ? orderedAccounts
      : orderedAccounts.filter((account) => account.providerId === providerFilter)

  const activeAccounts = filteredAccounts.filter(
    (account) => account.enabled !== false && account.healthStatus !== 'disabled',
  )
  const disabledAccounts = filteredAccounts.filter(
    (account) => account.enabled === false || account.healthStatus === 'disabled',
  )

  const selectedAccount =
    accounts.find((account) => account.id === selectedId) ?? activeAccounts[0] ?? accounts[0] ?? null

  const total = summary?.kpis.totalAccounts ?? accounts.length
  const enabled =
    summary?.kpis.enabledAccounts ??
    accounts.filter((account) => account.enabled !== false && account.healthStatus !== 'disabled').length
  const alertCount =
    summary?.kpis.alertCount ??
    accounts.filter(
      (account) =>
        account.enabled !== false &&
        account.healthStatus !== 'disabled' &&
        isAlerting(account.healthStatus),
    ).length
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
  const balanceExactLabel = balances.some((entry) => !isKnownCurrency(entry.currency))
    ? balances
        .map((entry) => formatMoneyExact(entry.amount, entry.currency))
        .join(' / ')
    : undefined
  const syncTotal24h = summary?.kpis.syncTotal24h ?? 0
  const syncFailed24h = summary?.kpis.syncFailed24h ?? 0
  const syncRateLabel = formatSyncSuccessRate(
    summary?.kpis.syncSuccessRate24h,
    summary?.kpis.syncTotal24h,
  )
  const syncTone = syncSuccessTone(summary?.kpis.syncSuccessRate24h, summary?.kpis.syncTotal24h)
  const syncRateColor =
    syncTone === 'ok'
      ? palette.accent
      : syncTone === 'warning'
        ? 'var(--mt-warn)'
        : syncTone === 'critical'
          ? 'var(--mt-crit)'
          : undefined
  const lastSyncAt = summary?.kpis.lastSyncAt ?? latestFetchedAt(accounts)

  const handleSelect = (account: AccountSummary) => {
    setSelectedId(account.id)
    if (!isWide16x9) setDrawerOpen(true)
  }

  const applyDragState = useCallback((next: CardDragState) => {
    dragStateRef.current = next
    setDragState(next)
  }, [])

  useEffect(() => {
    if (!dragReorderEnabled && dragStateRef.current.draggedId !== null) {
      applyDragState(EMPTY_CARD_DRAG)
    }
  }, [dragReorderEnabled, applyDragState])

  const handleCardDragStart = useCallback(
    (accountId: string, event: DragEvent<HTMLButtonElement>) => {
      const transfer = event.dataTransfer
      if (transfer) {
        try {
          transfer.effectAllowed = 'move'
          transfer.setData('text/plain', accountId)
        } catch {
          // Synthetic drag events may expose a read-only DataTransfer.
        }
      }
      applyDragState({ draggedId: accountId, overId: null, overPosition: null })
      setReorderNotice(null)
    },
    [applyDragState],
  )

  const handleCardDragOver = useCallback(
    (accountId: string, event: DragEvent<HTMLButtonElement>) => {
      const current = dragStateRef.current
      if (!current.draggedId) return
      if (current.draggedId === accountId) {
        if (current.overId !== null) {
          applyDragState({ ...current, overId: null, overPosition: null })
        }
        return
      }
      event.preventDefault()
      const transfer = event.dataTransfer
      if (transfer) {
        try {
          transfer.dropEffect = 'move'
        } catch {
          // Ignore read-only DataTransfer shims.
        }
      }
      const position = dropPositionForPoint(
        typeof event.clientY === 'number' ? event.clientY : null,
        event.currentTarget.getBoundingClientRect(),
      )
      if (current.overId !== accountId || current.overPosition !== position) {
        applyDragState({ ...current, overId: accountId, overPosition: position })
      }
    },
    [applyDragState],
  )

  const handleCardDragLeave = useCallback(
    (accountId: string, event: DragEvent<HTMLButtonElement>) => {
      const current = dragStateRef.current
      if (current.overId !== accountId) return
      const related = event.relatedTarget as Node | null
      if (related && event.currentTarget.contains(related)) return
      applyDragState({ ...current, overId: null, overPosition: null })
    },
    [applyDragState],
  )

  const commitCardReorder = useCallback(
    async (draggedId: string, targetId: string, position: CardDropPosition | null) => {
      if (reorderInFlightRef.current) return
      const previousIds = orderedAccounts.map((account) => account.id)
      const nextIds = moveIdToTarget(previousIds, draggedId, targetId, position)
      if (!nextIds) return
      reorderInFlightRef.current = true
      setLocalOrder(nextIds)
      setReorderNotice(null)
      try {
        const reordered = await api.reorderCredentials(nextIds)
        const responseIds = reordered.map((credential) => credential.id)
        if (sameIdOrder(responseIds, nextIds)) setLocalOrder(responseIds)
        void Promise.resolve(reload()).catch(() => undefined)
      } catch (cause) {
        setLocalOrder(previousIds)
        setReorderNotice(`排序保存失败：${describeApiError(cause)}`)
        // Read the server order back and drop the optimistic override once it lands.
        void Promise.resolve()
          .then(() => reload())
          .catch(() => undefined)
          .finally(() => setLocalOrder(null))
      } finally {
        reorderInFlightRef.current = false
      }
    },
    [orderedAccounts, reload],
  )

  const handleCardDrop = useCallback(
    (accountId: string, event: DragEvent<HTMLButtonElement>) => {
      const current = dragStateRef.current
      if (!current.draggedId) return
      event.preventDefault()
      const draggedId = current.draggedId
      const position =
        current.overId === accountId
          ? current.overPosition
          : dropPositionForPoint(
              typeof event.clientY === 'number' ? event.clientY : null,
              event.currentTarget.getBoundingClientRect(),
            )
      applyDragState(EMPTY_CARD_DRAG)
      if (draggedId === accountId) return
      void commitCardReorder(draggedId, accountId, position)
    },
    [applyDragState, commitCardReorder],
  )

  const handleCardDragEnd = useCallback(() => {
    applyDragState(EMPTY_CARD_DRAG)
  }, [applyDragState])

  const dragPropsFor = (account: AccountSummary): AccountCardDragProps | undefined => {
    if (!dragReorderEnabled) return undefined
    const dragging = dragState.draggedId === account.id
    const dropTarget =
      dragState.draggedId !== null &&
      dragState.draggedId !== account.id &&
      dragState.overId === account.id
    return {
      draggable: true,
      dragging,
      dropTarget,
      dropPosition: dropTarget ? dragState.overPosition : null,
      onDragStart: (event) => handleCardDragStart(account.id, event),
      onDragOver: (event) => handleCardDragOver(account.id, event),
      onDragLeave: (event) => handleCardDragLeave(account.id, event),
      onDrop: (event) => handleCardDrop(account.id, event),
      onDragEnd: handleCardDragEnd,
    }
  }

  const showRightRail = (isWide16x9 && !inspectorOpen) || profile === '4:3' || profile === '1:1'

  return (
    <div className="flex h-full min-h-0">
      <div className="center-pane min-w-0 flex-1 overflow-y-auto">
        <TopBar
          title="总览"
          providerIds={providerIds}
          providerFilter={providerFilter}
          onProviderFilter={setProviderFilter}
          profile={profile}
        />

        <div className={`center-inner space-y-4 ${profile === '9:16' ? 'px-3.5 pb-5 pt-3' : 'px-6 pb-7 pt-4'}`}>
          <div className="grid grid-cols-2 gap-2.5 min-[760px]:grid-cols-4 min-[760px]:gap-3">
            <KpiTile
              label="监控凭证"
              value={`${enabled} / ${total}`}
              trailing={
                <span
                  className="font-mono tabular-nums"
                  style={{ color: alertCount > 0 ? 'var(--mt-warn)' : palette.sub }}
                >
                  {alertCount} 告警
                </span>
              }
            />
            <KpiTile
              label="聚合余额"
              value={
                balanceExactLabel ? (
                  <span title={balanceExactLabel} aria-label={balanceExactLabel}>
                    {balanceLabel}
                  </span>
                ) : (
                  balanceLabel
                )
              }
            />
            <KpiTile
              label="24h 同步成功率"
              value={syncRateLabel}
              valueColor={syncRateColor}
              subtitle={
                syncTotal24h > 0 && syncRateLabel !== '—' ? (
                  <span style={{ color: palette.sub }}>
                    24h {syncTotal24h} 次 ·{' '}
                    <span
                      className={syncFailed24h > 0 ? 'font-semibold' : undefined}
                      style={{
                        color:
                          syncFailed24h > 0
                            ? syncTone === 'critical'
                              ? 'var(--mt-crit)'
                              : 'var(--mt-warn)'
                            : palette.sub,
                      }}
                    >
                      {syncFailed24h} 失败
                    </span>
                  </span>
                ) : (
                  <span style={{ color: palette.muted }}>暂无同步记录</span>
                )
              }
            />
            <KpiTile label="最近同步" value={formatClockTime(lastSyncAt)} />
          </div>

          {error && !summary ? (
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
                onClick={() => void reload()}
                className="mt-1 rounded-xl px-3 py-1.5 text-xs font-semibold"
                style={{ background: palette.accent, color: palette.accentFg }}
              >
                重试
              </button>
            </div>
          ) : loading && !summary ? (
            <SkeletonCards />
          ) : filteredAccounts.length === 0 ? (
            <div
              className="surface-card rounded-2xl border border-line p-8 text-center text-xs"
              style={{ background: palette.card, color: palette.sub }}
            >
              暂无凭证
            </div>
          ) : (
            <div className="space-y-4">
              {reorderNotice ? (
                <div
                  role="alert"
                  className="surface-card rounded-2xl border border-line px-3 py-2 text-xs"
                  style={{ background: palette.card, color: 'var(--mt-crit)' }}
                >
                  {reorderNotice}
                </div>
              ) : null}
              {activeAccounts.length > 0 ? (
                <MasonryGrid
                  items={activeAccounts}
                  getKey={(account) => account.id}
                  estimateHeight={(account) => estimateAccountCardHeight(account, density)}
                  profile={profile}
                  inspectorOpen={inspectorOpen}
                  renderItem={(account) => (
                    <AccountCard
                      account={account}
                      palette={palette}
                      mode={mode}
                      density={density}
                      selected={isWide16x9 && inspectorOpen && selectedAccount?.id === account.id}
                      onSelect={handleSelect}
                      drag={dragPropsFor(account)}
                    />
                  )}
                />
              ) : (
                <div
                  className="surface-card rounded-2xl border border-line p-6 text-center text-xs"
                  style={{ background: palette.card, color: palette.sub }}
                >
                  当前筛选下暂无启用凭证
                </div>
              )}

              {disabledAccounts.length > 0 ? (
                <section className="space-y-2.5">
                  <button
                    type="button"
                    aria-expanded={showDisabled}
                    onClick={() => setShowDisabled((value) => !value)}
                    className="inline-flex items-center gap-2 rounded-xl border border-line px-3 py-1.5 text-xs font-medium transition-colors hover:bg-tile"
                    style={{ background: palette.card, color: palette.sub }}
                  >
                    <Icon
                      name={showDisabled ? 'chevronDown' : 'chevronRight'}
                      size={14}
                    />
                    <span>已停用凭证</span>
                    <span className="font-mono font-semibold tabular-nums">
                      ({disabledAccounts.length})
                    </span>
                  </button>

                  {showDisabled ? (
                    <MasonryGrid
                      items={disabledAccounts}
                      getKey={(account) => account.id}
                      estimateHeight={(account) => estimateAccountCardHeight(account, density)}
                      profile={profile}
                      inspectorOpen={inspectorOpen}
                      renderItem={(account) => (
                        <AccountCard
                          account={account}
                          palette={palette}
                          mode={mode}
                          density={density}
                          selected={isWide16x9 && inspectorOpen && selectedAccount?.id === account.id}
                          onSelect={handleSelect}
                          drag={dragPropsFor(account)}
                        />
                      )}
                    />
                  ) : null}
                </section>
              ) : null}
            </div>
          )}
        </div>
      </div>

      {isWide16x9 && inspectorOpen ? (
        <InspectorPanel
          account={selectedAccount}
          onCollapse={toggleInspector}
          className="w-[356px] shrink-0 border-l"
        />
      ) : null}

      {showRightRail ? (
        <aside
          aria-label="详情侧边栏入口"
          data-inspector-rail="collapsed"
          className="surface-sidebar flex w-[44px] shrink-0 flex-col items-center border-l border-line px-1.5 py-3.5"
          style={{ background: palette.sidebar }}
        >
          <button
            type="button"
            onClick={() => {
              if (isWide16x9) toggleInspector()
              else setDrawerOpen(true)
            }}
            data-testid="inspector-expand-toggle"
            aria-label="展开详情侧边栏"
            aria-expanded={isWide16x9 ? false : drawerOpen}
            title={selectedAccount ? `展开详情：${selectedAccount.name}` : '展开详情侧边栏'}
            className="inline-flex w-8 flex-col items-center justify-center gap-1.5 rounded-xl border border-line bg-card py-2.5 text-xs font-medium transition-colors hover:border-[var(--mt-border-strong)] hover:bg-tile"
            style={{ color: palette.ink }}
          >
            <Icon name="panelRightOpen" size={16} />
            <span
              className="text-xs font-medium leading-none tracking-[0.12em]"
              style={{ writingMode: 'vertical-rl', color: palette.sub }}
            >
              展开详情
            </span>
          </button>
        </aside>
      ) : null}

      {profile === '9:16' ? (
        <SpringBottomSheet
          open={drawerOpen}
          onClose={() => setDrawerOpen(false)}
          ariaLabel="账户详情"
        >
          <InspectorPanel
            account={selectedAccount}
            onClose={() => setDrawerOpen(false)}
            translucent
            className="min-h-0 flex-1"
          />
        </SpringBottomSheet>
      ) : !isWide16x9 ? (
        <InspectorDrawer
          open={drawerOpen}
          floating={profile === '1:1' || profile === '3:4'}
          onClose={() => setDrawerOpen(false)}
        >
          <InspectorPanel
            account={selectedAccount}
            onCollapse={() => setDrawerOpen(false)}
            translucent
            className="min-h-0 flex-1"
          />
        </InspectorDrawer>
      ) : null}
    </div>
  )
}
