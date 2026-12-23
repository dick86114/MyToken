import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import { DataSourceSection } from '../../src/options/DataSourceSection'
import { DEFAULT_RUNTIME_STATE, DEFAULT_SETTINGS, type RuntimeState } from '../../src/domain/types'
import type { RuntimeStateHook } from '../../src/ui/hooks/useRuntimeState'

function hookFor(state: RuntimeState): RuntimeStateHook {
  return {
    state,
    loading: false,
    error: '',
    reload: async () => undefined,
    updateSettings: async () => undefined,
    request: async () => null,
  }
}

const state: RuntimeState = {
  ...DEFAULT_RUNTIME_STATE,
  mode: 'standalone',
  settings: { ...DEFAULT_SETTINGS, mode: 'standalone' },
}

describe('extension backup copy', () => {
  it('describes full backups as plaintext and masked backups as non-importable', () => {
    const html = renderToStaticMarkup(<DataSourceSection hook={hookFor(state)} />)

    expect(html).toContain('导出完整备份（含明文密钥）')
    expect(html).toContain('导出脱敏备份（不可导入）')
    expect(html).toContain('完整备份为明文 JSON（含密钥）')
    expect(html).toContain('脱敏备份不含密钥')
    expect(html).toContain('不可导入')
    expect(html).not.toContain('AES-GCM')
    expect(html).not.toContain('加密备份')
    expect(html).not.toContain('导出加密备份')
  })
})
