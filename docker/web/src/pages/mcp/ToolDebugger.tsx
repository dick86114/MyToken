import { useState } from 'react'
import { useTheme } from '../../theme/ThemeProvider'
import { SectionCard } from './Card'
import {
  DEFAULT_TOOL_ARGS,
  MCP_TOOL_NAMES,
  parseMcpResponse,
  sendToolCall,
  type McpToolName,
  type ParsedMcpResponse,
} from './mcpDebug'

export function ToolDebugger({
  endpoint,
  token,
  onTokenChange,
  mockToolText,
}: {
  endpoint: string
  token: string
  onTokenChange: (token: string) => void
  mockToolText?: (tool: string) => string
}) {
  const { palette } = useTheme()
  const [tool, setTool] = useState<McpToolName>('get_usage_summary')
  const [args, setArgs] = useState(DEFAULT_TOOL_ARGS.get_usage_summary)
  const [response, setResponse] = useState<ParsedMcpResponse | null>(null)
  const [sending, setSending] = useState(false)

  function selectTool(next: McpToolName) {
    setTool(next)
    setArgs(DEFAULT_TOOL_ARGS[next])
    setResponse(null)
  }

  async function send() {
    setSending(true)
    try {
      if (mockToolText) {
        const text = mockToolText(tool)
        setResponse(
          parseMcpResponse(
            200,
            JSON.stringify({
              jsonrpc: '2.0',
              id: 1,
              result: { content: [{ type: 'text', text }] },
            }),
          ),
        )
      } else {
        setResponse(await sendToolCall({ endpoint, token, tool, argsJson: args }))
      }
    } finally {
      setSending(false)
    }
  }

  const inputClass = 'w-full rounded-lg border border-line px-2.5 py-1.5 text-xs font-mono'
  const inputStyle = { background: palette.tile, color: palette.ink }

  return (
    <SectionCard title="Tool 调试">
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
        <div>
          <label htmlFor="debug-tool" className="text-xs font-medium" style={{ color: palette.ink }}>
            工具
          </label>
          <select
            id="debug-tool"
            value={tool}
            onChange={(event) => selectTool(event.target.value as McpToolName)}
            className={`mt-1 ${inputClass}`}
            style={inputStyle}
          >
            {MCP_TOOL_NAMES.map((name) => (
              <option key={name} value={name}>
                {name}
              </option>
            ))}
          </select>
        </div>
        <div>
          <label htmlFor="debug-token" className="text-xs font-medium" style={{ color: palette.ink }}>
            Token
          </label>
          <input
            id="debug-token"
            type="password"
            value={token}
            onChange={(event) => onTokenChange(event.target.value)}
            placeholder="mt_..."
            autoComplete="off"
            spellCheck={false}
            className={`mt-1 ${inputClass}`}
            style={inputStyle}
          />
        </div>
      </div>

      <div>
        <label htmlFor="debug-args" className="text-xs font-medium" style={{ color: palette.ink }}>
          参数
        </label>
        <textarea
          id="debug-args"
          value={args}
          onChange={(event) => setArgs(event.target.value)}
          rows={4}
          spellCheck={false}
          className={`mt-1 ${inputClass}`}
          style={inputStyle}
        />
      </div>

      <p className="text-xs" style={{ color: palette.sub }}>
        list_alerts 与 mytoken://alerts/active 已对接持久化 alert_history 表并按 Token 账户白名单过滤。
      </p>

      <button
        type="button"
        onClick={() => void send()}
        disabled={sending}
        className="w-full rounded-xl px-3 py-2 text-xs font-semibold disabled:opacity-50"
        style={{ background: palette.accent, color: palette.accentFg }}
      >
        {sending ? '发送中' : '发送'}
      </button>

      {response ? (
        <div>
          <div className="flex items-center justify-between gap-2">
            <span
              className="text-xs font-semibold"
              style={{ color: response.ok ? palette.ink : '#E15B5B' }}
            >
              {response.title}
            </span>
            <span className="font-mono text-xs tabular-nums" style={{ color: palette.sub }}>
              {response.status || '—'}
            </span>
          </div>
          {response.detail ? (
            <p className="mt-1 text-xs" style={{ color: '#E15B5B' }}>
              {response.detail}
            </p>
          ) : null}
          {response.formatted ? (
            <pre
              className="mt-1 max-h-72 overflow-auto whitespace-pre-wrap break-all rounded-lg border border-line p-2.5 font-mono text-xs leading-relaxed"
              style={{ background: palette.tile, color: palette.ink }}
            >
              {response.formatted}
            </pre>
          ) : null}
        </div>
      ) : null}
    </SectionCard>
  )
}
