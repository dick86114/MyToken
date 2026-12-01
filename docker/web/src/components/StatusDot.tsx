import type { CSSProperties } from 'react'

export function StatusDot({
  color,
  pulse = false,
  size = 8,
  className = '',
}: {
  color: string
  pulse?: boolean
  size?: number
  className?: string
}) {
  const style: CSSProperties = { background: color, width: size, height: size }
  return (
    <span
      aria-hidden="true"
      className={`inline-block shrink-0 rounded-full ${pulse ? 'live-dot' : ''} ${className}`}
      style={style}
    />
  )
}
