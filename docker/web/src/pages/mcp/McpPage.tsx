import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import { mockMcpToolText } from '../../api/mock'
import type { ApiToken, CreateTokenInput, CreateTokenResult } from '../../api/types'
import { useSummary } from '../../data/SummaryProvider'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import { McpConfigSection } from './McpConfigSection'
import { RestEndpointsSection } from './RestEndpointsSection'
import { TokenSection } from './TokenSection'
import { ToolDebugger } from './ToolDebugger'
import { buildMcpEndpoint } from './mcpDebug'

export function McpPage() {
  const { palette } = useTheme()
  const { summary } = useSummary()
  const [tokens, setTokens] = useState<ApiToken[]>([])
  const [created, setCreated] = useState<CreateTokenResult | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [deletingTokenId, setDeletingTokenId] = useState<string | null>(null)
  const [clearingRevoked, setClearingRevoked] = useState(false)
  const [resetKey, setResetKey] = useState(0)
  const [debugToken, setDebugToken] = useState('')
  const [now, setNow] = useState(() => Math.floor(Date.now() / 1000))

  useEffect(() => {
    let cancelled = false
    api
      .listTokens()
      .then((list) => {
        if (!cancelled) setTokens(list)
      })
      .catch((cause) => {
        if (!cancelled) setError(describeApiError(cause))
      })
      .finally(() => {
        if (!cancelled) setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    const timer = window.setInterval(() => setNow(Math.floor(Date.now() / 1000)), 60_000)
    return () => window.clearInterval(timer)
  }, [])

  const accounts = useMemo(
    () =>
      (summary?.accounts ?? []).map((account) => ({
        id: account.id,
        name: account.name,
        providerId: account.providerId,
        enabled: account.enabled,
        healthStatus: account.healthStatus,
      })),
    [summary],
  )

  const endpoint = useMemo(
    () => buildMcpEndpoint(typeof window === 'undefined' ? '' : window.location.origin),
    [],
  )

  async function createToken(input: CreateTokenInput): Promise<boolean> {
    setBusy(true)
    setError(null)
    try {
      const result = await api.createToken(input)
      setTokens((current) => [result.token, ...current])
      setCreated(result)
      setDebugToken(result.plaintext)
      setResetKey((key) => key + 1)
      return true
    } catch (cause) {
      setError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function revokeToken(id: string) {
    if (!window.confirm('撤销后该 Token 立即失效，继续？')) return
    setError(null)
    try {
      await api.revokeToken(id)
      setTokens((current) =>
        current.map((token) => (token.id === id ? { ...token, revoked: true } : token)),
      )
    } catch (cause) {
      setError(describeApiError(cause))
    }
  }

  async function deleteRevokedToken(id: string) {
    setError(null)
    setDeletingTokenId(id)
    try {
      await api.deleteRevokedToken(id)
      setTokens((current) => current.filter((token) => token.id !== id))
    } catch (cause) {
      setError(describeApiError(cause))
    } finally {
      setDeletingTokenId(null)
    }
  }

  async function clearRevokedTokens() {
    setError(null)
    setClearingRevoked(true)
    try {
      await api.clearRevokedTokens()
      setTokens((current) => current.filter((token) => !token.revoked))
    } catch (cause) {
      setError(describeApiError(cause))
    } finally {
      setClearingRevoked(false)
    }
  }

  return (
    <div className="h-full min-w-0 overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div>
          <h2 className="type-title" style={{ color: palette.ink }}>
            MCP & API
          </h2>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            管理作用域隔离 Bearer Token、MCP Tool 调试器与 Prometheus 指标端点
          </p>
        </div>

        {loading ? (
          <p className="text-xs" style={{ color: palette.sub }}>
            读取中
          </p>
        ) : null}

        <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
          <div className="min-w-0 space-y-4 lg:col-span-5">
            <TokenSection
              tokens={tokens}
              accounts={accounts}
              created={created}
              busy={busy}
              deletingTokenId={deletingTokenId}
              clearingRevoked={clearingRevoked}
              error={error}
              resetKey={resetKey}
              endpoint={endpoint}
              onCreate={createToken}
              onRevoke={(id) => void revokeToken(id)}
              onDeleteRevoked={(id) => void deleteRevokedToken(id)}
              onClearRevoked={() => void clearRevokedTokens()}
              onDismissCreated={() => setCreated(null)}
              now={now}
            />
          </div>
          <div className="min-w-0 space-y-4 lg:col-span-7">
            <McpConfigSection endpoint={endpoint} token={debugToken} />
            <RestEndpointsSection />
            <ToolDebugger
              endpoint={endpoint}
              token={debugToken}
              onTokenChange={setDebugToken}
              mockToolText={api.isMock ? mockMcpToolText : undefined}
            />
          </div>
        </div>
      </div>
    </div>
  )
}
