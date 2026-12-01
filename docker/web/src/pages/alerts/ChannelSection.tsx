import { useState, type FormEvent } from 'react'
import type { AlertChannel, AlertChannelInput, AlertChannelType } from '../../api/types'
import { useTheme } from '../../theme/ThemeProvider'
import {
  CHANNEL_SENSITIVE_KEYS,
  CHANNEL_TYPES,
  CHANNEL_TYPE_LABELS,
  buildChannelConfig,
  channelFields,
  channelFormValuesFrom,
  emptyChannelValues,
  validateChannelForm,
  type ChannelFormErrors,
  type ChannelFormValues,
} from './alertsForm'
import { ActionButton, Checkbox, Field, SelectInput, TextInput } from './FormBits'

export interface ChannelTestResult {
  ok: boolean
  message: string
}

interface Props {
  channels: AlertChannel[]
  busy: boolean
  error: string | null
  testResults: Record<string, ChannelTestResult>
  onCreate: (input: AlertChannelInput) => Promise<boolean>
  onUpdate: (id: string, input: AlertChannelInput) => Promise<boolean>
  onDelete: (id: string) => void
  onTest: (id: string) => void
  onToggle: (channel: AlertChannel) => void
}

export function ChannelSection({
  channels,
  busy,
  error,
  testResults,
  onCreate,
  onUpdate,
  onDelete,
  onTest,
  onToggle,
}: Props) {
  const { palette } = useTheme()
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<AlertChannel | null>(null)
  const [type, setType] = useState<AlertChannelType>('feishu')
  const [name, setName] = useState('')
  const [values, setValues] = useState<ChannelFormValues>(() => emptyChannelValues('feishu'))
  const [enabled, setEnabled] = useState(true)
  const [errors, setErrors] = useState<ChannelFormErrors>({})

  function openCreate() {
    setEditing(null)
    setType('feishu')
    setName('')
    setValues(emptyChannelValues('feishu'))
    setEnabled(true)
    setErrors({})
    setFormOpen(true)
  }

  function openEdit(channel: AlertChannel) {
    setEditing(channel)
    setType(channel.type)
    setName(channel.name)
    setValues(channelFormValuesFrom(channel))
    setEnabled(channel.enabled)
    setErrors({})
    setFormOpen(true)
  }

  function changeType(next: AlertChannelType) {
    setType(next)
    setValues(emptyChannelValues(next))
    setErrors({})
  }

  function setValue(key: string, value: string) {
    setValues((current) => ({ ...current, [key]: value }))
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    const isEditing = Boolean(editing)
    const validation = validateChannelForm(type, name, values, isEditing)
    if (Object.keys(validation).length > 0) {
      setErrors(validation)
      return
    }
    const input: AlertChannelInput = {
      type,
      name: name.trim(),
      enabled,
      config: buildChannelConfig(type, values),
    }
    const ok = editing ? await onUpdate(editing.id, input) : await onCreate(input)
    if (ok) setFormOpen(false)
  }

  const fields = channelFields(type)

  return (
    <section
      className="min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
          通知渠道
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

      {channels.length === 0 ? (
        <p className="text-xs" style={{ color: palette.sub }}>
          暂无渠道
        </p>
      ) : (
        <div className="space-y-2">
          {channels.map((channel) => {
            const result = testResults[channel.id]
            return (
              <div
                key={channel.id}
                className="rounded-xl border border-line p-3"
                style={{ background: palette.tile }}
              >
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                  <div className="min-w-0 flex-1">
                    <div className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
                      {channel.name}
                    </div>
                    <div
                      className="mt-0.5 truncate font-mono text-xs"
                      style={{ color: palette.sub }}
                    >
                      {CHANNEL_TYPE_LABELS[channel.type]} · {channel.target}
                    </div>
                  </div>
                  <div className="flex w-full shrink-0 items-center justify-end gap-1.5 sm:w-auto">
                    <ActionButton onClick={() => onTest(channel.id)} disabled={busy}>
                      测试
                    </ActionButton>
                    <ActionButton onClick={() => onToggle(channel)} disabled={busy}>
                      {channel.enabled ? '停用' : '启用'}
                    </ActionButton>
                    <ActionButton onClick={() => openEdit(channel)}>编辑</ActionButton>
                    <ActionButton tone="danger" onClick={() => onDelete(channel.id)}>
                      删除
                    </ActionButton>
                  </div>
                </div>
                {result ? (
                  <div
                    className="mt-1.5 text-xs"
                    style={{ color: result.ok ? '#2F9E78' : '#E15B5B' }}
                  >
                    {result.message}
                  </div>
                ) : null}
              </div>
            )
          })}
        </div>
      )}

      {formOpen ? (
        <form
          onSubmit={(event) => void submit(event)}
          className="space-y-3 rounded-xl border border-line p-3"
          style={{ background: palette.tile }}
        >
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            <Field label="名称" error={errors.name}>
              <TextInput value={name} onChange={setName} placeholder="运维群" />
            </Field>
            <Field label="类型">
              {editing ? (
                <div className="px-0.5 py-1.5 text-xs" style={{ color: palette.ink }}>
                  {CHANNEL_TYPE_LABELS[type]}
                </div>
              ) : (
                <SelectInput
                  value={type}
                  onChange={(value) => changeType(value as AlertChannelType)}
                  options={CHANNEL_TYPES.map((item) => ({
                    value: item,
                    label: CHANNEL_TYPE_LABELS[item],
                  }))}
                />
              )}
            </Field>
          </div>

          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {fields.map((field) => {
              const isSensitiveSaved =
                Boolean(editing) &&
                CHANNEL_SENSITIVE_KEYS.has(field.key) &&
                editing?.config[field.key] !== undefined &&
                String(editing.config[field.key]).trim() !== ''
              const placeholder =
                editing && CHANNEL_SENSITIVE_KEYS.has(field.key)
                  ? '留空保持不变'
                  : field.placeholder
              const badge =
                editing && CHANNEL_SENSITIVE_KEYS.has(field.key) && (isSensitiveSaved || field.required) ? (
                  <span
                    className="rounded-md px-1.5 py-0.5 text-xs font-medium"
                    style={{ background: 'var(--mt-ok-soft)', color: 'var(--mt-ok)' }}
                  >
                    已保存
                  </span>
                ) : null
              return (
                <Field key={field.key} label={field.label} badge={badge} error={errors[field.key]}>
                  {field.type === 'select' ? (
                    <SelectInput
                      value={values[field.key] ?? field.options?.[0]?.value ?? ''}
                      onChange={(value) => setValue(field.key, value)}
                      options={field.options ?? []}
                    />
                  ) : (
                    <TextInput
                      value={values[field.key] ?? ''}
                      onChange={(value) => setValue(field.key, value)}
                      placeholder={placeholder}
                      type={field.type}
                      mono={field.type === 'number'}
                    />
                  )}
                </Field>
              )
            })}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3">
            <Checkbox checked={enabled} onChange={setEnabled} label="启用" />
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
