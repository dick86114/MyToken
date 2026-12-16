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

function OpenDesignLogo() {
  // 占位标识：OD 轮廓，待官方 SVG 确认后替换（docs/brand）。
  return (
    <g fill="none" stroke="#734D33" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round">
      <circle cx="11" cy="16" r="5.2" />
      <path d="M19 10.8h3a5.2 5.2 0 0 1 0 10.4h-3V10.8Z" />
    </g>
  )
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
      ) : (
        <FallbackProviderLogo />
      )}
    </svg>
  )
}
