import { describe, expect, it } from 'vitest'
import type { AlertChannel, AlertRule } from '../../api/types'
import {
  buildChannelConfig,
  buildRuleInput,
  channelFields,
  channelFormValuesFrom,
  emptyChannelValues,
  emptyRuleForm,
  ruleFormFromRule,
  ruleSummary,
  validateChannelForm,
  validateRuleForm,
} from './alertsForm'

describe('alert channel forms', () => {
  it('switches fields with the channel type', () => {
    expect(channelFields('feishu').map((field) => field.key)).toEqual(['webhookUrl', 'secret'])
    expect(channelFields('wecom').map((field) => field.key)).toEqual(['webhookUrl'])
    expect(channelFields('dingtalk').map((field) => field.key)).toEqual(['webhookUrl', 'secret'])
    expect(channelFields('telegram').map((field) => field.key)).toEqual(['botToken', 'chatId'])
    expect(channelFields('slack').map((field) => field.key)).toEqual(['webhookUrl'])
    expect(channelFields('discord').map((field) => field.key)).toEqual(['webhookUrl'])
    expect(channelFields('webhook').map((field) => field.key)).toEqual(['url', 'secret'])
    expect(channelFields('smtp').map((field) => field.key)).toEqual([
      'host',
      'port',
      'username',
      'password',
      'from',
      'to',
      'tls',
    ])
    const barkLevel = channelFields('bark').find((field) => field.key === 'level')
    expect(barkLevel?.options?.map((option) => option.value)).toContain('timeSensitive')
  })

  it('validates required fields, URLs, ports and recipients', () => {
    expect(Object.keys(validateChannelForm('feishu', '', {}))).toEqual(
      expect.arrayContaining(['name', 'webhookUrl']),
    )
    expect(validateChannelForm('telegram', '值班', { botToken: 't', chatId: '1' })).toEqual({})
    expect(validateChannelForm('webhook', 'Ops', { url: 'ftp://example.com' }).url).toBeTruthy()
    expect(
      validateChannelForm('smtp', 'Mail', {
        host: 'smtp.example.com',
        port: '70000',
        from: 'a@example.com',
        to: 'ops@example.com',
      }).port,
    ).toBeTruthy()
    expect(
      validateChannelForm('smtp', 'Mail', {
        host: 'smtp.example.com',
        from: 'a@example.com',
        to: 'not-an-email',
      }).to,
    ).toBeTruthy()
    expect(
      validateChannelForm('smtp', 'Mail', {
        host: 'smtp.example.com',
        port: '587',
        from: 'a@example.com',
        to: 'ops@example.com, oncall@example.com',
      }),
    ).toEqual({})
  })

  it('exempts saved secret fields in edit mode unless the user supplies a new value', () => {
    expect(validateChannelForm('feishu', '飞书 · 运维群', {}, true)).toEqual({})
    expect(validateChannelForm('telegram', '值班群', { chatId: '88421031' }, true)).toEqual({})
    expect(validateChannelForm('bark', '手机推送', {}, true)).toEqual({})
    expect(validateChannelForm('webhook', 'Webhook', {}, true)).toEqual({})
    expect(
      validateChannelForm(
        'smtp',
        'Mail',
        { host: 'smtp.example.com', port: '587', from: 'a@example.com', to: 'ops@example.com' },
        true,
      ),
    ).toEqual({})

    expect(
      validateChannelForm('feishu', '飞书 · 运维群', { webhookUrl: 'ftp://invalid.example' }, true)
        .webhookUrl,
    ).toBeTruthy()
    expect(
      validateChannelForm('webhook', 'Webhook', { url: 'not-a-url' }, true).url,
    ).toBeTruthy()
  })

  it('builds typed config and keeps masked values out of edits', () => {
    const config = buildChannelConfig('smtp', {
      host: 'smtp.example.com',
      port: '465',
      from: 'alerts@example.com',
      to: 'ops@example.com, oncall@example.com',
      tls: 'tls',
      username: '',
    })
    expect(config).toMatchObject({
      host: 'smtp.example.com',
      port: 465,
      from: 'alerts@example.com',
      to: ['ops@example.com', 'oncall@example.com'],
      tls: 'tls',
    })
    expect(config.username).toBeUndefined()
    expect(buildChannelConfig('bark', { url: 'https://api.day.app/key' })).toMatchObject({
      level: 'timeSensitive',
    })
    expect(emptyChannelValues('smtp')).toMatchObject({ port: '587', tls: 'starttls' })

    const channel: AlertChannel = {
      id: 'channel-1',
      type: 'webhook',
      name: 'Ops',
      enabled: true,
      target: 'https://hooks.example.com/…',
      config: { url: 'https://hooks.example.com/…', secret: '••••••' },
      createdAt: 0,
      updatedAt: 0,
    }
    const values = channelFormValuesFrom(channel)
    expect(values.url).toBeUndefined()
    expect(values.secret).toBeUndefined()
  })
})

