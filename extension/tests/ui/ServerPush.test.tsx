import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import {
  ServerPushCompletedPanel,
  ServerPushPreviewPanel,
  ServerSyncSection,
  pushOverwriteConfirmationMessage,
  pushOverwriteWarningMessage,
} from '../../src/options/ServerSyncSection'
import type {
  ServerSyncMode,
  ServerSyncPushApplyResult,
  ServerSyncPushItem,
  ServerSyncPushPlan,
  ServerSyncPushPreviewResult,
} from '../../src/domain/serverSync'
import { DEFAULT_RUNTIME_STATE } from '../../src/domain/types'
import type { RuntimeStateHook } from '../../src/ui/hooks/useRuntimeState'

const hook: RuntimeStateHook = {
  state: DEFAULT_RUNTIME_STATE,
  loading: false,
  error: '',
  reload: async () => undefined,
  updateSettings: async () => undefined,
  request: async () => null,
}

function defaultPushItems(): ServerSyncPushItem[] {
  return [
    {
      id: 'add-1',
      name: 'Local Add',
      providerId: 'opencode',
      keySuffix: 'cret',
      action: 'add',
      reason: '',
    },
    {
      id: 'upd-1',
      name: 'Local Update',
      providerId: 'deepseek',
      keySuffix: 'ting',
      action: 'update',
      reason: '',
    },
    {
      id: 'conf-1',
      name: 'Local Conflict',
      providerId: 'deepseek',
      keySuffix: 'lict',
      action: 'skipConflict',
      reason: '服务端已有同 ID 但供应商不同的凭证（existing credential uses provider glm），增量合并时跳过',
    },
    {
      id: 'dup-1',
      name: 'Local Dup',
      providerId: 'glm',
      keySuffix: 'rker',
      action: 'skipDuplicate',
      reason: '服务端已有同密钥凭证「Server Dup」',
    },
    {
      id: 'unavail-1',
      name: 'Local Broken',
      providerId: 'glm',
      keySuffix: 'brok',
      action: 'skipUnavailable',
      reason: '无法读取本机凭证密钥，已跳过',
    },
  ]
}

function makePushPlan(options: {
  mode?: ServerSyncMode
  uploadTotal?: number
  serverOnlyCount?: number
  canApply?: boolean
  items?: ServerSyncPushItem[]
} = {}): ServerSyncPushPlan {
  const mode = options.mode ?? 'merge'
  const uploadTotal = options.uploadTotal ?? 3
  const serverOnlyCount = options.serverOnlyCount ?? 2
  const items = options.items ?? defaultPushItems()
  const countAction = (action: ServerSyncPushItem['action']) =>
    items.filter((item) => item.action === action).length
  const serverOnly = Array.from({ length: serverOnlyCount }, (_, index) => ({
    id: `server-only-${index}`,
    name: `Server Only ${index}`,
    providerId: 'glm' as const,
    keySuffix: 'only',
  }))
  return {
    mode,
    items,
    serverOnly,
    counts: {
      added: countAction('add'),
      updated: countAction('update'),
      skippedConflict: countAction('skipConflict'),
      skippedDuplicate: countAction('skipDuplicate'),
      skippedUnavailable: countAction('skipUnavailable'),
      serverOnly: serverOnlyCount,
      removed: mode === 'overwrite' ? serverOnlyCount : 0,
      uploadTotal,
      resultingServerTotal: mode === 'overwrite' ? uploadTotal : 5,
    },
    canApply: options.canApply ?? true,
  }
}

function makePushPreview(
  merge = makePushPlan(),
  overwrite = makePushPlan({ mode: 'overwrite', serverOnlyCount: 2 }),
): ServerSyncPushPreviewResult {
  return {
    address: 'https://mytoken.home',
    defaultMode: 'merge',
    merge,
    overwrite,
    warnings: ['credential ignored metadata keys: unsafeKey'],
  }
}

function noop(): void {}

