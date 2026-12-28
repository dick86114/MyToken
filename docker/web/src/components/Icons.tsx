import type { ReactNode } from 'react'

export type IconName =
  | 'dashboard'
  | 'trends'
  | 'credentials'
  | 'mcp'
  | 'alerts'
  | 'embed'
  | 'more'
  | 'migration'
  | 'settings'
  | 'heart'
  | 'refresh'
  | 'close'
  | 'check'
  | 'upload'
  | 'download'
  | 'chevronRight'
  | 'chevronLeft'
  | 'chevronDown'
  | 'lock'
  | 'key'
  | 'up'
  | 'down'
  | 'edit'
  | 'trash'
  | 'sidebar'
  | 'inspector'
  | 'panelRightClose'
  | 'panelRightOpen'
  | 'shield'
  | 'plus'
  | 'copy'
  | 'sun'
  | 'moon'
  | 'clock'
  | 'warning'
  | 'grip'
  | 'link'
  | 'loader'
  | 'compass'
  | 'logout'
  | 'search'

function renderPath(name: IconName, active = false): ReactNode {
  const activeFill = active ? 'currentColor' : 'none'
  const activeOpacity = active ? 0.16 : undefined

  switch (name) {
    case 'dashboard':
      return (
        <>
          <rect
            x="3"
            y="3"
            width="6"
            height="6"
            rx="1.6"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <rect x="11" y="3" width="6" height="6" rx="1.6" />
          <rect x="3" y="11" width="6" height="6" rx="1.6" />
          <rect
            x="11"
            y="11"
            width="6"
            height="6"
            rx="1.6"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
        </>
      )
    case 'trends':
      return (
        <>
          {active ? (
            <path
              d="M2.8 14.2C5.2 14.2 6.2 8.2 8.4 8.2C10.5 8.2 10.9 12.4 12.8 12.4C14.7 12.4 15.3 5.2 17.2 5.2V16.4H2.8Z"
              fill="currentColor"
              fillOpacity={0.14}
              stroke="none"
            />
          ) : null}
          <path d="M2.8 16.4h14.4" strokeOpacity={0.35} />
          <path d="M2.8 14.2C5.2 14.2 6.2 8.2 8.4 8.2C10.5 8.2 10.9 12.4 12.8 12.4C14.7 12.4 15.3 5.2 17.2 5.2" />
          <circle
            cx="17.2"
            cy="5.2"
            r={active ? 1.8 : 1.35}
            fill="currentColor"
            stroke="none"
          />
        </>
      )
    case 'credentials':
    case 'key':
      return (
        <>
          <circle
            cx="7.2"
            cy="7.8"
            r="3.4"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="m9.8 10.3 6.8 6.8M14 14.5l2-2M12.2 16.3l2-2" />
        </>
      )
    case 'mcp':
      return (
        <>
          <circle
            cx="10"
            cy="5.8"
            r="2.2"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <circle
            cx="10"
            cy="14.2"
            r="2.2"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="M3 5.8h4.8M12.2 5.8H17M3 14.2h4.8M12.2 14.2H17" />
        </>
      )
    case 'alerts':
      return (
        <>
          <path
            d="M5.2 8.8a4.8 4.8 0 0 1 9.6 0c0 3.2 1.2 4.6 2 5.4H3.2c.8-.8 2-2.2 2-5.4Z"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="M8.4 16.5a1.8 1.8 0 0 0 3.2 0" />
        </>
      )
    case 'embed':
      return (
        <>
          <rect
            x="2.8"
            y="4"
            width="14.4"
            height="12"
            rx="2.4"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="M7.6 8 5.5 10l2.1 2M12.4 8l2.1 2-2.1 2" />
        </>
      )
    case 'more':
      return (
        <>
          <circle cx="4.5" cy="10" r="1.25" fill="currentColor" stroke="none" />
          <circle cx="10" cy="10" r="1.25" fill="currentColor" stroke="none" />
          <circle cx="15.5" cy="10" r="1.25" fill="currentColor" stroke="none" />
        </>
      )
    case 'migration':
      return (
        <>
          <path d="M3.5 7h12l-3-3" />
          <path d="M16.5 13h-12l3 3" />
        </>
      )
    case 'settings':
      return (
        <>
          <circle
            cx="10"
            cy="10"
            r="2.6"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="M10 2.6v2.1M10 15.3v2.1M2.6 10h2.1M15.3 10h2.1M4.8 4.8l1.5 1.5M13.7 13.7l1.5 1.5M15.2 4.8l-1.5 1.5M6.3 13.7l-1.5 1.5" />
        </>
      )
    case 'heart':
      return (
        <path
          d="M17.5 6.875c0-2.071-1.749-3.75-3.907-3.75-1.613 0-2.997.938-3.593 2.277-.596-1.339-1.981-2.277-3.594-2.277C4.249 3.125 2.5 4.804 2.5 6.875c0 6.017 7.5 10 7.5 10s7.5-3.983 7.5-10Z"
          fill={activeFill}
          fillOpacity={activeOpacity}
        />
      )
    case 'refresh':
      return (
        <>
          <path d="M16.5 9.5a6.5 6.5 0 1 0-1.9 4.9" />
          <path d="M16.5 4.2v5.3h-5.3" />
        </>
      )
    case 'close':
      return <path d="m5 5 10 10M15 5 5 15" />
    case 'check':
      return <path d="m4 10.5 4 4 8-9" />
    case 'upload':
      return (
        <>
          <path d="M10 13.5V3.5M6.2 7.2 10 3.5l3.8 3.7" />
          <path d="M3.5 16.5h13" />
        </>
      )
    case 'download':
      return (
        <>
          <path d="M10 3.5v10M6.2 9.8 10 13.5l3.8-3.7" />
          <path d="M3.5 16.5h13" />
        </>
      )
    case 'chevronRight':
      return <path d="m7.5 4.5 5.5 5.5-5.5 5.5" />
    case 'chevronLeft':
      return <path d="m12.5 4.5-5.5 5.5 5.5 5.5" />
    case 'chevronDown':
      return <path d="m4.5 7.5 5.5 5.5 5.5-5.5" />
    case 'lock':
      return (
        <>
          <rect
            x="4"
            y="8.5"
            width="12"
            height="8.5"
            rx="2.2"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="M6.8 8.5V6.4a3.2 3.2 0 0 1 6.4 0v2.1" />
        </>
      )
    case 'up':
      return (
        <>
          <path d="M10 16V4" />
          <path d="m5.5 8.5 4.5-4.5 4.5 4.5" />
        </>
      )
    case 'down':
      return (
        <>
          <path d="M10 4v12" />
          <path d="m5.5 11.5 4.5 4.5 4.5-4.5" />
        </>
      )
    case 'edit':
      return (
        <>
          <path d="M10 16.5h6.5" />
          <path d="M13.6 3.5a1.8 1.8 0 0 1 2.5 2.5L6.5 15.6l-3 .7.7-3 9.4-9.8Z" />
        </>
      )
    case 'trash':
      return (
        <>
          <path d="M3.5 5.8h13" />
          <path d="M8.3 9.2v4.8M11.7 9.2v4.8" />
          <path d="m5 5.8.8 10.6h8.4L15 5.8" />
          <path d="M7.5 5.8V3.6h5v2.2" />
        </>
      )
    case 'sidebar':
      return (
        <>
          <rect x="2.8" y="3.8" width="14.4" height="12.4" rx="2.2" />
          <path d="M7.4 3.8v12.4" />
        </>
      )
    case 'inspector':
      return (
        <>
          <rect x="2.8" y="3.8" width="14.4" height="12.4" rx="2.2" />
          <path d="M12.6 3.8v12.4" />
        </>
      )
    case 'panelRightClose':
      return (
        <>
          <rect x="2.8" y="3.8" width="14.4" height="12.4" rx="2.2" />
          <path d="M12.4 3.8v12.4" />
          <path d="m7.2 7.8 2.2 2.2-2.2 2.2" />
        </>
      )
    case 'panelRightOpen':
      return (
        <>
          <rect x="2.8" y="3.8" width="14.4" height="12.4" rx="2.2" />
          <path d="M12.4 3.8v12.4" />
          <path d="m9.4 7.8-2.2 2.2 2.2 2.2" />
        </>
      )
    case 'shield':
      return (
        <>
          <path
            d="M10 2.8 4 5.2v4.3c0 3.7 2.5 6.6 6 7.7 3.5-1.1 6-4 6-7.7V5.2L10 2.8Z"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="m7.4 10.1 1.9 1.9 3.6-3.7" />
        </>
      )
    case 'plus':
      return <path d="M10 4v12M4 10h12" />
    case 'copy':
      return (
        <>
          <rect x="7" y="7" width="9.5" height="9.5" rx="2" />
          <path d="M13 7V5a1.8 1.8 0 0 0-1.8-1.8H5A1.8 1.8 0 0 0 3.2 5v6.2A1.8 1.8 0 0 0 5 13h2" />
        </>
      )
    case 'sun':
      return (
        <>
          <circle cx="10" cy="10" r="3.4" />
          <path d="M10 2.5v1.6M10 15.9v1.6M2.5 10h1.6M15.9 10h1.6M4.7 4.7l1.1 1.1M14.2 14.2l1.1 1.1M15.3 4.7l-1.1 1.1M5.8 14.2l-1.1 1.1" />
        </>
      )
    case 'moon':
      return (
        <path d="M15.6 12.1A5.8 5.8 0 0 1 7.9 4.4a6 6 0 1 0 7.7 7.7Z" />
      )
    case 'clock':
      return (
        <>
          <circle cx="10" cy="10" r="6.8" />
          <path d="M10 6.2V10l2.6 1.6" />
        </>
      )
    case 'warning':
      return (
        <>
          <path d="M10 3.2 2.8 16h14.4L10 3.2Z" />
          <path d="M10 8v3.6" />
          <circle cx="10" cy="13.8" r="0.6" fill="currentColor" stroke="none" />
        </>
      )
    case 'grip':
      return (
        <g fill="currentColor" stroke="none">
          <circle cx="7.4" cy="5.5" r="1.25" />
          <circle cx="12.6" cy="5.5" r="1.25" />
          <circle cx="7.4" cy="10" r="1.25" />
          <circle cx="12.6" cy="10" r="1.25" />
          <circle cx="7.4" cy="14.5" r="1.25" />
          <circle cx="12.6" cy="14.5" r="1.25" />
        </g>
      )
    case 'link':
      return (
        <>
          <path d="M8.3 11.7 6.7 13.3a2.55 2.55 0 0 1-3.6-3.6l2.2-2.2a2.55 2.55 0 0 1 3.6 0" />
          <path d="M11.7 8.3l1.6-1.6a2.55 2.55 0 0 1 3.6 3.6l-2.2 2.2a2.55 2.55 0 0 1-3.6 0" />
          <path d="M8.6 11.4 11.4 8.6" />
        </>
      )
    case 'loader':
      return (
        <>
          <circle cx="10" cy="10" r="6.2" strokeOpacity={0.22} />
          <path d="M16.2 10a6.2 6.2 0 0 0-6.2-6.2" />
        </>
      )
    case 'compass':
      return (
        <>
          <circle
            cx="10"
            cy="10"
            r="6.8"
            fill={activeFill}
            fillOpacity={activeOpacity}
          />
          <path d="m13.1 6.9-1.7 4.5-4.5 1.7 1.7-4.5 4.5-1.7Z" />
        </>
      )
    case 'logout':
      return (
        <>
          <path d="M8.5 3.5H4.8A1.3 1.3 0 0 0 3.5 4.8v10.4a1.3 1.3 0 0 0 1.3 1.3h3.7" />
          <path d="M12.5 6.2 16.3 10l-3.8 3.8M16.3 10H7.5" />
        </>
      )
    case 'search':
      return (
        <>
          <circle cx="8.8" cy="8.8" r="5.2" />
          <path d="m12.7 12.7 4 4" />
        </>
      )
  }
}

export function Icon({
  name,
  size = 16,
  active = false,
  className,
}: {
  name: IconName
  size?: number
  active?: boolean
  className?: string
}) {
  return (
    <svg
      aria-hidden="true"
      width={size}
      height={size}
      viewBox="0 0 20 20"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.6}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
    >
      {renderPath(name, active)}
    </svg>
  )
}