describe('alert rule forms', () => {
  it('validates thresholds per rule type', () => {
    expect(validateRuleForm('quota_percent', { ...emptyRuleForm('quota_percent'), warning: '96' }).warning).toBeTruthy()
    expect(validateRuleForm('quota_percent', emptyRuleForm('quota_percent'))).toEqual({})

    const balance = {...emptyRuleForm('balance_below'), minBalance: '', etaDays: ''}
    expect(validateRuleForm('balance_below', balance).minBalance).toBeTruthy()
    expect(
      validateRuleForm('balance_below', { ...emptyRuleForm('balance_below'), minBalance: '', etaDays: '400' }).etaDays,
    ).toBeTruthy()
    expect(
      validateRuleForm('balance_below', { ...emptyRuleForm('balance_below'), currency: 'RMBX' }).currency,
    ).toBeTruthy()

    expect(
      validateRuleForm('plan_expiry', { ...emptyRuleForm('plan_expiry'), criticalHours: '100' }).criticalHours,
    ).toBeTruthy()
    expect(validateRuleForm('rate_limit_streak', { ...emptyRuleForm('rate_limit_streak'), streak: '0' }).streak).toBeTruthy()
    expect(
      validateRuleForm('quota_percent', { ...emptyRuleForm('quota_percent'), quietStart: '25:00' }).quietStart,
    ).toBeTruthy()
    expect(validateRuleForm('auth_failed', emptyRuleForm('auth_failed'))).toEqual({})
  })

  it('builds the API payload with defaults and scope', () => {
    const quota = emptyRuleForm('quota_percent')
    quota.notifyRecovery = true
    quota.credentialId = 'cred-1'
    const input = buildRuleInput('quota_percent', quota)
    expect(input).toMatchObject({
      credentialId: 'cred-1',
      ruleType: 'quota_percent',
      threshold: { warning: 80, critical: 95, notifyRecovery: true },
      cooldownSec: 3600,
      enabled: true,
    })
    expect(input.quietHours).toMatchObject({
      enabled: true,
      start: '23:00',
      end: '08:00',
      allowCritical: true,
    })

    const balance = buildRuleInput('balance_below', {
      ...emptyRuleForm('balance_below'),
      minBalance: '12.5',
      currency: 'cny',
      etaDays: '3',
    })
    expect(balance.threshold).toEqual({ minBalance: 12.5, etaDays: 3, currency: 'CNY' })
    expect(balance.credentialId).toBeNull()

    expect(buildRuleInput('auth_failed', emptyRuleForm('auth_failed')).threshold).toEqual({})
  })

  it('round-trips stored rules into the edit form and summary', () => {
    const rule: AlertRule = {
      id: 'rule-1',
      credentialId: 'cred-1',
      credentialName: 'DeepSeek',
      ruleType: 'balance_below',
      threshold: { minBalance: 10, currency: 'CNY', etaDays: 3 },
      cooldownSec: 600,
      quietHours: { enabled: false, start: '22:00', end: '07:00', allowCritical: false },
      enabled: false,
    }
    const form = ruleFormFromRule(rule)
    expect(form).toMatchObject({
      credentialId: 'cred-1',
      minBalance: '10',
      currency: 'CNY',
      etaDays: '3',
      cooldownSec: '600',
      quietEnabled: false,
      quietStart: '22:00',
      allowCritical: false,
      enabled: false,
    })
    expect(ruleSummary(rule)).toBe('10 CNY · ETA 3d')
    expect(
      ruleSummary({
        ...rule,
        ruleType: 'quota_percent',
        threshold: { warning: 75, critical: 90, notifyRecovery: true },
      }),
    ).toBe('75% / 90% · 恢复')
    expect(ruleSummary({ ...rule, ruleType: 'rate_limit_streak', threshold: { streak: 4 } })).toBe('4 × 429')
  })
})
