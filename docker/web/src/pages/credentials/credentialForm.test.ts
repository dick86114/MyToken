import { describe, expect, it } from 'vitest'
import type { Credential } from '../../api/types'
import {
  MINIMAX_API_SECRET_HINT,
  GRSAI_API_KEY_HINT,
  MINIMAX_PLAN_SECRET_HINT,
  OPENDESIGN_CONTROL_KEY_HINT,
  NEWAPI_ACCESS_TOKEN_HINT,
  REFRESH_PRESETS_MINUTES,
  buildCredentialCreate,
  buildCredentialUpdate,
  changeFormProvider,
  credentialFormFrom,
  credentialKindForProvider,
  defaultRefreshSec,
  emptyCredentialForm,
  metadataFieldsFor,
  providerOptions,
  secretHint,
  secretLabel,
  secretPlaceholder,
  validateCredentialForm,
  type CredentialFormState,
} from './credentialForm'

function form(
  providerId: string,
  patch: Partial<CredentialFormState> = {},
): CredentialFormState {
  const base = emptyCredentialForm(providerId)
  return { ...base, ...patch, metadata: { ...base.metadata, ...(patch.metadata ?? {}) } }
}

const CREDENTIAL: Credential = {
  id: 'cred-1',
  name: 'Routin 主号',
  providerId: 'routin',
  credentialKind: 'bearerAPIKey',
  keySuffix: 'e10b',
  maskedSecret: 'plan-****e10b',
  metadata: { usageKind: 'tokenPack', balanceWarningThreshold: '10' },
  sortOrder: 0,
  enabled: true,
  autoPaused: false,
  pauseReason: '',
  refreshIntervalSec: 300,
  createdAt: 1,
  updatedAt: 1,
}

