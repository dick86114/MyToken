import { useEffect, useState } from 'react'

export type ViewportProfile = '16:9' | '4:3' | '1:1' | '3:4' | '9:16'

/**
 * Classifies viewport dimensions into the five spatial skeletons from the
 * Apple Design layout spec:
 * - 9:16 (< 640px wide): mobile portrait sticky topbar + bottom 5-tab bar + SpringBottomSheet
 * - 3:4  (640–899px wide portrait): tablet portrait floating top nav + horizontal split cards
 * - 1:1  (square/foldable around 900x900): compact 64px rail + floating rounded Glass Drawer
 * - 4:3  (classic 1024x768 desktop/landscape tablet): 64px rail + right edge Glass Drawer
 * - 16:9 (>= 1200px wide): expandable sidebar + docked Inspector
 */
export function classifyViewport(width: number, height: number): ViewportProfile {
  const safeWidth = Math.max(1, width)
  const safeHeight = Math.max(1, height)
  const ratio = safeWidth / safeHeight

  if (safeWidth < 640) return '9:16'
  if (safeWidth < 900 && ratio <= 0.85) return '3:4'
  if (safeWidth < 1000 || (ratio > 0.85 && ratio <= 1.15 && safeWidth < 1200)) return '1:1'
  if (safeWidth >= 1200) return '16:9'
  return '4:3'
}

export function useViewportProfile(): ViewportProfile {
  const [profile, setProfile] = useState<ViewportProfile>(() => {
    if (typeof window === 'undefined') return '16:9'
    return classifyViewport(window.innerWidth, window.innerHeight)
  })

  useEffect(() => {
    const update = () => {
      const next = classifyViewport(window.innerWidth, window.innerHeight)
      setProfile((current) => (current === next ? current : next))
    }
    update()
    window.addEventListener('resize', update)
    return () => window.removeEventListener('resize', update)
  }, [])

  return profile
}
