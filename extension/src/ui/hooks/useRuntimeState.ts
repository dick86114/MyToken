import { useCallback, useEffect, useRef, useState } from 'react'
import {
  DEFAULT_RUNTIME_STATE,
  type ExtensionSettings,
  type RuntimeState,
} from '../../domain/types'
import { sendBackgroundMessage } from '../../domain/messages'

export interface RuntimeStateHook {
  state: RuntimeState
  loading: boolean
  error: string
  reload: () => Promise<void>
  updateSettings: (patch: Partial<ExtensionSettings>) => Promise<void>
  request: <T>(request: Parameters<typeof sendBackgroundMessage>[0]) => Promise<T | null>
}

/**
 * UI never touches secrets or providers: it reads a redacted runtime snapshot
 * from the service worker and re-reads whenever chrome.storage changes.
 */
export function useRuntimeState(options: { pollMs?: number } = {}): RuntimeStateHook {
  const [state, setState] = useState<RuntimeState>(DEFAULT_RUNTIME_STATE)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const mounted = useRef(true)

  const reload = useCallback(async () => {
    const response = await sendBackgroundMessage<RuntimeState>({ type: 'getState' })
    if (!mounted.current) return
    if (response.ok) {
      setState(response.data)
      setError('')
    } else {
      setError(response.error)
    }
    setLoading(false)
  }, [])

  useEffect(() => {
    mounted.current = true
    void reload()
    return () => {
      mounted.current = false
    }
  }, [reload])

  useEffect(() => {
    if (typeof chrome === 'undefined' || !chrome.storage?.onChanged) return
    const listener = () => {
      void reload()
    }
    chrome.storage.onChanged.addListener(listener)
    return () => chrome.storage.onChanged.removeListener(listener)
  }, [reload])

  useEffect(() => {
    if (!options.pollMs) return
    const timer = window.setInterval(() => void reload(), options.pollMs)
    return () => window.clearInterval(timer)
  }, [options.pollMs, reload])

  const request = useCallback(
    async <T,>(request: Parameters<typeof sendBackgroundMessage>[0]): Promise<T | null> => {
      const response = await sendBackgroundMessage<T>(request)
      if (response.ok) {
        await reload()
        return response.data
      }
      setError(response.error)
      return null
    },
    [reload],
  )

  const updateSettings = useCallback(
    async (patch: Partial<ExtensionSettings>) => {
      setState((current) => ({
        ...current,
        settings: { ...current.settings, ...patch },
      }))
      await request({ type: 'saveSettings', patch })
    },
    [request],
  )

  return { state, loading, error, reload, updateSettings, request }
}
