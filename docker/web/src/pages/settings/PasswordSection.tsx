import { useState, type FormEvent } from 'react'
import { api } from '../../api/client'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import { validatePasswordChange } from '../../utils/password'

const inputClass =
  'h-9 w-full rounded-xl border border-line bg-tile px-3 text-sm text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

type SubmitState = 'idle' | 'saving' | 'saved'

export function PasswordSection() {
  const { palette } = useTheme()
  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [state, setState] = useState<SubmitState>('idle')
  const [error, setError] = useState<string | null>(null)

  function edit(setter: (value: string) => void, value: string) {
    setter(value)
    setState((current) => (current === 'saving' ? current : 'idle'))
    setError(null)
  }

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const problem = validatePasswordChange({ currentPassword, newPassword, confirmation })
    if (problem) {
      setError(problem)
      setState('idle')
      return
    }
    setState('saving')
    setError(null)
    try {
      await api.changePassword(currentPassword, newPassword)
      setCurrentPassword('')
      setNewPassword('')
      setConfirmation('')
      setState('saved')
    } catch (cause) {
      setError(describeApiError(cause))
      setState('idle')
    }
  }

  return (
    <form className="space-y-3" onSubmit={(event) => void onSubmit(event)}>
      <div className="space-y-1">
        <label htmlFor="current-password" className="text-xs font-medium" style={{ color: palette.sub }}>
          当前密码
        </label>
        <input
          id="current-password"
          type="password"
          autoComplete="current-password"
          value={currentPassword}
          onChange={(event) => edit(setCurrentPassword, event.target.value)}
          className={inputClass}
        />
      </div>

      <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
        <div className="min-w-0 space-y-1">
          <label htmlFor="new-password" className="text-xs font-medium" style={{ color: palette.sub }}>
            新密码
          </label>
          <input
            id="new-password"
            type="password"
            autoComplete="new-password"
            value={newPassword}
            onChange={(event) => edit(setNewPassword, event.target.value)}
            className={inputClass}
          />
        </div>
        <div className="min-w-0 space-y-1">
          <label
            htmlFor="new-password-confirmation"
            className="text-xs font-medium"
            style={{ color: palette.sub }}
          >
            确认新密码
          </label>
          <input
            id="new-password-confirmation"
            type="password"
            autoComplete="new-password"
            value={confirmation}
            onChange={(event) => edit(setConfirmation, event.target.value)}
            className={inputClass}
          />
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-end gap-2">
        {error ? (
          <span className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
            {error}
          </span>
        ) : state === 'saved' ? (
          <span className="text-xs font-medium" style={{ color: 'var(--mt-ok)' }} role="status">
            密码已更新
          </span>
        ) : null}
        <button
          type="submit"
          disabled={state === 'saving'}
          className="rounded-xl px-3.5 py-2 text-xs font-semibold disabled:opacity-50"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          {state === 'saving' ? '更新中' : '更新密码'}
        </button>
      </div>
    </form>
  )
}