describe('server push options UI', () => {
  it('defaults to the pull direction and keeps the existing pull form intact', () => {
    const html = renderToStaticMarkup(<ServerSyncSection hook={hook} onClose={noop} />)
    expect(html).toContain('同步方向')
    expect(html).toContain('aria-label="同步方向"')
    expect(html).toContain('从服务器拉取')
    expect(html).toContain('推送到服务器')
    expect(html).toMatch(/aria-pressed="true"[^>]*>从服务器拉取/)
    expect(html).toContain('从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置')
    expect(html).toContain('服务端地址')
    expect(html).toContain('账号（用户名）')
    expect(html).toContain('密码')
    expect(html).toContain('记住密码')
    expect(html).toContain('role="switch"')
    expect(html).toContain('连接并预览')
    expect(html).not.toContain('仅推送凭证')
    expect(html).not.toContain('推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。')
  })

  it('renders the push direction form with the credentials-only notice', () => {
    const html = renderToStaticMarkup(
      <ServerSyncSection hook={hook} onClose={noop} initialDirection="push" />,
    )
    expect(html).toContain('aria-label="同步方向"')
    expect(html).toMatch(/aria-pressed="true"[^>]*>推送到服务器/)
    expect(html).toContain('将本机凭证推送到 MyToken Docker 服务端；只写服务端凭证，不改服务端偏好设置')
    expect(html).toContain('仅推送凭证')
    expect(html).toContain('推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。')
    expect(html).toContain('服务端地址')
    expect(html).toContain('账号（用户名）')
    expect(html).toContain('密码')
    expect(html).toContain('记住密码')
    expect(html).toContain('role="switch"')
    expect(html).toContain('连接并预览')
  })

  it('builds destructive overwrite-server warning and confirmation copy with counts', () => {
    expect(
      pushOverwriteWarningMessage(
        makePushPlan({ mode: 'overwrite', uploadTotal: 0, canApply: false, items: [] }),
      ),
    ).toBe('本机没有可推送的凭证，无法覆盖服务端。')
    expect(
      pushOverwriteWarningMessage(
        makePushPlan({ mode: 'overwrite', uploadTotal: 3, serverOnlyCount: 0 }),
      ),
    ).toBe('将用本机的 3 条凭证整体替换服务端凭证，服务端没有独有的凭证会被删除。此操作无法撤销。')
    expect(
      pushOverwriteWarningMessage(
        makePushPlan({ mode: 'overwrite', uploadTotal: 3, serverOnlyCount: 2 }),
      ),
    ).toBe('将删除服务端独有的 2 条凭证，并以本机的 3 条凭证整体替换服务端。此操作无法撤销。')
    expect(
      pushOverwriteConfirmationMessage(
        makePushPlan({ mode: 'overwrite', uploadTotal: 3, serverOnlyCount: 0 }),
      ),
    ).toBe('将用本机的 3 条凭证整体替换服务端凭证。此操作无法撤销。')
    expect(
      pushOverwriteConfirmationMessage(
        makePushPlan({ mode: 'overwrite', uploadTotal: 3, serverOnlyCount: 2 }),
      ),
    ).toBe('将删除服务端独有的 2 条凭证，并推送本机 3 条凭证。此操作无法撤销。')
  })

  it('renders push preview stats, item details, server-only list and errors', () => {
    const preview = makePushPreview()
    const plan = preview.merge
    const html = renderToStaticMarkup(
      <ServerPushPreviewPanel
        preview={preview}
        plan={plan}
        mode="merge"
        error="示例错误文案"
        applying={false}
        confirmOverwrite={false}
        onModeChange={noop}
        onReturnToForm={noop}
        onApplyClick={noop}
        onApply={noop}
        onCancelConfirm={noop}
      />,
    )

    expect(html).toContain('仅推送凭证')
    expect(html).toContain(
      '推送只写服务端凭证，不改服务端偏好设置；上传文档的偏好设置会原样使用服务端当前值。',
    )
    expect(html).toContain('推送方式')
    expect(html).toContain('增量合并')
    expect(html).toContain('覆盖服务端')
    expect(html).toContain('aria-label="推送模式"')
    expect(html).toContain('服务端：https://mytoken.home')
    expect(html).toContain('将上传 3 条凭证')
    expect(html).toContain('推送后服务端共 5 条')
    expect(html).toContain('新增 1')
    expect(html).toContain('更新 1')
    expect(html).toContain('冲突跳过 1')
    expect(html).toContain('重复跳过 1')
    expect(html).toContain('无法读取跳过 1')
    expect(html).toContain('服务端独有保留 2')
    expect(html).not.toContain('服务端将删除 2')

    expect(html).toContain('推送明细')
    expect(html).toContain('Local Add')
    expect(html).toContain('Local Update')
    expect(html).toContain('Local Conflict')
    expect(html).toContain('Local Dup')
    expect(html).toContain('Local Broken')
    expect(html).toContain('尾号 cret')
    expect(html).toContain('尾号 only')
    expect(html).toContain('服务端已有同 ID 但供应商不同的凭证')
    expect(html).toContain('服务端已有同密钥凭证「Server Dup」')
    expect(html).toContain('无法读取本机凭证密钥，已跳过')
    expect(html).toContain('服务端独有保留的凭证（2）')
    expect(html).toContain('Server Only 0')
    expect(html).toContain('credential ignored metadata keys: unsafeKey')
    expect(html).toContain('示例错误文案')
    expect(html).toContain('更换服务器')
    expect(html).toContain('aria-label="应用服务器推送"')
    expect(html).toContain('>应用<')
    expect(html).not.toContain('确定覆盖服务端凭证？')
    expect(html).not.toContain('覆盖服务端为破坏性操作')
  })

  it('renders overwrite-server warning, deletion list and counted confirmation dialog', () => {
    const preview = makePushPreview()
    const plan = preview.overwrite
    const html = renderToStaticMarkup(
      <ServerPushPreviewPanel
        preview={preview}
        plan={plan}
        mode="overwrite"
        error=""
        applying={false}
        confirmOverwrite={true}
        onModeChange={noop}
        onReturnToForm={noop}
        onApplyClick={noop}
        onApply={noop}
        onCancelConfirm={noop}
      />,
    )

    expect(html).toContain('服务端将删除 2')
    expect(html).not.toContain('服务端独有保留')
    expect(html).toContain('覆盖服务端为破坏性操作')
    expect(html).toContain(
      '将删除服务端独有的 2 条凭证，并以本机的 3 条凭证整体替换服务端。此操作无法撤销。',
    )
    expect(html).toContain('服务端将删除的凭证（2）')
    expect(html).toContain('Server Only 0')
    expect(html).toContain('aria-label="确定覆盖服务端凭证？"')
    expect(html).toContain('role="alertdialog"')
    expect(html).toContain('确定覆盖服务端凭证？')
    expect(html).toContain('将删除服务端独有的 2 条凭证，并推送本机 3 条凭证。此操作无法撤销。')
    expect(html).toContain('覆盖服务端并推送 3 条')
  })

  it('disables applying and explains why when nothing is pushable', () => {
    const duplicateOnly = makePushPlan({
      uploadTotal: 0,
      canApply: false,
      items: [
        {
          id: 'dup-1',
          name: 'Local Dup',
          providerId: 'glm',
          keySuffix: 'rker',
          action: 'skipDuplicate',
          reason: '服务端已有同密钥凭证「Server Dup」',
        },
      ],
    })
    const preview = makePushPreview(duplicateOnly)
    const html = renderToStaticMarkup(
      <ServerPushPreviewPanel
        preview={preview}
        plan={duplicateOnly}
        mode="merge"
        error=""
        applying={false}
        confirmOverwrite={false}
        onModeChange={noop}
        onReturnToForm={noop}
        onApplyClick={noop}
        onApply={noop}
        onCancelConfirm={noop}
      />,
    )
    expect(html).toContain('无需推送')
    expect(html).toContain('本机凭证均已在服务端存在同密钥凭证，没有需要推送的凭证。')
    expect(html).toMatch(/aria-label="应用服务器推送"[^>]*disabled/)

    const unreadableOnly = makePushPlan({
      uploadTotal: 0,
      canApply: false,
      items: [
        {
          id: 'unavail-1',
          name: 'Local Broken',
          providerId: 'glm',
          keySuffix: 'brok',
          action: 'skipUnavailable',
          reason: '无法读取本机凭证密钥，已跳过',
        },
      ],
    })
    const unreadableHtml = renderToStaticMarkup(
      <ServerPushPreviewPanel
        preview={makePushPreview(unreadableOnly)}
        plan={unreadableOnly}
        mode="merge"
        error=""
        applying={false}
        confirmOverwrite={false}
        onModeChange={noop}
        onReturnToForm={noop}
        onApplyClick={noop}
        onApply={noop}
        onCancelConfirm={noop}
      />,
    )
    expect(unreadableHtml).toContain(
      '本机凭证密钥无法读取，没有需要推送的凭证，请重新保存凭证后再试。',
    )
  })

  it('renders push completion summary, counts and the no-server-preference note', () => {
    const result: ServerSyncPushApplyResult = {
      mode: 'merge',
      added: 2,
      updated: 1,
      skipped: 3,
      skippedConflict: 1,
      skippedDuplicate: 1,
      skippedUnavailable: 1,
      removed: 0,
      resultingServerTotal: 5,
      warnings: ['server warning'],
      address: 'https://mytoken.home',
      summary: '推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，无法读取跳过 1。',
    }
    const html = renderToStaticMarkup(
      <ServerPushCompletedPanel result={result} onClose={noop} />,
    )
    expect(html).toContain('推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，无法读取跳过 1。')
    expect(html).toContain('新增 2')
    expect(html).toContain('更新 1')
    expect(html).toContain('冲突跳过 1')
    expect(html).toContain('重复跳过 1')
    expect(html).toContain('无法读取跳过 1')
    expect(html).toContain('server warning')
    expect(html).toContain('推送只写服务端凭证，未改动服务端偏好设置。')
    expect(html).toContain('完成')
    expect(html).not.toContain('服务端删除')

    const overwrite: ServerSyncPushApplyResult = {
      ...result,
      mode: 'overwrite',
      skippedUnavailable: 0,
      removed: 2,
      warnings: [],
      summary: '推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，删除服务端独有 2 条。',
    }
    const overwriteHtml = renderToStaticMarkup(
      <ServerPushCompletedPanel result={overwrite} onClose={noop} />,
    )
    expect(overwriteHtml).toContain(
      '推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，删除服务端独有 2 条。',
    )
    expect(overwriteHtml).toContain('服务端删除 2')
    expect(overwriteHtml).not.toContain('无法读取跳过')
  })
})
