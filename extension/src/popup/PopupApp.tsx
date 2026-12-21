import { useEffect, useMemo, useRef, useState } from 'react'
import type { DragEvent } from 'react'
import { useAppearance } from '../ui/hooks/useAppearance'
import { useRuntimeState, type RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { AccountCard } from '../ui/components/AccountCard'
import { orderedCredentials } from '../domain/health'
import { PROVIDERS } from '../domain/capabilities'
import { OnboardingView } from './OnboardingView'
import { ToolbarHeader } from './ToolbarHeader'
import { StatusFooter } from './StatusFooter'
import { commitReorderedDisplayOrder, isPopupDragReorderEnabled } from './reorder'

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
  const hook = useRuntimeState({ pollMs: 5000 })
  return <PopupView hook={hook} />
}

export interface PopupViewProps {
  hook: RuntimeStateHook
  /** Initial provider filter; production starts on 'all'. */
  initialFilter?: string
}

export function PopupView({ hook, initialFilter = 'all' }: PopupViewProps) {
  const { state, reload, request } = hook
  useAppearance(state.settings.appearance)
  const [filter, setFilter] = useState(initialFilter)
  const [activeHost, setActiveHost] = useState('')
  const [refreshing, setRefreshing] = useState(false)
  const [cooldownSeconds, setCooldownSeconds] = useState(state.docker.cooldownRemainingSeconds)
  const [dragId, setDragId] = useState<string | null>(null)
  const [dropTargetId, setDropTargetId] = useState<string | null>(null)
  const [optimisticOrder, setOptimisticOrder] = useState<string[] | null>(null)
  const dragIdRef = useRef<string | null>(null)
  const committingRef = useRef(false)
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

  const allCredentials = useMemo(
    () => orderedCredentials(state.credentials, optimisticOrder ?? state.displayOrder),
    [state.credentials, state.displayOrder, optimisticOrder],
  )
  const credentials = useMemo(
    () => allCredentials.filter((credential) => credential.isEnabled),
    [allCredentials],
  )
  const visible = filter === 'all' ? credentials : credentials.filter((credential) => credential.providerId === filter)
  const reorderEnabled = isPopupDragReorderEnabled(state.mode, filter, visible.length)
  const thresholds = {
    warning: state.settings.warningThreshold,
    critical: state.settings.criticalThreshold,
  }

  useEffect(() => {
    if (reorderEnabled) return
    dragIdRef.current = null
    setDragId(null)
    setDropTargetId(null)
  }, [reorderEnabled])

  async function refresh(): Promise<void> {
    setRefreshing(true)
    await request(state.mode === 'docker' ? { type: 'refreshDocker' } : { type: 'refresh' })
    setRefreshing(false)
  }

  function handleDragStart(event: DragEvent<HTMLDivElement>, id: string): void {
    if (!reorderEnabled) {
      event.preventDefault()
      return
    }
    dragIdRef.current = id
    setDragId(id)
    setDropTargetId(null)
    if (event.dataTransfer) {
      event.dataTransfer.effectAllowed = 'move'
      event.dataTransfer.setData('text/plain', id)
    }
  }

  function handleDragOver(event: DragEvent<HTMLDivElement>, id: string): void {
    if (!reorderEnabled || !dragIdRef.current) return
    event.preventDefault()
    if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
    setDropTargetId((current) => {
      if (id === dragIdRef.current) return null
      return current === id ? current : id
    })
  }

  function cancelDrag(): void {
    dragIdRef.current = null
    setDragId(null)
    setDropTargetId(null)
  }

  async function handleDrop(event: DragEvent<HTMLDivElement>, targetId: string): Promise<void> {
    event.preventDefault()
    const draggedId = dragIdRef.current
    cancelDrag()
    if (!reorderEnabled || !draggedId || committingRef.current) return
    committingRef.current = true
    try {
      await commitReorderedDisplayOrder({
        currentFull: allCredentials.map((credential) => credential.id),
        visibleIds: visible.map((credential) => credential.id),
        draggedId,
        targetId,
        onOptimisticOrder: setOptimisticOrder,
        reload,
      })
    } finally {
      committingRef.current = false
    }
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
            const dragging = dragId === credential.id
            const dropTarget = dragId !== null && dragId !== credential.id && dropTargetId === credential.id
            const dragProps = reorderEnabled
              ? {
                  draggable: true,
                  onDragStart: (event: DragEvent<HTMLDivElement>) => handleDragStart(event, credential.id),
                  onDragEnd: cancelDrag,
                  onDragOver: (event: DragEvent<HTMLDivElement>) => handleDragOver(event, credential.id),
                  onDrop: (event: DragEvent<HTMLDivElement>) => {
                    void handleDrop(event, credential.id)
                  },
                }
              : {}
            return (
              <div
                key={credential.id}
                className="mt-popup-card-drag"
                data-dragging={dragging ? 'true' : 'false'}
                data-drop={dropTarget ? 'true' : 'false'}
                {...dragProps}
              >
                <AccountCard
                  credential={credential}
                  snapshot={snapshot}
                  thresholds={thresholds}
                  mode={state.mode === 'docker' ? 'docker' : 'standalone'}
                  activeTabMatch={isActive}
                />
              </div>
            )
          })}
        </div>
        <StatusFooter state={state} inUseCount={credentials.length} cooldownSeconds={cooldownSeconds} />
      </div>
    </div>
  )
}