describe('credential form provider wiring', () => {
  it('maps each provider to its locked credential kind', () => {
    expect(credentialKindForProvider('volcengine')).toBe('accessKeyPair')
    expect(credentialKindForProvider('deepseek')).toBe('apiKey')
    expect(credentialKindForProvider('glm')).toBe('apiKey')
    expect(credentialKindForProvider('routin')).toBe('bearerAPIKey')
    expect(credentialKindForProvider('newAPI')).toBe('bearerAPIKey')
  })

  it('shows only the provider-specific metadata fields', () => {
    expect(metadataFieldsFor('glm')).toEqual([])
    expect(metadataFieldsFor('opencode')).toEqual([])
    expect(metadataFieldsFor('routin').map((field) => field.key)).toEqual(['usageKind'])
    expect(metadataFieldsFor('xiaomi').map((field) => field.key)).toEqual(['usageKind'])
    expect(metadataFieldsFor('volcengine').map((field) => field.key)).toEqual([
      'accessKeyID',
      'region',
      'planType',
    ])
    expect(metadataFieldsFor('newAPI').map((field) => field.key)).toEqual(['baseURL', 'userID'])
  })

  it('wires MiniMax to an apiKey credential with a plan|api billing mode', () => {
    expect(credentialKindForProvider('minimax')).toBe('apiKey')
    const fields = metadataFieldsFor('minimax')
    expect(fields.map((field) => field.key)).toEqual(['usageKind'])
    expect(fields[0].label).toBe('计费方式')
    expect(fields[0].required).toBe(true)
    expect(fields[0].options).toEqual([
      { value: 'plan', label: 'M Plan 套餐' },
      { value: 'api', label: '按量余额' },
    ])
    // New credentials default to M Plan: no Beta Admin API access required.
    expect(emptyCredentialForm('minimax').metadata).toEqual({ usageKind: 'plan' })
  })

  it('switches the MiniMax secret label, placeholder and hint with the billing mode', () => {
    expect(secretLabel('minimax', 'plan')).toBe('订阅 Key')
    expect(secretPlaceholder('minimax', null, 'plan')).toBe('粘贴 M Plan 订阅 Key')
    expect(secretHint('minimax', 'plan')).toBe(MINIMAX_PLAN_SECRET_HINT)
    expect(MINIMAX_PLAN_SECRET_HINT).toContain('platform.minimax.cn/console/plan')

    expect(secretLabel('minimax', 'api')).toBe('Admin Key')
    expect(secretPlaceholder('minimax', null, 'api')).toBe('粘贴 Admin Key')
    expect(secretHint('minimax', 'api')).toBe(MINIMAX_API_SECRET_HINT)
    expect(MINIMAX_API_SECRET_HINT).toContain('Admin Key 与订阅/推理 Key 不通用')

    // An unspecified mode behaves like the plan default rather than an Admin key.
    expect(secretLabel('minimax')).toBe('订阅 Key')
    expect(secretPlaceholder('minimax', null)).toBe('粘贴 M Plan 订阅 Key')
  })

  it('resets MiniMax metadata to the plan default when switching provider', () => {
    const state = changeFormProvider(form('glm'), 'minimax', 'create')
    expect(state.metadata).toEqual({ usageKind: 'plan' })
  })

  it('defaults a MiniMax credential without usageKind to plan in the edit form', () => {
    const legacy: Credential = {
      ...CREDENTIAL,
      providerId: 'minimax',
      credentialKind: 'apiKey',
      metadata: {},
    }
    expect(credentialFormFrom(legacy).metadata).toEqual({ usageKind: 'plan' })

    const api: Credential = {
      ...legacy,
      metadata: { usageKind: 'api' },
    }
    expect(credentialFormFrom(api).metadata).toEqual({ usageKind: 'api' })
  })

  it('wires StepFun to an apiKey credential with an api|plan usage kind', () => {    expect(credentialKindForProvider('stepfun')).toBe('apiKey')
    expect(defaultRefreshSec('stepfun')).toBe(900)
    const fields = metadataFieldsFor('stepfun')
    expect(fields.map((field) => field.key)).toEqual(['usageKind'])
    expect(fields[0].options).toEqual([
      { value: '', label: '未指定' },
      { value: 'api', label: 'API 按量' },
      { value: 'plan', label: 'Step Plan' },
    ])
  })

  it('resets metadata and the default interval when the provider changes on create', () => {
    const routing = form('volcengine', {
      metadata: { accessKeyID: 'AK', region: 'cn-beijing', planType: 'coding' },
      refreshMinutes: '30',
    })
    const next = changeFormProvider(routing, 'deepseek', 'create')
    expect(next.metadata).toEqual({})
    expect(next.refreshMinutes).toBe('15')
    expect(next.providerId).toBe('deepseek')
  })

  it('keeps the chosen interval when the provider changes on edit', () => {
    const state = form('glm', { refreshMinutes: '30' })
    expect(changeFormProvider(state, 'newAPI', 'edit').refreshMinutes).toBe('30')
  })

  it('offers the common refresh presets in minutes', () => {
    expect(REFRESH_PRESETS_MINUTES).toEqual([1, 5, 15, 30, 60])
  })

  it('describes the newAPI secret as a user access token and the user id as numeric', () => {
    expect(secretLabel('newAPI')).toBe('用户访问令牌')
    expect(secretPlaceholder('newAPI', null)).toBe('粘贴 New API 用户访问令牌')
    expect(secretHint('newAPI')).toBe(NEWAPI_ACCESS_TOKEN_HINT)
    expect(NEWAPI_ACCESS_TOKEN_HINT).toContain('个人设置 → 访问令牌')
    expect(NEWAPI_ACCESS_TOKEN_HINT).toContain('模型 API Key（sk-）不能用于用量查询')

    const userID = metadataFieldsFor('newAPI').find((field) => field.key === 'userID')
    expect(userID?.label).toBe('数字用户 ID')
    expect(userID?.hint).toBe('个人资料页显示的数字 ID')
  })

  it('keeps the generic secret copy and no hint for other providers', () => {
    for (const providerId of ['glm', 'deepseek', 'routin', 'commandCode']) {
      expect(secretLabel(providerId)).toBe('Secret')
      expect(secretPlaceholder(providerId, null)).toBe(
        providerId === 'routin' ? 'plan-…' : 'sk-…',
      )
      expect(secretHint(providerId)).toBeUndefined()
    }
    expect(secretLabel('volcengine')).toBe('Secret Access Key')
    expect(secretPlaceholder('volcengine', null)).toBe('Secret Access Key')
    expect(secretHint('volcengine')).toBeUndefined()
  })

  it('keeps the masked-secret placeholder in edit mode for newAPI', () => {
    const newapi: Credential = {
      ...CREDENTIAL,
      providerId: 'newAPI',
      credentialKind: 'bearerAPIKey',
      maskedSecret: 'sk-****881d',
      metadata: { baseURL: 'https://newapi.example.com', userID: '42' },
    }
    expect(secretPlaceholder('newAPI', newapi)).toBe('留空保持不变 · sk-****881d')
  })
})

