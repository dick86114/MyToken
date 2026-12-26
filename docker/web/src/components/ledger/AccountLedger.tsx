import {
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type DragEvent as ReactDragEvent,
  type KeyboardEvent as ReactKeyboardEvent,
  type MouseEvent as ReactMouseEvent,
} from 'react'
import { providerLabel } from '../../api/providers'
import type { AccountSummary, UsageMetric } from '../../api/types'
import {
  formatFullDateTime,
  formatRelativeTime,
  formatSyncTime,
} from '../../utils/time'
import type { CardDropPosition } from '../../utils/cardReorder'
import { accountSubtitle } from '../../utils/account'
import { Icon } from '../Icons'
import { ProviderBadge } from '../ProviderBadge'
import {
  LEDGER_SORT_OPTIONS,
  LEDGER_STATUS_FILTERS,
  authFailureReason,
  effectiveHealthStatus,
  filterActiveAccounts,
  filterDisabledAccounts,
  formatMeterPercent,
  isStaleAccount,
  ledgerCounts,
  ledgerOtherItems,
  ledgerUsage,
  ledgerUsageSummary,
  matchesLedgerSearch,
  sortAccounts,
  staleNotice,
  type LedgerOtherItem,
  type LedgerSort,
  type LedgerStatusFilter,
  type LedgerUsageView,
} from './ledgerModel'
import { StatusPill, statusPillLabel } from './StatusPill'
import { UsageMeter } from './UsageMeter'

export interface LedgerDragConfig {
  enabled: boolean
  draggedId: string | null
  overId: string | null
  overPosition: CardDropPosition | null
  onDragStart: (accountId: string, event: ReactDragEvent<HTMLElement>) => void
  onDragOver: (accountId: string, event: ReactDragEvent<HTMLElement>) => void
  onDragLeave: (accountId: string, event: ReactDragEvent<HTMLElement>) => void
  onDrop: (accountId: string, event: ReactDragEvent<HTMLElement>) => void
  onDragEnd: (event: ReactDragEvent<HTMLElement>) => void
}

export interface AccountLedgerProps {
  /** Ordered accounts (including disabled ones) from the summary snapshot. */
  accounts: AccountSummary[]
  providerIds: string[]
  providerFilter: string
  onProviderFilter: (providerId: string) => void
  selectedId: string | null
  onSelect: (account: AccountSummary) => void
  /**
   * Enables visible per-row move buttons and keyboard reorder when the list is
   * in default order with no active filters. Independent of `pointerFine`;
   * HTML5 drag-and-drop additionally requires `drag.enabled`.
   */
  reorderEnabled?: boolean
  drag?: LedgerDragConfig
  onKeyboardReorder?: (accountId: string, direction: 'up' | 'down') => void
  /** Injectable clock for deterministic stale/sync labels in tests. */
  now?: number
}

const CLICK_SUPPRESS_AFTER_DRAG_MS = 300

function LedgerHeader() {
  return (
    <div className="ledger-head">
      <span>凭证</span>
      <span>状态</span>
      <span>用量（窗口 / 余额）</span>
      <span className="ledger-other">其他指标</span>
      <span className="ledger-th-sync">同步</span>
      <span />
    </div>
  )
}

function LedgerIdentity({ account }: { account: AccountSummary }) {
  const subtitle = accountSubtitle(account)
  return (
    <div className="ledger-ident">
      <ProviderBadge providerId={account.providerId} size={34} />
      <div className="ledger-ident-text">
        <div className="ledger-name" title={account.name}>
          {account.name}
        </div>
        {subtitle ? (
          <div className="ledger-sub" title={subtitle}>
            {subtitle}
          </div>
        ) : null}
      </div>
    </div>
  )
}

