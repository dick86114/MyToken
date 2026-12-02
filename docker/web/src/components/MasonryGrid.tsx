import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import type { ViewportProfile } from '../hooks/useViewportProfile'
import { distributeMasonryColumns, masonryColumnCount } from '../utils/masonry'

export interface MasonryGridProps<T> {
  items: T[]
  getKey: (item: T) => string
  estimateHeight: (item: T) => number
  profile: ViewportProfile
  inspectorOpen: boolean
  renderItem: (item: T) => ReactNode
}

function MasonryItemMeasure({
  itemKey,
  onHeight,
  children,
}: {
  itemKey: string
  onHeight: (key: string, height: number) => void
  children: ReactNode
}) {
  const ref = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const el = ref.current
    if (!el) return
    const report = () => {
      const h = Math.round(el.getBoundingClientRect().height)
      if (h > 0) onHeight(itemKey, h)
    }
    report()
    if (typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(report)
    observer.observe(el)
    return () => observer.disconnect()
  }, [itemKey, onHeight])

  return (
    <div ref={ref} className="w-full min-w-0">
      {children}
    </div>
  )
}

export function MasonryGrid<T>({
  items,
  getKey,
  estimateHeight,
  profile,
  inspectorOpen,
  renderItem,
}: MasonryGridProps<T>) {
  const containerRef = useRef<HTMLDivElement>(null)
  const [containerWidth, setContainerWidth] = useState(0)
  const [measuredHeights, setMeasuredHeights] = useState<Record<string, number>>({})

  useEffect(() => {
    const el = containerRef.current
    if (!el) return
    const update = () => {
      const next = Math.floor(el.clientWidth)
      setContainerWidth((prev) => (prev === next ? prev : next))
    }
    update()
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', update)
      return () => window.removeEventListener('resize', update)
    }
    const observer = new ResizeObserver(update)
    observer.observe(el)
    return () => observer.disconnect()
  }, [])

  const handleHeight = useCallback((key: string, height: number) => {
    setMeasuredHeights((current) => {
      const previous = current[key]
      if (previous !== undefined && Math.abs(previous - height) <= 12) {
        return current
      }
      return { ...current, [key]: height }
    })
  }, [])

  const columnCount = masonryColumnCount(containerWidth, profile, inspectorOpen)

  const columns = useMemo(
    () =>
      distributeMasonryColumns(items, columnCount, (item) => {
        const key = getKey(item)
        return measuredHeights[key] ?? estimateHeight(item)
      }),
    [items, columnCount, getKey, measuredHeights, estimateHeight],
  )

  if (columnCount === 1) {
    return (
      <div ref={containerRef} className="card-grid" data-columns={1}>
        {items.map((item) => (
          <MasonryItemMeasure key={getKey(item)} itemKey={getKey(item)} onHeight={handleHeight}>
            {renderItem(item)}
          </MasonryItemMeasure>
        ))}
      </div>
    )
  }

  return (
    <div
      ref={containerRef}
      className="masonry-grid grid items-start gap-3"
      data-columns={columnCount}
      style={{ gridTemplateColumns: `repeat(${columnCount}, minmax(0, 1fr))` }}
    >
      {columns.map((columnItems, colIndex) => (
        <div key={colIndex} className="flex min-w-0 flex-col gap-3">
          {columnItems.map((item) => {
            const key = getKey(item)
            return (
              <MasonryItemMeasure key={key} itemKey={key} onHeight={handleHeight}>
                {renderItem(item)}
              </MasonryItemMeasure>
            )
          })}
        </div>
      ))}
    </div>
  )
}
