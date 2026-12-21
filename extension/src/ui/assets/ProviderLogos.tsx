import { useId } from 'react'

export type CanonicalProviderLogoId =
  | 'glm'
  | 'deepseek'
  | 'volcengine'
  | 'newAPI'
  | 'routin'
  | 'xiaomi'
  | 'opencode'
  | 'commandCode'
  | 'stepfun'
  | 'minimax'
  | 'opendesign'
  | 'grsai'

const PROVIDER_ID_ALIASES: Record<string, CanonicalProviderLogoId> = {
  glm: 'glm',
  zhipu: 'glm',
  deepseek: 'deepseek',
  volcengine: 'volcengine',
  ark: 'volcengine',
  newapi: 'newAPI',
  routin: 'routin',
  xiaomi: 'xiaomi',
  mimo: 'xiaomi',
  opencode: 'opencode',
  commandcode: 'commandCode',
  stepfun: 'stepfun',
  step: 'stepfun',
  minimax: 'minimax',
  minimaxi: 'minimax',
  opendesign: 'opendesign',
  grsai: 'grsai',
}

export function normalizeProviderLogoKey(providerId: string): CanonicalProviderLogoId | null {
  const key = providerId.trim().toLowerCase().replace(/[\s_-]+/g, '')
  return PROVIDER_ID_ALIASES[key] ?? null
}

function GlmLogo() {
  return (
    <g fill="#2954FF">
      {/* Outer constellation ring */}
      <circle cx="16" cy="2.6" r="0.7" />
      <circle cx="9.6" cy="5.5" r="1.2" />
      <circle cx="22.4" cy="5.5" r="1.2" />
      <circle cx="5.7" cy="10.4" r="1.35" />
      <circle cx="26.3" cy="10.4" r="1.35" />
      <circle cx="3.3" cy="16.3" r="1.1" />
      <circle cx="28.7" cy="16.3" r="1.1" />
      <circle cx="6.2" cy="22.4" r="1.35" />
      <circle cx="25.8" cy="22.4" r="1.35" />
      <circle cx="10.4" cy="26.8" r="1.15" />
      <circle cx="21.6" cy="26.8" r="1.15" />
      <circle cx="16" cy="29.5" r="0.65" />

      {/* Inner neural nodes */}
      <circle cx="16" cy="7.2" r="2.05" />
      <circle cx="9.2" cy="16.3" r="2.2" />
      <circle cx="22.8" cy="16.3" r="2.2" />

      {/* Flowing center S-ribbon joining upper and lower focal nodes */}
      <path d="M13.6 9.8C15.5 11.4 17.5 11.4 19 9.7C20.2 8.4 22.1 8.8 22.5 10.6C22.9 12.6 21.1 14 19.2 13.7C17.8 13.5 16.9 14.3 17.6 15.6C18.5 17.2 20.6 18.2 19.8 20.4C19 22.4 16.8 22.2 15.6 23.4C14.3 24.7 13.8 23.6 14.2 22.1C14.7 20.5 16.9 20.1 17.2 18.6C17.5 17.1 15.9 16.1 15 14.7C14 13.2 14.7 11.3 13.6 9.8Z" />
      <circle cx="19.8" cy="11.2" r="2.15" />
      <circle cx="19.6" cy="23.5" r="2.2" />
      <circle cx="15.8" cy="21.8" r="1.65" />
    </g>
  )
}

function DeepSeekLogo() {
  return (
    <path
      fill="#4D6BFE"
      fillRule="evenodd"
      clipRule="evenodd"
      d="M27.7 9.1C27.1 9.1 26.2 9.8 25.4 10.9C24.9 11.6 24.4 11.6 24.3 10.8C24.2 9.5 23.8 8.3 23.2 7.5C22.6 6.8 21.7 7.1 21.6 8.3C21.4 10.3 21.9 12.1 23 13.5C23.5 14.1 23.6 14.8 23.3 15.4C22.9 16.2 21.9 16.5 21.1 16C19.6 14.9 18.3 13.3 17.4 11.4C17.1 10.7 17.4 10.3 17.9 10.1C18.5 9.8 18.5 9.2 17.8 9C16.7 8.7 15.4 8.7 14 9C8.2 10.1 4.2 14.8 4.4 20.2C4.6 25.4 9.1 29.1 14.8 28.9C17.6 28.8 19.7 27.9 21.2 26.9C22.4 27.3 23.8 27.4 24.9 27.1C25.8 26.8 25.8 25.9 24.9 25.3C24.2 24.9 23.5 24.4 23.1 24C26 21.6 27.6 17.9 27.6 13.9C27.6 12.6 28.2 11.4 28.5 10.3C28.7 9.5 28.3 9.1 27.7 9.1ZM6.4 16.6C10.9 16.2 16 19.3 19.7 25.4C18.5 26 16.9 26.4 15.2 26.4C14.7 24.9 13.5 23.7 12.2 23.5C11.5 23.4 11.2 24 11.5 24.7C11.9 25.6 12.2 26.3 12 27.1C8.3 26.3 6 23.3 6 19.4C6 18.4 6.1 17.5 6.4 16.6ZM18.4 14.9C19.8 14.9 21.2 16.4 21.2 17.9C21.2 18.7 20.6 19.3 19.8 19.2C19.1 19.1 18.6 18.4 18.4 17.6C18.2 16.8 17.8 16.4 17.1 16.2C16.5 16 16.5 15.1 17.2 14.9C17.6 14.8 18 14.9 18.4 14.9Z"
    />
  )
}