function LedgerMeters({ metrics }: { metrics: UsageMetric[] }) {
  if (metrics.length === 0) return null
  return (
    <div
      className="ledger-meters"
      style={{ '--n': metrics.length } as CSSProperties}
    >
      {metrics.map((metric) => (
        <UsageMeter
          key={metric.id}
          label={metric.label}
          percent={metric.percent}
          tone={metric.tone}
          resetAt={metric.resetAt}
          resetInSeconds={metric.resetInSeconds}
          detail={metric.detail}
          labelTitle={metric.label}
          detailTitle={metric.detail ?? undefined}
          valueTitle={`${metric.label} ${formatMeterPercent(metric.percent)}`}
        />
      ))}
    </div>
  )
}

function LedgerUsageBody({ usage }: { usage: LedgerUsageView }) {
  if (usage.mode === 'balance' && usage.balance) {
    const display = usage.balance
    return (
      <div className="ledger-bal">
        <div className="ledger-bal-top">
          <span
            className="ledger-bal-amt font-mono tabular-nums"
            title={display.exact}
            aria-label={display.exact}
          >
            {display.amount}
          </span>
          {display.compact ? (
            <span className="ledger-tiny font-mono tabular-nums" title={display.exact}>
              {display.compact}
            </span>
          ) : null}
        </div>
        {display.composition ? (
          <div className="ledger-bal-sub" title={display.composition}>
            {display.composition}
          </div>
        ) : null}
        {display.days !== null ? (
          <span className="ledger-bal-days">预计可用 {display.days} 天</span>
        ) : null}
      </div>
    )
  }

  if (usage.mode === 'mixed' && usage.mixedBalance) {
    const mini = usage.mixedBalance
    return (
      <div className="ledger-mixed">
        <LedgerMeters metrics={usage.meters} />
        <div className="ledger-mini-bal">
          <div className="ledger-tiny" title={mini.label}>
            {mini.label}
          </div>
          <div
            className="ledger-mini-amt font-mono tabular-nums"
            title={mini.exact}
            aria-label={mini.exact}
          >
            {mini.amount}
          </div>
          {mini.compact ? (
            <div className="ledger-tiny font-mono tabular-nums" title={mini.exact}>
              {mini.compact}
            </div>
          ) : null}
        </div>
      </div>
    )
  }

  if (usage.primaryValue) {
    const primary = usage.primaryValue
    return (
      <div className="ledger-bal">
        <div className="ledger-tiny" title={primary.label}>
          {primary.label}
        </div>
        <div className="ledger-bal-top">
          <span
            className="ledger-bal-amt font-mono tabular-nums"
            title={primary.exact}
            aria-label={primary.exact}
          >
            {primary.display}
          </span>
          {primary.compact ? (
            <span className="ledger-tiny font-mono tabular-nums" title={primary.exact}>
              {primary.compact}
            </span>
          ) : null}
        </div>
        {primary.detail ? (
          <div className="ledger-bal-sub" title={primary.detail}>
            {primary.detail}
          </div>
        ) : null}
      </div>
    )
  }

  if (usage.meters.length > 0) {
    return <LedgerMeters metrics={usage.meters} />
  }

  return <span className="ledger-tiny">—</span>
}

function LedgerOtherCell({
  items,
}: {
  items: LedgerOtherItem[]
}) {
  const shown = items.slice(0, 2)
  const more = items.length - shown.length
  if (shown.length === 0) {
    return (
      <div className="ledger-other">
        <span className="ledger-mini-dash">—</span>
      </div>
    )
  }
  return (
    <div className="ledger-other">
      <div className="ledger-num-list">
        {shown.map((item) => (
          <div key={item.id} className="ledger-num-line">
            <span title={item.label}>{item.label}</span>
            <b
              className="font-mono tabular-nums"
              title={item.title}
              aria-label={item.exactLabel}
            >
              {item.value}
            </b>
          </div>
        ))}
        {more > 0 ? (
          <span className="ledger-num-more" title={`另有 ${more} 项，点击行在详情中查看`}>
            +{more} 项
          </span>
        ) : null}
      </div>
    </div>
  )
}

