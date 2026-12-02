import { useCallback, useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import type {
  AlertChannel,
  AlertChannelInput,
  AlertHistoryEntry,
  AlertRule,
  AlertRuleInput,
} from '../../api/types'
import { useSummary } from '../../data/SummaryProvider'
import { useEventStream } from '../../hooks/useEventStream'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import { isAlerting } from '../../utils/health'
import { buildRuleInput, ruleFormFromRule } from './alertsForm'
import { ChannelSection, type ChannelTestResult } from './ChannelSection'
import { HistorySection } from './HistorySection'
import { RuleSection } from './RuleSection'

export function AlertsPage() {
  const { palette } = useTheme()
  const { summary } = useSummary()
  const [channels, setChannels] = useState<AlertChannel[]>([])
  const [rules, setRules] = useState<AlertRule[]>([])
  const [history, setHistory] = useState<AlertHistoryEntry[]>([])
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [pageError, setPageError] = useState<string | null>(null)
  const [channelError, setChannelError] = useState<string | null>(null)
  const [ruleError, setRuleError] = useState<string | null>(null)
  const [testResults, setTestResults] = useState<Record<string, ChannelTestResult>>({})

  const reloadHistory = useCallback(async () => {
    try {
      setHistory(await api.listAlertHistory())
    } catch {
      // A transient history refresh failure keeps the current list visible.
    }
  }, [])

  useEffect(() => {
    let cancelled = false
    Promise.all([api.listAlertChannels(), api.listAlertRules(), api.listAlertHistory()])
      .then(([nextChannels, nextRules, nextHistory]) => {
        if (cancelled) return
        setChannels(nextChannels)
        setRules(nextRules)
        setHistory(nextHistory)
        setPageError(null)
      })
      .catch((cause) => {
        if (!cancelled) setPageError(describeApiError(cause))
      })
      .finally(() => {
        if (!cancelled) setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  useEventStream(true, (type) => {
    if (type === 'alert_fired' || type === 'alert') void reloadHistory()
  })

  const accounts = useMemo(
    () =>
      (summary?.accounts ?? []).map((account) => ({
        id: account.id,
        name: account.name,
        providerId: account.providerId,
        enabled: account.enabled,
      })),
    [summary],
  )
  const alertingAccountCount = useMemo(
    () =>
      (summary?.accounts ?? []).filter(
        (account) =>
          account.enabled !== false &&
          account.healthStatus !== 'disabled' &&
          isAlerting(account.healthStatus),
      ).length,
    [summary],
  )

  async function createChannel(input: AlertChannelInput): Promise<boolean> {
    setBusy(true)
    setChannelError(null)
    try {
      const channel = await api.createAlertChannel(input)
      setChannels((current) => [...current, channel])
      return true
    } catch (cause) {
      setChannelError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function updateChannel(id: string, input: AlertChannelInput): Promise<boolean> {
    setBusy(true)
    setChannelError(null)
    try {
      const channel = await api.updateAlertChannel(id, input)
      setChannels((current) => current.map((item) => (item.id === id ? channel : item)))
      return true
    } catch (cause) {
      setChannelError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function deleteChannel(id: string) {
    if (!window.confirm('删除该渠道后不再向它发送通知，继续？')) return
    setBusy(true)
    setChannelError(null)
    try {
      await api.deleteAlertChannel(id)
      setChannels((current) => current.filter((item) => item.id !== id))
    } catch (cause) {
      setChannelError(describeApiError(cause))
    } finally {
      setBusy(false)
    }
  }

  async function toggleChannel(channel: AlertChannel) {
    await updateChannel(channel.id, {
      type: channel.type,
      name: channel.name,
      enabled: !channel.enabled,
      config: {},
    })
  }

  async function testChannel(id: string) {
    setTestResults((current) => ({ ...current, [id]: { ok: true, message: '发送中' } }))
    try {
      await api.testAlertChannel(id)
      setTestResults((current) => ({ ...current, [id]: { ok: true, message: '已发送测试通知' } }))
    } catch (cause) {
      setTestResults((current) => ({ ...current, [id]: { ok: false, message: describeApiError(cause) } }))
    }
  }

  async function createRule(input: AlertRuleInput): Promise<boolean> {
    setBusy(true)
    setRuleError(null)
    try {
      const rule = await api.createAlertRule(input)
      setRules((current) => [...current, rule])
      return true
    } catch (cause) {
      setRuleError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function updateRule(id: string, input: AlertRuleInput): Promise<boolean> {
    setBusy(true)
    setRuleError(null)
    try {
      const rule = await api.updateAlertRule(id, input)
      setRules((current) => current.map((item) => (item.id === id ? rule : item)))
      return true
    } catch (cause) {
      setRuleError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function deleteRule(id: string) {
    if (!window.confirm('删除该规则后不再触发对应告警，继续？')) return
    setBusy(true)
    setRuleError(null)
    try {
      await api.deleteAlertRule(id)
      setRules((current) => current.filter((item) => item.id !== id))
    } catch (cause) {
      setRuleError(describeApiError(cause))
    } finally {
      setBusy(false)
    }
  }

  async function toggleRule(rule: AlertRule) {
    const form = ruleFormFromRule(rule)
    await updateRule(rule.id, buildRuleInput(rule.ruleType, { ...form, enabled: !rule.enabled }))
  }

  return (
    <div className="h-full min-w-0 overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <h2 className="type-title" style={{ color: palette.ink }}>
          告警中心
        </h2>

        {pageError ? (
          <p className="text-xs" style={{ color: '#E15B5B' }}>
            {pageError}
          </p>
        ) : null}

        <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
          <div className="min-w-0 space-y-4 lg:col-span-7">
            <ChannelSection
              channels={channels}
              busy={busy}
              error={channelError}
              testResults={testResults}
              onCreate={createChannel}
              onUpdate={updateChannel}
              onDelete={(id) => void deleteChannel(id)}
              onTest={(id) => void testChannel(id)}
              onToggle={(channel) => void toggleChannel(channel)}
            />
            <HistorySection
              entries={history}
              loading={loading}
              alertingAccountCount={alertingAccountCount}
            />
          </div>
          <div className="min-w-0 space-y-4 lg:col-span-5">
            <RuleSection
              rules={rules}
              accounts={accounts}
              busy={busy}
              error={ruleError}
              onCreate={createRule}
              onUpdate={updateRule}
              onDelete={(id) => void deleteRule(id)}
              onToggle={(rule) => void toggleRule(rule)}
            />
          </div>
        </div>
      </div>
    </div>
  )
}