function VolcengineLogo() {
  return (
    <g>
      <path d="M2.6 28.5L5.4 16.7L8.6 28.5H2.6Z" fill="#00DFDC" />
      <path d="M5.2 28.5L10.3 8.8L15.4 28.5H5.2Z" fill="#006BFF" />
      <path d="M19.8 28.5L25.3 13.3L29.6 28.5H19.8Z" fill="#00DFDC" />
      <path d="M13.2 28.5L18.7 3.7L25.9 28.5H13.2Z" fill="#006BFF" />
      <path d="M9.4 28.5L14.1 11.4L18.8 28.5H9.4Z" fill="#00E6E0" />
    </g>
  )
}

function NewApiLogo() {
  const uid = useId().replace(/:/g, '')
  const leftGrad = `${uid}-na-left`
  const starGrad = `${uid}-na-star`
  const rightGrad = `${uid}-na-right`
  return (
    <g>
      <defs>
        <linearGradient id={leftGrad} x1="4" y1="3" x2="15" y2="28" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#00F0FF" />
          <stop offset="55%" stopColor="#4895FF" />
          <stop offset="100%" stopColor="#8B46FF" />
        </linearGradient>
        <linearGradient id={starGrad} x1="16" y1="11" x2="16" y2="21" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#00F0FF" />
          <stop offset="100%" stopColor="#8B46FF" />
        </linearGradient>
        <linearGradient id={rightGrad} x1="17" y1="4" x2="28" y2="28" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#FF4CA2" />
          <stop offset="100%" stopColor="#F55EE7" />
        </linearGradient>
      </defs>
      {/* Left crescent */}
      <path
        fill={`url(#${leftGrad})`}
        d="M15.8 3.2C8.3 4.2 3.1 10.6 3.7 18.2C4.2 24.4 9.1 28.8 13.8 28.6C15.5 28.5 16.4 26.8 15.2 25.3C12.1 21.7 11.4 15.4 13.4 9.7C14.2 7.3 15.2 5 15.8 3.2Z"
      />
      {/* Right crescent */}
      <path
        fill={`url(#${rightGrad})`}
        d="M16.2 28.8C23.7 27.8 28.9 21.4 28.3 13.8C27.8 7.6 22.9 3.2 18.2 3.4C16.5 3.5 15.6 5.2 16.8 6.7C19.9 10.3 20.6 16.6 18.6 22.3C17.8 24.7 16.8 27 16.2 28.8Z"
      />
      {/* Central 4-point star */}
      <path
        fill={`url(#${starGrad})`}
        d="M16 11.3L17.1 14.9L20.7 16L17.1 17.1L16 20.7L14.9 17.1L11.3 16L14.9 14.9L16 11.3Z"
      />
    </g>
  )
}

