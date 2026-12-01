import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'

/** Apple exponential-decay momentum projection (WWDC Designing Fluid Interfaces). */
export function project(initialVelocityPxPerSec: number, decelerationRate = 0.998): number {
  return ((initialVelocityPxPerSec / 1000) * decelerationRate) / (1 - decelerationRate)
}

/** Progressive rubber-band resistance beyond a drag boundary. */
export function rubberband(overshoot: number, dimension: number, constant = 0.55): number {
  const safeDim = Math.max(1, dimension)
  return (overshoot * safeDim * constant) / (safeDim + constant * Math.abs(overshoot))
}

export interface SpringBottomSheetProps {
  open: boolean
  onClose: () => void
  ariaLabel?: string
  children: ReactNode
}

interface MoveSample {
  y: number
  t: number
}

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || !window.matchMedia) return false
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

export function SpringBottomSheet({
  open,
  onClose,
  ariaLabel = '底部抽屉',
  children,
}: SpringBottomSheetProps) {
  const [rendered, setRendered] = useState(open)
  const panelRef = useRef<HTMLDivElement>(null)
  const scrimRef = useRef<HTMLDivElement>(null)
  const yRef = useRef(0)
  const velRef = useRef(0)
  const rafRef = useRef<number | null>(null)
  const draggingRef = useRef(false)
  const dragStartClientYRef = useRef(0)
  const dragStartYRef = useRef(0)
  const historyRef = useRef<MoveSample[]>([])

  const sheetHeight = useCallback(() => {
    const measured = panelRef.current?.getBoundingClientRect().height ?? 0
    return Math.max(320, measured || 580)
  }, [])

  const applyTransform = useCallback(
    (y: number) => {
      yRef.current = y
      const panel = panelRef.current
      const scrim = scrimRef.current
      if (panel) panel.style.transform = `translateY(${y.toFixed(2)}px)`
      if (scrim) {
        const h = sheetHeight()
        const progress = Math.max(0, Math.min(1, 1 - y / h))
        scrim.style.opacity = String(progress)
      }
    },
    [sheetHeight],
  )

  const cancelAnimation = useCallback(() => {
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current)
      rafRef.current = null
    }
  }, [])

  const animateSpring = useCallback(
    (
      targetY: number,
      initialVelocity = 0,
      dampingRatio = 1.0,
      response = 0.34,
      onDone?: () => void,
    ) => {
      cancelAnimation()
      if (prefersReducedMotion() || typeof requestAnimationFrame === 'undefined') {
        velRef.current = 0
        applyTransform(targetY)
        onDone?.()
        return
      }

      const omega = (2 * Math.PI) / response
      const stiffness = omega * omega
      const damping = 2 * dampingRatio * omega
      if (initialVelocity !== 0) velRef.current = initialVelocity
      let lastTs = performance.now()

      const step = (now: number) => {
        const dt = Math.min(0.032, (now - lastTs) / 1000)
        lastTs = now
        if (dt > 0) {
          const force = -stiffness * (yRef.current - targetY)
          const damper = -damping * velRef.current
          velRef.current += (force + damper) * dt
          applyTransform(yRef.current + velRef.current * dt)
        }
        if (Math.abs(yRef.current - targetY) < 0.6 && Math.abs(velRef.current) < 8) {
          velRef.current = 0
          applyTransform(targetY)
          rafRef.current = null
          onDone?.()
          return
        }
        rafRef.current = requestAnimationFrame(step)
      }
      rafRef.current = requestAnimationFrame(step)
    },
    [applyTransform, cancelAnimation],
  )

  useEffect(() => {
    if (open) setRendered(true)
  }, [open])

  useEffect(() => {
    if (!rendered) return
    if (open) {
      const h = sheetHeight()
      if (yRef.current <= 0) applyTransform(h)
      animateSpring(0, 0, 1.0, 0.34)
    } else {
      const h = sheetHeight()
      animateSpring(h + 24, 0, 1.0, 0.28, () => {
        setRendered(false)
      })
    }
    return () => cancelAnimation()
  }, [open, rendered, sheetHeight, applyTransform, animateSpring, cancelAnimation])

  useEffect(() => {
    if (!open) return
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => {
      document.body.style.overflow = previousOverflow
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [open, onClose])

  if (!rendered) return null

  return (
    <div className="fixed inset-0 z-50">
      <div
        ref={scrimRef}
        className="absolute inset-0 bg-[var(--mt-scrim)] transition-opacity"
        onClick={onClose}
        aria-hidden="true"
      />
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-label={ariaLabel}
        className="bottom-sheet-panel absolute inset-x-0 bottom-0 flex max-h-[86dvh] min-h-[360px] flex-col overflow-hidden rounded-t-[22px] border-t border-[var(--mt-chrome-edge)]"
        style={{ willChange: 'transform', touchAction: 'none' }}
      >
        <div
          className="flex shrink-0 cursor-grab justify-center py-2.5 active:cursor-grabbing"
          onPointerDown={(event) => {
            cancelAnimation()
            draggingRef.current = true
            try {
              event.currentTarget.setPointerCapture(event.pointerId)
            } catch {
              // Synthetic pointer events in tests may omit capture support.
            }
            dragStartClientYRef.current = event.clientY
            dragStartYRef.current = yRef.current
            historyRef.current = [{ y: event.clientY, t: performance.now() }]
          }}
          onPointerMove={(event) => {
            if (!draggingRef.current) return
            const dy = event.clientY - dragStartClientYRef.current
            let nextY = dragStartYRef.current + dy
            if (nextY < 0) {
              nextY = -rubberband(Math.abs(nextY), sheetHeight(), 0.55)
            }
            applyTransform(nextY)
            const now = performance.now()
            historyRef.current.push({ y: event.clientY, t: now })
            if (historyRef.current.length > 5) historyRef.current.shift()
          }}
          onPointerUp={() => {
            if (!draggingRef.current) return
            draggingRef.current = false
            const samples = historyRef.current
            let velocity = 0
            if (samples.length >= 2) {
              const first = samples[0]
              const last = samples[samples.length - 1]
              const dt = (last.t - first.t) / 1000
              if (dt > 0.004) velocity = (last.y - first.y) / dt
            }
            const h = sheetHeight()
            const projected = yRef.current + project(velocity, 0.998)
            if (projected > h * 0.42) {
              animateSpring(h + 24, velocity, 0.82, 0.3, () => {
                setRendered(false)
                onClose()
              })
            } else {
              animateSpring(0, velocity, 0.82, 0.34)
            }
          }}
          onPointerCancel={() => {
            if (!draggingRef.current) return
            draggingRef.current = false
            animateSpring(0, 0, 0.82, 0.34)
          }}
        >
          <span
            aria-hidden="true"
            className="h-1 w-9 rounded-full"
            style={{ background: 'var(--mt-border-strong)' }}
          />
        </div>
        <div className="flex min-h-0 flex-1 flex-col overflow-hidden">{children}</div>
      </div>
    </div>
  )
}
