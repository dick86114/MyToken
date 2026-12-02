import type { AlertChannelDelivery, AlertHistoryEntry } from '../../api/types'
import { useTheme } from '../../theme/ThemeProvider'
import { formatDateTime } from '../../utils/time'

const POLICY_REASONS: Record<string, string> = {
  quiet_hours: '安静时段',
  cooldown: '规则冷却',
  global_cooldown: '全局冷却',
}

const STATUS_LABELS: Record<string, string> = {
  sent: '已送达',
  suppressed: '已抑制',
  failed: '失败',
}

export function deliveryReason(delivery: AlertChannelDelivery): string | null {
  if (delivery.status === 'sent' || !delivery.error) return null
  const reason = POLICY_REASONS[delivery.error] ?? delivery.error
  return delivery.name ? `${delivery.name} ${reason}` : reason
}

export function HistorySection({
  entries,
  loading,
  alertingAccountCount = 0,
}: {
  entries: AlertHistoryEntry[]
  loading: boolean
  alertingAccountCount?: number
}) {
  const { palette, mode } = useTheme()
  const green = mode === 'dark' ? '#45B48B' : '#2F9E78'

  return (
    <section
      className="min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
        投递记录
      </h3>

      {loading ? (
        <p className="text-xs" style={{ color: palette.sub }}>
          读取中
        </p>
      ) : entries.length === 0 ? (
        <div className="space-y-2">
          {alertingAccountCount > 0 ? (
            <div
              className="rounded-xl border border-line px-3 py-2 text-xs"
              style={{
                background: 'var(--mt-warn-soft)',
                borderColor: 'rgba(201, 131, 27, 0.28)',
                color: palette.ink,
              }}
              role="status"
            >
              当前有{' '}
              <span className="font-mono font-semibold tabular-nums">{alertingAccountCount}</span>{' '}
              个账号处于高用量/异常状态；配置通知渠道与触发规则后将在此记录告警与推送历史。
            </div>
          ) : null}
          <p className="text-xs" style={{ color: palette.sub }}>
            暂无记录
          </p>
        </div>
      ) : (
        <div className="space-y-2">
          {entries.map((entry) => {
            const severityColor =
              entry.severity === 'critical'
                ? '#E15B5B'
                : entry.severity === 'warning'
                  ? '#D9932E'
                  : green
            const statusColor =
              entry.status === 'failed'
                ? '#E15B5B'
                : entry.status === 'suppressed'
                  ? '#D9932E'
                  : green
            const reasons = entry.channels
              .map(deliveryReason)
              .filter((reason): reason is string => Boolean(reason))
            const channelNames = entry.channels
              .filter((channel) => channel.status !== 'suppressed')
              .map((channel) => channel.name || channel.type)
              .join(' · ')
            return (
              <div
                key={entry.id}
                className="rounded-xl border border-line p-2.5"
                style={{ background: palette.tile }}
              >
                <div className="flex items-baseline justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-1.5">
                    <span
                      className="h-1.5 w-1.5 shrink-0 rounded-full"
                      style={{ background: severityColor }}
                    />
                    <span className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
                      {entry.credentialName || entry.credentialId}
                    </span>
                    <span className="shrink-0 font-mono text-xs" style={{ color: palette.sub }}>
                      {formatDateTime(entry.firedAt)}
                    </span>
                  </div>
                  <span className="shrink-0 text-xs font-medium" style={{ color: statusColor }}>
                    {STATUS_LABELS[entry.status] ?? entry.status}
                  </span>
                </div>
                <div className="mt-1 text-xs" style={{ color: palette.ink }}>
                  {entry.message}
                </div>
                <div className="mt-1 flex flex-wrap items-baseline justify-between gap-x-2 gap-y-0.5 text-xs">
                  <span style={{ color: palette.sub }}>{channelNames || '—'}</span>
                  {reasons.length > 0 ? (
                    <span style={{ color: '#E15B5B' }}>{reasons.join(' · ')}</span>
                  ) : null}
                </div>
              </div>
            )
          })}
        </div>
      )}
    </section>
  )
}
