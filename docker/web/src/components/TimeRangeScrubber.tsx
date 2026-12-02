import { useEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react'
import { useTheme } from '../theme/ThemeProvider'
import {
  MAX_WINDOW_MINUTES,
  MIN_WINDOW_MINUTES,
  TIME_ANCHORS,
  clampWindowMinutes,
  formatWindowLabel,
  minutesToProgress,
  progressToMinutes,
} from '../utils/trends'

function rubberband(overshoot: number, dimension = 36, constant = 0.45): number {
  return (overshoot * dimension * constant) / (dimension + constant * Math.abs(overshoot))
}

export interface TimeRangeScrubberProps {
  value: number
  onChange: (minutes: number) => void
  onLiveChange?: (minutes: number) => void
  disabled?: boolean
}

export function TimeRangeScrubber({
  value,
  onChange,
  onLiveChange,
  disabled = false,
}: TimeRangeScrubberProps) {
  const { palette } = useTheme()
  const trackRef = useRef<HTMLDivElement>(null)
  const debounceTimerRef = useRef<number | null>(null)
  const lastCommittedRef = useRef<number>(clampWindowMinutes(value))
  const pointerIdRef = useRef<number | null>(null)

  const [dragging, setDragging] = useState(false)
  const [liveMinutes, setLiveMinutes] = useState<number>(() => clampWindowMinutes(value))
  const [overshootPx, setOvershootPx] = useState(0)

  useEffect(() => {
    const clamped = clampWindowMinutes(value)
    lastCommittedRef.current = clamped
    if (!dragging) {
      setLiveMinutes(clamped)
      setOvershootPx(0)
    }
  }, [value, dragging])

  useEffect(() => {
    return () => {
      if (debounceTimerRef.current !== null) {
        window.clearTimeout(debounceTimerRef.current)
      }
    }
  }, [])

  const clearDebounce = () => {
    if (debounceTimerRef.current !== null) {
      window.clearTimeout(debounceTimerRef.current)
      debounceTimerRef.current = null
    }
  }

  const commit = (minutes: number) => {
    clearDebounce()
    const next = clampWindowMinutes(minutes)
    setLiveMinutes(next)
    setOvershootPx(0)
    if (next !== lastCommittedRef.current) {
      lastCommittedRef.current = next
      onChange(next)
    }
  }

  const schedulePreviewCommit = (minutes: number) => {
    clearDebounce()
    debounceTimerRef.current = window.setTimeout(() => {
      debounceTimerRef.current = null
      if (minutes !== lastCommittedRef.current) {
        lastCommittedRef.current = minutes
        onChange(minutes)
      }
    }, 180)
  }

  const resolvePointer = (clientX: number): { minutes: number; overshoot: number } => {
    const track = trackRef.current
    if (!track) return { minutes: liveMinutes, overshoot: 0 }
    const rect = track.getBoundingClientRect()
    const width = Math.max(1, rect.width)
    const rawRatio = (clientX - rect.left) / width
    let overshoot = 0
    if (rawRatio < 0) {
      overshoot = -rubberband(Math.abs(rawRatio * width))
    } else if (rawRatio > 1) {
      overshoot = rubberband((rawRatio - 1) * width)
    }
    const clampedRatio = Math.max(0, Math.min(1, rawRatio))
    return {
      minutes: progressToMinutes(clampedRatio),
      overshoot,
    }
  }

  const handlePointerDown = (event: PointerEvent<HTMLDivElement>) => {
    if (disabled) return
    if (event.button !== 0 && event.pointerType === 'mouse') return
    event.preventDefault()
    pointerIdRef.current = event.pointerId
    if (event.currentTarget.setPointerCapture) {
      try {
        event.currentTarget.setPointerCapture(event.pointerId)
      } catch {
        // Synthetic events in unit tests may lack active pointer tracking.
      }
    }
    setDragging(true)
    const { minutes, overshoot } = resolvePointer(event.clientX)
    setLiveMinutes(minutes)
    setOvershootPx(overshoot)
    onLiveChange?.(minutes)
    schedulePreviewCommit(minutes)
  }

  const handlePointerMove = (event: PointerEvent<HTMLDivElement>) => {
    if (pointerIdRef.current !== event.pointerId) return
    const { minutes, overshoot } = resolvePointer(event.clientX)
    setLiveMinutes(minutes)
    setOvershootPx(overshoot)
    onLiveChange?.(minutes)
    schedulePreviewCommit(minutes)
  }

  const handlePointerFinish = (event: PointerEvent<HTMLDivElement>, cancelled = false) => {
    if (pointerIdRef.current !== event.pointerId) return
    pointerIdRef.current = null
    if (event.currentTarget.hasPointerCapture?.(event.pointerId)) {
      try {
        event.currentTarget.releasePointerCapture(event.pointerId)
      } catch {
        // Ignore already released capture.
      }
    }
    const { minutes } = resolvePointer(event.clientX)
    setDragging(false)
    setOvershootPx(0)
    if (cancelled) {
      clearDebounce()
      setLiveMinutes(lastCommittedRef.current)
      return
    }
    commit(minutes)
  }

  const handleKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (disabled) return
    const currentIndex = TIME_ANCHORS.findIndex((anchor) => anchor.minutes >= liveMinutes)
    const stepMinutes = liveMinutes < 120 ? 10 : liveMinutes < 1440 ? 60 : 720
    let next: number | null = null
    switch (event.key) {
      case 'ArrowLeft':
      case 'ArrowDown':
        next = clampWindowMinutes(liveMinutes - stepMinutes)
        break
      case 'ArrowRight':
      case 'ArrowUp':
        next = clampWindowMinutes(liveMinutes + stepMinutes)
        break
      case 'PageDown':
        next = TIME_ANCHORS[Math.max(0, (currentIndex <= 0 ? 1 : currentIndex) - 1)].minutes
        break
      case 'PageUp':
        next =
          TIME_ANCHORS[
            Math.min(TIME_ANCHORS.length - 1, currentIndex < 0 ? TIME_ANCHORS.length - 1 : currentIndex + 1)
          ].minutes
        break
      case 'Home':
        next = MIN_WINDOW_MINUTES
        break
      case 'End':
        next = MAX_WINDOW_MINUTES
        break
    }
    if (next !== null) {
      event.preventDefault()
      onLiveChange?.(next)
      commit(next)
    }
  }

  const progress = minutesToProgress(liveMinutes)
  const percent = progress * 100
  const bubbleLeft = `clamp(54px, ${percent.toFixed(2)}%, calc(100% - 54px))`
  const label = formatWindowLabel(liveMinutes)

  return (
    <div className="space-y-2 pt-1" data-testid="time-range-scrubber">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs font-medium" style={{ color: palette.sub }}>
          连续时间跨度（30 分钟 – 30 天）
        </span>
        <span
          className="inline-flex items-center gap-1.5 rounded-full border border-line px-2.5 py-0.5 font-mono text-xs font-semibold tabular-nums"
          style={{ background: palette.tile, color: palette.ink }}
          aria-live="polite"
        >
          <span
            aria-hidden="true"
            className="h-1.5 w-1.5 rounded-full"
            style={{ background: palette.accent }}
          />
          <span>{label}</span>
        </span>
      </div>

      <div className="relative pt-8">
        {/* Live floating glass bubble above thumb */}
        <div
          aria-hidden="true"
          className={`pointer-events-none absolute top-0 z-10 -translate-x-1/2 whitespace-nowrap rounded-full border border-line px-2.5 py-0.5 font-mono text-xs font-semibold tabular-nums ${
            dragging ? 'scale-105' : ''
          }`}
          style={{
            left: bubbleLeft,
            transform: `translateX(calc(-50% + ${overshootPx.toFixed(1)}px)) scale(${dragging ? 1.04 : 1})`,
            transition: dragging ? 'none' : 'left 180ms var(--mt-spring-ui), transform 180ms var(--mt-spring-ui)',
            background: dragging ? palette.accent : palette.popover,
            borderColor: dragging ? palette.accent : palette.borderStrong,
            color: dragging ? palette.accentFg : palette.ink,
          }}
        >
          {label}
        </div>

        {/* Direct-manipulation track */}
        <div
          ref={trackRef}
          role="slider"
          tabIndex={disabled ? -1 : 0}
          aria-label="趋势时间窗口"
          aria-valuemin={MIN_WINDOW_MINUTES}
          aria-valuemax={MAX_WINDOW_MINUTES}
          aria-valuenow={liveMinutes}
          aria-valuetext={label}
          aria-disabled={disabled}
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={(event) => handlePointerFinish(event, false)}
          onPointerCancel={(event) => handlePointerFinish(event, true)}
          onKeyDown={handleKeyDown}
          className="relative flex h-8 cursor-pointer select-none items-center touch-none focus-visible:outline-none"
        >
          {/* Track background */}
          <div
            className="relative h-2 w-full overflow-hidden rounded-full"
            style={{
              background: palette.tile,
              border: `1px solid ${palette.border}`,
            }}
          >
            {/* Active fill */}
            <div
              className="absolute inset-y-0 left-0 rounded-full"
              style={{
                width: `${percent.toFixed(2)}%`,
                background: palette.accent,
                opacity: dragging ? 0.92 : 0.78,
                transition: dragging ? 'none' : 'width 180ms var(--mt-spring-ui)',
              }}
            />
          </div>

          {/* Anchor tick notches */}
          {TIME_ANCHORS.map((anchor) => {
            const p = minutesToProgress(anchor.minutes) * 100
            const reached = anchor.minutes <= liveMinutes
            return (
              <span
                key={anchor.minutes}
                aria-hidden="true"
                className="pointer-events-none absolute top-1/2 h-2 w-0.5 -translate-x-1/2 -translate-y-1/2 rounded-full"
                style={{
                  left: `${p.toFixed(2)}%`,
                  background: reached ? 'rgba(255,255,255,0.55)' : palette.borderStrong,
                }}
              />
            )
          })}

          {/* Physical draggable thumb */}
          <span
            aria-hidden="true"
            className="pointer-events-none absolute top-1/2 z-10 h-5 w-5 rounded-full border-2"
            style={{
              left: `${percent.toFixed(2)}%`,
              transform: `translate(calc(-50% + ${overshootPx.toFixed(1)}px), -50%) scale(${dragging ? 1.15 : 1})`,
              transition: dragging ? 'none' : 'left 180ms var(--mt-spring-ui), transform 180ms var(--mt-spring-ui)',
              background: palette.card,
              borderColor: palette.accent,
              boxShadow: dragging ? `0 0 0 4px ${palette.accentSoft}` : `0 0 0 1px ${palette.border}`,
            }}
          />
        </div>
      </div>

      {/* Clickable anchor labels (>=12px, clean grid across all aspect ratios) */}
      <div className="grid grid-cols-4 gap-1 sm:grid-cols-8">
        {TIME_ANCHORS.map((anchor) => {
          const active = Math.abs(liveMinutes - anchor.minutes) <= 1
          return (
            <button
              key={anchor.minutes}
              type="button"
              disabled={disabled}
              aria-pressed={active}
              onClick={() => {
                onLiveChange?.(anchor.minutes)
                commit(anchor.minutes)
              }}
              className="h-7 rounded-lg border font-mono text-xs font-medium tabular-nums transition-colors disabled:opacity-50"
              style={{
                background: active ? palette.accentSoft : 'transparent',
                borderColor: active ? palette.accent : palette.border,
                color: active ? palette.accent : palette.sub,
                fontWeight: active ? 600 : 500,
              }}
            >
              {anchor.label}
            </button>
          )
        })}
      </div>
    </div>
  )
}