describe('credential form validation', () => {
  it('requires a name and a secret when creating', () => {
    const errors = validateCredentialForm(form('glm'), 'create')
    expect(errors.name).toBe('必填')
    expect(errors.secret).toBe('必填')
  })

  it('does not require the secret again when editing', () => {
    const errors = validateCredentialForm(
      form('glm', { name: 'GLM 主号', secret: '' }),
      'edit',
    )
    expect(errors.secret).toBeUndefined()
  })

  it('rejects plan- names and malformed routin secrets', () => {
    expect(
      validateCredentialForm(form('glm', { name: 'plan-x', secret: 'sk-12345678' }), 'create')
        .name,
    ).toBe('不能以 plan- 开头')
    expect(
      validateCredentialForm(form('routin', { name: 'RT', secret: 'sk-12345678' }), 'create')
        .secret,
    ).toContain('plan-')
    expect(
      validateCredentialForm(form('routin', { name: 'RT', secret: 'plan-abc' }), 'create')
        .secret,
    ).toContain('plan-')
    expect(
      validateCredentialForm(form('routin', { name: 'RT', secret: 'plan-abcd' }), 'create')
        .secret,
    ).toBeUndefined()
  })

  it('defaults volcengine planType to agent and requires a valid value', () => {
    const defaults = emptyCredentialForm('volcengine')
    expect(defaults.metadata.planType).toBe('agent')
    const withDefaults = form('volcengine', {
      name: '方舟',
      secret: 'secret',
      metadata: { accessKeyID: 'AK', region: 'cn-beijing' },
    })
    expect(validateCredentialForm(withDefaults, 'create')).toEqual({})
    expect(buildCredentialCreate(withDefaults).metadata).toMatchObject({
      planType: 'agent',
      accessKeyID: 'AK',
      region: 'cn-beijing',
    })

    const empty = validateCredentialForm(
      form('volcengine', {
        name: '方舟',
        secret: 'secret',
        metadata: { planType: '' },
      }),
      'create',
    )
    expect(empty['metadata.accessKeyID']).toBe('必填')
    expect(empty['metadata.region']).toBe('必填')
    expect(empty['metadata.planType']).toBe('必填')

    const invalidPlan = validateCredentialForm(
      form('volcengine', {
        name: '方舟',
        secret: 'secret',
        metadata: { accessKeyID: 'AK', region: 'cn-beijing', planType: 'unknown' },
      }),
      'create',
    )
    expect(invalidPlan['metadata.planType']).toBe('无效选项')
  })

  it('validates the newAPI URL and positive integer user id', () => {
    const errors = validateCredentialForm(
      form('newAPI', {
        name: 'NewAPI',
        secret: 'sk-12345678',
        metadata: { baseURL: 'ftp://nas', userID: '0' },
      }),
      'create',
    )
    expect(errors['metadata.baseURL']).toBe('需要 http(s) URL')
    expect(errors['metadata.userID']).toBe('需为正整数')

    expect(
      validateCredentialForm(
        form('newAPI', {
          name: 'NewAPI',
          secret: 'sk-12345678',
          metadata: { baseURL: 'https://newapi.example.com', userID: '42' },
        }),
        'create',
      ),
    ).toEqual({})
  })

  it('keeps the refresh interval inside the backend 60–86400 second range', () => {
    const base = { name: 'GLM', secret: 'sk-12345678' }
    expect(
      validateCredentialForm(form('glm', { ...base, refreshMinutes: '0' }), 'create')
        .refreshMinutes,
    ).toBe('1–1440 分钟')
    expect(
      validateCredentialForm(form('glm', { ...base, refreshMinutes: '1441' }), 'create')
        .refreshMinutes,
    ).toBe('1–1440 分钟')
    expect(
      validateCredentialForm(form('glm', { ...base, refreshMinutes: '1' }), 'create')
        .refreshMinutes,
    ).toBeUndefined()
  })
})

