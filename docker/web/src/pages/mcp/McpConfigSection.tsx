import { useState } from 'react'
import { useTheme } from '../../theme/ThemeProvider'
import { copyText } from '../../utils/clipboard'
import { SectionCard } from './Card'
import { buildMcpConfigSnippet } from './mcpDebug'

export function McpConfigSection({ endpoint, token }: { endpoint: string; token: string }) {
  const { palette } = useTheme()
  const [copied, setCopied] = useState(false)
  const snippet = buildMcpConfigSnippet(endpoint, token)

  async function copySnippet() {
    setCopied(await copyText(snippet))
  }

  return (
    <SectionCard
      title="MCP 接入"
      action={
        <button
          type="button"
          onClick={() => void copySnippet()}
          className="rounded-lg border border-line px-2.5 py-1.5 text-xs font-semibold"
          style={{ color: palette.ink, background: palette.tile }}
        >
          {copied ? '已复制' : '复制配置'}
        </button>
      }
    >
      <div className="flex items-center justify-between gap-2">
        <code className="min-w-0 break-all font-mono text-xs" style={{ color: palette.ink }}>
          {endpoint}
        </code>
        <button
          type="button"
          onClick={() => void copyText(endpoint)}
          className="shrink-0 text-xs font-semibold"
          style={{ color: palette.accent }}
        >
          复制 URL
        </button>
      </div>
      <pre
        className="overflow-x-auto rounded-lg border border-line p-2.5 font-mono text-xs leading-relaxed"
        style={{ background: palette.tile, color: palette.ink }}
      >
        {snippet}
      </pre>
    </SectionCard>
  )
}
