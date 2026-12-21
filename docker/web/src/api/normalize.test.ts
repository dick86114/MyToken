import { describe, expect, it } from 'vitest'
import {
  normalizeAccountDetail,
  normalizeAdminUser,
  normalizeAdminUsers,
  normalizeBackupImportResult,
  normalizeBackupPreview,
  normalizeCredential,
  normalizeCredentials,
  normalizeCredentialTestResult,
  normalizeEmbedPolicy,
  normalizeLLMModelsResult,
  normalizeRefresh,
  normalizeSession,
  normalizeSettings,
  normalizeSummary,
  normalizeTransferPullPreview,
  normalizeTransferPullResult,
  normalizeWorkspaceMember,
  normalizeWorkspaceMembers,
} from './normalize'
import { formatRelativeTime, toMillis } from '../utils/time'

const RAW_SUMMARY = {
  data: {
    cachedAt: '2026-12-01T10:30:00+08:00',
    accounts: [
      {
        credential_id: 'id-glm',
        name: 'GLM 主号',
        provider_id: 'glm',
        credential_kind: 'apiKey',
        kind: 'periodic',
        health_status: 'warning',
        plan_name: 'Coding Plan',
        status_text: '已触 80%',
        key_masked: 'sk-****1a2b',
        metadata_json: '{"region":"cn-beijing","userID":7}',
        metrics_json: JSON.stringify([
          {
            metric_id: 'fiveHour',
            name: '5 小时',
            used_percent: 86,
            reset_at: 1764567890,
            status_text: '52m',
          },
          { metric_id: 'weekly', name: '周额度', used_percent: 74 },
        ]),
        fetched_at: 1764567890,
        refresh_interval_sec: 300,
        uptime_24h: 0.997,
        cooldown_until: 1764568000,
        auto_paused: 0,
      },
    ],
    kpis: {
      total_accounts: 1,
      enabled_accounts: 1,
      alert_count: 1,
      balances: [{ currency: 'CNY', amount: 36.8 }],
      cache_hit_rate: 0.933,
      sync_success_rate_24h: 0.96,
      sync_total_24h: 50,
      sync_failed_24h: 2,
      last_sync_at: 1764567890,
      next_refresh_at: 1764568000,
    },
  },
}

