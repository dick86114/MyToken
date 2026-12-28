import { describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_TOOL_ARGS,
  MCP_TOOL_NAMES,
  buildMcpConfigSnippet,
  buildMcpEndpoint,
  buildMcpUrlWithToken,
  buildMcpRequestHeaders,
  buildToolCallRequest,
  parseMcpResponse,
  sendToolCall,
} from './mcpDebug'

describe('MCP debugger request construction', () => {
  it('builds the endpoint without a trailing slash', () => {
    expect(buildMcpEndpoint('http://localhost:8080/')).toBe('http://localhost:8080/mcp')
    expect(buildMcpEndpoint('https://mytoken.example.com')).toBe(
      'https://mytoken.example.com/mcp',
    )
  })

  it('builds auth and content headers without exposing the token elsewhere', () => {
    expect(buildMcpRequestHeaders('  mt_abc  ')).toEqual({
      'Content-Type': 'application/json',
      Accept: 'application/json',
      Authorization: 'Bearer mt_abc',
    })
    expect(buildMcpRequestHeaders('', 'session-1')).toEqual({
      'Content-Type': 'application/json',
      Accept: 'application/json',
      'Mcp-Session-Id': 'session-1',
    })
  })

  it('builds a minimal tools/call JSON-RPC body', () => {
    const result = buildToolCallRequest('get_usage_summary', '{"provider":"glm"}', 7)
    expect(result.ok).toBe(true)
    if (result.ok) {
      expect(JSON.parse(result.body)).toEqual({
        jsonrpc: '2.0',
        id: 7,
        method: 'tools/call',
        params: { name: 'get_usage_summary', arguments: { provider: 'glm' } },
      })
    }
  })

  it('rejects invalid argument JSON before sending', () => {
    expect(buildToolCallRequest('get_usage_summary', '{not json')).toEqual({
      ok: false,
      error: '参数不是合法 JSON',
    })
    expect(buildToolCallRequest('get_usage_summary', '[]')).toEqual({
      ok: false,
      error: '参数必须是 JSON 对象',
    })
    expect(buildToolCallRequest('get_usage_summary', '')).toEqual({
      ok: false,
      error: '参数必须是 JSON 对象',
    })
  })

  it('builds a copyable /mcp URL with an encoded token and keeps the endpoint base', () => {
    expect(buildMcpUrlWithToken('https://mytoken.example.com/mcp', 'mt_abc_123')).toBe(
      'https://mytoken.example.com/mcp?token=mt_abc_123',
    )
    expect(buildMcpUrlWithToken('https://mytoken.example.com:8443/base/mcp', '  mt_a+b/c=  ')).toBe(
      'https://mytoken.example.com:8443/base/mcp?token=mt_a%2Bb%2Fc%3D',
    )
    expect(buildMcpUrlWithToken('http://localhost:5173/mcp', 'mt_abc')).toBe(
      'http://localhost:5173/mcp?token=mt_abc',
    )
    expect(buildMcpUrlWithToken('https://mytoken.example.com/mcp?a=1', 'mt_abc')).toBe(
      'https://mytoken.example.com/mcp?a=1&token=mt_abc',
    )
  })

  it('refuses to build a token URL without a token or endpoint', () => {
    expect(buildMcpUrlWithToken('https://mytoken.example.com/mcp', '')).toBeNull()
    expect(buildMcpUrlWithToken('https://mytoken.example.com/mcp', '   ')).toBeNull()
    expect(buildMcpUrlWithToken('   ', 'mt_abc')).toBeNull()
  })

  it('builds the copyable client configuration snippet', () => {
    const snippet = buildMcpConfigSnippet('http://localhost:8080/mcp', 'mt_secret')
    expect(JSON.parse(snippet)).toEqual({
      mcpServers: {
        mytoken: {
          type: 'http',
          url: 'http://localhost:8080/mcp',
          headers: { Authorization: 'Bearer mt_secret' },
        },
      },
    })
    expect(buildMcpConfigSnippet('http://localhost:8080/mcp', '')).toContain('Bearer mt_...')
  })

  it('offers a default argument template for every tool', () => {
    for (const tool of MCP_TOOL_NAMES) {
      const template = DEFAULT_TOOL_ARGS[tool]
      expect(template.trim().length).toBeGreaterThan(0)
      expect(() => JSON.parse(template)).not.toThrow()
    }
  })

  it('parses JSON-RPC results and errors', () => {
    const result = parseMcpResponse(
      200,
      JSON.stringify({ jsonrpc: '2.0', id: 1, result: { content: [] } }),
    )
    expect(result.ok).toBe(true)
    expect(result.status).toBe(200)
    expect(result.title).toBe('响应')
    expect(JSON.parse(result.formatted)).toEqual({ content: [] })

    const rpcError = parseMcpResponse(
      200,
      JSON.stringify({ jsonrpc: '2.0', id: 1, error: { code: -32602, message: 'bad params' } }),
    )
    expect(rpcError.ok).toBe(false)
    expect(rpcError.title).toBe('错误 -32602')
    expect(rpcError.detail).toBe('bad params')

    const httpError = parseMcpResponse(403, 'forbidden by proxy')
    expect(httpError.ok).toBe(false)
    expect(httpError.title).toBe('HTTP 403')
    expect(httpError.detail).toBe('forbidden by proxy')
  })
})

describe('sendToolCall', () => {
  it('posts the body with the bearer token and returns the parsed response', async () => {
    const fetchImpl = vi.fn(async (_url: string | URL | Request, init?: RequestInit) => {
      expect(init?.method).toBe('POST')
      expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer mt_test')
      expect(JSON.parse(String(init?.body))).toMatchObject({
        method: 'tools/call',
        params: { name: 'get_provider_capabilities' },
      })
      return new Response(
        JSON.stringify({ jsonrpc: '2.0', id: 1, result: { content: [{ type: 'text', text: '{}' }] } }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      )
    })

    const result = await sendToolCall({
      endpoint: 'http://localhost:8080/mcp',
      token: 'mt_test',
      tool: 'get_provider_capabilities',
      argsJson: '{}',
      fetchImpl: fetchImpl as unknown as typeof fetch,
    })
    expect(result.ok).toBe(true)
    expect(fetchImpl).toHaveBeenCalledOnce()
  })

  it('refuses to send without a token', async () => {
    const fetchImpl = vi.fn()
    const result = await sendToolCall({
      endpoint: 'http://localhost:8080/mcp',
      token: '',
      tool: 'get_usage_summary',
      argsJson: '{}',
      fetchImpl: fetchImpl as unknown as typeof fetch,
    })
    expect(result.ok).toBe(false)
    expect(result.title).toBe('缺少 Token')
    expect(fetchImpl).not.toHaveBeenCalled()
  })
})
