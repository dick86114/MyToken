import { useTheme } from '../../theme/ThemeProvider'
import { SectionCard } from './Card'

const ENDPOINTS: { method: string; path: string; scope: string }[] = [
  { method: 'GET', path: '/api/v1/summary', scope: 'read' },
  { method: 'GET', path: '/api/v1/accounts/{id}', scope: 'read' },
  { method: 'GET', path: '/api/v1/trends', scope: 'read' },
  { method: 'GET', path: '/api/v1/events', scope: 'read' },
  { method: 'POST', path: '/api/v1/refresh', scope: 'refresh' },
  { method: 'GET', path: '/metrics', scope: 'metrics' },
  { method: 'POST', path: '/mcp', scope: 'mcp' },
]

export function RestEndpointsSection() {
  const { palette } = useTheme()
  return (
    <SectionCard title="REST 端点">
      <div>
        {ENDPOINTS.map((endpoint) => (
          <div
            key={`${endpoint.method} ${endpoint.path}`}
            className="flex items-center justify-between gap-2 border-t border-line py-2 first:border-t-0 first:pt-0 last:pb-0"
          >
            <div className="flex min-w-0 items-center gap-2">
              <span
                className="w-10 shrink-0 font-mono text-xs font-semibold tabular-nums"
                style={{ color: palette.accent }}
              >
                {endpoint.method}
              </span>
              <code className="truncate font-mono text-xs" style={{ color: palette.ink }}>
                {endpoint.path}
              </code>
            </div>
            <span className="shrink-0 font-mono text-xs" style={{ color: palette.sub }}>
              {endpoint.scope}
            </span>
          </div>
        ))}
      </div>
    </SectionCard>
  )
}