describe('summary normalization', () => {
  it('accepts snake_case Go shapes and JSON string columns', () => {
    const summary = normalizeSummary(RAW_SUMMARY)
    expect(summary.accounts).toHaveLength(1)
    const account = summary.accounts[0]
    expect(account.id).toBe('id-glm')
    expect(account.providerId).toBe('glm')
    expect(account.kind).toBe('progress')
    expect(account.healthStatus).toBe('warning')
    expect(account.planName).toBe('Coding Plan')
    expect(account.keyMasked).toBe('sk-****1a2b')
    expect(account.metadata).toEqual({ region: 'cn-beijing', userID: 7 })
    expect(account.metrics).toHaveLength(2)
    expect(account.metrics[0].percent).toBe(86)
    expect(account.metrics[0].tone).toBe('warning')
    expect(account.metrics[0].resetAt).toBe(1764567890)
    expect(account.metrics[0].detail).toBe('52m')
    expect(account.refreshIntervalSec).toBe(300)
    expect(account.uptime24h).toBe(0.997)
    expect(account.cooldownUntil).toBe(1764568000)
    expect(account.autoPaused).toBe(false)
    expect(summary.kpis.totalAccounts).toBe(1)
    expect(summary.kpis.alertCount).toBe(1)
    expect(summary.kpis.cacheHitRate).toBe(0.933)
    expect(summary.kpis.syncSuccessRate24h).toBe(0.96)
    expect(summary.kpis.syncTotal24h).toBe(50)
    expect(summary.kpis.syncFailed24h).toBe(2)
    expect(summary.kpis.balances).toEqual([{ currency: 'CNY', amount: 36.8 }])
  })

  it('maps the concrete backend KPI block, settings and refreshedAt', () => {
    const summary = normalizeSummary({
      accounts: [
        { id: 'a', name: 'A', providerId: 'glm', healthStatus: 'warning', metrics: [] },
        { id: 'b', name: 'B', providerId: 'glm', healthStatus: 'stale', metrics: [] },
      ],
      kpis: { total: 2, enabled: 1, warning: 1, critical: 0, stale: 1 },
      settings: { theme: 'fjord', appearance: 'dark', density: 'compact' },
      refreshedAt: 1796090000,
    })
    expect(summary.kpis.totalAccounts).toBe(2)
    expect(summary.kpis.enabledAccounts).toBe(1)
    expect(summary.kpis.alertCount).toBe(2)
    expect(summary.kpis.activeAlerts).toBe(0)
    expect(summary.kpis.alertHistoryCount).toBe(0)
    expect(summary.kpis.syncSuccessRate24h).toBeNull()
    expect(summary.kpis.syncTotal24h).toBe(0)
    expect(summary.kpis.syncFailed24h).toBe(0)
    expect(summary.kpis.lastSyncAt).toBe(1796090000)
    expect(summary.settings).toEqual({
      theme: 'fjord',
      appearance: 'dark',
      density: 'compact',
    })
  })

  it('treats Unix epoch zero as never fetched', () => {
    expect(toMillis(0)).toBeNull()
    expect(formatRelativeTime(0)).toBe('—')
  })

  it('uses the valueGrid shape for one quota metric plus value metrics', () => {
    const summary = normalizeSummary({
      accounts: [
        {
          id: 'id-newapi',
          name: 'NAS NewAPI',
          provider_id: 'newAPI',
          metrics: [
            { id: 'quota', semantic: 'usedQuota', percent: 28, detail: '$144.2 / $200' },
            { id: 'today', semantic: 'value', label: '今日 Token', value: 1842910 },
            { id: 'rpm', semantic: 'value', label: 'RPM / TPM', value: '18 / 42.5K' },
          ],
        },
      ],
    })
    expect(summary.accounts[0].kind).toBe('valueGrid')
  })

  it('keeps periodic accounts with percent windows and a balance metric on progress', () => {
    // OpenDesign：Go 快照 kind=periodic + 双 usedPercent 窗口 + balanceValue 指标。
    // 旧逻辑被 balance 语义抢走归类，AccountCard 的 balance 分支会跳过全部窗口。
    const summary = normalizeSummary({
      accounts: [
        {
          credential_id: 'id-opendesign',
          name: 'OpenDesign 主力',
          provider_id: 'opendesign',
          credential_kind: 'apiKey',
          kind: 'periodic',
          health_status: 'normal',
          plan_name: 'OpenDesign Go',
          metrics: [
            { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 10, currency: 'USD', resetAt: 1797397200 },
            { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 5.45, currency: 'USD', resetAt: 1797897600 },
            { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 0.64, currency: 'USD' },
          ],
        },
      ],
    })
    const account = summary.accounts[0]
    expect(account.kind).toBe('progress')
    expect(account.metrics.map((metric) => metric.id)).toEqual(['five-hour', 'weekly', 'balance'])
    expect(account.metrics[0].percent).toBe(10)
    expect(account.metrics[2].percent ?? null).toBeNull()
    expect(account.balance?.amount).toBeCloseTo(0.64)
    expect(account.balance?.currency).toBe('USD')
  })

  it('prefers percent windows over a top-level balance field', () => {
    const summary = normalizeSummary({
      accounts: [
        {
          id: 'id-od-top-balance',
          name: 'OpenDesign',
          provider_id: 'opendesign',
          kind: 'periodic',
          balance: { amount: 1.2, currency: 'USD' },
          metrics: [
            { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 12 },
            { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 3 },
          ],
        },
      ],
    })
    expect(summary.accounts[0].kind).toBe('progress')
  })

  it('falls back to balance for periodic accounts without any percent window', () => {
    // Coding Plan 未开通（eligible=false）时只剩余额指标，保持余额卡形态。
    const summary = normalizeSummary({
      accounts: [
        {
          id: 'id-od-off',
          name: 'OpenDesign 未开通',
          provider_id: 'opendesign',
          kind: 'periodic',
          metrics: [
            { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 3.25, currency: 'USD' },
          ],
        },
      ],
    })
    expect(summary.accounts[0].kind).toBe('balance')
  })

  it('keeps explicit balance kind even when percent metrics are present', () => {
    const summary = normalizeSummary({
      accounts: [
        {
          id: 'id-mm-api',
          name: 'MiniMax 按量',
          provider_id: 'minimax',
          kind: 'balance',
          metrics: [
            { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 12, currency: 'CNY' },
            { id: 'some-percent', label: '额度', semantic: 'usedQuota', usedPercent: 30 },
          ],
        },
      ],
    })
    expect(summary.accounts[0].kind).toBe('balance')
  })

  it('classifies MiniMax and StepFun snapshots by billing mode through real inferKind', () => {
    // 原始 Go 快照形态：套餐 kind=periodic + usedPercent 窗口；按量 kind=balance + balanceValue。
    const summary = normalizeSummary({
      accounts: [
        {
          credential_id: 'id-mm-plan',
          name: 'MiniMax M Plan',
          provider_id: 'minimax',
          credential_kind: 'apiKey',
          kind: 'periodic',
          health_status: 'normal',
          plan_name: 'M Plan',
          metrics: [
            { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 8, resetAt: 1797397200 },
            { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 42.5, resetAt: 1797897600 },
          ],
        },
        {
          credential_id: 'id-mm-api',
          name: 'MiniMax 按量',
          provider_id: 'minimax',
          credential_kind: 'apiKey',
          kind: 'balance',
          health_status: 'normal',
          plan_name: '按量余额',
          metrics: [
            { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 128.4, currency: 'CNY' },
            { id: 'cashBalance', label: '现金余额', semantic: 'value', value: 100, currency: 'CNY' },
            { id: 'voucherBalance', label: '代金券', semantic: 'value', value: 28.4, currency: 'CNY' },
            { id: 'availability', label: '账户状态', semantic: 'status', value: 1 },
          ],
        },
        {
          credential_id: 'id-sf-plan',
          name: '阶跃星辰 Step Plan',
          provider_id: 'stepfun',
          credential_kind: 'apiKey',
          kind: 'periodic',
          health_status: 'normal',
          plan_name: 'Token-Plus-月付',
          metrics: [
            { id: 'bonus-bonus', label: '加油包额度', semantic: 'usedQuota', usedPercent: 43.75 },
            { id: 'plan-total', label: '本月额度', semantic: 'usedQuota', usedPercent: 63 },
            { id: 'plan-status', label: '订阅状态', semantic: 'status', value: 1 },
          ],
        },
        {
          credential_id: 'id-sf-api',
          name: '阶跃星辰 API',
          provider_id: 'stepfun',
          credential_kind: 'apiKey',
          kind: 'balance',
          health_status: 'normal',
          plan_name: 'API 余额',
          metrics: [
            { id: 'balance', label: '余额', semantic: 'balance', balanceValue: 128.4, currency: 'CNY' },
            { id: 'toppedUpBalance', label: '充值余额', semantic: 'value', value: 100, currency: 'CNY' },
            { id: 'grantedBalance', label: '赠金余额', semantic: 'value', value: 28.4, currency: 'CNY' },
            { id: 'availability', label: '账户状态', semantic: 'status', value: 1 },
          ],
        },
      ],
    })

    const [mmPlan, mmApi, sfPlan, sfApi] = summary.accounts
    expect(mmPlan.kind).toBe('progress')
    expect(mmPlan.metrics.map((metric) => metric.id)).toEqual(['five-hour', 'weekly'])
    expect(mmPlan.metrics.map((metric) => metric.percent)).toEqual([8, 42.5])

    // 显式 kind=balance 早退，按量余额不会被同卡的其他指标误判。
    expect(mmApi.kind).toBe('balance')
    expect(mmApi.balance?.amount).toBeCloseTo(128.4)
    expect(mmApi.balance?.currency).toBe('CNY')
    expect(mmApi.metrics.map((metric) => metric.id)).toEqual([
      'balance',
      'cashBalance',
      'voucherBalance',
      'availability',
    ])

    // 套餐含多个百分比窗口：即使首个窗口是加油包或带 status 指标，也保持 progress。
    expect(sfPlan.kind).toBe('progress')
    expect(sfPlan.metrics.filter((metric) => metric.percent != null).map((metric) => metric.id)).toEqual([
      'bonus-bonus',
      'plan-total',
    ])

    expect(sfApi.kind).toBe('balance')
    expect(sfApi.balance?.amount).toBeCloseTo(128.4)
    expect(sfApi.balance?.currency).toBe('CNY')
    expect(sfApi.metrics.map((metric) => metric.id)).toEqual([
      'balance',
      'toppedUpBalance',
      'grantedBalance',
      'availability',
    ])
  })

  it('falls back to balance for api snapshots without explicit kind and progress for plan windows', () => {
    const summary = normalizeSummary({
      accounts: [
        {
          id: 'id-sf-api-untyped',
          name: '阶跃星辰 API',
          provider_id: 'stepfun',
          health_status: 'normal',
          metrics: [
            { id: 'balance', label: '余额', semantic: 'balance', balanceValue: 12, currency: 'CNY' },
            { id: 'toppedUpBalance', label: '充值余额', semantic: 'value', value: 10, currency: 'CNY' },
          ],
        },
        {
          id: 'id-mm-plan-untyped',
          name: 'MiniMax M Plan',
          provider_id: 'minimax',
          health_status: 'normal',
          metrics: [
            { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 12 },
            { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 3 },
          ],
        },
      ],
    })
    expect(summary.accounts[0].kind).toBe('balance')
    expect(summary.accounts[1].kind).toBe('progress')
  })

  it('normalizes account detail with a balance object', () => {
    const detail = normalizeAccountDetail({
      account: {
        id: 'id-deepseek',
        name: 'DeepSeek',
        providerId: 'deepseek',
        kind: 'balance',
        healthStatus: 'normal',
        balance: {
          amount: 8.45,
          currency: 'USD',
          composition: '充值 $5 · 赠金 $3.45',
          estimatedRemainingDays: 9,
        },
      },
    })
    expect(detail?.kind).toBe('balance')
    expect(detail?.balance?.amount).toBe(8.45)
    expect(detail?.balance?.currency).toBe('USD')
    expect(detail?.balance?.estimatedRemainingDays).toBe(9)
  })
})

