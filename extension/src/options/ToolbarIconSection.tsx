import { useEffect, useRef } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'
import { renderIconToCanvas, type GaugeTone } from '../icon/renderer'
import { isAutoSwitchEnabled, RECOVERY_MARGIN } from '../icon/autoSwitch'
import { mostUrgentCredential, gaugeMetric } from '../domain/health'
import { useAppearance } from '../ui/hooks/useAppearance'

function IconPreview({
  size,
  style,
  percent,
  tone,
  hideUnits,
  dark,
}: {
  size: 16 | 32
  style: 'ring' | 'number'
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
  const mode = useAppearance(state.settings.appearance)
  const dark = mode === 'dark'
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
  const displayStyle = state.settings.menuBarStyle === 'number' || autoActive ? 'number' : 'ring'
  const tone: GaugeTone =
    percent >= thresholds.critical ? 'critical' : percent >= thresholds.warning ? 'warning' : 'normal'

  return (
    <section className="mt-opt-section">
      <div className="mt-opt-sec-head">
        <h2 className="mt-opt-sec-title">3. 工具栏图标</h2>
        <span className="mt-opt-sec-sub">
          实时联动预览 16×16 / 32×32 图标表现 · 告警自动切数字与回切滞回阈值 {RECOVERY_MARGIN}
        </span>
      </div>

      <div className="mt-live-toolbar-strip">
        <div className="mt-preview-canvas-row">
          <span className="mt-icon-preview-box" data-size="16">
            <IconPreview size={16} style={displayStyle} percent={percent} tone={tone} hideUnits={state.settings.hideUnits} dark={dark} />
          </span>
          <span className="mt-icon-preview-box" data-size="32">
            <IconPreview size={32} style={displayStyle} percent={percent} tone={tone} hideUnits={state.settings.hideUnits} dark={dark} />
          </span>
          <div className="mt-preview-meta">
            <span className="mt-preview-title">
              当前预览：{urgent ? urgent.name : '新增凭证后显示'}
            </span>
            <span className="mt-preview-sub">
              {snapshot
                ? `当前已用 ${Math.round(percent)}% · ${displayStyle === 'number' ? '数字模式' : '聚焦环'}`
                : '示例状态：已用 82% 聚焦环'}
            </span>
          </div>
        </div>
        <div className="mt-preview-samples">
          <span className="mt-preview-sample">
            <IconPreview size={16} style="ring" percent={82} tone="normal" hideUnits={state.settings.hideUnits} dark={dark} />
            已用 82%
          </span>
          <span className="mt-preview-sample">
            <IconPreview size={16} style="number" percent={14} tone="normal" hideUnits={state.settings.hideUnits} dark={dark} />
            已用 14%
          </span>
          <span className="mt-preview-sample">
            <IconPreview size={16} style="number" percent={4} tone="critical" hideUnits={state.settings.hideUnits} dark={dark} />
            已用 4%
          </span>
        </div>
      </div>

      <div className="mt-settings-rows">
        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">钉选显示对象</div>
            <div className="mt-setting-desc">
              默认自动追踪剩余最少或最先告警凭证，也可固定钉选单一凭证。
            </div>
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
            <div className="mt-setting-desc">常规状态下工具栏展示 270° 聚焦环微缩图标或直接显示数字。</div>
          </div>
          <Segmented
            ariaLabel="默认显示样式"
            value={state.settings.menuBarStyle}
            options={[
              { value: 'ring', label: '270° 聚焦环' },
              { value: 'number', label: '纯数字' },
            ]}
            onChange={(value) => void updateSettings({ menuBarStyle: value })}
          />
        </div>

        <div className="mt-setting-row">
          <div>
            <div className="mt-setting-key">告警自动切数字阈值</div>
            <div className="mt-setting-desc">
              已用量达到该阈值时从聚焦环切为数字；<strong>0% 即关闭</strong>；回落超过回切阈值{' '}
              {RECOVERY_MARGIN}（如 {Math.max(0, state.settings.autoSwitchThreshold - RECOVERY_MARGIN)}% 以下）
              再恢复聚焦环。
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
            <div className="mt-setting-key">隐藏单位总开关</div>
            <div className="mt-setting-desc">
              开启后工具栏数字隐藏货币符号与 %（如 16% → 16、¥36 → 36），小尺寸更易读。
            </div>
          </div>
          <div className="mt-toggle-row">
            <ToggleSwitch
              checked={state.settings.hideUnits}
              label="隐藏单位"
              onChange={(checked) => void updateSettings({ hideUnits: checked })}
            />
            <span className="mt-field-hint">
              {state.settings.hideUnits ? '当前隐藏单位' : `当前保留单位（${Math.round(percent)}%）`}
            </span>
          </div>
        </div>
      </div>
    </section>
  )
}
