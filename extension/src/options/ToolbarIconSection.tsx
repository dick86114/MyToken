import { useEffect, useRef } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'
import { renderIconToCanvas, type GaugeTone } from '../icon/renderer'
import { isAutoSwitchEnabled, RECOVERY_MARGIN } from '../icon/autoSwitch'
import { mostUrgentCredential, gaugeMetric } from '../domain/health'
import type { IconColorScheme, MenuBarDisplayStyle } from '../domain/types'
import { useSystemPrefersDark } from '../ui/hooks/useAppearance'
import { iconThemeIsDark } from '../icon/theme'

const STYLE_LABEL: Record<MenuBarDisplayStyle, string> = {
  ring: '270° 聚焦环',
  number: '实心数字',
  bar: '竖向进度条',
}

function IconPreview({
  size,
  style,
  percent,
  tone,
  hideUnits,
  dark,
}: {
  size: 16 | 32
  style: MenuBarDisplayStyle
  percent: number
  tone: GaugeTone
  hideUnits: boolean
  dark: boolean
}) {
  const ref = useRef<HTMLCanvasElement>(null)
  useEffect(() => {
    if (!ref.current) return
    renderIconToCanvas(ref.current, {
      size,
      style,
      percent,
      tone,
      dark,
      numberText: `${Math.round(percent)}${hideUnits ? '' : '%'}`,
    })
  }, [size, style, percent, tone, hideUnits, dark])
  return <canvas ref={ref} width={size} height={size} style={{ width: size, height: size }} />
}

