import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react'
import { api } from '../api/client'
import type { AccountSummary, SummaryResponse } from '../api/types'
import { useCountdown } from '../hooks/useCountdown'
import { useEventStream, type StreamStatus } from '../hooks/useEventStream'
import { describeApiError } from '../utils/errors'
import { toMillis, type Timestamp } from '../utils/time'
import { useTheme } from '../theme/ThemeProvider'

export interface SummaryContextValue {
  summary: SummaryResponse | null
  loading: boolean
  error: string | null
  streamStatus: StreamStatus
  lastEventAt: number | null
  refreshing: boolean
  refreshNotice: string | null
  cooldownSeconds: number | null
  nextRefreshAt: Timestamp
  nextRefreshSeconds: number | null
  reload: () => Promise<void>
  refresh: (accountId?: string) => Promise<void>
}

const SummaryContext = createContext<SummaryContextValue | null>(null)

function deriveNextRefresh(accounts: AccountSummary[] | undefined): number | null {
  if (!accounts || accounts.length === 0) return null
  let earliest: number | null = null
  for (const account of accounts) {
    const fetchedAt = toMillis(account.fetchedAt)
    if (fetchedAt === null || !account.refreshIntervalSec) continue
    const next = fetchedAt + account.refreshIntervalSec * 1000
    if (earliest === null || next < earliest) earliest = next
  }
  return earliest
}

export function SummaryProvider({ children }: { children: ReactNode }) {
  const { applyRemoteSettings } = useTheme()
  const [summary, setSummary] = useState<SummaryResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [refreshing, setRefreshing] = useState(false)
  const [refreshNotice, setRefreshNotice] = useState<string | null>(null)
  const [cooldownUntil, setCooldownUntil] = useState<number | null>(null)
  const [now, setNow] = useState(() => Date.now())

  const abortRef = useRef<AbortController | null>(null)
  const reloadTimerRef = useRef<number | null>(null)
  const refreshTimerRef = useRef<number | null>(null)
  const noticeTimerRef = useRef<number | null>(null)
  const mountedRef = useRef(true)
  const refreshInFlightRef = useRef(false)
  const remoteSettingsAppliedRef = useRef(false)

  const reload = useCallback(async () => {
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller
    if (!summary) setLoading(true)
    try {
      const next = await api.getSummary(controller.signal)
      if (!mountedRef.current || controller.signal.aborted) return
      setSummary(next)
      setError(null)
      if (!remoteSettingsAppliedRef.current && next.settings) {
        remoteSettingsAppliedRef.current = true
        applyRemoteSettings(next.settings)
      }
    } catch (cause) {
      if (!mountedRef.current || controller.signal.aborted) return
      if (cause instanceof DOMException && cause.name === 'AbortError') return
      setError(describeApiError(cause))
    } finally {
      if (mountedRef.current && !controller.signal.aborted) setLoading(false)
    }
  }, [summary, applyRemoteSettings])

  useEffect(() => {
    mountedRef.current = true
    void reload()
    return () => {
      mountedRef.current = false
      abortRef.current?.abort()
      if (reloadTimerRef.current !== null) window.clearTimeout(reloadTimerRef.current)
      if (refreshTimerRef.current !== null) window.clearTimeout(refreshTimerRef.current)
      if (noticeTimerRef.current !== null) window.clearTimeout(noticeTimerRef.current)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])

  const scheduleReload = useCallback(() => {
    if (reloadTimerRef.current !== null) window.clearTimeout(reloadTimerRef.current)
    reloadTimerRef.current = window.setTimeout(() => {
      void reload()
    }, 350)
  }, [reload])

  const { status: streamStatus, lastEventAt } = useEventStream(true, (type) => {
    if (
      type === 'message' ||
      type === 'snapshot_updated' ||
      type === 'snapshot' ||
      type === 'refresh' ||
      type === 'sync_status' ||
      type === 'sync' ||
      type === 'alert_fired' ||
      type === 'alert'
    ) {
      scheduleReload()
    }
  })

  const previousStreamStatusRef = useRef<StreamStatus>('offline')
  useEffect(() => {
    const previous = previousStreamStatusRef.current
    previousStreamStatusRef.current = streamStatus
    // After a dropped stream reconnects, reconcile data that changed while away.
    if (streamStatus === 'open' && previous === 'reconnecting') scheduleReload()
  }, [streamStatus, scheduleReload])

  const showNotice = useCallback((message: string) => {
    setRefreshNotice(message)
    if (noticeTimerRef.current !== null) window.clearTimeout(noticeTimerRef.current)
    noticeTimerRef.current = window.setTimeout(() => setRefreshNotice(null), 4000)
  }, [])

  const refresh = useCallback(
    async (accountId?: string) => {
      if (refreshInFlightRef.current) return
      const cooling = cooldownUntil !== null && cooldownUntil > Date.now()
      if (cooling) return
      refreshInFlightRef.current = true
      setRefreshing(true)
      setRefreshNotice(null)
      try {
        const result = await api.refresh(accountId)
        const reported = result.cooldownRemainingSeconds
        const remaining =
          reported !== null && reported !== undefined && reported > 0
            ? reported
            : result.accepted
              ? 30
              : null
        if (remaining !== null) {
          setCooldownUntil(Date.now() + remaining * 1000)
        }
        if (!result.accepted) {
          if (result.reason !== 'cooldown_active') {
            showNotice(result.reason ? `刷新失败 · ${result.reason}` : '刷新失败')
          }
          return
        }
        if (refreshTimerRef.current !== null) window.clearTimeout(refreshTimerRef.current)
        refreshTimerRef.current = window.setTimeout(() => {
          void reload()
        }, 1200)
      } catch (cause) {
        showNotice(describeApiError(cause))
      } finally {
        refreshInFlightRef.current = false
        if (mountedRef.current) setRefreshing(false)
      }
    },
    [cooldownUntil, reload, showNotice],
  )

  const cooldownSeconds = cooldownUntil === null ? null : Math.max(0, Math.ceil((cooldownUntil - now) / 1000))
  const nextRefreshAt =
    summary?.kpis.nextRefreshAt ?? deriveNextRefresh(summary?.accounts) ?? null
  const nextRefreshSeconds = useCountdown(nextRefreshAt)

  const value = useMemo<SummaryContextValue>(
    () => ({
      summary,
      loading,
      error,
      streamStatus,
      lastEventAt,
      refreshing,
      refreshNotice,
      cooldownSeconds,
      nextRefreshAt,
      nextRefreshSeconds,
      reload,
      refresh,
    }),
    [
      summary,
      loading,
      error,
      streamStatus,
      lastEventAt,
      refreshing,
      refreshNotice,
      cooldownSeconds,
      nextRefreshAt,
      nextRefreshSeconds,
      reload,
      refresh,
    ],
  )

  return <SummaryContext.Provider value={value}>{children}</SummaryContext.Provider>
}

export function useSummary(): SummaryContextValue {
  const context = useContext(SummaryContext)
  if (!context) throw new Error('useSummary must be used inside SummaryProvider')
  return context
}