function RoutinLogo() {
  const uid = useId().replace(/:/g, '')
  const coinGrad = `${uid}-rt-gold`
  return (
    <g>
      <defs>
        <linearGradient id={coinGrad} x1="16" y1="1.8" x2="16" y2="10.2" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#FEF08A" />
          <stop offset="55%" stopColor="#FACC15" />
          <stop offset="100%" stopColor="#D97706" />
        </linearGradient>
      </defs>
      {/* Ear */}
      <circle cx="8.6" cy="9.1" r="3" fill="#9A5828" stroke="#4A230D" strokeWidth="1.2" />
      <circle cx="8.5" cy="9.2" r="1.4" fill="#6F3915" />
      {/* Capybara head & neck */}
      <path
        d="M6.4 13.6C6.4 9.5 10.4 7.4 16.2 7.4C22.4 7.4 27.4 10.6 27.8 16.2C28.1 19.6 25.8 22.5 21.8 22.8L22.5 25.6C22.7 26.8 21.8 28 20.3 28.4C15.5 29.7 9.8 27.2 7.2 22.8C5.9 20.6 6.4 17.1 6.4 13.6Z"
        fill="#B66F38"
        stroke="#4A230D"
        strokeWidth="1.35"
        strokeLinejoin="round"
      />
      {/* Cream snout */}
      <path
        d="M21 10.1C24.8 11.3 27.5 13.7 27.7 16.6C27.9 19.5 25.7 22 22.1 22.3C20.5 22.4 19.5 20.6 19.7 18.1C19.9 15.1 20.4 12.1 21 10.1Z"
        fill="#FCE2BA"
      />
      {/* Eye patch */}
      <ellipse cx="14.5" cy="14" rx="2.7" ry="2.2" fill="#FCE2BA" />
      {/* Smiling eye */}
      <path
        d="M12.9 14.3C13.4 13.3 15.5 13.3 16 14.3"
        fill="none"
        stroke="#4A230D"
        strokeWidth="1.4"
        strokeLinecap="round"
      />
      {/* Nostrils and mouth */}
      <path
        d="M21.4 14.4L22.5 14.9M25.5 14.8L26.5 14.4"
        fill="none"
        stroke="#4A230D"
        strokeWidth="1.25"
        strokeLinecap="round"
      />
      <path
        d="M24 15.8V18.3M21.6 18.6C22.4 19.6 23.6 19.3 24 18.3C24.4 19.3 25.5 19.6 26.3 18.6"
        fill="none"
        stroke="#4A230D"
        strokeWidth="1.2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      {/* Golden $ crown emblem */}
      <path
        d="M15.1 2.2V9.8M16.9 2.2V9.8"
        stroke="#4A230D"
        strokeWidth="2.1"
        strokeLinecap="round"
      />
      <path
        d="M18.4 4.1C18.4 3.2 17.3 2.7 16 2.7C14.7 2.7 13.7 3.3 13.7 4.2C13.7 5.2 14.8 5.6 16.1 5.9C17.4 6.2 18.5 6.6 18.5 7.7C18.5 8.7 17.4 9.3 16 9.3C14.5 9.3 13.5 8.7 13.5 7.7"
        fill="none"
        stroke="#4A230D"
        strokeWidth="2.4"
        strokeLinecap="round"
      />
      <path
        d="M15.1 2.3V9.7M16.9 2.3V9.7"
        stroke={`url(#${coinGrad})`}
        strokeWidth="0.95"
        strokeLinecap="round"
      />
      <path
        d="M18.3 4.1C18.3 3.2 17.2 2.7 16 2.7C14.8 2.7 13.8 3.3 13.8 4.2C13.8 5.2 14.8 5.6 16.1 5.9C17.4 6.2 18.4 6.6 18.4 7.7C18.4 8.7 17.3 9.3 16 9.3C14.6 9.3 13.6 8.7 13.6 7.7"
        fill="none"
        stroke={`url(#${coinGrad})`}
        strokeWidth="1.25"
        strokeLinecap="round"
      />
    </g>
  )
}

