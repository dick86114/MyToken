import { useAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import { useTheme } from '../theme/ThemeProvider'
import { formatClock } from '../utils/time'
import { StatusDot } from './StatusDot'

function streamLabel(mock: boolean, status: string): string {
  if (mock) return '演示数据'
  if (status === 'open') return '实时已连接'
  if (status === 'connecting') return '连接中'
  if (status === 'reconnecting') return '重连中'
  return '未连接'
}

export function StatusBar() {
  const { palette, mode } = useTheme()
  const { streamStatus, nextRefreshSeconds } = useSummary()
  const { mock } = useAuth()
  const dotColor = mock
    ? palette.accent
    : streamStatus === 'open'
      ? mode === 'dark'
        ? '#45B48B'
        : '#2F9E78'
      : streamStatus === 'offline'
        ? '#E15B5B'
        : '#D9932E'

  return (
    <footer
      className="flex shrink-0 items-center justify-between gap-3 border-t border-line px-3 py-1.5 text-xs"
      style={{ background: palette.sidebar, color: palette.sub }}
    >
      <span className="inline-flex min-w-0 items-center gap-1.5">
        <StatusDot color={dotColor} pulse={!mock && streamStatus === 'open'} />
        <span className="truncate">{streamLabel(mock, streamStatus)}</span>
      </span>
      <span className="inline-flex shrink-0 items-center gap-1.5">
        <span>下次同步</span>
        <span className="font-mono font-semibold tabular-nums" style={{ color: palette.ink }}>
          {formatClock(nextRefreshSeconds)}
        </span>
      </span>
    </footer>
  )
}