export function ToolbarIconSection({ hook }: { hook: RuntimeStateHook }) {
  const { state, updateSettings } = hook
  // The preview mirrors the icon palette, which follows the icon scheme
  // preference (system by default), not the settings-page appearance.
  const systemDark = useSystemPrefersDark()
  const dark = iconThemeIsDark(
    state.settings.iconColorScheme ?? 'system',
    systemDark,
  )
  const thresholds = {
    warning: state.settings.warningThreshold,
    critical: state.settings.criticalThreshold,
  }
  const urgent =
    (state.settings.pinnedCredentialId
      ? state.credentials.find((credential) => credential.id === state.settings.pinnedCredentialId)
      : null) ??
    mostUrgentCredential(state.credentials, state.snapshots, thresholds)
  const snapshot = urgent ? state.snapshots[urgent.id] : undefined
  const percent = snapshot ? gaugeMetric(snapshot.metrics)?.usedPercent ?? 0 : 82
  const autoActive =
    isAutoSwitchEnabled(state.settings.autoSwitchThreshold) &&
    percent >= state.settings.autoSwitchThreshold
  const displayStyle: MenuBarDisplayStyle =
    state.settings.menuBarStyle === 'number' || autoActive ? 'number' : state.settings.menuBarStyle
  const tone: GaugeTone =
    percent >= thresholds.critical ? 'critical' : percent >= thresholds.warning ? 'warning' : 'normal'

  return (
    <section className="mt-opt-section">
      <div className="mt-live-toolbar-strip">
        <div className="mt-preview-canvas-row">
          <span className="mt-icon-preview-box" data-size="16">
            <IconPreview size={16} style={displayStyle} percent={percent} tone={tone} hideUnits={state.settings.hideUnits} dark={dark} />
          </span>
          <span className="mt-icon-preview-box" data-size="32">
            <IconPreview size={32} style={displayStyle} percent={percent} tone={tone} hideUnits={state.settings.hideUnits} dark={dark} />
          </span>
          <div className="mt-preview-meta">
            <span className="mt-preview-title">{urgent ? urgent.name : '新增凭证后显示'}</span>
            <span className="mt-preview-sub">
              {STYLE_LABEL[displayStyle]} · 已用 {Math.round(percent)}%
            </span>
          </div>
        </div>
        <div className="mt-preview-samples">
          <span className="mt-preview-sample">
            <IconPreview size={16} style="ring" percent={82} tone="normal" hideUnits={state.settings.hideUnits} dark={dark} />
            聚焦环
          </span>
          <span className="mt-preview-sample">
            <IconPreview size={16} style="bar" percent={55} tone="warning" hideUnits={state.settings.hideUnits} dark={dark} />
            竖向进度条
          </span>
          <span className="mt-preview-sample">
            <IconPreview size={16} style="number" percent={96} tone="critical" hideUnits={state.settings.hideUnits} dark={dark} />
            实心数字
          </span>
        </div>
      </div>

      <div className="mt-settings-rows">
        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">钉选显示对象</div>
            <div className="mt-setting-desc">默认自动追踪剩余最少或最先告警的凭证。</div>
          </div>
          <div className="mt-inline" style={{ flexWrap: 'wrap' }}>
            <Segmented
              ariaLabel="钉选显示对象"
              value={state.settings.pinnedCredentialId ? 'pinned' : 'auto'}
              options={[
                { value: 'auto', label: '自动最紧迫凭证' },
                { value: 'pinned', label: '指定单一凭证' },
              ]}
              onChange={(value) =>
                void updateSettings({
                  pinnedCredentialId:
                    value === 'auto' ? null : (state.settings.pinnedCredentialId ?? state.credentials[0]?.id ?? null),
                })
              }
            />
            <select
              className="mt-input mt-input-compact"
              style={{ width: 220 }}
              value={state.settings.pinnedCredentialId ?? ''}
              disabled={!state.settings.pinnedCredentialId}
              onChange={(event) => void updateSettings({ pinnedCredentialId: event.target.value || null })}
            >
              <option value="">自动选择</option>
              {state.credentials.map((credential) => (
                <option key={credential.id} value={credential.id}>
                  {credential.name}
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">默认显示样式</div>
          </div>
          <Segmented
            ariaLabel="默认显示样式"
            value={state.settings.menuBarStyle}
            options={[
              { value: 'ring', label: '270° 聚焦环' },
              { value: 'number', label: '实心数字' },
              { value: 'bar', label: '竖向进度条' },
            ]}
            onChange={(value) => void updateSettings({ menuBarStyle: value })}
          />
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">图标配色</div>
            <div className="mt-setting-desc">
              Chrome 未提供工具栏主题 API，默认按系统主题近似（深色主题白字、浅色主题黑字）；可手动指定。
            </div>
          </div>
          <Segmented
            ariaLabel="图标配色"
            value={state.settings.iconColorScheme ?? 'system'}
            options={[
              { value: 'system', label: '跟随系统' },
              { value: 'light', label: '浅色' },
              { value: 'dark', label: '深色' },
            ]}
            onChange={(value) => void updateSettings({ iconColorScheme: value as IconColorScheme })}
          />
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">告警自动切数字阈值</div>
            <div className="mt-setting-desc">
              达到阈值时切为数字，回落超过 {RECOVERY_MARGIN} 个百分点后恢复；0% 关闭。
            </div>
          </div>
          <div className="mt-slider-row">
            <input
              className="mt-range"
              type="range"
              min={0}
              max={100}
              step={1}
              value={state.settings.autoSwitchThreshold}
              aria-label="告警自动切数字阈值"
              onChange={(event) => void updateSettings({ autoSwitchThreshold: Number(event.target.value) })}
            />
            <span className="mt-slider-val mt-tnum">
              {state.settings.autoSwitchThreshold === 0 ? '已关闭' : `已用 ${state.settings.autoSwitchThreshold}%`}
            </span>
          </div>
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">隐藏单位</div>
          </div>
          <div className="mt-toggle-row">
            <ToggleSwitch
              checked={state.settings.hideUnits}
              label="隐藏单位"
              onChange={(checked) => void updateSettings({ hideUnits: checked })}
            />
          </div>
        </div>
      </div>
    </section>
  )
}
