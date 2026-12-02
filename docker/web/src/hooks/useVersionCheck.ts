import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type { VersionInfo } from '../api/types'

let cachedResult: VersionInfo | null | undefined
let inFlight: Promise<VersionInfo | null> | null = null

/** Clears the module cache between unit tests. */
export function resetVersionCheckCache(): void {
  cachedResult = undefined
  inFlight = null
}

/**
 * Fetches the server's Docker Hub version check once per page session. A failed
 * check is cached as null so the chrome never retries or blocks the dashboard.
 */
export function useVersionCheck(): VersionInfo | null {
  const [info, setInfo] = useState<VersionInfo | null>(cachedResult ?? null)

  useEffect(() => {
    if (cachedResult !== undefined) {
      setInfo(cachedResult)
      return
    }
    let cancelled = false
    if (!inFlight) {
      inFlight = api.getVersionCheck().catch(() => null)
    }
    inFlight
      .then((next) => {
        cachedResult = next
        if (!cancelled) setInfo(next)
      })
      .finally(() => {
        inFlight = null
      })
    return () => {
      cancelled = true
    }
  }, [])

  return info
}
