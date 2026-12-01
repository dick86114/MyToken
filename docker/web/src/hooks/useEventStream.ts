import { useEffect, useRef, useState } from 'react'
import { api, MOCK_ENABLED } from '../api/client'

export type StreamStatus = 'connecting' | 'open' | 'reconnecting' | 'offline' | 'mock'

export interface EventStreamState {
  status: StreamStatus
  lastEventAt: number | null
}

const NAMED_EVENTS = [
  'ready',
  'snapshot_updated',
  'snapshot',
  'alert_fired',
  'alert',
  'sync_status',
  'sync',
  'refresh',
]

/**
 * GET /api/v1/events SSE with bounded exponential reconnect. Mock mode never
 * opens a connection and reports `mock`, so the UI cannot imply live data.
 */
export function useEventStream(
  enabled: boolean,
  onEvent: (type: string, data: unknown) => void,
): EventStreamState {
  const onEventRef = useRef(onEvent)
  onEventRef.current = onEvent
  const [status, setStatus] = useState<StreamStatus>(MOCK_ENABLED ? 'mock' : 'offline')
  const [lastEventAt, setLastEventAt] = useState<number | null>(null)

  useEffect(() => {
    if (MOCK_ENABLED) {
      setStatus('mock')
      return
    }
    if (!enabled || typeof EventSource === 'undefined') {
      setStatus('offline')
      return
    }

    let disposed = false
    let source: EventSource | null = null
    let retryTimer: number | null = null
    let attempt = 0

    const handle = (type: string, raw: string) => {
      let data: unknown = raw
      if (typeof raw === 'string' && raw.length > 0) {
        try {
          data = JSON.parse(raw) as unknown
        } catch {
          data = raw
        }
      }
      setLastEventAt(Date.now())
      onEventRef.current(type, data)
    }

    const scheduleReconnect = () => {
      if (disposed) return
      source?.close()
      source = null
      attempt += 1
      setStatus('reconnecting')
      const delay = Math.min(30_000, 1_000 * 2 ** Math.min(attempt - 1, 5))
      retryTimer = window.setTimeout(connect, delay)
    }

    const connect = () => {
      if (disposed) return
      setStatus(attempt === 0 ? 'connecting' : 'reconnecting')
      try {
        source = new EventSource(api.eventStreamUrl(), { withCredentials: true })
      } catch {
        scheduleReconnect()
        return
      }
      source.onopen = () => {
        attempt = 0
        setStatus('open')
      }
      source.onmessage = (event) => handle('message', event.data)
      for (const name of NAMED_EVENTS) {
        source.addEventListener(name, ((event: MessageEvent) => {
          handle(name, event.data)
        }) as EventListener)
      }
      source.onerror = () => {
        scheduleReconnect()
      }
    }

    connect()

    return () => {
      disposed = true
      if (retryTimer !== null) window.clearTimeout(retryTimer)
      source?.close()
      source = null
    }
  }, [enabled])

  return { status, lastEventAt }
}
