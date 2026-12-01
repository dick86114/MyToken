import { useState, type FormEvent } from 'react'
import { useAuth } from '../auth/AuthProvider'
import { useTheme } from '../theme/ThemeProvider'

const inputClass =
  'h-9 w-full rounded-xl border border-line bg-tile px-3 text-sm text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

export function LoginPage() {
  const { palette } = useTheme()
  const { state, error: authError, login, setup, mock } = useAuth()
  const isSetup = state === 'setup'
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [localError, setLocalError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  const error = localError ?? authError

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setLocalError(null)
    if (isSetup) {
      if (password.length < 8) {
        setLocalError('密码至少 8 个字符')
        return
      }
      if (password !== confirmation) {
        setLocalError('两次输入的密码不一致')
        return
      }
    } else if (!password) {
      setLocalError('请输入密码')
      return
    }
    setSubmitting(true)
    try {
      if (isSetup) await setup(password)
      else await login(password)
    } catch {
      // AuthProvider surfaces the message through authError.
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div
      className="flex min-h-[100dvh] items-center justify-center p-4"
      style={{
        background: `linear-gradient(180deg, ${palette.washTop} 0%, ${palette.bg} 28%, ${palette.washBot} 100%)`,
        color: palette.ink,
      }}
    >
      <div
        className="w-full max-w-sm rounded-2xl border border-line p-5 shadow-xl"
        style={{ background: palette.card }}
      >
        <div className="mb-5 flex items-center gap-2.5">
          <span
            className="flex h-8 w-8 items-center justify-center rounded-xl text-xs font-bold"
            style={{ background: palette.badgeBg, color: palette.badgeFg }}
          >
            MT
          </span>
          <div className="text-sm font-bold leading-tight">MyToken</div>
        </div>

        <form className="space-y-3" onSubmit={(event) => void onSubmit(event)}>
          <div className="space-y-1">
            <label htmlFor="password" className="text-xs" style={{ color: palette.sub }}>
              {isSetup ? '设置密码' : '密码'}
            </label>
            <input
              id="password"
              type="password"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              autoComplete={isSetup ? 'new-password' : 'current-password'}
              autoFocus
              className={inputClass}
            />
          </div>

          {isSetup ? (
            <div className="space-y-1">
              <label htmlFor="password-confirmation" className="text-xs" style={{ color: palette.sub }}>
                确认密码
              </label>
              <input
                id="password-confirmation"
                type="password"
                value={confirmation}
                onChange={(event) => setConfirmation(event.target.value)}
                autoComplete="new-password"
                className={inputClass}
              />
            </div>
          ) : null}

          {error ? (
            <div className="break-words text-xs" style={{ color: '#E15B5B' }} role="alert">
              {error}
            </div>
          ) : null}

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-xl px-3 py-2 text-xs font-semibold text-white transition-opacity disabled:opacity-50"
            style={{ background: palette.accent }}
          >
            {submitting ? '请稍候' : isSetup ? '设置密码' : '登录'}
          </button>
        </form>

        {mock ? (
          <div className="mt-3 text-xs" style={{ color: palette.sub }}>
            演示数据
          </div>
        ) : null}
      </div>
    </div>
  )
}

export function SplashScreen() {
  const { palette } = useTheme()
  return (
    <div
      className="flex min-h-[100dvh] items-center justify-center"
      style={{ background: palette.bg }}
    >
      <span
        className="flex h-10 w-10 animate-pulse items-center justify-center rounded-xl text-xs font-bold"
        style={{ background: palette.badgeBg, color: palette.badgeFg }}
        aria-label="MyToken"
      >
        MT
      </span>
    </div>
  )
}