describe('migration and auth normalization', () => {
  it('normalizes dry-run previews with array or count fields', () => {
    const preview = normalizeBackupPreview({
      data: {
        added: [{ id: 'a', name: 'A', providerID: 'glm' }],
        updated: 2,
        conflicts: [{ id: 'c', reason: 'duplicate_id' }],
        total: 4,
      },
    })
    expect(preview.counts).toEqual({ added: 1, updated: 2, conflicts: 1, total: 4 })
    expect(preview.conflicts[0].reason).toBe('duplicate_id')
  })

  it('counts a post-import preview and keeps imported settings', () => {
    const result = normalizeBackupImportResult({
      dryRun: false,
      mode: 'merge',
      added: [{ id: 'a' }],
      updated: [{ id: 'b' }],
      conflicts: [],
      settings: { theme: 'sand', appearance: 'light', density: 'full' },
    })
    expect(result).toMatchObject({
      imported: 2,
      added: 1,
      updated: 1,
      conflicts: 0,
      settings: { theme: 'sand', appearance: 'light', density: 'full' },
    })
  })

  it('normalizes cooldown refresh responses', () => {
    const refresh = normalizeRefresh({
      accepted: false,
      reason: 'cooldown_active',
      cooldown_remaining_seconds: 17,
    })
    expect(refresh).toEqual({
      accepted: false,
      reason: 'cooldown_active',
      cooldownRemainingSeconds: 17,
    })
  })

  it('recognizes setup-required sessions', () => {
    expect(normalizeSession({ authenticated: false, initialized: false })).toMatchObject({
      authenticated: false,
      initialized: false,
    })
    expect(normalizeSession({ ok: true })).toMatchObject({ authenticated: true })
    expect(normalizeSession({ setup_required: true })).toMatchObject({ setupRequired: true })
    expect(normalizeSession({ authenticated: false, needsSetup: true })).toMatchObject({
      authenticated: false,
      setupRequired: true,
    })
  })

  it('reads user, active workspace and workspace list from the session payload', () => {
    const session = normalizeSession({
      authenticated: true,
      needsSetup: false,
      user: {
        id: 'u-alice',
        username: 'alice',
        displayName: 'Alice',
        isInstanceAdmin: true,
      },
      workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
      workspaces: [
        { id: 'ws-1', name: '默认空间', role: 'owner' },
        { id: 'ws-2', name: '团队空间', role: 'admin' },
      ],
    })
    expect(session.user).toEqual({
      id: 'u-alice',
      username: 'alice',
      displayName: 'Alice',
      isInstanceAdmin: true,
    })
    expect(session.workspace).toEqual({ id: 'ws-1', name: '默认空间', role: 'owner' })
    expect(session.workspaces).toHaveLength(2)
    expect(session.workspaces?.[1]?.role).toBe('admin')
  })

  it('tolerates snake_case session fields and falls back to the active workspace', () => {
    const session = normalizeSession({
      authenticated: true,
      user: { id: 'u-1', username: 'bob', display_name: 'Bob', is_instance_admin: false },
      current_workspace: { id: 'ws-1', name: '默认', role: 'member' },
    })
    expect(session.user).toMatchObject({ username: 'bob', displayName: 'Bob', isInstanceAdmin: false })
    expect(session.workspace).toEqual({ id: 'ws-1', name: '默认', role: 'member' })
    expect(session.workspaces).toEqual([{ id: 'ws-1', name: '默认', role: 'member' }])
  })

  it('drops account fields for unauthenticated sessions and unknown roles become viewer', () => {
    const session = normalizeSession({
      authenticated: false,
      user: { id: 'u-1', username: 'bob' },
      workspace: { id: 'ws-1', name: '默认', role: 'owner' },
    })
    expect(session.user).toBeNull()
    expect(session.workspace).toBeNull()
    expect(session.workspaces).toEqual([])

    const fallback = normalizeSession({
      authenticated: true,
      user: { id: 'u-1', username: 'bob' },
      workspace: { id: 'ws-1', name: '默认', role: 'superuser' },
    })
    expect(fallback.workspace?.role).toBe('viewer')
  })

  it('normalizes admin users and workspace members from envelopes and snake_case', () => {
    expect(
      normalizeAdminUsers({
        users: [
          {
            id: 'u-1',
            username: 'alice',
            display_name: 'Alice',
            is_instance_admin: true,
            is_disabled: false,
            created_at: 1760000000,
            last_login_at: 1760001000,
          },
          { id: 'bad' },
        ],
      }),
    ).toEqual([
      {
        id: 'u-1',
        username: 'alice',
        displayName: 'Alice',
        isInstanceAdmin: true,
        isDisabled: false,
        createdAt: 1760000000,
        lastLoginAt: 1760001000,
      },
    ])
    expect(normalizeAdminUser({ data: { user: { id: 'u-2', username: 'bob' } } })).toMatchObject({
      id: 'u-2',
      username: 'bob',
      isInstanceAdmin: false,
      isDisabled: false,
      lastLoginAt: null,
    })

    expect(
      normalizeWorkspaceMembers({
        members: [
          { user_id: 'u-1', username: 'alice', display_name: 'Alice', role: 'owner' },
          { userId: 'u-2', username: 'bob', role: 'member' },
        ],
      }),
    ).toEqual([
      { userId: 'u-1', username: 'alice', displayName: 'Alice', role: 'owner' },
      { userId: 'u-2', username: 'bob', displayName: '', role: 'member' },
    ])
    expect(
      normalizeWorkspaceMember({
        data: { member: { userId: 'u-3', username: 'carol', role: 'admin' } },
      }),
    ).toEqual({ userId: 'u-3', username: 'carol', displayName: '', role: 'admin' })
  })
})