describe('credential form payloads', () => {
  it('builds a create payload with the provider kind and refresh seconds', () => {
    const payload = buildCredentialCreate(
      form('volcengine', {
        name: ' 方舟 ',
        secret: ' secret-access-key ',
        refreshMinutes: '15',
        enabled: false,
        metadata: {
          accessKeyID: 'AKLT',
          region: 'cn-beijing',
          planType: 'agent',
        },
      }),
    )
    expect(payload).toMatchObject({
      name: '方舟',
      providerId: 'volcengine',
      credentialKind: 'accessKeyPair',
      secret: 'secret-access-key',
      refreshIntervalSec: 900,
      enabled: false,
      metadata: { accessKeyID: 'AKLT', region: 'cn-beijing', planType: 'agent' },
    })
  })

  it('keeps the MiniMax billing mode and hidden threshold across create and update', () => {
    const created = buildCredentialCreate(
      form('minimax', {
        name: 'MiniMax M Plan',
        secret: 'sk-demo-plan',
        metadata: { usageKind: 'plan' },
      }),
    )
    expect(created).toMatchObject({
      providerId: 'minimax',
      credentialKind: 'apiKey',
      metadata: { usageKind: 'plan' },
    })

    const admin: Credential = {
      ...CREDENTIAL,
      id: 'cred-mm-admin',
      name: 'MiniMax Admin',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      maskedSecret: 'sk-****5b20',
      metadata: { usageKind: 'api', balanceWarningThreshold: '20' },
      refreshIntervalSec: 900,
    }
    const state = credentialFormFrom(admin)
    expect(state.metadata).toEqual({ usageKind: 'api' })
    const payload = buildCredentialUpdate(admin, state)
    expect('secret' in payload).toBe(false)
    expect(payload.metadata).toEqual({ usageKind: 'api', balanceWarningThreshold: '20' })
    expect(payload.credentialKind).toBe('apiKey')
  })

  it('omits an empty optional usageKind instead of sending an empty string', () => {
    const payload = buildCredentialCreate(
      form('xiaomi', { name: 'MiMo', secret: 'sk-12345678', metadata: { usageKind: '' } }),
    )
    expect(payload.metadata).toEqual({})
  })

  it('omits a blank secret on update and preserves unexposed metadata', () => {
    const state = credentialFormFrom(CREDENTIAL)
    expect(state.secret).toBe('')
    const payload = buildCredentialUpdate(CREDENTIAL, state)
    expect('secret' in payload).toBe(false)
    expect(payload.metadata).toEqual({
      usageKind: 'tokenPack',
      balanceWarningThreshold: '10',
    })
    expect(payload.refreshIntervalSec).toBe(300)
    expect(payload.credentialKind).toBe('bearerAPIKey')
  })

  it('sends the new secret when one is entered', () => {
    const state = credentialFormFrom(CREDENTIAL)
    state.secret = 'plan-newsecret9f2a'
    const payload = buildCredentialUpdate(CREDENTIAL, state)
    expect(payload.secret).toBe('plan-newsecret9f2a')
  })

  it('drops provider-specific metadata when the provider changes', () => {
    const state = credentialFormFrom(CREDENTIAL)
    state.providerId = 'glm'
    state.metadata = {}
    const payload = buildCredentialUpdate(CREDENTIAL, state)
    expect(payload.metadata).toEqual({ balanceWarningThreshold: '10' })
    expect(payload.credentialKind).toBe('apiKey')
  })
})

