import { useTheme } from '../theme/ThemeProvider'

export function ConnectionErrorPage({
  message,
  onRetry,
}: {
  message: string | null
  onRetry: () => void
}) {
  const { palette } = useTheme()
  return (
    <div
      className="flex min-h-[100dvh] items-center justify-center p-4"
      style={{ background: palette.bg, color: palette.ink }}
    >
      <div
        className="w-full max-w-sm space-y-3 rounded-2xl border border-line p-5 text-center"
        style={{ background: palette.card }}
      >
        <div className="text-sm font-bold">无法连接服务</div>
        <div className="text-xs" style={{ color: palette.sub }}>
          {message ?? '—'}
        </div>
        <button
          type="button"
          onClick={onRetry}
          className="w-full rounded-xl px-3 py-2 text-xs font-semibold"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          重试
        </button>
      </div>
    </div>
  )
}
