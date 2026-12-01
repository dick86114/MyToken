import { providerMeta } from '../api/providers'

export function ProviderBadge({
  providerId,
  size = 32,
}: {
  providerId: string
  size?: 28 | 32
}) {
  const meta = providerMeta(providerId)
  const dimension = size === 28 ? 'h-7 w-7' : 'h-8 w-8'
  return (
    <span
      aria-hidden="true"
      className={`inline-flex ${dimension} shrink-0 items-center justify-center rounded-xl text-xs font-bold text-white`}
      style={{ background: meta.color }}
    >
      {meta.short}
    </span>
  )
}