interface ActiveLedgerRowProps {
  account: AccountSummary
  selected: boolean
  /** Visible move buttons and keyboard reorder are available. */
  reorderAllowed: boolean
  /** HTML5 drag-and-drop is bound (subset of reorderAllowed + pointer fine). */
  dragEnabled: boolean
  canMoveUp: boolean
  canMoveDown: boolean
  drag?: LedgerDragConfig
  onSelect: (account: AccountSummary) => void
  onKeyboardReorder?: (accountId: string, direction: 'up' | 'down') => void
  now: number
}

function ActiveLedgerRow({
  account,
  selected,
  reorderAllowed,
  dragEnabled,
  canMoveUp,
  canMoveDown,
  drag,
  onSelect,
  onKeyboardReorder,
  now,
}: ActiveLedgerRowProps) {
  const draggedRef = useRef(false)
  const suppressClickUntilRef = useRef(0)
  const bodyRef = useRef<HTMLDivElement>(null)
  const upRef = useRef<HTMLButtonElement>(null)
  const downRef = useRef<HTMLButtonElement>(null)
  const pendingFocusRef = useRef<'up' | 'down' | null>(null)
  const status = effectiveHealthStatus(account)
  const stale = isStaleAccount(account)
  const authError = authFailureReason(account)
  const staleText = staleNotice(account, now)
  const usage = useMemo(() => ledgerUsage(account), [account])
  const otherItems = useMemo(() => ledgerOtherItems(account, usage), [account, usage])
  const usageSummary = ledgerUsageSummary(usage)
  const syncLabel = formatSyncTime(account.fetchedAt, now)
  const syncFull = formatFullDateTime(account.fetchedAt)
  const syncRelative = formatRelativeTime(account.fetchedAt, now)
  const syncTitle = syncFull ? `${syncFull} · ${syncRelative}` : '未同步'
  const syncAria = syncFull ? `最近同步 ${syncFull}` : '未同步'
  const syncSummary = syncFull ? `最近同步 ${syncRelative}` : '未同步'
  const rowAriaLabel = `${account.name}，${statusPillLabel(status)}${
    usageSummary ? `，${usageSummary}` : ''
  }${authError ? `，${authError}` : staleText ? `，${staleText}` : ''}，${syncSummary}`

  const reorderActionEnabled = reorderAllowed && Boolean(onKeyboardReorder)
  const moveUpDisabled = !reorderActionEnabled || !canMoveUp
  const moveDownDisabled = !reorderActionEnabled || !canMoveDown

  const dragging = dragEnabled && drag?.draggedId === account.id
  const dropTarget =
    dragEnabled &&
    drag?.draggedId !== null &&
    drag?.draggedId !== undefined &&
    drag.draggedId !== account.id &&
    drag.overId === account.id
  const dropPosition = dropTarget ? drag?.overPosition ?? null : null

  // Boundary moves turn the just-activated control into aria-disabled. Keep
  // keyboard focus on the counterpart action (or the row body) instead of
  // letting it fall back to document.body.
  useEffect(() => {
    const pending = pendingFocusRef.current
    if (!pending) return
    const active = document.activeElement
    const activeDirection =
      active === upRef.current ? 'up' : active === downRef.current ? 'down' : null
    if (!activeDirection) {
      pendingFocusRef.current = null
      return
    }
    const activeDisabled =
      activeDirection === 'up' ? moveUpDisabled : moveDownDisabled
    if (!activeDisabled) {
      pendingFocusRef.current = null
      return
    }
    const fallback = activeDirection === 'up' ? downRef.current : upRef.current
    if (fallback && fallback.getAttribute('aria-disabled') !== 'true') {
      fallback.focus()
    } else {
      bodyRef.current?.focus()
    }
    pendingFocusRef.current = null
  }, [moveUpDisabled, moveDownDisabled])

  const handleClick = (event: ReactMouseEvent<HTMLDivElement>) => {
    if (
      dragEnabled &&
      (draggedRef.current || Date.now() < suppressClickUntilRef.current)
    ) {
      event.preventDefault()
      event.stopPropagation()
      return
    }
    onSelect(account)
  }

  const handleKeyDown = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.target !== event.currentTarget) return
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault()
      onSelect(account)
      return
    }
    if (
      reorderActionEnabled &&
      event.altKey &&
      (event.key === 'ArrowUp' || event.key === 'ArrowDown')
    ) {
      event.preventDefault()
      pendingFocusRef.current = event.key === 'ArrowUp' ? 'up' : 'down'
      onKeyboardReorder?.(account.id, event.key === 'ArrowUp' ? 'up' : 'down')
    }
  }

  const handleMove =
    (direction: 'up' | 'down', disabled: boolean) =>
    (event: ReactMouseEvent<HTMLButtonElement>) => {
      event.stopPropagation()
      if (disabled) {
        event.preventDefault()
        return
      }
      pendingFocusRef.current = direction
      onKeyboardReorder?.(account.id, direction)
    }

  const handleDragStart = (event: ReactDragEvent<HTMLDivElement>) => {
    draggedRef.current = true
    drag?.onDragStart(account.id, event)
  }

  const handleDragEnd = (event: ReactDragEvent<HTMLDivElement>) => {
    draggedRef.current = false
    suppressClickUntilRef.current = Date.now() + CLICK_SUPPRESS_AFTER_DRAG_MS
    drag?.onDragEnd(event)
  }

  const handleDrop = (event: ReactDragEvent<HTMLDivElement>) => {
    suppressClickUntilRef.current = Date.now() + CLICK_SUPPRESS_AFTER_DRAG_MS
    drag?.onDrop(account.id, event)
  }

  const unavailableReorderTitle = '默认排序且无筛选时可调整顺序'
  const blockedTitle =
    reorderAllowed && !onKeyboardReorder
      ? '当前列表未启用顺序调整'
      : unavailableReorderTitle
  const moveUpTitle = !reorderActionEnabled
    ? blockedTitle
    : canMoveUp
      ? `上移 ${account.name}`
      : '已在最前'
  const moveDownTitle = !reorderActionEnabled
    ? blockedTitle
    : canMoveDown
      ? `下移 ${account.name}`
      : '已在最后'

  const rowClass = [
    'ledger-row',
    selected ? 'is-selected' : '',
    dragEnabled ? 'is-draggable' : '',
    dragging ? 'is-dragging' : '',
    dropTarget ? 'is-drop-target' : '',
    dropTarget && dropPosition === 'before' ? 'drop-before' : '',
    dropTarget && dropPosition === 'after' ? 'drop-after' : '',
  ]
    .filter(Boolean)
    .join(' ')

  return (
    <div
      data-account-id={account.id}
      data-ledger-row="active"
      data-usage-kind={usage.mode}
      draggable={dragEnabled ? true : undefined}
      data-dragging={dragging ? 'true' : undefined}
      data-drop-target={dropTarget ? 'true' : undefined}
      data-drop-position={dropTarget && dropPosition ? dropPosition : undefined}
      {...(dragEnabled && drag
        ? {
            onDragStart: handleDragStart,
            onDragOver: (event: ReactDragEvent<HTMLDivElement>) =>
              drag.onDragOver(account.id, event),
            onDragLeave: (event: ReactDragEvent<HTMLDivElement>) =>
              drag.onDragLeave(account.id, event),
            onDrop: handleDrop,
            onDragEnd: handleDragEnd,
          }
        : {})}
      className={rowClass}
    >
      <div
        ref={bodyRef}
        role="button"
        tabIndex={0}
        aria-pressed={selected}
        aria-label={rowAriaLabel}
        aria-keyshortcuts={reorderActionEnabled ? 'Alt+ArrowUp Alt+ArrowDown' : undefined}
        onClick={handleClick}
        onKeyDown={handleKeyDown}
        className="ledger-row-main"
      >
        <LedgerIdentity account={account} />
        <div className="ledger-status">
          <StatusPill status={status} />
        </div>
        <div className="ledger-usage">
          {authError ? (
            <div className="ledger-reason ledger-reason-error" title={authError}>
              <Icon name="warning" size={12} className="shrink-0" />
              <span>{authError}</span>
            </div>
          ) : null}
          {!authError && staleText ? (
            <div className="ledger-reason ledger-reason-warn" title={staleText}>
              <Icon name="clock" size={12} className="shrink-0" />
              <span>{staleText}</span>
            </div>
          ) : null}
          <LedgerUsageBody usage={usage} />
        </div>
        <LedgerOtherCell items={otherItems} />
        <div className={`ledger-sync${stale ? ' is-stale' : ''}`}>
          <span
            className="ledger-sync-time font-mono tabular-nums"
            title={syncTitle}
            aria-label={syncAria}
            data-testid="ledger-sync-time"
          >
            {syncLabel}
          </span>
          {stale ? <span className="ledger-sync-flag">陈旧</span> : null}
        </div>
      </div>
      <div className="ledger-actions">
        <button
          ref={upRef}
          type="button"
          className="ledger-move-btn"
          data-move="up"
          aria-label={`上移 ${account.name}`}
          aria-disabled={moveUpDisabled ? 'true' : 'false'}
          title={moveUpTitle}
          onClick={handleMove('up', moveUpDisabled)}
        >
          <Icon name="up" size={12} />
        </button>
        <button
          ref={downRef}
          type="button"
          className="ledger-move-btn"
          data-move="down"
          aria-label={`下移 ${account.name}`}
          aria-disabled={moveDownDisabled ? 'true' : 'false'}
          title={moveDownTitle}
          onClick={handleMove('down', moveDownDisabled)}
        >
          <Icon name="down" size={12} />
        </button>
      </div>
    </div>
  )
}

