import type { ResolvedMode } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { ProviderLogoSvg } from './ProviderLogos'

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
  stepfun: {
    light: { bg: 'rgba(15,61,184,0.11)', border: 'rgba(15,61,184,0.22)', fg: '#0F3DB8' },
    dark: { bg: 'rgba(15,61,184,0.22)', border: 'rgba(15,61,184,0.38)', fg: '#60A5FA' },
  },
  minimax: {
    light: { bg: 'rgba(226,22,126,0.11)', border: 'rgba(226,22,126,0.22)', fg: '#E2167E' },
    dark: { bg: 'rgba(226,22,126,0.19)', border: 'rgba(226,22,126,0.34)', fg: '#EF5FA8' },
  },
  opendesign: {
    light: { bg: 'rgba(38,37,30,0.11)', border: 'rgba(38,37,30,0.22)', fg: '#26251E' },
    dark: { bg: 'rgba(38,37,30,0.19)', border: 'rgba(38,37,30,0.34)', fg: '#9D9C9A' },
  },
  grsai: {
    light: { bg: 'rgba(17,17,17,0.11)', border: 'rgba(17,17,17,0.22)', fg: '#111111' },
    dark: { bg: 'rgba(255,255,255,0.14)', border: 'rgba(255,255,255,0.28)', fg: '#E5E5E5' },
  },
}

const FALLBACK_TONE: { light: BadgeTone; dark: BadgeTone } = {
  light: { bg: 'rgba(100,116,139,0.11)', border: 'rgba(100,116,139,0.22)', fg: '#475569' },
  dark: { bg: 'rgba(148,163,184,0.18)', border: 'rgba(148,163,184,0.32)', fg: '#CBD5E1' },
}

export function providerBadgeTone(providerId: string, mode: ResolvedMode): BadgeTone {
  return (BADGE_TONES[providerId] ?? FALLBACK_TONE)[mode]
}

export type ProviderBadgeSize = 20 | 24 | 28 | 32 | 34

const SIZE_CLASSES: Record<ProviderBadgeSize, string> = {
  20: 'h-5 w-5 rounded-[6px] p-[2px]',
  24: 'h-6 w-6 rounded-[7px] p-[2.5px]',
  28: 'h-7 w-7 rounded-[8px] p-[3px]',
  32: 'h-8 w-8 rounded-[9px] p-[3.5px]',
  34: 'h-[34px] w-[34px] rounded-[10px] p-[4px]',
}

export function ProviderBadge({
  providerId,
  size = 34,
}: {
  providerId: string
  size?: ProviderBadgeSize
}) {
  const { mode } = useTheme()
  const plateBg = mode === 'dark' ? 'rgba(255, 255, 255, 0.94)' : '#FFFFFF'
  const plateBorder =
    mode === 'dark' ? 'rgba(255, 255, 255, 0.22)' : 'rgba(17, 19, 24, 0.10)'

  return (
    <span
      aria-hidden="true"
      className={`inline-flex ${SIZE_CLASSES[size]} shrink-0 items-center justify-center overflow-hidden border`}
      style={{
        background: plateBg,
        borderColor: plateBorder,
      }}
    >
      <ProviderLogoSvg providerId={providerId} />
    </span>
  )
}
