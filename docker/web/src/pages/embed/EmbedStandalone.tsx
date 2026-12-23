import { useEffect, useMemo, useRef, useState } from 'react'
import { api } from '../../api/client'
import {
  DEFAULT_EMBED_OPTIONS,
  normalizeEmbedOptions,
  parseEmbedSearch,
  readEmbedToken,
} from '../../api/embed'
import type { EmbedOptions, SummaryResponse } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import { PublicBoard } from './PublicBoard'

interface InjectedEmbedConfig {
  options?: unknown
}

interface InjectedShareConfig {
  theme?: unknown
  mode?: unknown
  hideBalance?: unknown
}

declare global {
  interface Window {
    __MYTOKEN_EMBED__?: InjectedEmbedConfig
    __MYTOKEN_SHARE__?: InjectedShareConfig
  }
}

const SHARE_DEFAULTS: EmbedOptions = {
  ...DEFAULT_EMBED_OPTIONS,
  cols: 2,
  density: 'full',
  transparent: false,
  ids: [],
}

export function readEmbedOptions(): EmbedOptions {
  if (typeof window === 'undefined') return DEFAULT_EMBED_OPTIONS
  const injected = window.__MYTOKEN_EMBED__?.options
  if (injected !== undefined) return normalizeEmbedOptions(injected)
  // Vite dev and old shells have no injected config; the query is canonical.
  return parseEmbedSearch(window.location.search)
}

export function readShareToken(): string {
  if (typeof window === 'undefined') return ''
  const match = /^\/share\/([^/]+)/.exec(window.location.pathname)
  if (!match) return ''
  try {
    return decodeURIComponent(match[1])
  } catch {
    return match[1]
  }
}

export function readShareOptions(): EmbedOptions {
  if (typeof window === 'undefined') return SHARE_DEFAULTS
  const injected = window.__MYTOKEN_SHARE__
  return normalizeEmbedOptions(
    {
      theme: injected?.theme,
      mode: injected?.mode,
      hideBalance: injected?.hideBalance,
    },
    SHARE_DEFAULTS,
  )
}

function usePublicSummary(
  loader: (signal: AbortSignal) => Promise<SummaryResponse>,
  key: string,
): { summary: SummaryResponse | null; error: string | null } {
  const loaderRef = useRef(loader)
  loaderRef.current = loader
  const [summary, setSummary] = useState<SummaryResponse | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let disposed = false
    let controller: AbortController | null = null

    const load = () => {
      controller?.abort()
      const current = new AbortController()
      controller = current
      loaderRef
        .current(current.signal)
        .then((next) => {
          if (disposed || current.signal.aborted) return
          setSummary(next)
          setError(null)
        })
        .catch((cause: unknown) => {
          if (disposed || current.signal.aborted) return
          if (cause instanceof DOMException && cause.name === 'AbortError') return
          setError(describeApiError(cause))
        })
    }

    const onVisibility = () => {
      if (document.visibilityState === 'visible') load()
    }
    load()
    const timer = window.setInterval(load, 30_000)
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      disposed = true
      controller?.abort()
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisibility)
    }
  }, [key])

  return { summary, error }
}

export function EmbedStandalone() {
  const options = useMemo(() => readEmbedOptions(), [])
  const token = useMemo(
    () => (typeof window === 'undefined' ? '' : readEmbedToken(window.location.search)),
    [],
  )
  const { summary, error } = usePublicSummary(
    (signal) => api.getEmbedSummary(options, signal, token),
    JSON.stringify(options),
  )
  return (
    <ThemeProvider
      forcedTheme={options.theme}
      forcedMode={options.mode}
      forcedDensity={options.density}
      forcedBackgroundMaterial="solid"
      persist={false}
    >
      <PublicBoard options={options} summary={summary} error={error} />
    </ThemeProvider>
  )
}

export function ShareStandalone() {
  const token = useMemo(() => readShareToken(), [])
  const options = useMemo(() => readShareOptions(), [])
  const { summary, error } = usePublicSummary(
    (signal) => api.getShareSummary(token, signal),
    token,
  )
  return (
    <ThemeProvider
      forcedTheme={options.theme}
      forcedMode={options.mode}
      forcedBackgroundMaterial="solid"
      persist={false}
    >
      <PublicBoard options={options} summary={summary} error={error} />
    </ThemeProvider>
  )
}
