import { useEffect, useState } from 'react'
import { useAppearance } from '../ui/hooks/useAppearance'
import { useRuntimeState } from '../ui/hooks/useRuntimeState'
import { BrandLogo } from '../ui/assets/BrandLogo'
import { DataSourceSection } from './DataSourceSection'
import { CredentialsSection } from './CredentialsSection'
import { ToolbarIconSection } from './ToolbarIconSection'
import { AppearanceAlertsSection } from './AppearanceAlertsSection'

type NavKey = 'datasource' | 'credentials' | 'toolbar' | 'appearance'
type Group = 'manage' | 'preferences'

function groupOf(section: NavKey): Group {
  return section === 'datasource' || section === 'credentials' ? 'manage' : 'preferences'
}

const PAGE_TITLE: Record<Group, string> = {
  manage: '数据源与凭证管理',
  preferences: '工具栏图标与外观提醒',
}

export function OptionsApp() {
  const hook = useRuntimeState()
  const { state } = hook
  useAppearance(state.settings.appearance)
  const [section, setSection] = useState<NavKey>('datasource')

  useEffect(() => {
    const fromQuery = new URLSearchParams(window.location.search).get('section')
    if (
      fromQuery === 'datasource' ||
      fromQuery === 'credentials' ||
      fromQuery === 'toolbar' ||
      fromQuery === 'appearance'
    ) {
      setSection(fromQuery)
    }
  }, [])

  const group = groupOf(section)

  return (
    <div className="mt-app-options">
      <div className="mt-options-shell">
        <aside className="mt-options-nav">
          <div>
            <div className="mt-options-brand">
              <BrandLogo size={34} />
              <div>
                <div className="mt-options-brand-title">MyToken</div>
                <div className="mt-options-brand-sub">Chrome 扩展设置</div>
              </div>
            </div>
            <nav className="mt-nav-list" aria-label="设置导航">
              <NavItem
                active={section === 'datasource'}
                label="数据源与连接"
                onClick={() => setSection('datasource')}
                icon={<DataSourceIcon />}
              />
              <NavItem
                active={section === 'credentials'}
                label="凭证管理"
                onClick={() => setSection('credentials')}
                icon={<KeyIcon />}
              />
              <NavItem
                active={section === 'toolbar'}
                label="工具栏图标"
                onClick={() => setSection('toolbar')}
                icon={<GaugeIcon />}
              />
              <NavItem
                active={section === 'appearance'}
                label="外观与提醒"
                onClick={() => setSection('appearance')}
                icon={<AppearanceIcon />}
              />
            </nav>
          </div>
          <div className="mt-nav-foot">
            所有设置项修改后实时生效，无需手动点击保存。
            <br />
            不注入任何网页内容脚本。
          </div>
        </aside>

        <main className="mt-options-main">
          <header className="mt-options-page-head">
            <h1 className="mt-options-h1">{PAGE_TITLE[group]}</h1>
            <span className="mt-options-hint">所有变更实时生效 · 本地配置已同步</span>
          </header>

          {group === 'manage' ? (
            <>
              <DataSourceSection hook={hook} />
              <CredentialsSection hook={hook} />
            </>
          ) : (
            <>
              <ToolbarIconSection hook={hook} />
              <AppearanceAlertsSection hook={hook} />
            </>
          )}
        </main>
      </div>
    </div>
  )
}

function NavItem({
  active,
  label,
  onClick,
  icon,
}: {
  active: boolean
  label: string
  onClick: () => void
  icon: React.ReactNode
}) {
  return (
    <button
      type="button"
      className="mt-nav-item"
      aria-current={active ? 'page' : undefined}
      onClick={onClick}
    >
      {icon}
      {label}
    </button>
  )
}

function DataSourceIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <rect x="2" y="2.5" width="12" height="4" rx="1.2" stroke="currentColor" strokeWidth="1.3" />
      <rect x="2" y="9.5" width="12" height="4" rx="1.2" stroke="currentColor" strokeWidth="1.3" />
      <circle cx="4.5" cy="4.5" r="0.8" fill="currentColor" />
      <circle cx="4.5" cy="11.5" r="0.8" fill="currentColor" />
    </svg>
  )
}

function KeyIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="5.4" cy="6.2" r="2.7" stroke="currentColor" strokeWidth="1.3" />
      <path d="M7.4 8.2 13 13.8M10.3 11.1l1.4-1.4M12 12.8l1.3-1.3" stroke="currentColor" strokeWidth="1.3" strokeLinecap="round" />
    </svg>
  )
}

function GaugeIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M2.6 11.4a5.9 5.9 0 1 1 10.8 0" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" />
      <path d="M8 8.3l2.6-2.1" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" />
      <circle cx="8" cy="8.4" r="0.9" fill="currentColor" />
    </svg>
  )
}

function AppearanceIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="5.6" stroke="currentColor" strokeWidth="1.3" />
      <path d="M8 2.4v11.2" stroke="currentColor" strokeWidth="1.3" />
      <path d="M8 2.4a5.6 5.6 0 0 1 0 11.2Z" fill="currentColor" opacity="0.85" />
    </svg>
  )
}
