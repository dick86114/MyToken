import { providerMeta } from '../api/providers'
import type { ResolvedMode } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'

interface BadgeTone {
  bg: string
  border: string
  fg: string
}

const BADGE_TONES: Record<string, { light: BadgeTone; dark: BadgeTone }> = {
  glm: {
    light: { bg: 'rgba(79,70,229,0.11)', border: 'rgba(79,70,229,0.22)', fg: '#4F46E5' },
    dark: { bg: 'rgba(79,70,229,0.19)', border: 'rgba(79,70,229,0.34)', fg: '#818CF8' },
  },
  deepseek: {
    light: { bg: 'rgba(2,132,199,0.11)', border: 'rgba(2,132,199,0.22)', fg: '#0284C7' },
    dark: { bg: 'rgba(2,132,199,0.19)', border: 'rgba(2,132,199,0.34)', fg: '#38BDF8' },
  },
  volcengine: {
    light: { bg: 'rgba(234,88,12,0.11)', border: 'rgba(234,88,12,0.22)', fg: '#EA580C' },
    dark: { bg: 'rgba(234,88,12,0.19)', border: 'rgba(234,88,12,0.34)', fg: '#FB923C' },
  },
  newAPI: {
    light: { bg: 'rgba(13,148,136,0.11)', border: 'rgba(13,148,136,0.22)', fg: '#0D9488' },
    dark: { bg: 'rgba(13,148,136,0.19)', border: 'rgba(13,148,136,0.34)', fg: '#2DD4BF' },
  },
  routin: {
    light: { bg: 'rgba(124,58,237,0.11)', border: 'rgba(124,58,237,0.22)', fg: '#7C3AED' },
    dark: { bg: 'rgba(124,58,237,0.19)', border: 'rgba(124,58,237,0.34)', fg: '#A78BFA' },
  },
  xiaomi: {
    light: { bg: 'rgba(234,88,12,0.11)', border: 'rgba(234,88,12,0.22)', fg: '#EA580C' },
    dark: { bg: 'rgba(234,88,12,0.19)', border: 'rgba(234,88,12,0.34)', fg: '#FB923C' },
  },
  opencode: {
    light: { bg: 'rgba(71,85,105,0.11)', border: 'rgba(71,85,105,0.22)', fg: '#475569' },
    dark: { bg: 'rgba(148,163,184,0.18)', border: 'rgba(148,163,184,0.32)', fg: '#CBD5E1' },
  },
  commandCode: {
    light: { bg: 'rgba(37,99,235,0.11)', border: 'rgba(37,99,235,0.22)', fg: '#2563EB' },
    dark: { bg: 'rgba(37,99,235,0.19)', border: 'rgba(37,99,235,0.34)', fg: '#60A5FA' },
  },
}

const FALLBACK_TONE: { light: BadgeTone; dark: BadgeTone } = {
  light: { bg: 'rgba(100,116,139,0.11)', border: 'rgba(100,116,139,0.22)', fg: '#475569' },
  dark: { bg: 'rgba(148,163,184,0.18)', border: 'rgba(148,163,184,0.32)', fg: '#CBD5E1' },
}

export function providerBadgeTone(providerId: string, mode: ResolvedMode): BadgeTone {
  return (BADGE_TONES[providerId] ?? FALLBACK_TONE)[mode]
}

export function ProviderBadge({
  providerId,
  size = 34,
}: {
  providerId: string
  size?: 28 | 32 | 34
}) {
  const { mode } = useTheme()
  const meta = providerMeta(providerId)
  const tone = providerBadgeTone(providerId, mode)
  const dimension =
    size === 28 ? 'h-7 w-7 rounded-[8px]' : size === 32 ? 'h-8 w-8 rounded-[10px]' : 'h-[34px] w-[34px] rounded-[10px]'
  return (
    <span
      aria-hidden="true"
      className={`inline-flex ${dimension} shrink-0 items-center justify-center border text-xs font-bold tracking-[-0.02em]`}
      style={{
        background: tone.bg,
        borderColor: tone.border,
        color: tone.fg,
      }}
    >
      {meta.short}
    </span>
  )
}
