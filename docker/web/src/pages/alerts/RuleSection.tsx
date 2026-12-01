import { useState, type FormEvent } from 'react'
import type { AlertRule, AlertRuleInput, AlertRuleType } from '../../api/types'
import { useTheme } from '../../theme/ThemeProvider'
import { formatAccountOptionLabel } from '../../utils/format'
import {
  RULE_TYPES,
  RULE_TYPE_LABELS,
  buildRuleInput,
  emptyRuleForm,
  ruleFormFromRule,
  ruleSummary,
  validateRuleForm,
  type RuleFormState,
} from './alertsForm'
import { ActionButton, Checkbox, Field, SelectInput, TextInput } from './FormBits'

interface AccountOption {
  id: string
  name: string
  providerId?: string
  enabled?: boolean
}

interface Props {
  rules: AlertRule[]
  accounts: AccountOption[]
  busy: boolean
  error: string | null
  onCreate: (input: AlertRuleInput) => Promise<boolean>
  onUpdate: (id: string, input: AlertRuleInput) => Promise<boolean>
  onDelete: (id: string) => void
  onToggle: (rule: AlertRule) => void
}

export function RuleSection({ rules, accounts, busy, error, onCreate, onUpdate, onDelete, onToggle }: Props) {
  const { palette } = useTheme()
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<AlertRule | null>(null)
  const [type, setType] = useState<AlertRuleType>('quota_percent')
  const [form, setForm] = useState<RuleFormState>(() => emptyRuleForm('quota_percent'))
  const [errors, setErrors] = useState<Record<string, string>>({})

  const scopeOptions = [
    { value: '', label: '全局' },
    ...accounts.map((account) => ({
      value: account.id,
      label: account.providerId ? formatAccountOptionLabel({ ...account, providerId: account.providerId }) : account.name,
    })),
  ]

  function openCreate() {
    setEditing(null)
    setType('quota_percent')
    setForm(emptyRuleForm('quota_percent'))
    setErrors({})
    setFormOpen(true)
  }

  function openEdit(rule: AlertRule) {
    setEditing(rule)
    setType(rule.ruleType)
    setForm(ruleFormFromRule(rule))
    setErrors({})
    setFormOpen(true)
  }

  function changeType(next: AlertRuleType) {
    setType(next)
    setForm((current) => ({
      ...emptyRuleForm(next),
      credentialId: current.credentialId,
      cooldownSec: current.cooldownSec,
      quietEnabled: current.quietEnabled,
      quietStart: current.quietStart,
      quietEnd: current.quietEnd,
      allowCritical: current.allowCritical,
      enabled: current.enabled,
    }))
    setErrors({})
  }

  function update<K extends keyof RuleFormState>(key: K, value: RuleFormState[K]) {
    setForm((current) => ({ ...current, [key]: value }))
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    const validation = validateRuleForm(type, form)
    if (Object.keys(validation).length > 0) {
      setErrors(validation)
      return
    }
    const input = buildRuleInput(type, form)
    const ok = editing ? await onUpdate(editing.id, input) : await onCreate(input)
    if (ok) setFormOpen(false)
  }

  return (
    <section
      className="min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
          触发规则
        </h3>
        <ActionButton tone="accent" onClick={openCreate}>
          + 新建
        </ActionButton>
      </div>

      {error ? (
        <p className="text-xs" style={{ color: '#E15B5B' }}>
          {error}
        </p>
      ) : null}

      {rules.length === 0 ? (
        <p className="text-xs" style={{ color: palette.sub }}>
          暂无规则
        </p>
      ) : (
        <div className="space-y-2">
          {rules.map((rule) => (
            <div
              key={rule.id}
              className="rounded-xl border border-line p-3"
              style={{ background: palette.tile }}
            >
              <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
                    <span className="text-xs font-semibold" style={{ color: palette.ink }}>
                      {RULE_TYPE_LABELS[rule.ruleType]}
                    </span>
                    <span className="font-mono text-xs tabular-nums" style={{ color: palette.ink }}>
                      {ruleSummary(rule)}
                    </span>
                  </div>
                  <div className="mt-0.5 truncate text-xs" style={{ color: palette.sub }}>
                    {rule.credentialName || '全局'} · 冷却{' '}
                    <span className="font-mono tabular-nums">{rule.cooldownSec}s</span>
                  </div>
                </div>
                <div className="flex w-full shrink-0 items-center justify-end gap-1.5 sm:w-auto">
                  <ActionButton onClick={() => onToggle(rule)} disabled={busy}>
                    {rule.enabled ? '停用' : '启用'}
                  </ActionButton>
                  <ActionButton onClick={() => openEdit(rule)}>编辑</ActionButton>
                  <ActionButton tone="danger" onClick={() => onDelete(rule.id)}>
                    删除
                  </ActionButton>
                </div>
              </div>
            </div>
          ))}
        </div>
      )}

      {formOpen ? (
        <form
          onSubmit={(event) => void submit(event)}
          className="space-y-3 rounded-xl border border-line p-3"
          style={{ background: palette.tile }}
        >
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            <Field label="类型">
              <SelectInput
                value={type}
                onChange={(value) => changeType(value as AlertRuleType)}
                options={RULE_TYPES.map((item) => ({ value: item, label: RULE_TYPE_LABELS[item] }))}
              />
            </Field>
            <Field label="作用范围">
              <SelectInput
                value={form.credentialId}
                onChange={(value) => update('credentialId', value)}
                options={scopeOptions}
              />
            </Field>
          </div>

          {type === 'quota_percent' ? (
            <div className="grid grid-cols-2 gap-2">
              <Field label="警告阈值 %" error={errors.warning}>
                <TextInput
                  value={form.warning}
                  onChange={(value) => update('warning', value)}
                  type="number"
                  mono
                />
              </Field>
              <Field label="严重阈值 %" error={errors.critical}>
                <TextInput
                  value={form.critical}
                  onChange={(value) => update('critical', value)}
                  type="number"
                  mono
                />
              </Field>
              <div className="col-span-2">
                <Checkbox
                  checked={form.notifyRecovery}
                  onChange={(value) => update('notifyRecovery', value)}
                  label="恢复通知"
                />
              </div>
            </div>
          ) : null}

          {type === 'balance_below' ? (
            <div className="grid grid-cols-2 gap-2">
              <Field label="余额下限" error={errors.minBalance}>
                <TextInput
                  value={form.minBalance}
                  onChange={(value) => update('minBalance', value)}
                  type="number"
                  mono
                />
              </Field>
              <Field label="币种" error={errors.currency}>
                <SelectInput
                  value={form.currency}
                  onChange={(value) => update('currency', value)}
                  options={[
                    { value: '', label: '不限' },
                    { value: 'CNY', label: 'CNY' },
                    { value: 'USD', label: 'USD' },
                    { value: 'EUR', label: 'EUR' },
                    { value: 'JPY', label: 'JPY' },
                    { value: 'HKD', label: 'HKD' },
                  ]}
                />
              </Field>
              <Field label="ETA 天数" error={errors.etaDays}>
                <TextInput
                  value={form.etaDays}
                  onChange={(value) => update('etaDays', value)}
                  type="number"
                  mono
                />
              </Field>
            </div>
          ) : null}

          {type === 'reset_warning' ? (
            <div className="grid grid-cols-2 gap-2">
              <Field label="提前分钟" error={errors.minutesBefore}>
                <TextInput
                  value={form.minutesBefore}
                  onChange={(value) => update('minutesBefore', value)}
                  type="number"
                  mono
                />
              </Field>
              <Field label="最低用量 %" error={errors.minPercent}>
                <TextInput
                  value={form.minPercent}
                  onChange={(value) => update('minPercent', value)}
                  type="number"
                  mono
                />
              </Field>
            </div>
          ) : null}

          {type === 'plan_expiry' ? (
            <div className="grid grid-cols-2 gap-2">
              <Field label="提前天数" error={errors.warningDays}>
                <TextInput
                  value={form.warningDays}
                  onChange={(value) => update('warningDays', value)}
                  type="number"
                  mono
                />
              </Field>
              <Field label="严重小时" error={errors.criticalHours}>
                <TextInput
                  value={form.criticalHours}
                  onChange={(value) => update('criticalHours', value)}
                  type="number"
                  mono
                />
              </Field>
            </div>
          ) : null}

          {type === 'rate_limit_streak' ? (
            <Field label="连续次数" error={errors.streak}>
              <TextInput
                value={form.streak}
                onChange={(value) => update('streak', value)}
                type="number"
                mono
              />
            </Field>
          ) : null}

          <div className="grid grid-cols-2 gap-2">
            <Field label="冷却秒" error={errors.cooldownSec}>
              <TextInput
                value={form.cooldownSec}
                onChange={(value) => update('cooldownSec', value)}
                type="number"
                mono
              />
            </Field>
            <div className="flex items-end pb-1.5">
              <Checkbox
                checked={form.quietEnabled}
                onChange={(value) => update('quietEnabled', value)}
                label="安静时段"
              />
            </div>
            {form.quietEnabled ? (
              <>
                <Field label="开始" error={errors.quietStart}>
                  <TextInput
                    value={form.quietStart}
                    onChange={(value) => update('quietStart', value)}
                    mono
                  />
                </Field>
                <Field label="结束" error={errors.quietEnd}>
                  <TextInput
                    value={form.quietEnd}
                    onChange={(value) => update('quietEnd', value)}
                    mono
                  />
                </Field>
                <div className="col-span-2">
                  <Checkbox
                    checked={form.allowCritical}
                    onChange={(value) => update('allowCritical', value)}
                    label="严重告警突破"
                  />
                </div>
              </>
            ) : null}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3">
            <Checkbox checked={form.enabled} onChange={(value) => update('enabled', value)} label="启用" />
            <div className="flex items-center gap-1.5">
              <ActionButton onClick={() => setFormOpen(false)}>取消</ActionButton>
              <ActionButton tone="accent" type="submit" disabled={busy}>
                {editing ? '保存' : '创建'}
              </ActionButton>
            </div>
          </div>
        </form>
      ) : null}
    </section>
  )
}
