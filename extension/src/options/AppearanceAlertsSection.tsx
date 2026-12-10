import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import type { Appearance } from '../domain/types'
import { Segmented } from '../ui/components/Segmented'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'
import { FocusRingGauge } from '../ui/components/FocusRingGauge'
import { TickProgressBar } from '../ui/components/TickProgressBar'

const APPEARANCES: Array<{ value: Appearance; title: string; sub: string }> = [
  { value: 'system', title: '跟随系统', sub: '自动切换浅/深色' },
  { value: 'light', title: '浅色', sub: '柔和白 #F5F6F8' },
  { value: 'dark', title: '深色', sub: '碳灰 #121418' },
]

function AppearancePreview({ appearance }: { appearance: Appearance }) {
  if (appearance === 'system') {
    return (
      <span
        className="mt-appearance-preview"
        style={{ background: 'linear-gradient(135deg, #F5F6F8 0 50%, #121418 50% 100%)' }}
      />
    )
  }
  const light = appearance === 'light'
  return (
    <span className="mt-appearance-preview" style={{ background: light ? '#F5F6F8' : '#121418' }}>
      <span style={{ background: light ? '#FFFFFF' : '#1B1E24' }} />
      <span style={{ background: light ? '#F2F4F7' : '#20242C' }} />
    </span>
  )
}

function ThresholdSample({
  percent,
  label,
  tone,
}: {
  percent: number
  label: string
  tone: 'normal' | 'warning' | 'critical'
}) {
  return (
    <div className="mt-threshold-sample">
      <FocusRingGauge percent={percent} tone={tone} size={30} />
      <div style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column', gap: 3 }}>
        <div className="mt-tick-head">
          <span className="mt-tick-label">{label}</span>
          <span className="mt-tick-val">{percent}%</span>
        </div>
        <TickProgressBar percent={percent} tone={tone} height={7} />
      </div>
    </div>
  )
}

export function AppearanceAlertsSection({ hook }: { hook: RuntimeStateHook }) {
  const { state, updateSettings } = hook
  const settings = state.settings

  return (
    <section className="mt-opt-section">
      <div className="mt-opt-sec-head">
        <h2 className="mt-opt-sec-title">4. 外观与提醒</h2>
        <span className="mt-opt-sec-sub">默认发行版样式（无多配色与材质）· 实时阈值滑块与原生通知策略</span>
      </div>

      <div className="mt-settings-rows">
        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">外观模式</div>
            <div className="mt-setting-desc">V1 仅保留柔和白（浅色）与碳灰（深色）默认样式，支持跟随系统。</div>
          </div>
          <div className="mt-appearance-cards">
            {APPEARANCES.map((option) => (
              <button
                key={option.value}
                type="button"
                className="mt-appearance-card"
                aria-pressed={settings.appearance === option.value}
                onClick={() => void updateSettings({ appearance: option.value })}
              >
                <span className="mt-appearance-card-body">
                  <span className="mt-appearance-title">{option.title}</span>
                  <span className="mt-appearance-sub">{option.sub}</span>
                </span>
                <AppearancePreview appearance={option.value} />
              </button>
            ))}
          </div>
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">定时刷新与异常熔断</div>
            <div className="mt-setting-desc">
              失败保留上次成功数据并在下一次定时刷新重试；401/403 自动熔断暂停并提示更新凭证。
              429 优先遵循 Retry-After，否则按 2m → 5m → 15m → 30m 冷却。
            </div>
          </div>
          <div className="mt-inline" style={{ flexWrap: 'wrap' }}>
            <Segmented
              ariaLabel="刷新间隔"
              value={String(settings.refreshMinutes)}
              options={[
                { value: '1', label: '1 分钟' },
                { value: '5', label: '5 分钟' },
                { value: '15', label: '15 分钟' },
                { value: '30', label: '30 分钟' },
                { value: '60', label: '60 分钟' },
              ]}
              onChange={(value) => void updateSettings({ refreshMinutes: Number(value) })}
            />
          </div>
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">警告与临界阈值</div>
            <div className="mt-setting-desc">
              拖动滑块实时更新全部告警（默认 80%）与临界（默认 95%）区间判定。
            </div>
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
            <div className="mt-slider-row">
              <span className="mt-tick-label" style={{ minWidth: 30, color: 'var(--mt-warn)', fontWeight: 600 }}>
                警告
              </span>
              <input
                className="mt-range"
                type="range"
                min={0}
                max={100}
                step={1}
                value={settings.warningThreshold}
                aria-label="警告阈值"
                onChange={(event) => {
                  const warning = Number(event.target.value)
                  void updateSettings({
                    warningThreshold: warning,
                    criticalThreshold: Math.max(warning, settings.criticalThreshold),
                  })
                }}
              />
              <span className="mt-slider-val mt-tnum">{settings.warningThreshold}% 已用</span>
            </div>
            <div className="mt-slider-row">
              <span className="mt-tick-label" style={{ minWidth: 30, color: 'var(--mt-crit)', fontWeight: 600 }}>
                临界
              </span>
              <input
                className="mt-range"
                type="range"
                min={0}
                max={100}
                step={1}
                value={settings.criticalThreshold}
                aria-label="临界阈值"
                onChange={(event) => {
                  const critical = Number(event.target.value)
                  void updateSettings({
                    criticalThreshold: critical,
                    warningThreshold: Math.min(settings.warningThreshold, critical),
                  })
                }}
              />
              <span className="mt-slider-val mt-tnum">{settings.criticalThreshold}% 已用</span>
            </div>
            <div className="mt-threshold-preview-row">
              <ThresholdSample percent={35} label="正常区间" tone="normal" />
              <ThresholdSample
                percent={Math.min(100, settings.warningThreshold + 8)}
                label="警告区间"
                tone="warning"
              />
              <ThresholdSample
                percent={Math.min(100, Math.max(settings.warningThreshold, settings.criticalThreshold + 3))}
                label="临界区间"
                tone="critical"
              />
            </div>
          </div>
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">浏览器原生通知</div>
            <div className="mt-setting-desc">
              通过 chrome.notifications 推送超阈值与凭证熔断通知，支持夜间免打扰。
            </div>
          </div>
          <div className="mt-inline" style={{ flexWrap: 'wrap', gap: 14 }}>
            <span className="mt-toggle-row">
              <ToggleSwitch
                checked={settings.notificationsEnabled}
                label="启用通知"
                onChange={(checked) => void updateSettings({ notificationsEnabled: checked })}
              />
              <span className="mt-field-hint">启用通知</span>
            </span>
            <span className="mt-toggle-row">
              <ToggleSwitch
                checked={settings.quietHoursEnabled}
                label="免打扰"
                onChange={(checked) => void updateSettings({ quietHoursEnabled: checked })}
              />
              <span className="mt-field-hint">免打扰</span>
            </span>
            <span className="mt-quiet-inputs">
              <input
                className="mt-input mt-tnum"
                type="time"
                value={settings.quietStart}
                aria-label="免打扰开始时间"
                onChange={(event) => void updateSettings({ quietStart: event.target.value })}
              />
              <span className="mt-field-hint">—</span>
              <input
                className="mt-input mt-tnum"
                type="time"
                value={settings.quietEnd}
                aria-label="免打扰结束时间"
                onChange={(event) => void updateSettings({ quietEnd: event.target.value })}
              />
            </span>
          </div>
        </div>
      </div>
    </section>
  )
}