describe('credential form OpenDesign wiring', () => {
  it('wires OpenDesign to a single apiKey credential with an optional workspaceId', () => {
    expect(credentialKindForProvider('opendesign')).toBe('apiKey')
    const fields = metadataFieldsFor('opendesign')
    expect(fields.map((field) => field.key)).toEqual(['workspaceId'])
    expect(fields[0].label).toBe('Workspace ID（可选）')
    expect(fields[0].placeholder).toBe('留空自动识别')
    expect(fields[0].required).toBeFalsy()
    expect(emptyCredentialForm('opendesign').metadata).toEqual({})
  })

  it('labels the secret as Control Key with api-key help and vela_ctrl_ prefix validation', () => {
    expect(secretLabel('opendesign')).toBe('Control Key')
    expect(secretPlaceholder('opendesign', null)).toBe('粘贴 vela_ctrl_ 开头的 Control Key')
    expect(secretHint('opendesign')).toBe(OPENDESIGN_CONTROL_KEY_HINT)
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('open-design.ai/cloud/api-keys')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('vela_ctrl_')
    // 联调纠偏：Control Key 来自桌面客户端，网页 api-keys 页发的是查不了用量的 API Key。
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('桌面客户端')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('API Key，无法查询用量')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('同一账号')
    // 配置文件路径：主目录 ~/.amr/config.json 与 Windows 路径。
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('~/.amr/config.json')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('C:\\Users\\<用户名>\\.amr\\config.json')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('config.json')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('C:\\Users')
    expect(OPENDESIGN_CONTROL_KEY_HINT).toContain('文本编辑器')

    expect(
      validateCredentialForm(
        form('opendesign', { name: 'OD', secret: 'sk-wrong-prefix' }),
        'create',
      ).secret,
    ).toBe('Control Key 需以 vela_ctrl_ 开头')
    expect(
      validateCredentialForm(
        form('opendesign', { name: 'OD', secret: 'VELA_CTRL_abc' }),
        'create',
      ).secret,
    ).toBeUndefined()
    expect(validateCredentialForm(form('opendesign', { name: 'OD', secret: '' }), 'create').secret).toBe(
      '必填',
    )
  })

  it('keeps workspaceId metadata across create, update and provider switch', () => {
    const created = buildCredentialCreate(
      form('opendesign', {
        name: 'OpenDesign 主力',
        secret: 'vela_ctrl_demo',
        metadata: { workspaceId: ' ws-1 ' },
      }),
    )
    expect(created).toMatchObject({
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      metadata: { workspaceId: 'ws-1' },
    })
    expect(created.metadata).not.toHaveProperty('usageKind')

    const credential: Credential = {
      ...CREDENTIAL,
      id: 'cred-od',
      name: 'OpenDesign 主力',
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      maskedSecret: 'vela_…****7c1d',
      metadata: { workspaceId: 'ws-1', balanceWarningThreshold: '1' },
    }
    const state = credentialFormFrom(credential)
    expect(state.metadata).toEqual({ workspaceId: 'ws-1' })
    const payload = buildCredentialUpdate(credential, state)
    expect('secret' in payload).toBe(false)
    expect(payload.metadata).toEqual({ workspaceId: 'ws-1', balanceWarningThreshold: '1' })
    expect(payload.credentialKind).toBe('apiKey')

    const switched = buildCredentialUpdate(credential, {
      ...state,
      providerId: 'glm',
      metadata: {},
    })
    expect(switched.metadata).toEqual({ balanceWarningThreshold: '1' })
  })
})


