import { ProviderLogoSvg } from '../assets/ProviderLogos'

export type ProviderBadgeSize = 20 | 22 | 24 | 26 | 28 | 32 | 34

const SIZE_STYLE: Record<ProviderBadgeSize, { size: number; radius: number; padding: number }> = {
  20: { size: 20, radius: 6, padding: 2 },
  22: { size: 22, radius: 6.5, padding: 2.5 },
  24: { size: 24, radius: 7, padding: 2.5 },
  26: { size: 26, radius: 7, padding: 3 },
  28: { size: 28, radius: 8, padding: 3 },
  32: { size: 32, radius: 9, padding: 3.5 },
  34: { size: 34, radius: 10, padding: 4 },
}

/** White rounded plate that keeps dark-line vendor marks readable in dark mode. */
export function ProviderBadge({
  providerId,
  size = 26,
}: {
  providerId: string
  size?: ProviderBadgeSize
}) {
  const spec = SIZE_STYLE[size]
  return (
    <span
      aria-hidden="true"
      className="mt-provider-plate"
      style={{
        width: spec.size,
        height: spec.size,
        borderRadius: spec.radius,
        padding: spec.padding,
        background: 'var(--mt-logo-plate-bg)',
        border: '1px solid var(--mt-logo-plate-border)',
      }}
    >
      <ProviderLogoSvg providerId={providerId} className="h-full w-full" />
    </span>
  )
}