function DisabledLedgerRow({
  account,
  selected,
  onSelect,
}: {
  account: AccountSummary
  selected: boolean
  onSelect: (account: AccountSummary) => void
}) {
  const handleKeyDown = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.target !== event.currentTarget) return
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault()
      onSelect(account)
    }
  }
  return (
    <div
      data-account-id={account.id}
      data-ledger-row="disabled"
      className={`ledger-row is-disabled${selected ? ' is-selected' : ''}`}
    >
      <div
        role="button"
        tabIndex={0}
        aria-pressed={selected}
        aria-label={`${account.name}，已停用`}
        onClick={() => onSelect(account)}
        onKeyDown={handleKeyDown}
        className="ledger-row-main"
      >
        <LedgerIdentity account={account} />
        <div className="ledger-status">
          <StatusPill status="disabled" />
        </div>
        <div className="ledger-usage">
          <span
            className="ledger-dis-note"
            title="已停用 · 保留配置，不参与采集与告警；可在「凭证管理」重新启用。"
          >
            已停用 · 保留配置，不参与采集与告警；可在「凭证管理」重新启用。
          </span>
        </div>
        <div className="ledger-other">
          <span className="ledger-mini-dash">—</span>
        </div>
        <div className="ledger-sync">
          <span className="ledger-mini-dash">—</span>
        </div>
      </div>
      <div className="ledger-actions ledger-actions-static">
        <Icon name="chevronRight" size={16} />
      </div>
    </div>
  )
}

