import type { ReactNode } from 'react'
import { useTheme } from '../../theme/ThemeProvider'

export function Field({
  label,
  badge,
  hint,
  error,
  children,
}: {
  label: string
  badge?: ReactNode
  hint?: string
  error?: string
  children: ReactNode
}) {
  const { palette } = useTheme()
  return (
    <label className="block min-w-0 space-y-1">
      <span className="flex items-center justify-between gap-2 text-xs" style={{ color: palette.sub }}>
        <span>{label}</span>
        {badge ? <span className="shrink-0">{badge}</span> : null}
      </span>
      {children}
      {hint ? (
        <span className="block text-xs" style={{ color: palette.sub }}>
          {hint}
        </span>
      ) : null}
      {error ? (
        <span className="block text-xs" style={{ color: 'var(--mt-crit)' }}>
          {error}
        </span>
      ) : null}
    </label>
  )
}

export function TextInput({
  value,
  onChange,
  placeholder,
  type = 'text',
  mono = false,
  disabled = false,
}: {
  value: string
  onChange: (value: string) => void
  placeholder?: string
  type?: 'text' | 'password' | 'number'
  mono?: boolean
  disabled?: boolean
}) {
  const { palette } = useTheme()
  return (
    <input
      type={type}
      value={value}
      disabled={disabled}
      placeholder={placeholder}
      onChange={(event) => onChange(event.target.value)}
      className={`h-9 w-full min-w-0 rounded-xl border border-line px-2.5 text-[13px] disabled:opacity-60 ${
        mono ? 'font-mono tabular-nums' : ''
      }`}
      style={{ background: palette.tile, color: palette.ink }}
    />
  )
}

export function SelectInput({
  value,
  onChange,
  options,
  disabled = false,
}: {
  value: string
  onChange: (value: string) => void
  options: Array<{ value: string; label: string }>
  disabled?: boolean
}) {
  const { palette } = useTheme()
  return (
    <select
      value={value}
      disabled={disabled}
      onChange={(event) => onChange(event.target.value)}
      className="h-9 w-full min-w-0 rounded-xl border border-line px-2.5 text-[13px] disabled:cursor-not-allowed disabled:opacity-60"
      style={{ background: palette.tile, color: palette.ink }}
    >
      {options.map((option) => (
        <option key={option.value} value={option.value}>
          {option.label}
        </option>
      ))}
    </select>
  )
}

export function Checkbox({
  checked,
  onChange,
  label,
}: {
  checked: boolean
  onChange: (checked: boolean) => void
  label: string
}) {
  const { palette } = useTheme()
  return (
    <label className="flex items-center gap-2 text-xs" style={{ color: palette.ink }}>
      <input
        type="checkbox"
        checked={checked}
        onChange={(event) => onChange(event.target.checked)}
        className="h-3.5 w-3.5"
        style={{ accentColor: palette.accent }}
      />
      <span>{label}</span>
    </label>
  )
}

export function ActionButton({
  children,
  onClick,
  tone = 'muted',
  type = 'button',
  disabled = false,
}: {
  children: ReactNode
  onClick?: () => void
  tone?: 'accent' | 'muted' | 'danger'
  type?: 'button' | 'submit'
  disabled?: boolean
}) {
  const { palette } = useTheme()
  const styles =
    tone === 'accent'
      ? { background: palette.accent, color: palette.accentFg, borderColor: palette.accent }
      : tone === 'danger'
        ? { background: palette.card, color: 'var(--mt-crit)', borderColor: palette.border }
        : { background: palette.card, color: palette.ink, borderColor: palette.border }
  return (
    <button
      type={type}
      disabled={disabled}
      onClick={onClick}
      className="rounded-lg border px-2.5 py-1 text-xs font-medium disabled:opacity-50"
      style={styles}
    >
      {children}
    </button>
  )
}
