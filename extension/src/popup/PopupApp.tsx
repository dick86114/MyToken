import { useEffect, useMemo, useRef, useState } from 'react'
import { useAppearance } from '../ui/hooks/useAppearance'
import { useRuntimeState } from '../ui/hooks/useRuntimeState'
import { AccountCard } from '../ui/components/AccountCard'
import { orderedCredentials } from '../domain/health'
import { PROVIDERS } from '../domain/capabilities'
import { OnboardingView } from './OnboardingView'
import { ToolbarHeader } from './ToolbarHeader'
import { StatusFooter } from './StatusFooter'

function hostnameOf(value: string | undefined): string {
  if (!value) return ''
  try {
    return new URL(value).host.toLowerCase()
  } catch {
    return ''
  }
}

function matchesHost(host: string, pattern: string): boolean {
  if (!pattern) return false
  const normalized = pattern.toLowerCase()
  return host === normalized || host.endsWith(`.${normalized}`)
}

export function PopupApp() {
  const { state, reload, request } = useRuntimeState({ pollMs: 5000 })
  useAppearance(state.settings.appearance)
  const [filter, setFilter] = useState('all')
  const [activeHost, setActiveHost] = useState('')
  const [refreshing, setRefreshing] = useState(false)
  const [cooldownSeconds, setCooldownSeconds] = useState(state.docker.cooldownRemainingSeconds)
  const cooldownBase = useRef({ value: state.docker.cooldownRemainingSeconds, at: Date.now() })

  useEffect(() => {
    cooldownBase.current = { value: state.docker.cooldownRemainingSeconds, at: Date.now() }
    setCooldownSeconds(state.docker.cooldownRemainingSeconds)
    if (state.docker.cooldownRemainingSeconds <= 0) return undefined
    const timer = window.setInterval(() => {
      const value = Math.max(
        0,
        cooldownBase.current.value - Math.floor((Date.now() - cooldownBase.current.at) / 1000),
      )
      setCooldownSeconds(value)
    }, 1000)
    return () => window.clearInterval(timer)
  }, [state.docker.cooldownRemainingSeconds])

  useEffect(() => {
    const preview = new URLSearchParams(window.location.search).get('tab')
    if (preview) {
      setActiveHost(preview.toLowerCase())
      return
    }
    if (typeof chrome === 'undefined' || !chrome.tabs?.query) return
    chrome.tabs
      .query({ active: true, currentWindow: true })
      .then((tabs) => {
        const url = tabs[0]?.url
        if (url) setActiveHost(hostnameOf(url))
      })
      .catch(() => undefined)
  }, [])

  const credentials = useMemo(
    () => orderedCredentials(state.credentials, state.displayOrder).filter((credential) => credential.isEnabled),
    [state.credentials, state.displayOrder],
  )
  const visible = filter === 'all' ? credentials : credentials.filter((credential) => credential.providerId === filter)
  const thresholds = {
    warning: state.settings.warningThreshold,
    critical: state.settings.criticalThreshold,
  }

  async function refresh(): Promise<void> {
    setRefreshing(true)
    await request(state.mode === 'docker' ? { type: 'refreshDocker' } : { type: 'refresh' })
    setRefreshing(false)
  }

  if (state.mode === 'unconfigured') {
    return <OnboardingView onDone={() => void reload()} />
  }

  return (
    <div className="mt-app-popup">
      <div className="mt-popup-frame">
        <ToolbarHeader
          state={state}
          credentials={credentials}
          filter={filter}
          onFilter={setFilter}
          onRefresh={() => void refresh()}
          refreshing={refreshing}
          cooldownSeconds={cooldownSeconds}
        />
        <div className="mt-popup-body">
          {visible.length === 0 && (
            <div className="mt-app-empty">
              <strong>暂无凭证</strong>
              <span>{filter === 'all' ? '在设置页新增供应商凭证后即可监控用量。' : '该供应商下没有在用凭证。'}</span>
            </div>
          )}
          {visible.map((credential) => {
            const snapshot = state.snapshots[credential.id]
            const hosts = [
              ...PROVIDERS[credential.providerId].siteHosts,
              hostnameOf(credential.metadata.baseURL),
              hostnameOf(credential.metadata.websiteURL),
            ].filter(Boolean)
            const isActive = Boolean(activeHost) && hosts.some((pattern) => matchesHost(activeHost, pattern))
            return (
              <AccountCard
                key={credential.id}
                credential={credential}
                snapshot={snapshot}
                thresholds={thresholds}
                mode={state.mode === 'docker' ? 'docker' : 'standalone'}
                activeTabMatch={isActive}
              />
            )
          })}
        </div>
        <StatusFooter state={state} inUseCount={credentials.length} cooldownSeconds={cooldownSeconds} />
      </div>
    </div>
  )
}