export function AccountLedger({
  accounts,
  providerIds,
  providerFilter,
  onProviderFilter,
  selectedId,
  onSelect,
  reorderEnabled: externalReorderEnabled,
  drag,
  onKeyboardReorder,
  now: nowProp,
}: AccountLedgerProps) {
  const [query, setQuery] = useState('')
  const [statusFilter, setStatusFilter] = useState<LedgerStatusFilter>('all')
  const [sort, setSort] = useState<LedgerSort>('default')
  const [disabledExpanded, setDisabledExpanded] = useState(false)
  const disabledListId = useId()
  const now = nowProp ?? Date.now()

  const searched = useMemo(() => {
    const providerScoped =
      providerFilter === 'all'
        ? accounts
        : accounts.filter((account) => account.providerId === providerFilter)
    return providerScoped.filter((account) => matchesLedgerSearch(account, query))
  }, [accounts, providerFilter, query])

  const counts = useMemo(() => ledgerCounts(searched), [searched])

  const activeAccounts = useMemo(
    () =>
      sortAccounts(
        filterActiveAccounts(searched, {
          query: '',
          statusFilter,
          providerFilter: 'all',
        }),
        sort,
      ),
    [searched, statusFilter, sort],
  )

  const disabledAccounts = useMemo(
    () =>
      filterDisabledAccounts(searched, {
        query: '',
        providerFilter: 'all',
      }),
    [searched],
  )

  // The 已停用 chip forces the fold open; leaving it returns to the collapsed
  // default. A manual chevron expansion is preserved across other filters.
  const showDisabled = statusFilter === 'disabled' || disabledExpanded
  const reorderSource =
    externalReorderEnabled ?? Boolean(drag?.enabled)
  const reorderAllowed =
    reorderSource &&
    sort === 'default' &&
    statusFilter === 'all' &&
    query.trim() === '' &&
    activeAccounts.length > 1
  const dragEnabled = reorderAllowed && Boolean(drag?.enabled)

  const clearFilters = () => {
    setQuery('')
    setStatusFilter('all')
    setDisabledExpanded(false)
    onProviderFilter('all')
  }

  const toggleDisabled = () => {
    if (statusFilter === 'disabled') {
      setStatusFilter('all')
      setDisabledExpanded(false)
      return
    }
    setDisabledExpanded((value) => !value)
  }

  const hideEmptyState =
    statusFilter === 'disabled' && disabledAccounts.length > 0
  const emptyStateTitle =
    statusFilter === 'disabled'
      ? '当前筛选下暂无已停用凭证'
      : '当前筛选下暂无启用凭证'

  return (
    <div className="space-y-3">
      <div className="ledger-toolbar-wrap">
        <div className="ledger-toolbar">
          <div className="ledger-search">
            <Icon name="search" size={14} className="ledger-search-icon" />
            <input
              type="search"
              className="ledger-search-input"
              aria-label="搜索凭证"
              placeholder="搜索名称、副标题、供应商或币种…"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              autoComplete="off"
            />
          </div>
          <div className="ledger-chips-group" role="group" aria-label="状态筛选">
            {LEDGER_STATUS_FILTERS.map((option) => (
              <button
                key={option.value}
                type="button"
                className="ledger-chip"
                aria-pressed={statusFilter === option.value}
                onClick={() => setStatusFilter(option.value)}
              >
                <span>{option.label}</span>
                <span className="ledger-chip-count">{counts[option.countKey]}</span>
              </button>
            ))}
          </div>
          <div className="ledger-toolbar-spacer" />
          <select
            className="ledger-sort"
            aria-label="排序"
            value={sort}
            onChange={(event) => setSort(event.target.value as LedgerSort)}
          >
            {LEDGER_SORT_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </div>

        <div className="ledger-provider-row" role="group" aria-label="供应商筛选">
          <button
            type="button"
            className="ledger-provider-chip is-all"
            aria-pressed={providerFilter === 'all'}
            onClick={() => onProviderFilter('all')}
          >
            全部
          </button>
          {providerIds.map((id) => (
            <button
              key={id}
              type="button"
              className="ledger-provider-chip"
              aria-pressed={providerFilter === id}
              onClick={() => onProviderFilter(id)}
            >
              <ProviderBadge providerId={id} size={20} />
              <span>{providerLabel(id)}</span>
            </button>
          ))}
        </div>
      </div>

      <div className="ledger-panel" role="region" aria-label="凭证用量列表">
        <LedgerHeader />
        {activeAccounts.length > 0 ? (
          <div className="ledger-rows">
            {activeAccounts.map((account, index) => (
              <ActiveLedgerRow
                key={account.id}
                account={account}
                selected={selectedId === account.id}
                reorderAllowed={reorderAllowed}
                dragEnabled={dragEnabled}
                canMoveUp={index > 0}
                canMoveDown={index < activeAccounts.length - 1}
                drag={drag}
                onSelect={onSelect}
                onKeyboardReorder={onKeyboardReorder}
                now={now}
              />
            ))}
          </div>
        ) : null}

        {activeAccounts.length === 0 && !hideEmptyState ? (
          <div className="ledger-empty" role="status">
            <b>{emptyStateTitle}</b>
            <div>换个关键词或清除筛选后再试。</div>
            <button type="button" className="ledger-clear" onClick={clearFilters}>
              清除筛选
            </button>
          </div>
        ) : null}

        {disabledAccounts.length > 0 ? (
          <>
            <button
              type="button"
              className="ledger-disabled-head"
              aria-expanded={showDisabled}
              aria-controls={disabledListId}
              onClick={toggleDisabled}
            >
              <Icon name="chevronRight" size={12} className="ledger-chevron" />
              <span>
                已停用凭证
                <span className="ledger-disabled-count">（{disabledAccounts.length}）</span>
              </span>
              <span className="ledger-disabled-hint">
                {showDisabled ? '点击收起' : '点击展开'}
              </span>
            </button>
            {showDisabled ? (
              <div className="ledger-rows" id={disabledListId}>
                {disabledAccounts.map((account) => (
                  <DisabledLedgerRow
                    key={account.id}
                    account={account}
                    selected={selectedId === account.id}
                    onSelect={onSelect}
                  />
                ))}
              </div>
            ) : null}
          </>
        ) : null}
      </div>
    </div>
  )
}

/** Loading skeleton rows that keep the ledger's column rhythm. */
export function LedgerSkeleton() {
  return (
    <div className="ledger-panel" aria-busy="true" aria-label="正在加载凭证用量">
      <LedgerHeader />
      <div className="ledger-rows" aria-hidden="true">
        {Array.from({ length: 6 }, (_, index) => (
          <div key={index} className="ledger-row ledger-skeleton-row">
            <div className="ledger-row-main">
              <div className="ledger-ident">
                <div
                  className="ledger-skel h-[34px] w-[34px] shrink-0 animate-pulse"
                  style={{ borderRadius: 10 }}
                />
                <div className="min-w-0 flex-1 space-y-1.5">
                  <div className="ledger-skel h-3 w-3/4 animate-pulse" />
                  <div className="ledger-skel h-2.5 w-1/2 animate-pulse" />
                </div>
              </div>
              <div className="ledger-status">
                <div
                  className="ledger-skel h-5 w-16 animate-pulse"
                  style={{ borderRadius: 999 }}
                />
              </div>
              <div className="ledger-usage space-y-2">
                <div
                  className="ledger-meters"
                  style={{ '--n': 2 } as CSSProperties}
                >
                  <div className="ledger-skel h-2 w-full animate-pulse" />
                  <div className="ledger-skel h-2 w-full animate-pulse" />
                </div>
                <div className="ledger-skel h-2 w-1/3 animate-pulse" />
              </div>
              <div className="ledger-other space-y-1.5">
                <div className="ledger-skel h-2.5 w-4/5 animate-pulse" />
                <div className="ledger-skel h-2.5 w-2/3 animate-pulse" />
              </div>
              <div className="ledger-sync">
                <div className="ledger-skel ml-auto h-2.5 w-10 animate-pulse" />
              </div>
            </div>
            <div className="ledger-actions" />
          </div>
        ))}
      </div>
    </div>
  )
}
