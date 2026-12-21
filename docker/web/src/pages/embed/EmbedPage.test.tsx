// @vitest-environment jsdom
import { act, type ReactElement } from 'react'
import { createRoot } from 'react-dom/client'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import { DEFAULT_EMBED_OPTIONS, buildHomepageYaml, buildScriptableJs } from '../../api/embed'
import type {
  AccountSummary,
  CreateShareResult,
  EmbedOptions,
  EmbedPolicy,
  ShareLink,
} from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import {
  BadgeCard,
  EmbedConfigCard,
  EmbedPolicyCard,
  ShareLinksCard,
  buildCreateShareInput,
} from './EmbedPage'
import { PublicBoard } from './PublicBoard'

function render(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

const options: EmbedOptions = {
  ...DEFAULT_EMBED_OPTIONS,
  theme: 'fjord',
  mode: 'dark',
  density: 'compact',
  cols: 3,
  transparent: true,
  hideBalance: true,
  ids: ['cred-a'],
}

const accounts = [{ id: 'cred-a', name: 'GLM 主号', providerId: 'glm' }]

const shares: ShareLink[] = [
  {
    id: 'share-1',
    theme: 'fjord',
    mode: 'dark',
    hideBalance: true,
    credentialIds: ['cred-a'],
    expiresAt: 1_800_000_000,
    createdAt: 1_700_000_000,
  },
]

const created: CreateShareResult = {
  share: shares[0],
  token: 'ms_once',
  path: '/share/ms_once',
}

function account(overrides: Partial<AccountSummary>): AccountSummary {
  return {
    id: 'cred-a',
    name: 'GLM 主号',
    providerId: 'glm',
    kind: 'progress',
    healthStatus: 'normal',
    metrics: [],
    ...overrides,
  }
}

describe('embed configuration page', () => {
  it('renders the configuration controls, account picker and iframe snippet', () => {
    const markup = render(
      <EmbedConfigCard
        options={options}
        accounts={accounts}
        iframeCode={'<iframe src="https://token.example/embed?theme=fjord"></iframe>'}
        copied={null}
        onChange={vi.fn()}
        onToggleAccount={vi.fn()}
        onCopy={vi.fn()}
      />,
    )
    for (const text of [
      '嵌入配置',
      '主题',
      '模式',
      '密度',
      '列数',
      '透明背景',
      '隐藏余额',
      '凭证',
      'GLM 主号',
      '复制 iframe',
      '&lt;iframe src=&quot;https://token.example/embed?theme=fjord&quot;&gt;',
    ]) {
      expect(markup).toContain(text)
    }
    expect(markup).not.toContain('支持')
    expect(markup).toContain('checked=""')
  })

  it('shows the one-time share URL, existing links and revoke action', () => {
    const markup = render(
      <ShareLinksCard
        shares={shares}
        created={created}
        busy={false}
        error={null}
        expiryDays={30}
        hideBalance
        copied={null}
        onExpiryDays={vi.fn()}
        onHideBalance={vi.fn()}
        onCreate={vi.fn()}
        onRevoke={vi.fn()}
        onCopy={vi.fn()}
      />,
    )
    for (const text of ['分享链接', '仅显示一次', '/share/ms_once', '复制链接', '撤销', '隐藏余额']) {
      expect(markup).toContain(text)
    }
    expect(markup).toContain('创建链接')
  })

  it('renders the badge preview, URL and copy action', () => {
    const markup = render(
      <BadgeCard
        accounts={accounts}
        target="summary"
        hideBalance
        badgeUrl="https://token.example/badge/summary.svg?hideBalance=true"
        copied={null}
        onTarget={vi.fn()}
        onHideBalance={vi.fn()}
        onCopy={vi.fn()}
      />,
    )
    for (const text of [
      '状态徽章',
      '汇总',
      'GLM 主号',
      'https://token.example/badge/summary.svg?hideBalance=true',
      '复制徽章地址',
    ]) {
      expect(markup).toContain(text)
    }
    expect(markup).toContain('src="https://token.example/badge/summary.svg?hideBalance=true"')
  })

  it('only sends expiresInDays when a finite expiry was chosen', () => {
    expect(buildCreateShareInput(options, true, 30)).toEqual({
      theme: 'fjord',
      mode: 'dark',
      hideBalance: true,
      credentialIds: ['cred-a'],
      expiresInDays: 30,
    })
    expect(buildCreateShareInput(options, false, 0)).toEqual({
      theme: 'fjord',
      mode: 'dark',
      hideBalance: false,
      credentialIds: ['cred-a'],
    })
  })
})

describe('public embed board', () => {
  const summary = {
    kpis: { totalAccounts: 2, balances: [{ currency: 'CNY', amount: 36.8 }] },
    accounts: [
      account({ id: 'cred-a', metrics: [{ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 32 }] }),
      account({
        id: 'cred-balance',
        name: 'DeepSeek 生产号',
        providerId: 'deepseek',
        kind: 'balance',
        statusText: '日均 ¥2.62',
        balance: { amount: 36.8, currency: 'CNY' },
      }),
    ],
  }

  it('renders no balance number when hideBalance is on', () => {
    const markup = render(
      <ThemeProvider forcedTheme="fjord" forcedMode="dark">
        <PublicBoard options={{ ...options, ids: [] }} summary={summary} error={null} />
      </ThemeProvider>,
    )
    expect(markup).toContain('GLM 主号')
    expect(markup).toContain('DeepSeek 生产号')
    expect(markup).toContain('data-hide-balance="true"')
    expect(markup).toContain('--embed-cols:3')
    expect(markup).not.toContain('36.8')
    expect(markup).not.toContain('¥')
    expect(markup).not.toContain('日均')
  })

  it('renders transparently and without admin navigation', () => {
    const markup = render(
      <ThemeProvider forcedTheme="sand" forcedMode="light">
        <PublicBoard options={{ ...options, cols: 1 }} summary={summary} error={null} />
      </ThemeProvider>,
    )
    expect(markup).toContain('background:transparent')
    expect(markup).not.toContain('总览')
    expect(markup).not.toContain('MCP')
    expect(markup).not.toContain('设置')
  })

  it('renders read-only boards without drag wiring and follows the density shape', () => {
    const compact = render(
      <ThemeProvider forcedTheme="fjord" forcedMode="dark">
        <PublicBoard options={{ ...options, density: 'compact', ids: [] }} summary={summary} error={null} />
      </ThemeProvider>,
    )
    expect(compact).toContain('data-focus-ring')
    expect(compact).not.toContain('data-metric-progress-bar')
    expect(compact).not.toContain('draggable="true"')
    expect(compact).not.toContain('is-draggable')

    const full = render(
      <ThemeProvider forcedTheme="fjord" forcedMode="dark">
        <PublicBoard options={{ ...options, density: 'full', ids: [] }} summary={summary} error={null} />
      </ThemeProvider>,
    )
    expect(full).toContain('data-metric-progress-bar')
    expect(full).toContain('role="progressbar"')
    expect(full).not.toContain('data-focus-ring')
    expect(full).not.toContain('draggable="true"')
    expect(full).not.toContain('is-draggable')
  })

  it('renders EmbedPolicyCard states, plain preset mapping, Homepage/Scriptable snippets and badge options', () => {
    const lockedPolicy: EmbedPolicy = {
      enabled: false,
      requireToken: true,
      forceHideBalance: true,
      frameAncestors: "'self' https://home.example",
    }
    const lockedMarkup = render(
      <EmbedPolicyCard
        policy={lockedPolicy}
        busy={false}
        error={null}
        notice={null}
        onToggleField={vi.fn()}
        onSaveFrameAncestors={vi.fn()}
      />,
    )
    expect(lockedMarkup).toContain('公开嵌入安全策略')
    expect(lockedMarkup).toContain('默认安全已收敛')
    expect(lockedMarkup).toContain('允许嵌入到其他网页')
    expect(lockedMarkup).toContain('仅允许指定网站')
    expect(lockedMarkup).toContain('https://home.example')
    expect(lockedMarkup).not.toContain('CSP frame-ancestors')
    expect(lockedMarkup).not.toContain('Embed Scope')

    const enabledMarkup = render(
      <EmbedPolicyCard
        policy={{ ...lockedPolicy, enabled: true, frameAncestors: "'self'" }}
        busy={false}
        error={null}
        notice={null}
        onToggleField={vi.fn()}
        onSaveFrameAncestors={vi.fn()}
      />,
    )
    expect(enabledMarkup).toContain('公开嵌入已开启')
    expect(enabledMarkup).not.toContain('id="embed-custom-origins"')

    const yaml = buildHomepageYaml('https://token.example', options, true)
    expect(yaml).toContain('type: customapi')
    expect(yaml).toContain('Authorization: Bearer mt_YOUR_EMBED_TOKEN')

    const js = buildScriptableJs('https://token.example', options, false)
    expect(js).toContain('new Request("https://token.example/api/v1/embed/summary?')
    expect(js).toContain('Script.setWidget(w)')

    const badgeMarkup = render(
      <BadgeCard
        accounts={[
          { id: 'c1', name: '生产主号', providerId: 'deepseek' },
          { id: 'c2', name: '生产主号', providerId: 'newAPI' },
        ]}
        target="c1"
        hideBalance
        badgeUrl="https://token.example/badge/c1.svg?hideBalance=true"
        copied={null}
        embedEnabled={false}
        onTarget={vi.fn()}
        onHideBalance={vi.fn()}
        onCopy={vi.fn()}
      />,
    )
    expect(badgeMarkup).toContain('生产主号 · DeepSeek')
    expect(badgeMarkup).toContain('生产主号 · New API')
    expect(badgeMarkup).toContain('公开嵌入已关闭')
  })

  it('handles preset switching, blocks empty custom site submission, and saves normalized origins', async () => {
    ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
    const container = document.createElement('div')
    document.body.appendChild(container)
    const root = createRoot(container)
    const onSaveFrameAncestors = vi.fn()

    try {
      await act(async () => {
        root.render(
          <ThemeProvider>
            <EmbedPolicyCard
              policy={{
                enabled: true,
                requireToken: false,
                forceHideBalance: true,
                frameAncestors: "'self'",
              }}
              busy={false}
              error={null}
              notice={null}
              onToggleField={vi.fn()}
              onSaveFrameAncestors={onSaveFrameAncestors}
            />
          </ThemeProvider>,
        )
      })

      const select = container.querySelector('#embed-frame-preset') as HTMLSelectElement
      expect(select.value).toBe('self')
      expect(container.querySelector('#embed-custom-origins')).toBeNull()

      const setSelectValue = (val: string) => {
        const setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set
        setter?.call(select, val)
        select.dispatchEvent(new Event('change', { bubbles: true }))
      }

      await act(async () => {
        setSelectValue('custom')
      })

      const textarea = container.querySelector('#embed-custom-origins') as HTMLTextAreaElement
      expect(textarea).not.toBeNull()

      const saveBtn = Array.from(container.querySelectorAll('button')).find((b) =>
        b.textContent?.includes('保存策略'),
      ) as HTMLButtonElement

      await act(async () => {
        saveBtn.click()
      })
      expect(onSaveFrameAncestors).not.toHaveBeenCalled()
      expect(container.querySelector('[role="alert"]')?.textContent).toContain('请至少填写一个')

      await act(async () => {
        const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')?.set
        setter?.call(textarea, 'https://home.example.com/\nhttp://192.168.31.10:3000')
        textarea.dispatchEvent(new Event('input', { bubbles: true }))
      })

      await act(async () => {
        saveBtn.click()
      })
      expect(onSaveFrameAncestors).toHaveBeenCalledWith(
        "'self' https://home.example.com http://192.168.31.10:3000",
      )

      await act(async () => {
        setSelectValue('none')
      })
      expect(container.querySelector('#embed-custom-origins')).toBeNull()
      await act(async () => {
        saveBtn.click()
      })
      expect(onSaveFrameAncestors).toHaveBeenCalledWith("'none'")
    } finally {
      act(() => root.unmount())
      container.remove()
    }
  })
})