describe('LAN transfer pull responses', () => {
  it('normalizes the preview and its credential actions', () => {
    const preview = normalizeTransferPullPreview({
      sessionId: '5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30',
      confirmCode: '482193',
      expiresAt: '2026-12-01T10:05:00Z',
      summary: {
        total: 2,
        importable: 1,
        added: 1,
        updated: 0,
        conflicts: 0,
        skipped: 1,
        skippedWithoutSecret: 1,
        credentials: [
          {
            credentialId: 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
            name: 'DeepSeek 主号',
            providerId: 'deepseek',
            credentialKind: 'bearerAPIKey',
            action: 'add',
          },
          {
            credentialId: 'b1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
            name: '小米',
            providerId: 'xiaomi',
            credentialKind: 'apiKey',
            action: 'skip',
            reason: 'no_secret',
          },
        ],
      },
    })
    expect(preview.confirmCode).toBe('482193')
    expect(preview.summary.skippedWithoutSecret).toBe(1)
    expect(preview.summary.credentials[0]).toMatchObject({
      providerId: 'deepseek',
      action: 'add',
    })
    expect(preview.summary.credentials[1].reason).toBe('no_secret')
  })

  it('normalizes the confirmation result with snake_case fallbacks', () => {
    expect(
      normalizeTransferPullResult({
        imported: 3,
        added: 2,
        updated: 1,
        conflicts: 0,
        skipped_without_secret: 1,
      }),
    ).toEqual({
      imported: 3,
      added: 2,
      updated: 1,
      conflicts: 0,
      skipped: 0,
      skippedWithoutSecret: 1,
    })
  })

  it('falls back to safe defaults for an empty response', () => {
    expect(normalizeTransferPullPreview(null)).toEqual({
      sessionId: '',
      confirmCode: '',
      expiresAt: '',
      summary: {
        total: 0,
        importable: 0,
        added: 0,
        updated: 0,
        conflicts: 0,
        skipped: 0,
        skippedWithoutSecret: 0,
        credentials: [],
      },
    })
  })
})

