import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { DataSourceSection } from '../../src/options/DataSourceSection'
import { OnboardingView } from '../../src/popup/OnboardingView'
import {
  DOCKER_PLAIN_HTTP_WARNING,
  PLAIN_HTTP_CONFIRM_LABEL,
  PLAIN_HTTP_WARNING_TITLE,
  PlainHttpWarning,
} from '../../src/ui/components/PlainHttpWarning'
import { DEFAULT_RUNTIME_STATE } from '../../src/domain/types'
import type { RuntimeStateHook } from '../../src/ui/hooks/useRuntimeState'

function hookWith(
  settings: Partial<typeof DEFAULT_RUNTIME_STATE.settings> = {},
  docker: Partial<typeof DEFAULT_RUNTIME_STATE.docker> = {},
): RuntimeStateHook {
  return {
    state: {
      ...DEFAULT_RUNTIME_STATE,
      settings: { ...DEFAULT_RUNTIME_STATE.settings, ...settings },
      docker: { ...DEFAULT_RUNTIME_STATE.docker, ...docker },
    },
    loading: false,
    error: '',
    reload: async () => undefined,
    updateSettings: async () => undefined,
    request: async () => null,
  }
}

describe('Docker plain HTTP confirmation UI', () => {
  it('renders the shared warning copy with an unchecked confirmation checkbox', () => {
    const html = renderToStaticMarkup(
      <PlainHttpWarning confirmed={false} onConfirmedChange={() => undefined} />,
    )
    expect(html).toContain(PLAIN_HTTP_WARNING_TITLE)
    expect(html).toContain(DOCKER_PLAIN_HTTP_WARNING)
    expect(html).toContain(PLAIN_HTTP_CONFIRM_LABEL)
    expect(html).toContain('type="checkbox"')
    expect(html).not.toContain('checked=""')
  })

  it('shows the plain HTTP warning and unchecked confirmation for an http:// endpoint', () => {
    const html = renderToStaticMarkup(
      <DataSourceSection
        hook={hookWith(
          { dockerBaseUrl: 'http://mytoken.home:8080' },
          { baseUrl: 'http://mytoken.home:8080' },
        )}
      />,
    )
    expect(html).toContain('连接未加密')
    expect(html).toContain(PLAIN_HTTP_CONFIRM_LABEL)
    expect(html).not.toMatch(/<input type="checkbox"[^>]*checked/)
    expect(html).toContain('未确认前无法连接该明文 HTTP 地址')
  })

  it('reflects the persisted confirmation for a matching http:// endpoint', () => {
    const html = renderToStaticMarkup(
      <DataSourceSection
        hook={hookWith(
          { dockerBaseUrl: 'http://mytoken.home:8080', allowInsecureLocalHttp: true },
          { baseUrl: 'http://mytoken.home:8080' },
        )}
      />,
    )
    expect(html).toMatch(/<input type="checkbox"[^>]*checked=""/)
  })

  it('omits the plain HTTP warning for https endpoints', () => {
    const html = renderToStaticMarkup(
      <DataSourceSection
        hook={hookWith(
          { dockerBaseUrl: 'https://mytoken.home' },
          { baseUrl: 'https://mytoken.home' },
        )}
      />,
    )
    expect(html).not.toContain('连接未加密')
    expect(html).not.toContain(PLAIN_HTTP_CONFIRM_LABEL)
  })

  it('onboarding renders without the plain HTTP warning before an http:// URL is entered', () => {
    const html = renderToStaticMarkup(<OnboardingView onDone={() => undefined} />)
    expect(html).not.toContain('连接未加密')
    expect(html).toContain('连接并进入')
  })
})
