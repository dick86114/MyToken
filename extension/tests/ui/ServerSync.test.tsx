import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { DataSourceSection } from '../../src/options/DataSourceSection'
import {
  ServerSyncSection,
  overwriteConfirmationMessage,
  overwriteWarningMessage,
} from '../../src/options/ServerSyncSection'
import type { ServerSyncPreviewPlan } from '../../src/domain/serverSync'
import { DEFAULT_RUNTIME_STATE } from '../../src/domain/types'
import type { RuntimeStateHook } from '../../src/ui/hooks/useRuntimeState'

function emptyPlan(items: number, localOnly: number): ServerSyncPreviewPlan {
  return {
    mode: 'overwrite',
    items: Array.from({ length: items }, (_, index) => ({
      id: `id-${index}`,
      name: `server-${index}`,
      providerId: 'deepseek',
      action: 'add',
      reason: '',
    })),
    localOnly: Array.from({ length: localOnly }, (_, index) => ({
      id: `local-${index}`,
      name: `local-${index}`,
      providerId: 'glm',
    })),
    counts: {
      added: items,
      updated: 0,
      skippedConflict: 0,
      skippedDuplicate: 0,
      localOnly,
      removed: localOnly,
      resultingTotal: items,
    },
  }
}

const hook: RuntimeStateHook = {
  state: DEFAULT_RUNTIME_STATE,
  loading: false,
  error: '',
  reload: async () => undefined,
  updateSettings: async () => undefined,
  request: async () => null,
}

describe('server sync options UI', () => {
  it('exposes the server sync entry in the data source section', () => {
    const html = renderToStaticMarkup(<DataSourceSection hook={hook} />)
    expect(html).toContain('同步服务器凭证')
    expect(html).toContain('双向同步凭证')
    expect(html).toContain('aria-expanded="false"')
  })

  it('renders the form with address, optional username, password, remember toggle and plain HTTP warning copy', () => {
    const html = renderToStaticMarkup(<ServerSyncSection hook={hook} onClose={() => undefined} />)
    expect(html).toContain('服务端地址')
    expect(html).toContain('账号（用户名）')
    expect(html).toContain('留空兼容单管理员实例')
    expect(html).toContain('>密码</span>')
    expect(html).toContain('记住密码')
    expect(html).toContain('按服务端地址和账号区分')
    expect(html).toContain('上次使用的地址和账号会自动记住')
    expect(html).toContain('连接并预览')
    expect(html).toContain('role="switch"')
    expect(html).toContain('aria-checked="false"')
  })

  it('builds destructive overwrite warning and confirmation copy with counts', () => {
    expect(overwriteWarningMessage(emptyPlan(0, 0))).toBe(
      '服务端没有凭证，本地也没有凭证，覆盖后本地凭证列表保持为空。',
    )
    expect(overwriteWarningMessage(emptyPlan(0, 3))).toBe(
      '服务端没有凭证，覆盖后将删除本地全部 3 条凭证，本地凭证列表会变为空。此操作无法撤销。',
    )
    expect(overwriteWarningMessage(emptyPlan(2, 0))).toBe(
      '将以服务端的 2 条凭证整体替换本地凭证，本地没有独有的凭证会被删除。此操作无法撤销。',
    )
    expect(overwriteWarningMessage(emptyPlan(2, 3))).toBe(
      '将删除本机独有的 3 条凭证，并以服务端的 2 条凭证整体替换本地。此操作无法撤销。',
    )
    expect(overwriteConfirmationMessage(emptyPlan(0, 0))).toBe(
      '服务端没有凭证，本地凭证列表将保持为空。',
    )
    expect(overwriteConfirmationMessage(emptyPlan(0, 3))).toBe(
      '服务端没有凭证，将删除本地全部 3 条凭证。此操作无法撤销。',
    )
    expect(overwriteConfirmationMessage(emptyPlan(2, 3))).toBe(
      '将删除本地独有的 3 条凭证，并导入服务端 2 条凭证。此操作无法撤销。',
    )
  })
})
