import { useTheme } from '../theme/ThemeProvider'

export interface SegmentedOption<T extends string> {
  value: T
  label: string
}

export function Segmented<T extends string>({
  options,
  value,
  onChange,
  ariaLabel,
  className = '',
}: {
  options: ReadonlyArray<SegmentedOption<T>>
  value: T
  onChange: (value: T) => void
  ariaLabel: string
  className?: string
}) {
  const { palette } = useTheme()
  return (
    <div
      role="group"
      aria-label={ariaLabel}
      className={`inline-flex shrink-0 items-center rounded-xl border border-line bg-tile p-0.5 text-xs ${className}`}
    >
      {options.map((option) => {
        const active = option.value === value
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={active}
            onClick={() => onChange(option.value)}
            className="rounded-[9px] px-2.5 py-1 font-medium transition-colors"
            style={
              active
                ? { background: palette.card, color: palette.ink, fontWeight: 600 }
                : { color: palette.sub }
            }
          >
            {option.label}
          </button>
        )
      })}
    </div>
  )
}
