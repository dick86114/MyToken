import { useEffect, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import { Segmented } from '../components/Segmented'
import { PasswordSection } from './settings/PasswordSection'
import { THEMES, THEME_IDS } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'

type SaveState = 'idle' | 'saving' | 'saved' | 'local' | 'error'

function Section({
  title,
  children,
}: {
  title: string
  children: ReactNode
}) {
  const { palette } = useTheme()
  return (
    <section
      className="space-y-2.5 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
        {title}
      </h3>
      {children}
    </section>
  )
}

export function SettingsPage() {
  const { palette, mode, themeId, setThemeId, appearance, setAppearance, density, setDensity } =
    useTheme()
  const [saveState, setSaveState] = useState<SaveState>('idle')
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    setSaveState((current) => (current === 'saving' ? current : 'idle'))
    setError(null)
  }, [themeId, appearance, density])

  async function save() {
    setSaveState('saving')
    setError(null)
    try {
      await api.saveSettings({ theme: themeId, appearance, density })
      setSaveState('saved')
    } catch (cause) {
      // Backends without the settings write route (404/405/501) fall back to
      // the preference ThemeProvider already stored locally. Other failures
      // surface the error; the local preference stays active either way.
      if (cause instanceof ApiError && [404, 405, 501].includes(cause.status)) {
        setSaveState('local')
        return
      }
      setError(describeApiError(cause))
      setSaveState('error')
    }
  }

  const statusText =
    saveState === 'saving'
      ? '保存中'
      : saveState === 'saved'
        ? '已保存'
        : saveState === 'local'
          ? '已保存到本地'
          : saveState === 'error'
            ? (error ?? '保存失败')
            : null

  return (
    <div className="h-full overflow-y-auto">
      <div className="mx-auto max-w-3xl space-y-4 p-4">
        <h2 className="text-base font-bold tracking-tight" style={{ color: palette.ink }}>
          设置
        </h2>

        <Section title="外观">
          <Segmented
            ariaLabel="外观模式"
            value={appearance}
            onChange={setAppearance}
            options={[
              { value: 'system', label: '跟随系统' },
              { value: 'light', label: '浅色' },
              { value: 'dark', label: '深色' },
            ]}
          />
        </Section>

        <Section title="主题">
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {THEME_IDS.map((id) => {
              const theme = THEMES[id]
              const swatch = theme[mode]
              const active = id === themeId
              return (
                <button
                  key={id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setThemeId(id)}
                  className="flex items-center justify-between gap-3 rounded-xl border px-3 py-2.5 text-left transition-colors"
                  style={{
                    background: active ? `${swatch.accent}12` : swatch.tile,
                    borderColor: active ? swatch.accent : swatch.border,
                    boxShadow: active ? `0 0 0 1px ${swatch.accent}` : 'none',
                  }}
                >
                  <span className="min-w-0">
                    <span
                      className="block truncate text-xs font-semibold"
                      style={{ color: swatch.ink }}
                    >
                      {theme.name}
                    </span>
                    <span className="mt-1 flex items-center gap-1">
                      {[swatch.bg, swatch.card, swatch.accent, swatch.badgeBg].map((color, index) => (
                        <span
                          key={index}
                          className="h-3 w-3 rounded-full border border-black/10"
                          style={{ background: color }}
                        />
                      ))}
                    </span>
                  </span>
                  {active ? (
                    <span
                      className="shrink-0 text-xs font-semibold"
                      style={{ color: swatch.accent }}
                    >
                      ✓
                    </span>
                  ) : null}
                </button>
              )
            })}
          </div>
        </Section>

        <Section title="卡片密度">
          <Segmented
            ariaLabel="卡片密度"
            value={density}
            onChange={setDensity}
            options={[
              { value: 'full', label: '完整' },
              { value: 'compact', label: '简洁' },
            ]}
          />
        </Section>

        <div className="flex flex-wrap items-center justify-end gap-2">
          {statusText ? (
            <span
              className="text-xs"
              style={{ color: saveState === 'error' ? '#E15B5B' : palette.sub }}
              role="status"
            >
              {statusText}
            </span>
          ) : null}
          <button
            type="button"
            onClick={() => void save()}
            disabled={saveState === 'saving'}
            className="rounded-xl px-3 py-2 text-xs font-semibold text-white disabled:opacity-50"
            style={{ background: palette.accent }}
          >
            {saveState === 'saving' ? '保存中' : '保存'}
          </button>
        </div>

        <Section title="修改密码">
          <PasswordSection />
        </Section>
      </div>
    </div>
  )
}
