import type { CSSProperties } from 'react'

export const PLAIN_HTTP_WARNING_TITLE = '连接未加密'
export const DOCKER_PLAIN_HTTP_WARNING =
  'http:// 会以明文传输只读 API Token 和用量数据。建议改用 HTTPS，或仅在可信局域网中使用。'
export const PLAIN_HTTP_CONFIRM_LABEL = '我已了解风险，允许使用明文 HTTP 连接'

const WARNING_BOX: CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 3,
  border: '1px solid var(--mt-warn)',
  background: 'var(--mt-warn-soft)',
  color: 'var(--mt-ink)',
  borderRadius: 8,
  padding: '8px 10px',
  fontSize: 12,
  lineHeight: 1.45,
}

/**
 * Plain-HTTP warning + explicit confirmation checkbox shared by the Docker data
 * source form and onboarding. Mirrors the ServerSync plain-HTTP warning copy.
 */
export function PlainHttpWarning({
  confirmed,
  onConfirmedChange,
  warnBeforeConnect = false,
}: {
  confirmed: boolean
  onConfirmedChange: (confirmed: boolean) => void
  warnBeforeConnect?: boolean
}) {
  return (
    <div style={WARNING_BOX} role="note">
      <strong style={{ color: 'var(--mt-warn)' }}>{PLAIN_HTTP_WARNING_TITLE}</strong>
      <span>{DOCKER_PLAIN_HTTP_WARNING}</span>
      <label
        className="mt-inline"
        style={{ gap: 6, alignItems: 'flex-start', cursor: 'pointer', marginTop: 2 }}
      >
        <input
          type="checkbox"
          checked={confirmed}
          onChange={(event) => onConfirmedChange(event.target.checked)}
          style={{ marginTop: 2 }}
        />
        <span>{PLAIN_HTTP_CONFIRM_LABEL}</span>
      </label>
      {warnBeforeConnect && !confirmed && (
        <span style={{ color: 'var(--mt-warn)' }}>未确认前无法连接该明文 HTTP 地址。</span>
      )}
    </div>
  )
}
