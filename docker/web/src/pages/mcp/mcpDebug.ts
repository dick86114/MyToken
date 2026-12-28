export const MCP_TOOL_NAMES = [
  'get_usage_summary',
  'get_account_detail',
  'get_usage_trend',
  'list_alerts',
  'get_provider_capabilities',
  'trigger_refresh',
] as const

export type McpToolName = (typeof MCP_TOOL_NAMES)[number]

export function buildMcpEndpoint(origin: string): string {
  return `${origin.replace(/\/+$/, '')}/mcp`
}

/**
 * Builds the copyable /mcp URL with the token in the query string. The token is
 * trimmed and percent-encoded; an empty token or endpoint yields null so the
 * caller can disable the action. Nothing is persisted here.
 */
export function buildMcpUrlWithToken(endpoint: string, token: string): string | null {
  const trimmedToken = token.trim()
  const base = endpoint.trim()
  if (!trimmedToken || !base) return null
  const separator = base.includes('?') ? '&' : '?'
  return `${base}${separator}token=${encodeURIComponent(trimmedToken)}`
}

export function buildMcpRequestHeaders(
  token: string,
  sessionId?: string,
): Record<string, string> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'application/json',
  }
  const trimmed = token.trim()
  if (trimmed) headers.Authorization = `Bearer ${trimmed}`
  if (sessionId) headers['Mcp-Session-Id'] = sessionId
  return headers
}

export type BuildToolCallResult = { ok: true; body: string } | { ok: false; error: string }

export function buildToolCallRequest(
  tool: McpToolName | string,
  argsJson: string,
  id = 1,
): BuildToolCallResult {
  let args: unknown
  try {
    args = argsJson.trim() === '' ? null : JSON.parse(argsJson)
  } catch {
    return { ok: false, error: '参数不是合法 JSON' }
  }
  if (args === null || typeof args !== 'object' || Array.isArray(args)) {
    return { ok: false, error: '参数必须是 JSON 对象' }
  }
  return {
    ok: true,
    body: JSON.stringify({
      jsonrpc: '2.0',
      id,
      method: 'tools/call',
      params: { name: tool, arguments: args },
    }),
  }
}

export interface ParsedMcpResponse {
  ok: boolean
  status: number
  title: string
  detail: string
  formatted: string
}

export function parseMcpResponse(status: number, text: string): ParsedMcpResponse {
  let payload: unknown
  try {
    payload = text ? JSON.parse(text) : null
  } catch {
    return {
      ok: false,
      status,
      title: `HTTP ${status}`,
      detail: text.slice(0, 300),
      formatted: text,
    }
  }
  if (payload && typeof payload === 'object' && 'error' in payload) {
    const error = (payload as { error?: { code?: number; message?: string } }).error
    return {
      ok: false,
      status,
      title: typeof error?.code === 'number' ? `错误 ${error.code}` : `HTTP ${status}`,
      detail: error?.message ?? '未知错误',
      formatted: JSON.stringify(payload, null, 2),
    }
  }
  const result =
    payload && typeof payload === 'object' && 'result' in payload
      ? (payload as { result: unknown }).result
      : payload
  return {
    ok: status >= 200 && status < 300,
    status,
    title: status >= 200 && status < 300 ? '响应' : `HTTP ${status}`,
    detail: '',
    formatted: JSON.stringify(result ?? payload, null, 2),
  }
}

export interface SendToolCallOptions {
  endpoint: string
  token: string
  tool: McpToolName | string
  argsJson: string
  sessionId?: string
  fetchImpl?: typeof fetch
}

export async function sendToolCall(options: SendToolCallOptions): Promise<ParsedMcpResponse> {
  const token = options.token.trim()
  if (!token) {
    return {
      ok: false,
      status: 0,
      title: '缺少 Token',
      detail: '请输入 mt_ 开头的 Token',
      formatted: '',
    }
  }
  const request = buildToolCallRequest(options.tool, options.argsJson, 1)
  if (!request.ok) {
    return { ok: false, status: 0, title: '参数错误', detail: request.error, formatted: '' }
  }
  const fetchImpl = options.fetchImpl ?? fetch
  try {
    const response = await fetchImpl(options.endpoint, {
      method: 'POST',
      headers: buildMcpRequestHeaders(token, options.sessionId),
      body: request.body,
    })
    const text = await response.text()
    return parseMcpResponse(response.status, text)
  } catch (cause) {
    const message = cause instanceof Error ? cause.message : '网络请求失败'
    return { ok: false, status: 0, title: '请求失败', detail: message, formatted: '' }
  }
}

/** The minimal JSON-RPC body shown in the debugger preview. */
export function previewToolCallRequest(tool: McpToolName | string, argsJson: string): string {
  const request = buildToolCallRequest(tool, argsJson, 1)
  return request.ok ? request.body : ''
}

/** Client configuration snippet with the /mcp URL and Authorization header. */
export function buildMcpConfigSnippet(endpoint: string, token: string): string {
  return JSON.stringify(
    {
      mcpServers: {
        mytoken: {
          type: 'http',
          url: endpoint,
          headers: { Authorization: `Bearer ${token.trim() || 'mt_...'}` },
        },
      },
    },
    null,
    2,
  )
}

export const DEFAULT_TOOL_ARGS: Record<McpToolName, string> = {
  get_usage_summary: '{}',
  get_account_detail: '{\n  "account_id": ""\n}',
  get_usage_trend: '{\n  "account_id": "",\n  "range": "24h"\n}',
  list_alerts: '{}',
  get_provider_capabilities: '{}',
  trigger_refresh: '{}',
}
