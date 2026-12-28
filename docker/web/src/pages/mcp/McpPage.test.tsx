import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { McpConfigSection } from './McpConfigSection'
import { TokenSection, TokenReveal } from './TokenSection'
import { ToolDebugger } from './ToolDebugger'
import type { ApiToken } from '../../api/types'

const now = 1_796_070_000

const SECURITY_HINT_PHRASES = [
  '安全提示',
  'URL 内含长期凭证',
  '代理/访问日志',
  '浏览器历史',
  '仅含 mcp scope 的专用 Token',
  '勿在公开场合分享',
  'MYTOKEN_MCP_QUERY_TOKEN（默认关闭）',
  'MCP 客户端配置文件',
  '系统剪贴板/Universal Clipboard',
  '用完请撤销 Token',
]

function render(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

const tokens: ApiToken[] = [
  {
    id: 'token-1',
    name: 'Grafana',
    prefix: 'mt_9f2a4c81',
    scopes: ['read', 'metrics'],
    allowedCredentialIds: [],
    lastUsedAt: now - 60,
    expiresAt: now + 86_400,
    revoked: false,
    createdAt: now - 3600,
  },
  {
    id: 'token-2',
    name: '旧脚本',
    prefix: 'mt_3c9d8e10',
    scopes: ['read'],
    allowedCredentialIds: [],
    lastUsedAt: null,
    expiresAt: now - 1,
    revoked: true,
    createdAt: now - 7200,
  },
]

describe('MCP & API page rendering', () => {
  it('shows the one-time token exactly once with a copy action', () => {
    const markup = render(<TokenReveal plaintext="mt_onceOnlySecretValue" endpoint="https://mytoken.example.com/mcp" />)
    expect(markup).toContain('mt_onceOnlySecretValue')
    expect(markup).toContain('仅显示一次')
    expect(markup).toContain('复制')
    expect(markup).toContain('复制带 Token 的 URL')
    for (const phrase of SECURITY_HINT_PHRASES) {
      expect(markup).toContain(phrase)
    }
    expect(markup).not.toContain('token=')
    expect(markup.split('mt_onceOnlySecretValue')).toHaveLength(2)
  })

  it('lists token prefixes, scopes and revoked state without plaintext', () => {
    const markup = render(
      <TokenSection
        tokens={tokens}
        accounts={[{ id: 'cred-a', name: 'GLM 主号', providerId: 'glm' }]}
        created={null}
        busy={false}
        error={null}
        resetKey={0}
        endpoint="http://localhost:8080/mcp"
        onCreate={vi.fn(async () => false)}
        onRevoke={vi.fn()}
        onDismissCreated={vi.fn()}
        now={now}
      />,
    )
    expect(markup).toContain('mt_9f2a4c81…')
    expect(markup).toContain('读取 · 指标')
    expect(markup).toContain('已撤销')
    expect(markup).toContain('名称')
    expect(markup).toContain('限制账户')
    expect(markup).not.toContain('mt_onceOnlySecretValue')
    expect(markup).not.toContain(encodeURIComponent('mt_onceOnlySecretValue'))
    expect(markup).not.toContain('复制带 Token 的 URL')
    expect(markup).not.toContain('MYTOKEN_MCP_QUERY_TOKEN')
    expect(markup).not.toContain('token=')
  })

  it('shows the copy-token URL action and warning with the one-time plaintext', () => {
    const plaintext = 'mt_once/Only+Secret=Value'
    const markup = render(
      <TokenSection
        tokens={tokens}
        accounts={[]}
        created={{ token: { ...tokens[0], scopes: ['mcp'] }, plaintext }}
        busy={false}
        error={null}
        resetKey={0}
        endpoint="https://mytoken.example.com/mcp"
        onCreate={vi.fn(async () => false)}
        onRevoke={vi.fn()}
        onDismissCreated={vi.fn()}
        now={now}
      />,
    )
    expect(markup).toContain(plaintext)
    expect(markup).toContain('复制带 Token 的 URL')
    for (const phrase of SECURITY_HINT_PHRASES) {
      expect(markup).toContain(phrase)
    }
    expect(markup).not.toContain('token=')
    expect(markup).not.toContain('?token')
    expect(markup).not.toContain(encodeURIComponent(plaintext))
  })

  it('renders the MCP URL and Authorization header snippet', () => {
    const markup = render(
      <McpConfigSection endpoint="http://localhost:8080/mcp" token="" />,
    )
    expect(markup).toContain('http://localhost:8080/mcp')
    expect(markup).toContain('Authorization')
    expect(markup).toContain('Bearer mt_...')
    expect(markup).toContain('复制配置')
  })

  it('renders the debugger with every tool and a password token field', () => {
    const markup = render(
      <ToolDebugger
        endpoint="http://localhost:8080/mcp"
        token=""
        onTokenChange={vi.fn()}
        mockToolText={() => '{}'}
      />,
    )
    for (const tool of [
      'get_usage_summary',
      'get_account_detail',
      'get_usage_trend',
      'list_alerts',
      'get_provider_capabilities',
      'trigger_refresh',
    ]) {
      expect(markup).toContain(tool)
    }
    expect(markup).toContain('type="password"')
    expect(markup).toContain('发送')
  })
})