describe('credential normalization', () => {
  const DTO = {
    id: 'cred-glm',
    name: 'GLM 主号',
    provider_id: 'glm',
    credential_kind: 'apiKey',
    key_suffix: '9f2a',
    masked_secret: 'sk-****9f2a',
    metadata: { userID: 1, region: 'cn-beijing' },
    sort_order: 2,
    enabled: true,
    auto_paused: false,
    pause_reason: '',
    refresh_interval_sec: 300,
    created_at: 1796090000,
    updated_at: 1796090100,
  }

  it('normalizes snake_case DTOs and sorts by sortOrder', () => {
    const list = normalizeCredentials({
      credentials: [DTO, { ...DTO, id: 'cred-first', sort_order: 0 }],
    })
    expect(list.map((item) => item.id)).toEqual(['cred-first', 'cred-glm'])
    expect(list[1]).toMatchObject({
      name: 'GLM 主号',
      providerId: 'glm',
      credentialKind: 'apiKey',
      keySuffix: '9f2a',
      maskedSecret: 'sk-****9f2a',
      metadata: { userID: '1', region: 'cn-beijing' },
      sortOrder: 2,
      refreshIntervalSec: 300,
    })
  })

  it('accepts a bare array and drops entries without an id', () => {
    const list = normalizeCredentials([{ name: 'missing id' }, { id: 'cred-1', name: 'A' }])
    expect(list).toHaveLength(1)
    expect(list[0].id).toBe('cred-1')
    expect(normalizeCredential(null)).toBeNull()
  })

  it('normalizes the connection test status and message', () => {
    expect(normalizeCredentialTestResult({ status: 'ok' })).toEqual({
      status: 'ok',
      message: null,
      providerId: undefined,
      retryAfterSeconds: null,
    })
    expect(
      normalizeCredentialTestResult({
        status: 'rate_limited',
        message: 'slow down',
        retry_after_seconds: 120,
      }),
    ).toMatchObject({ status: 'rate_limited', message: 'slow down', retryAfterSeconds: 120 })
  })

  it('normalizes disabled accounts, pauseReason, account recentEvents and embed policy', () => {
    const summary = normalizeSummary({
      kpis: { total: 2, enabled: 0, warning: 0, critical: 0, stale: 0 },
      accounts: [
        {
          credential_id: 'cred-disabled-direct',
          name: '停用 A',
          provider_id: 'glm',
          enabled: false,
          health_status: 'disabled',
        },
        {
          credential_id: 'cred-disabled-stale',
          name: '停用 B',
          provider_id: 'deepseek',
          enabled: false,
          health_status: 'stale',
          stale: true,
          pause_reason: 'HTTP 401 Unauthorized',
        },
      ],
    })
    expect(summary.accounts[0]).toMatchObject({
      id: 'cred-disabled-direct',
      enabled: false,
      healthStatus: 'disabled',
      stale: false,
    })
    expect(summary.accounts[1]).toMatchObject({
      id: 'cred-disabled-stale',
      enabled: false,
      healthStatus: 'disabled',
      stale: false,
      pauseReason: 'HTTP 401 Unauthorized',
    })

    const detail = normalizeAccountDetail({
      account: {
        id: 'cred-1',
        name: 'OpenCode',
        provider_id: 'opencode',
        health_status: 'error',
        auto_paused: true,
        pause_reason: 'token expired',
      },
      recent_events: [
        { id: 'e-old', kind: 'sync', severity: 'info', title: '同步成功', timestamp: 100 },
        { id: 'e-new', kind: 'alert', severity: 'critical', title: '触发熔断', detail: '401', timestamp: 300 },
      ],
    })
    expect(detail).toMatchObject({
      id: 'cred-1',
      autoPaused: true,
      pauseReason: 'token expired',
    })
    expect(detail?.recentEvents?.map((item) => item.id)).toEqual(['e-new', 'e-old'])

    expect(normalizeEmbedPolicy({})).toEqual({
      enabled: false,
      requireToken: false,
      forceHideBalance: true,
      frameAncestors: "'self'",
    })
    expect(
      normalizeEmbedPolicy({
        enabled: true,
        require_token: true,
        force_hide_balance: false,
        frame_ancestors: "'self' https://dash.example",
      }),
    ).toEqual({
      enabled: true,
      requireToken: true,
      forceHideBalance: false,
      frameAncestors: "'self' https://dash.example",
    })
  })

  it('preserves version across summary and session payloads', () => {
    expect(
      normalizeSession({
        authenticated: true,
        needsSetup: false,
        version: '0.0.4',
      }).version,
    ).toBe('0.0.4')

    expect(
      normalizeSummary({
        version: '0.0.4',
        accounts: [],
        kpis: {},
      }).version,
    ).toBe('0.0.4')
  })

  it('normalizes backgroundMaterial and legacy macOS headerDecoration settings', () => {
    expect(
      normalizeSettings({
        theme: 'fjord',
        appearance: 'dark',
        density: 'compact',
        backgroundMaterial: 'brushedAluminum',
      }),
    ).toEqual({
      theme: 'fjord',
      appearance: 'dark',
      density: 'compact',
      backgroundMaterial: 'brushedAluminum',
    })

    expect(normalizeSettings({ background_material: 'crumpledPaper' }).backgroundMaterial).toBe(
      'crumpledPaper',
    )
    expect(normalizeSettings({ headerDecoration: 'paper' }).backgroundMaterial).toBe('cottonPaper')
    expect(normalizeSettings({ backgroundMaterial: 'unknown' }).backgroundMaterial).toBeUndefined()
  })

  it('normalizes the model list response and drops non-string entries', () => {
    expect(
      normalizeLLMModelsResult({
        ok: true,
        models: ['glm-4.6', '', 42, 'glm-4.5'],
        message: 'ok',
      }),
    ).toEqual({ ok: true, models: ['glm-4.6', 'glm-4.5'], code: undefined, message: 'ok' })

    expect(normalizeLLMModelsResult({ ok: false, code: 'llm_unauthorized' })).toEqual({
      ok: false,
      models: [],
      code: 'llm_unauthorized',
      message: '',
    })
    expect(normalizeLLMModelsResult(null)).toEqual({
      ok: false,
      models: [],
      code: undefined,
      message: '',
    })
  })
})