describe('credential form Grsai wiring', () => {
  it('wires Grsai to a single apiKey credential with the balance-plan interval', () => {
    expect(credentialKindForProvider('grsai')).toBe('apiKey')
    expect(defaultRefreshSec('grsai')).toBe(900)
    expect(emptyCredentialForm('grsai').refreshMinutes).toBe('15')
    expect(emptyCredentialForm('grsai').metadata).toEqual({})
    expect(providerOptions()).toContainEqual({ value: 'grsai', label: 'Grsai' })

    const fields = metadataFieldsFor('grsai')
    expect(fields.map((field) => field.key)).toEqual(['balanceWarningThreshold'])
    expect(fields[0].label).toBe('余额预警阈值（积分，可选）')
    expect(fields[0].type).toBe('number')
    expect(fields[0].required).toBeFalsy()
    expect(fields[0].placeholder).toBe('例如：500')
    expect(fields[0].hint).toContain('积分')
  })

  it('labels the Grsai secret as API Key and points help at the console API Keys page', () => {
    expect(secretLabel('grsai')).toBe('API Key')
    expect(secretPlaceholder('grsai', null)).toBe('粘贴 Grsai API Key')
    expect(secretHint('grsai')).toBe(GRSAI_API_KEY_HINT)
    expect(GRSAI_API_KEY_HINT).toContain('grsai.com/api-keys')
    expect(GRSAI_API_KEY_HINT).toContain('Grsai 控制台')
    expect(GRSAI_API_KEY_HINT).toContain('积分')
  })

  it('validates the optional balanceWarningThreshold as a non-negative number without key-prefix rules', () => {
    expect(
      validateCredentialForm(form('grsai', { name: 'Grsai', secret: 'any-key-without-prefix' }), 'create'),
    ).toEqual({})
    expect(
      validateCredentialForm(
        form('grsai', {
          name: 'Grsai',
          secret: 'any-key-without-prefix',
          metadata: { balanceWarningThreshold: '500' },
        }),
        'create',
      ),
    ).toEqual({})
    expect(
      validateCredentialForm(
        form('grsai', {
          name: 'Grsai',
          secret: 'any-key-without-prefix',
          metadata: { balanceWarningThreshold: '12.5' },
        }),
        'create',
      ),
    ).toEqual({})
    expect(
      validateCredentialForm(
        form('grsai', { name: 'Grsai', secret: 'key', metadata: { balanceWarningThreshold: '-1' } }),
        'create',
      )['metadata.balanceWarningThreshold'],
    ).toBe('需为不小于 0 的数字')
    expect(
      validateCredentialForm(
        form('grsai', { name: 'Grsai', secret: 'key', metadata: { balanceWarningThreshold: 'abc' } }),
        'create',
      )['metadata.balanceWarningThreshold'],
    ).toBe('需为不小于 0 的数字')
    expect(validateCredentialForm(form('grsai', { name: 'Grsai', secret: '' }), 'create').secret).toBe(
      '必填',
    )
  })

  it('round-trips balanceWarningThreshold through create and update and clears it when blank', () => {
    const created = buildCredentialCreate(
      form('grsai', {
        name: ' Grsai 主力 ',
        secret: ' sk-grsai-demo ',
        metadata: { balanceWarningThreshold: ' 500 ' },
      }),
    )
    expect(created).toMatchObject({
      providerId: 'grsai',
      credentialKind: 'apiKey',
      secret: 'sk-grsai-demo',
      refreshIntervalSec: 900,
      metadata: { balanceWarningThreshold: '500' },
    })
    expect(created.metadata).not.toHaveProperty('usageKind')

    const credential: Credential = {
      ...CREDENTIAL,
      id: 'cred-grsai',
      name: 'Grsai 主力',
      providerId: 'grsai',
      credentialKind: 'apiKey',
      maskedSecret: 'sk-****8d3e',
      metadata: { balanceWarningThreshold: '500' },
      refreshIntervalSec: 900,
    }
    const state = credentialFormFrom(credential)
    expect(state.metadata).toEqual({ balanceWarningThreshold: '500' })
    const updated = buildCredentialUpdate(credential, state)
    expect('secret' in updated).toBe(false)
    expect(updated.metadata).toEqual({ balanceWarningThreshold: '500' })

    const cleared = buildCredentialUpdate(credential, {
      ...state,
      metadata: { balanceWarningThreshold: '  ' },
    })
    expect(cleared.metadata).toEqual({})
  })
})
