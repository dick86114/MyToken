import { useEffect, useState, type FormEvent } from 'react'
import { useAuth } from '../auth/AuthProvider'
import { loadLastUsername } from '../auth/lastUsername'
import { BrandLogo, AppVersionBadge } from '../components/BrandLogo'
import { useTheme } from '../theme/ThemeProvider'
import { validateUsername } from '../utils/username'

const inputClass =
  'h-9 w-full rounded-xl border border-line bg-tile px-3 text-sm text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

export function LoginPage() {
  const { palette } = useTheme()
  const { state, error: authError, login, setup, mock, version = null } = useAuth()
  const isSetup = state === 'setup'
  const [username, setUsername] = useState(() =>
    state === 'setup' ? 'admin' : loadLastUsername(),
  )
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [localError, setLocalError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  // A login attempt against an uninitialised instance flips the state to setup
  // in-place; fill the default admin name when entering the setup form.
  useEffect(() => {
    if (isSetup) setUsername('admin')
  }, [isSetup])

  const error = localError ?? authError

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setLocalError(null)
    const name = username.trim()
    if (isSetup) {
      if (name) {
        const usernameProblem = validateUsername(name)
        if (usernameProblem) {
          setLocalError(usernameProblem)
          return
        }
      }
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
      if (isSetup) await setup(password, name || undefined)
      else await login(password, name || undefined)
    } catch {
      // AuthProvider surfaces the message through authError.
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div
      className="app-canvas flex min-h-[100dvh] items-center justify-center p-4"
      style={{
        color: palette.ink,
      }}
    >
      <div
        className="surface-card w-full max-w-sm rounded-2xl border border-line p-6"
        style={{ background: palette.card }}
      >
        <div className="mb-5 flex items-center gap-3">
          <BrandLogo size={44} />
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <div className="type-title leading-tight" style={{ color: palette.ink }}>
                MyToken
              </div>
              <AppVersionBadge version={version} />
            </div>
            <div className="text-xs" style={{ color: palette.sub }}>
              多模型凭证与配额监控台
            </div>
          </div>
        </div>

        <form className="space-y-3.5" onSubmit={(event) => void onSubmit(event)}>
          <div className="space-y-1.5">
            <label htmlFor="username" className="text-xs font-medium" style={{ color: palette.sub }}>
              {isSetup ? '管理员用户名（账号）' : '用户名（账号）'}
            </label>
            <input
              id="username"
              name="username"
              type="text"
              value={username}
              onChange={(event) => setUsername(event.target.value)}
              autoComplete="username"
              autoCapitalize="none"
              autoCorrect="off"
              spellCheck={false}
              autoFocus={!isSetup && !username}
              placeholder={isSetup ? '默认 admin' : '留空兼容单管理员实例'}
              className={inputClass}
            />
            {isSetup ? (
              <p className="text-xs" style={{ color: palette.muted }}>
                3–32 位字母、数字、点、下划线或连字符，留空默认 admin
              </p>
            ) : (
              <p className="text-xs" style={{ color: palette.muted }}>
                多账号实例请填写；单管理员旧实例可留空
              </p>
            )}
          </div>

          <div className="space-y-1.5">
            <label htmlFor="password" className="text-xs font-medium" style={{ color: palette.sub }}>
              {isSetup ? '设置管理员密码' : '密码'}
            </label>
            <input
              id="password"
              type="password"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              autoComplete={isSetup ? 'new-password' : 'current-password'}
              autoFocus={isSetup || Boolean(username)}
              className={inputClass}
            />
          </div>

          {isSetup ? (
            <div className="space-y-1.5">
              <label
                htmlFor="password-confirmation"
                className="text-xs font-medium"
                style={{ color: palette.sub }}
              >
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
            <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
              {error}
            </div>
          ) : null}

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-xl px-3 py-2 text-[13px] font-semibold transition-opacity disabled:opacity-50"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            {submitting ? '请稍候' : isSetup ? '设置密码' : '登录控制台'}
          </button>
        </form>

        {mock ? (
          <div className="mt-3.5 text-xs" style={{ color: palette.sub }}>
            演示数据模式
          </div>
        ) : null}
      </div>
    </div>
  )
}

export function SplashScreen() {
  return (
    <div className="app-canvas flex min-h-[100dvh] items-center justify-center">
      <div className="logo-breathe" aria-label="MyToken">
        <BrandLogo size={44} />
      </div>
    </div>
  )
}