describe('GRSai snapshot normalization', () => {
  it('normalizes the balance metric in 积分 and the optional key-remaining value metric', () => {
    const summary = normalizeSummary({
      accounts: [
        {
          credential_id: 'id-grsai-limited',
          name: 'Grsai 主力',
          provider_id: 'grsai',
          credential_kind: 'apiKey',
          kind: 'balance',
          health_status: 'normal',
          plan_name: '',
          status_text: '',
          allowed_models_json: '[]',
          metadata_json: '{"balanceWarningThreshold":"500"}',
          metrics_json: JSON.stringify([
            { id: 'balance', label: '剩余积分', semantic: 'balance', balanceValue: 3800, currency: '积分' },
            { id: 'key-remaining', label: '本 Key 剩余积分', semantic: 'value', value: 1200 },
          ]),
        },
        {
          credential_id: 'id-grsai-unlimited',
          name: 'Grsai 备用',
          provider_id: 'grsai',
          credential_kind: 'apiKey',
          kind: 'balance',
          health_status: 'normal',
          metrics_json: JSON.stringify([
            { id: 'balance', label: '剩余积分', semantic: 'balance', balanceValue: 0, currency: '积分' },
          ]),
        },
      ],
    })

    const [limited, unlimited] = summary.accounts
    expect(limited.kind).toBe('balance')
    expect(limited.providerId).toBe('grsai')
    expect(limited.allowedModels).toEqual([])
    expect(limited.metadata).toEqual({ balanceWarningThreshold: '500' })
    expect(limited.balance).toMatchObject({ amount: 3800, currency: '积分' })
    expect(limited.balance?.estimatedRemainingDays ?? null).toBeNull()
    expect(limited.metrics.map((metric) => metric.id)).toEqual(['balance', 'key-remaining'])
    expect(limited.metrics[0]).toMatchObject({
      label: '剩余积分',
      semantic: 'balance',
      balance: 3800,
      currency: '积分',
    })
    expect(limited.metrics[1]).toMatchObject({
      label: '本 Key 剩余积分',
      semantic: 'value',
      value: 1200,
    })

    expect(unlimited.kind).toBe('balance')
    expect(unlimited.metrics.map((metric) => metric.id)).toEqual(['balance'])
    expect(unlimited.balance).toMatchObject({ amount: 0, currency: '积分' })
  })
})
