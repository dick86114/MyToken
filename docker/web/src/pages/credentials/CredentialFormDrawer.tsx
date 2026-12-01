import { useEffect, useState, type FormEvent } from 'react'
import type { Credential, CredentialInput } from '../../api/types'
import { Icon } from '../../components/Icons'
import { InspectorDrawer } from '../../components/InspectorDrawer'
import { useTheme } from '../../theme/ThemeProvider'
import { ActionButton, Checkbox, Field, SelectInput, TextInput } from '../alerts/FormBits'
import {
  REFRESH_PRESETS_MINUTES,
  buildCredentialCreate,
  buildCredentialUpdate,
  changeFormProvider,
  credentialFormFrom,
  credentialKindForProvider,
  credentialKindLabel,
  emptyCredentialForm,
  metadataFieldsFor,
  providerOptions,
  validateCredentialForm,
  type CredentialFormErrors,
  type CredentialFormState,
} from './credentialForm'

interface Props {
  open: boolean
  mode: 'create' | 'edit'
  credential: Credential | null
  saving: boolean
  serverError: string | null
  onCreate: (input: CredentialInput) => Promise<boolean>
  onUpdate: (id: string, input: Partial<CredentialInput>) => Promise<boolean>
  onClose: () => void
}

function secretLabel(providerId: string): string {
  return providerId === 'volcengine' ? 'Secret Access Key' : 'Secret'
}

function secretPlaceholder(providerId: string, credential: Credential | null): string {
  if (credential) return `留空保持不变 · ${credential.maskedSecret || '已保存'}`
  if (providerId === 'routin') return 'plan-…'
  if (providerId === 'volcengine') return 'Secret Access Key'
  return 'sk-…'
}

export function CredentialForm({
  open,
  mode,
  credential,
  saving,
  serverError,
  onCreate,
  onUpdate,
  onClose,
}: Props) {
  const { palette } = useTheme()
  const [form, setForm] = useState<CredentialFormState>(() =>
    credential ? credentialFormFrom(credential) : emptyCredentialForm(),
  )
  const [errors, setErrors] = useState<CredentialFormErrors>({})

  useEffect(() => {
    setForm(credential ? credentialFormFrom(credential) : emptyCredentialForm())
    setErrors({})
  }, [open, mode, credential])

  const update = (patch: Partial<CredentialFormState>) => {
    setForm((current) => ({ ...current, ...patch }))
  }

  const changeProvider = (providerId: string) => {
    if (mode === 'edit') return
    setForm((current) => changeFormProvider(current, providerId, mode))
    setErrors({})
  }

  const setMetadata = (key: string, value: string) => {
    setForm((current) => ({
      ...current,
      metadata: { ...current.metadata, [key]: value },
    }))
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    const validation = validateCredentialForm(form, mode)
    if (Object.keys(validation).length > 0) {
      setErrors(validation)
      return
    }
    const ok =
      mode === 'create'
        ? await onCreate(buildCredentialCreate(form))
        : credential
          ? await onUpdate(credential.id, buildCredentialUpdate(credential, form))
          : false
    if (ok) onClose()
  }

  const fields = metadataFieldsFor(form.providerId)

  return (
    <InspectorDrawer open={open} onClose={onClose}>
      <div className="flex items-center justify-between border-b border-line px-4 py-3">
        <div className="min-w-0">
          <h2 className="type-h3 truncate" style={{ color: palette.ink }}>
            {mode === 'create' ? '新增凭证' : '编辑凭证'}
          </h2>
        </div>
        <button
          type="button"
          aria-label="关闭"
          onClick={onClose}
          className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-line"
          style={{ background: palette.card, color: palette.ink }}
        >
          <Icon name="close" size={14} />
        </button>
      </div>

      <form onSubmit={(event) => void submit(event)} className="flex min-h-0 flex-1 flex-col">
        <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-4">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <Field
              label="供应商"
              badge={
                mode === 'edit' ? (
                  <span className="text-xs" style={{ color: palette.muted }}>
                    已锁定
                  </span>
                ) : null
              }
            >
              <SelectInput
                value={form.providerId}
                onChange={changeProvider}
                options={providerOptions()}
                disabled={mode === 'edit'}
              />
            </Field>
            <Field label="名称" error={errors.name}>
              <TextInput
                value={form.name}
                onChange={(value) => update({ name: value })}
                placeholder="GLM Coding"
              />
            </Field>
          </div>

          <Field
            label={secretLabel(form.providerId)}
            badge={
              mode === 'edit' ? (
                <span
                  className="rounded-md px-1.5 py-0.5 text-xs font-medium"
                  style={{ background: 'var(--mt-ok-soft)', color: 'var(--mt-ok)' }}
                >
                  已保存
                </span>
              ) : null
            }
            error={errors.secret}
          >
            <TextInput
              value={form.secret}
              onChange={(value) => update({ secret: value })}
              placeholder={secretPlaceholder(form.providerId, credential)}
              type="password"
            />
          </Field>

          <Field label="凭证类型">
            <div className="px-0.5 py-1 text-xs font-medium" style={{ color: palette.ink }}>
              {credentialKindLabel(credentialKindForProvider(form.providerId))}
            </div>
          </Field>

          <Field label="刷新间隔" error={errors.refreshMinutes}>
            <div className="flex items-center gap-1.5">
              <div className="w-24">
                <TextInput
                  value={form.refreshMinutes}
                  onChange={(value) => update({ refreshMinutes: value })}
                  type="number"
                  mono
                />
              </div>
              <span className="text-xs" style={{ color: palette.sub }}>
                分钟
              </span>
            </div>
            <div className="flex flex-wrap gap-1.5 pt-1.5">
              {REFRESH_PRESETS_MINUTES.map((minutes) => {
                const active = Number(form.refreshMinutes) === minutes
                return (
                  <button
                    key={minutes}
                    type="button"
                    aria-pressed={active}
                    onClick={() => update({ refreshMinutes: String(minutes) })}
                    className="rounded-lg border px-2.5 py-1 font-mono text-xs font-medium tabular-nums"
                    style={{
                      background: active ? palette.accent : palette.card,
                      color: active ? palette.accentFg : palette.sub,
                      borderColor: active ? palette.accent : palette.border,
                    }}
                  >
                    {minutes} 分钟
                  </button>
                )
              })}
            </div>
          </Field>

          {fields.length > 0 ? (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {fields.map((field) => {
                const error = errors[`metadata.${field.key}`]
                return (
                  <Field key={field.key} label={field.label} error={error}>
                    {field.type === 'select' ? (
                      <SelectInput
                        value={form.metadata[field.key] ?? ''}
                        onChange={(value) => setMetadata(field.key, value)}
                        options={field.options ?? []}
                      />
                    ) : (
                      <TextInput
                        value={form.metadata[field.key] ?? ''}
                        onChange={(value) => setMetadata(field.key, value)}
                        placeholder={field.placeholder}
                        type={field.type === 'number' ? 'number' : 'text'}
                        mono={field.type === 'number'}
                      />
                    )}
                  </Field>
                )
              })}
            </div>
          ) : null}

          <Checkbox
            checked={form.enabled}
            onChange={(enabled) => update({ enabled })}
            label="启用"
          />

          {serverError ? (
            <p className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
              {serverError}
            </p>
          ) : null}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-line px-4 py-3">
          <ActionButton onClick={onClose}>取消</ActionButton>
          <ActionButton tone="accent" type="submit" disabled={saving}>
            {saving ? '保存中' : '保存'}
          </ActionButton>
        </div>
      </form>
    </InspectorDrawer>
  )
}
