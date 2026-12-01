import { THEMES, THEME_IDS, type Appearance } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'

const APPEARANCE_OPTIONS: ReadonlyArray<{ value: Appearance; label: string }> = [
  { value: 'system', label: '系统' },
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' },
]

const selectClass =
  'h-8 max-w-[7.5rem] rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

export function ThemeControls() {
  const { themeId, setThemeId, appearance, setAppearance } = useTheme()

  return (
    <div className="flex shrink-0 items-center gap-1.5">
      <label className="sr-only" htmlFor="theme-select">
        主题
      </label>
      <select
        id="theme-select"
        className={selectClass}
        value={themeId}
        onChange={(event) => {
          const next = THEME_IDS.find((id) => id === event.target.value)
          if (next) setThemeId(next)
        }}
      >
        {THEME_IDS.map((id) => (
          <option key={id} value={id}>
            {THEMES[id].name}
          </option>
        ))}
      </select>

      <label className="sr-only" htmlFor="appearance-select">
        外观
      </label>
      <select
        id="appearance-select"
        className={selectClass}
        value={appearance}
        onChange={(event) => {
          const next = APPEARANCE_OPTIONS.find((option) => option.value === event.target.value)
          if (next) setAppearance(next.value)
        }}
      >
        {APPEARANCE_OPTIONS.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
    </div>
  )
}
