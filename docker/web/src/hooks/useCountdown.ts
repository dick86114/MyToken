import { useEffect, useState } from 'react'
import { secondsUntil, type Timestamp } from '../utils/time'

/** Seconds until `target`, refreshed every second. Null target → null. */
export function useCountdown(target: Timestamp): number | null {
  const [seconds, setSeconds] = useState<number | null>(() => secondsUntil(target))

  useEffect(() => {
    setSeconds(secondsUntil(target))
    if (target === null || target === undefined) return
    const timer = window.setInterval(() => {
      setSeconds(secondsUntil(target))
    }, 1000)
    return () => window.clearInterval(timer)
  }, [target])

  return seconds
}