function XiaomiLogo() {
  return (
    <g fill="#111318">
      {/* Upper wordmark: Xiaomi */}
      <path d="M2.6 8.1H4.3L6.2 10.6L8.1 8.1H9.8L7.1 11.4L10 15H8.3L6.2 12.2L4.1 15H2.4L5.3 11.4L2.6 8.1Z" />
      <rect x="10.7" y="7.8" width="1.4" height="1.35" rx="0.4" />
      <rect x="10.7" y="9.9" width="1.4" height="5.1" rx="0.4" />
      <path
        fillRule="evenodd"
        clipRule="evenodd"
        d="M15.1 9.8C16.6 9.8 17.5 10.6 17.5 12V15H16.2V14.4C15.8 14.9 15.1 15.1 14.4 15.1C13.3 15.1 12.6 14.5 12.6 13.5C12.6 12.6 13.3 12 14.6 12H16.2V11.8C16.2 11.2 15.8 10.9 15 10.9C14.3 10.9 13.8 11.1 13.3 11.3L12.9 10.3C13.5 10 14.3 9.8 15.1 9.8ZM14.8 14.1C15.6 14.1 16.2 13.7 16.2 13.1V12.8H14.8C14.1 12.8 13.8 13 13.8 13.5C13.8 13.9 14.2 14.1 14.8 14.1Z"
      />
      <path
        fillRule="evenodd"
        clipRule="evenodd"
        d="M20.4 9.8C21.8 9.8 22.8 10.9 22.8 12.5C22.8 14 21.8 15.1 20.4 15.1C19 15.1 18 14 18 12.5C18 10.9 19 9.8 20.4 9.8ZM20.4 10.9C19.7 10.9 19.3 11.6 19.3 12.5C19.3 13.3 19.7 14 20.4 14C21.1 14 21.5 13.3 21.5 12.5C21.5 11.6 21.1 10.9 20.4 10.9Z"
      />
      <path d="M23.5 9.9H24.7V10.5C25 10.1 25.4 9.8 26 9.8C26.6 9.8 27 10.1 27.2 10.6C27.5 10.1 28 9.8 28.6 9.8C29.4 9.8 30 10.4 30 11.6V15H28.8V11.8C28.8 11.2 28.5 10.9 28.1 10.9C27.7 10.9 27.4 11.3 27.4 11.9V15H26.2V11.8C26.2 11.2 25.9 10.9 25.5 10.9C25.1 10.9 24.8 11.3 24.8 11.9V15H23.5V9.9Z" />

      {/* Lower mark: MiM + split circle */}
      <path
        d="M4.2 24.3V18.8C4.2 18.2 4.9 18 5.2 18.5L7 21L8.8 18.5C9.1 18 9.8 18.2 9.8 18.8V24.3"
        fill="none"
        stroke="#111318"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <rect x="11.2" y="18.1" width="1.7" height="1.5" rx="0.5" />
      <rect x="11.2" y="20.4" width="1.7" height="4.6" rx="0.8" />
      <path
        d="M14.5 24.3V18.8C14.5 18.2 15.2 18 15.5 18.5L17.3 21L19.1 18.5C19.4 18 20.1 18.2 20.1 18.8V24.3"
        fill="none"
        stroke="#111318"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      {/* Diagonal split MiMo orb */}
      <path d="M23.1 18.5A3.4 3.4 0 0 1 27.9 23.3L23.1 18.5Z" />
      <path
        d="M22.2 19.6A3.4 3.4 0 0 0 26.8 24.2"
        fill="none"
        stroke="#111318"
        strokeWidth="1.35"
        strokeLinecap="round"
      />
    </g>
  )
}

function OpenCodeLogo() {
  return (
    <path
      fill="#0B0D11"
      fillRule="evenodd"
      clipRule="evenodd"
      d="M5.5 3.5H26.5V28.5H5.5V3.5ZM10.7 8.8V23.2H21.3V8.8H10.7Z"
    />
  )
}

function CommandCodeLogo() {
  return (
    <path
      fill="none"
      stroke="#0B0D11"
      strokeWidth="3.1"
      strokeLinecap="round"
      strokeLinejoin="round"
      d="M11.8 11.8V7.4A3.4 3.4 0 1 0 8.4 10.8H23.6A3.4 3.4 0 1 0 20.2 7.4V24.6A3.4 3.4 0 1 0 23.6 21.2H8.4A3.4 3.4 0 1 0 11.8 24.6V11.8Z"
    />
  )
}

function StepFunLogo() {
  return (
    <g transform="scale(1.3333333)" fill="#0F3DB8" fillRule="evenodd">
      <path d="M12 0C5.372 0 0 5.372 0 12s5.372 12 12 12 12-5.372 12-12S18.628 0 12 0zM8.762 19.614H4.376v-4.386h4.386v4.386zm5.423 0H9.798v-4.386h4.387v4.386zm0-5.42H9.798V9.81h4.387v4.386zm0-5.418H9.798V4.39h4.387v4.386zm5.422-.004h-4.386V4.386h4.386v4.386z" />
    </g>
  )
}

