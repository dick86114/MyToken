import { useId } from 'react'

export interface BrandLogoProps {
  size?: number
  className?: string
  ariaLabel?: string
}

/**
 * Faithful vector reproduction of the official MyToken product icon used across
 * macOS and Android (squircle dark titanium dial, blue M wing, white chamfered T,
 * 45° dial needle with center pivot hub, and opposing perimeter arcs).
 */
export function BrandLogo({ size = 28, className = '', ariaLabel = 'MyToken' }: BrandLogoProps) {
  const rawId = useId()
  const safeId = rawId.replace(/[^a-zA-Z0-9_-]/g, '')
  const bgId = `mt-logo-bg-${safeId}`
  const blueId = `mt-logo-blue-${safeId}`
  const arcId = `mt-logo-arc-${safeId}`

  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 64 64"
      fill="none"
      role="img"
      aria-label={ariaLabel}
      className={`shrink-0 ${className}`}
    >
      <defs>
        <linearGradient id={bgId} x1="32" y1="2" x2="32" y2="62" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#262E3B" />
          <stop offset="100%" stopColor="#1A212B" />
        </linearGradient>
        <linearGradient id={blueId} x1="18" y1="14" x2="33" y2="48" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#1DBBFF" />
          <stop offset="100%" stopColor="#0C6BFF" />
        </linearGradient>
        <linearGradient id={arcId} x1="50" y1="21" x2="32" y2="54" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#EEF2F7" />
          <stop offset="100%" stopColor="#778397" />
        </linearGradient>
      </defs>

      <rect
        x="2"
        y="2"
        width="60"
        height="60"
        rx="14.5"
        fill={`url(#${bgId})`}
        stroke="var(--mt-border-strong, rgba(255, 255, 255, 0.14))"
        strokeWidth="1.25"
      />

      {/* Opposing dial arcs */}
      <path
        d="M 13.4 42.7 A 21.5 21.5 0 0 1 32.0 10.5"
        stroke={`url(#${blueId})`}
        strokeWidth="1.8"
        strokeLinecap="round"
      />
      <path
        d="M 50.8 21.5 A 21.5 21.5 0 0 1 32.0 53.5"
        stroke={`url(#${arcId})`}
        strokeWidth="1.8"
        strokeLinecap="round"
      />

      {/* Left electric-blue M wing */}
      <path
        d="M 18.0 18.4 L 32.2 32.6 L 29.5 35.3 L 22.0 28.0 L 22.0 43.4 L 18.0 47.4 Z"
        fill={`url(#${blueId})`}
      />

      {/* Right crisp white chamfered T */}
      <path
        d="M 34.4 31.6 H 48.4 L 44.6 35.4 H 39.4 V 47.8 L 35.6 51.6 V 35.4 H 31.8 Z"
        fill="#F4F6F9"
      />

      {/* 45° dial needle */}
      <line
        x1="24.6"
        y1="41.4"
        x2="32.1"
        y2="33.3"
        stroke={`url(#${blueId})`}
        strokeWidth="2.1"
        strokeLinecap="butt"
      />
      <line
        x1="32.1"
        y1="33.3"
        x2="45.1"
        y2="19.6"
        stroke="#F4F6F9"
        strokeWidth="2.1"
        strokeLinecap="butt"
      />

      {/* Center pivot hub */}
      <circle cx="32.1" cy="33.2" r="3.6" fill="#1D2531" />
      <circle
        cx="32.1"
        cy="33.2"
        r="2.15"
        fill="#1D2531"
        stroke="#19ACFF"
        strokeWidth="1.35"
      />
    </svg>
  )
}

/**
 * Formats injected server build version strings (`dev`, `0.0.4`, `v0.0.4`,
 * `0.0.4-rc.1`) cleanly without duplicating a `v` prefix.
 */
export function formatAppVersion(raw?: string | null): string | null {
  const trimmed = raw?.trim() ?? ''
  if (!trimmed) return null
  if (trimmed.toLowerCase() === 'dev') return 'dev'
  if (/^[vV]\d/.test(trimmed)) return `v${trimmed.slice(1)}`
  if (/^\d/.test(trimmed)) return `v${trimmed}`
  return trimmed
}

export interface UpdateNoticeProps {
  latest?: string | null
  compact?: boolean
  className?: string
}

/**
 * Restrained "有新版本 vX" text used beside the brand version. It is a label,
 * not a control: there is deliberately no upgrade button or explanatory copy.
 */
export function UpdateNotice({ latest, compact = false, className = '' }: UpdateNoticeProps) {
  const formatted = formatAppVersion(latest)
  if (!formatted) return null
  const label = `有新版本 ${formatted}`
  if (compact) {
    return (
      <span
        data-testid="update-notice"
        role="status"
        aria-label={label}
        title={label}
        className={`inline-block h-1.5 w-1.5 shrink-0 rounded-full ${className}`}
        style={{ background: 'var(--mt-accent)' }}
      />
    )
  }
  return (
    <span
      data-testid="update-notice"
      role="status"
      title={label}
      className={`inline-flex shrink-0 items-center whitespace-nowrap text-xs font-medium leading-none tabular-nums ${className}`}
      style={{ color: 'var(--mt-accent)' }}
    >
      {label}
    </span>
  )
}

export interface AppVersionBadgeProps {
  version?: string | null
  compact?: boolean
  className?: string
}

/**
 * Restrained neutral pill anchored to the bottom-right lockup of BrandLogo.
 * Strictly honors the 12px (`text-xs`) floor and tabular numerals.
 */
export function AppVersionBadge({
  version,
  compact = false,
  className = '',
}: AppVersionBadgeProps) {
  const formatted = formatAppVersion(version)
  if (!formatted) return null
  return (
    <span
      data-testid="app-version-badge"
      aria-label={`版本 ${formatted}`}
      title={`MyToken ${formatted}`}
      className={`inline-flex shrink-0 items-center rounded-md border border-line bg-tile text-xs font-medium leading-none tabular-nums ${
        compact
          ? 'max-w-[48px] truncate px-1 py-[2px] tracking-[-0.02em]'
          : 'px-1.5 py-[2px] tracking-[-0.01em]'
      } ${className}`}
      style={{ color: 'var(--mt-sub)' }}
    >
      {formatted}
    </span>
  )
}