function MiniMaxLogo() {
  const uid = useId().replace(/:/g, '')
  const gradient = `${uid}-mm`
  return (
    <g transform="scale(1.3333333)">
      {/* Official mark (docs/brand/minimax-color.svg), 24-grid scaled to 32 */}
      <defs>
        <linearGradient id={gradient} x1="0%" x2="100.182%" y1="50.057%" y2="50.057%">
          <stop offset="0%" stopColor="#E2167E" />
          <stop offset="100%" stopColor="#FE603C" />
        </linearGradient>
      </defs>
      <path
        fill={`url(#${gradient})`}
        fillRule="nonzero"
        d="M16.278 2c1.156 0 2.093.927 2.093 2.07v12.501a.74.74 0 00.744.709.74.74 0 00.743-.709V9.099a2.06 2.06 0 012.071-2.049A2.06 2.06 0 0124 9.1v6.561a.649.649 0 01-.652.645.649.649 0 01-.653-.645V9.1a.762.762 0 00-.766-.758.762.762 0 00-.766.758v7.472a2.037 2.037 0 01-2.048 2.026 2.037 2.037 0 01-2.048-2.026v-12.5a.785.785 0 00-.788-.753.785.785 0 00-.789.752l-.001 15.904A2.037 2.037 0 0113.441 22a2.037 2.037 0 01-2.048-2.026V18.04c0-.356.292-.645.652-.645.36 0 .652.289.652.645v1.934c0 .263.142.506.372.638.23.131.514.131.744 0a.734.734 0 00.372-.638V4.07c0-1.143.937-2.07 2.093-2.07zm-5.674 0c1.156 0 2.093.927 2.093 2.07v11.523a.648.648 0 01-.652.645.648.648 0 01-.652-.645V4.07a.785.785 0 00-.789-.78.785.785 0 00-.789.78v14.013a2.06 2.06 0 01-2.07 2.048 2.06 2.06 0 01-2.071-2.048V9.1a.762.762 0 00-.766-.758.762.762 0 00-.766.758v3.8a2.06 2.06 0 01-2.071 2.049A2.06 2.06 0 010 12.9v-1.378c0-.357.292-.646.652-.646.36 0 .653.29.653.646V12.9c0 .418.343.757.766.757s.766-.339.766-.757V9.099a2.06 2.06 0 012.07-2.048 2.06 2.06 0 012.071 2.048v8.984c0 .419.343.758.767.758.423 0 .766-.339.766-.758V4.07c0-1.143.937-2.07 2.093-2.07z"
      />
    </g>
  )
}

// 官方 PNG（留档：docs/brand/opendesign.png）以 data URI 内嵌。源为 256px 位图：
// 描摹 SVG 会引入与留档源的像素偏差、无法逐字节对账，base64 内嵌零损耗一致，
// 代价是包体增加约 37KB（PNG 数据本身不可再压缩）。
const OPENDESIGN_LOGO_SRC =
  'data:image/png;base64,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'

function OpenDesignLogo() {
  return <image href={OPENDESIGN_LOGO_SRC} x="0" y="0" width="32" height="32" />
}


// 官方 Logo（来源：https://grsai.com/images/logo.png，2026-12-21 留档）以 data URI 内嵌；
// 源为透明背景黑色标志，缩放至 128px PNG 以控制包体。
const GRSAI_LOGO_SRC =
  'data:image/png;base64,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'

function GrsaiLogo() {
  return <image href={GRSAI_LOGO_SRC} x="0" y="0" width="32" height="32" />
}

function FallbackProviderLogo() {
  return (
    <g fill="none" stroke="#475569" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round">
      <rect x="6" y="6" width="20" height="20" rx="6" />
      <circle cx="16" cy="16" r="4" fill="#475569" stroke="none" />
    </g>
  )
}

export function ProviderLogoSvg({
  providerId,
  className = 'h-full w-full',
}: {
  providerId: string
  className?: string
}) {
  const canonical = normalizeProviderLogoKey(providerId)

  return (
    <svg
      aria-hidden="true"
      data-provider-logo={canonical ?? 'unknown'}
      viewBox="0 0 32 32"
      className={className}
      fill="none"
    >
      {canonical === 'glm' ? (
        <GlmLogo />
      ) : canonical === 'deepseek' ? (
        <DeepSeekLogo />
      ) : canonical === 'volcengine' ? (
        <VolcengineLogo />
      ) : canonical === 'newAPI' ? (
        <NewApiLogo />
      ) : canonical === 'routin' ? (
        <RoutinLogo />
      ) : canonical === 'xiaomi' ? (
        <XiaomiLogo />
      ) : canonical === 'opencode' ? (
        <OpenCodeLogo />
      ) : canonical === 'commandCode' ? (
        <CommandCodeLogo />
      ) : canonical === 'stepfun' ? (
        <StepFunLogo />
      ) : canonical === 'minimax' ? (
        <MiniMaxLogo />
      ) : canonical === 'opendesign' ? (
        <OpenDesignLogo />
      ) : canonical === 'grsai' ? (
        <GrsaiLogo />
      ) : (
        <FallbackProviderLogo />
      )}
    </svg>
  )
}
