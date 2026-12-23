import { useMemo, useState } from 'react'
import type { Credential, CredentialKind, ProviderID } from '../domain/types'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import {
  PROVIDER_ORDER,
  PROVIDERS,
  capabilitiesFor,
  defaultFormValues,
  resolveField,
} from '../domain/capabilities'
import { orderedCredentials } from '../domain/health'
import { parseMetadata, MetadataError } from '../domain/metadata'
import { requestProviderOriginPermission } from '../domain/permissions'
import { ProviderBadge } from '../ui/components/ProviderBadge'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'

const KIND_LABEL: Record<CredentialKind, string> = {
  bearerAPIKey: 'Bearer API Key',
  apiKey: 'API Key',
  accessKeyPair: 'Access Key Pair',
}

interface Draft {
  id: string
  isNew: boolean
  providerId: ProviderID
  name: string
  credentialKind: CredentialKind
  isEnabled: boolean
  values: Record<string, string>
  secret: string
}

function newUUID(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID()
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (character) => {
    const random = (Math.random() * 16) | 0
    return (character === 'x' ? random : (random & 0x3) | 0x8).toString(16)
  })
}

function draftForNew(): Draft {
  const providerId: ProviderID = 'routin'
  return {
    id: newUUID(),
    isNew: true,
    providerId,
    name: '',
    credentialKind: PROVIDERS[providerId].credentialKinds[0],
    isEnabled: true,
    values: defaultFormValues(providerId),
    secret: '',
  }
}

function draftForCredential(credential: Credential): Draft {
  return {
    id: credential.id,
    isNew: false,
    providerId: credential.providerId,
    name: credential.name,
    credentialKind: credential.credentialKind,
    isEnabled: credential.isEnabled,
    values: { ...credential.metadata },
    secret: '',
  }
}

function capabilitySummary(providerId: ProviderID, metadata: Record<string, string>): string {
  const capabilities = capabilitiesFor(providerId, metadata.usageKind)
  const parts: string[] = []
  if (capabilities.fiveHour) parts.push('5h')
  if (capabilities.weekly) parts.push('周')
  if (capabilities.balance) parts.push('余额')
  if (!parts.length) parts.push('用量')
  return parts.join(' + ')
}

export function CredentialsSection({ hook }: { hook: RuntimeStateHook }) {
  const { state, request } = hook
  const [draft, setDraft] = useState<Draft | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [testResult, setTestResult] = useState<{ tone: 'ok' | 'error'; text: string } | null>(null)
  const [rowTests, setRowTests] = useState<Record<string, string>>({})
  const [dragId, setDragId] = useState<string | null>(null)

  const credentials = useMemo(
    () => orderedCredentials(state.credentials, state.displayOrder),
    [state.credentials, state.displayOrder],
  )

  function openNew(): void {
    setDraft(draftForNew())
    setError('')
    setTestResult(null)
  }

  function openEdit(credential: Credential): void {
    setDraft(draftForCredential(credential))
    setError('')
    setTestResult(null)
  }

  function updateValue(key: string, value: string): void {
    setDraft((current) => (current ? { ...current, values: { ...current.values, [key]: value } } : current))
  }

  function changeProvider(providerId: ProviderID): void {
    setDraft((current) => {
      if (!current) return current
      return {
        ...current,
        providerId,
        credentialKind: PROVIDERS[providerId].credentialKinds[0],
        values: defaultFormValues(providerId),
        secret: '',
      }
    })
    setError('')
    setTestResult(null)
  }

  function buildCredential(): { credential: Omit<Credential, 'keySuffix'>; secret: string } | string {
    if (!draft) return '凭证草稿为空'
    const name = draft.name.trim() || draft.values.name?.trim() || ''
    if (!name) return '请填写凭证名称'
    if (draft.isNew && !draft.secret.trim()) return '请填写密钥'
    const metadata: Record<string, string> = {}
    for (const field of PROVIDERS[draft.providerId].fields) {
      if (field.key === 'name' || field.key === 'secret') continue
      // The threshold only applies to variants that expose a balance (e.g.
      // MiniMax / StepFun plan mode has none).
      if (
        field.key === 'balanceWarningThreshold' &&
        !capabilitiesFor(draft.providerId, draft.values.usageKind).balance
      ) {
        continue
      }
      const value = (draft.values[field.key] ?? '').trim()
      if (value) metadata[field.key] = value
    }
    try {
      const parsed = parseMetadata(metadata)
      if (draft.providerId === 'newAPI') {
        if (!parsed.baseURL) return 'New API 必填 Base URL'
        if (parsed.userID <= 0) return 'New API 必填正整数 User ID'
      }
      if (draft.providerId === 'volcengine') {
        if (!parsed.accessKeyID) return '火山方舟必填 Access Key ID'
        if (!parsed.region) return '火山方舟必填 Region'
        if (parsed.planType !== 'agent' && parsed.planType !== 'coding') return '请选择火山方舟 PlanType'
      }
    } catch (metadataError) {
      return metadataError instanceof MetadataError ? metadataError.message : 'metadata 无效'
    }
    return {
      credential: {
        id: draft.id,
        name,
        providerId: draft.providerId,
        credentialKind: draft.credentialKind,
        isEnabled: draft.isEnabled,
        sortOrder: state.credentials.find((credential) => credential.id === draft.id)?.sortOrder ?? state.credentials.length,
        metadata,
      },
      secret: draft.secret,
    }
  }

  async function requestOrigin(
    providerId: ProviderID,
    metadata: Record<string, string>,
  ): Promise<boolean> {
    // Must happen inside the click gesture so Chrome shows the prompt.
    const result = await requestProviderOriginPermission(providerId, metadata)
    if (result.ok) return true
    setError(result.error)
    return false
  }

  async function save(): Promise<void> {
    const built = buildCredential()
    if (typeof built === 'string') {
      setError(built)
      return
    }
    setError('')
    // Docker/server mode never contacts providers from the extension and does not
    // need these host permissions, so do not prompt.
    if (state.mode !== 'docker') {
      if (!(await requestOrigin(built.credential.providerId, built.credential.metadata))) return
    }
    setBusy(true)
    const response = await request({
      type: 'saveCredential',
      credential: built.credential,
      secret: built.secret ? built.secret : undefined,
    })
    setBusy(false)
    if (response === null) {
      setError('保存失败')
      return
    }
    setDraft(null)
  }

  async function removeDraft(): Promise<void> {
    if (!draft || draft.isNew) return
    if (!window.confirm(`确定删除凭证「${draft.name}」？此操作不可撤销。`)) return
    setBusy(true)
    await request({ type: 'deleteCredential', id: draft.id })
    setBusy(false)
    setDraft(null)
  }

  async function testDraft(): Promise<void> {
    const built = buildCredential()
    if (typeof built === 'string') {
      setError(built)
      return
    }
    if (!built.secret.trim()) {
      setError('测连请输入密钥')
      return
    }
    setError('')
    setTestResult(null)
    if (!(await requestOrigin(built.credential.providerId, built.credential.metadata))) return
    setBusy(true)
    const response = await request<{ ok: boolean; planName: string; healthStatus: string; error: string }>({
      type: 'testCredential',
      credential: built.credential,
      secret: built.secret,
    })
    setBusy(false)
    if (!response) {
      setTestResult({ tone: 'error', text: '测连失败' })
      return
    }
    setTestResult(
      response.ok
        ? { tone: 'ok', text: `已连通 · ${response.planName || '用量接口正常'}（${response.healthStatus}）` }
        : { tone: 'error', text: response.error || '测连失败' },
    )
  }

  async function testSaved(id: string): Promise<void> {
    const credential = credentials.find((item) => item.id === id)
    if (credential) {
      const permission = await requestProviderOriginPermission(
        credential.providerId,
        credential.metadata,
      )
      if (!permission.ok) {
        setRowTests((current) => ({ ...current, [id]: permission.error }))
        return
      }
    }
    const response = await request<{ ok: boolean; planName: string; error: string }>({
      type: 'testSavedCredential',
      id,
    })
    setRowTests((current) => ({
      ...current,
      [id]: response?.ok ? '测连成功' : response?.error || '测连失败',
    }))
  }

  async function dropOn(targetId: string): Promise<void> {
    if (!dragId || dragId === targetId) return
    const order = credentials.map((credential) => credential.id)
    const from = order.indexOf(dragId)
    const to = order.indexOf(targetId)
    if (from < 0 || to < 0) return
    order.splice(to, 0, order.splice(from, 1)[0])
    setDragId(null)
    await request({ type: 'setDisplayOrder', order })
  }

  return (
    <section className="mt-opt-section">
      <div className="mt-section-actions" style={{ justifyContent: 'flex-end' }}>
        <button type="button" className="mt-btn mt-btn-primary mt-btn-sm" onClick={openNew}>
          + 新增凭证
        </button>
      </div>

      <div className="mt-cred-mgmt-grid">
        <div className="mt-cred-table">
          {credentials.length === 0 && <div className="mt-empty-hint">还没有凭证，点击右上角「新增凭证」开始。</div>}
          {credentials.map((credential, index) => (
            <div
              key={credential.id}
              className="mt-cred-row"
              data-disabled={credential.isEnabled ? 'false' : 'true'}
              data-editing={draft?.id === credential.id ? 'true' : 'false'}
              data-dragging={dragId === credential.id ? 'true' : 'false'}
              draggable
              onDragStart={() => setDragId(credential.id)}
              onDragEnd={() => setDragId(null)}
              onDragOver={(event) => event.preventDefault()}
              onDrop={() => void dropOn(credential.id)}
            >
              <span className="mt-drag-grip" title="拖动调整固定顺序" aria-hidden="true">
                <GripIcon />
              </span>
              <ProviderBadge providerId={credential.providerId} size={28} />
              <div className="mt-cred-row-info">
                <div className="mt-cred-row-title">{credential.name}</div>
                <div className="mt-cred-row-meta">
                  {credential.isEnabled
                    ? `${PROVIDERS[credential.providerId].displayName} · ${KIND_LABEL[credential.credentialKind]} · ${capabilitySummary(credential.providerId, credential.metadata)}${
                        credential.metadata.balanceWarningThreshold
                          ? ` · 低余额预警 ${credential.metadata.balanceWarningThreshold}`
                          : ''
                      }`
                    : `已停用 · 固定留在 #${index + 1} · ${capabilitySummary(credential.providerId, credential.metadata)}`}
                  {rowTests[credential.id] ? ` · ${rowTests[credential.id]}` : ''}
                </div>
              </div>
              <button
                type="button"
                className="mt-icon-btn"
                style={{ width: 24, height: 24 }}
                title="测连"
                aria-label="测连"
                onClick={() => void testSaved(credential.id)}
              >
                <CheckIcon />
              </button>
              <button
                type="button"
                className="mt-icon-btn"
                style={{ width: 24, height: 24 }}
                title="编辑"
                aria-label="编辑"
                onClick={() => openEdit(credential)}
              >
                <PencilIcon />
              </button>
              <ToggleSwitch
                checked={credential.isEnabled}
                label={`${credential.name} 启用`}
                onChange={(enabled) => {
                  void request({ type: 'setCredentialEnabled', id: credential.id, enabled })
                }}
              />
            </div>
          ))}
        </div>

        {draft ? (
          <div className="mt-cred-drawer">
            <div className="mt-drawer-head">
              <div className="mt-drawer-title">
                <ProviderBadge providerId={draft.providerId} size={24} />
                {draft.isNew ? '新增凭证' : '编辑凭证'} · {PROVIDERS[draft.providerId].displayName}
              </div>
            </div>

            <div className="mt-form-2col">
              <label className="mt-field-group">
                <span className="mt-field-label">供应商</span>
                <select
                  className="mt-input"
                  value={draft.providerId}
                  onChange={(event) => changeProvider(event.target.value as ProviderID)}
                >
                  {PROVIDER_ORDER.map((providerId) => (
                    <option key={providerId} value={providerId}>
                      {PROVIDERS[providerId].displayName}
                    </option>
                  ))}
                </select>
              </label>
              <label className="mt-field-group">
                <span className="mt-field-label">凭证名称</span>
                <input
                  className="mt-input"
                  value={draft.name}
                  placeholder="例如：生产环境主号"
                  onChange={(event) => setDraft({ ...draft, name: event.target.value })}
                />
              </label>
            </div>

            <div className="mt-inline" style={{ justifyContent: 'space-between' }}>
              <span className="mt-field-hint">
                凭证类型：<strong style={{ color: 'var(--mt-ink)' }}>{KIND_LABEL[draft.credentialKind]}</strong>
              </span>
              <span className="mt-field-hint">密钥仅本地加密存储</span>
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: 9 }}>
              {PROVIDERS[draft.providerId].fields
                .filter((field) => field.key !== 'name')
                .filter(
                  (field) =>
                    !(
                      field.key === 'balanceWarningThreshold' &&
                      !capabilitiesFor(draft.providerId, draft.values.usageKind).balance
                    ),
                )
                .map((baseField) => {
                  const field = resolveField(baseField, draft.values.usageKind)
                  if (field.key === 'secret') {
                    return (
                      <label key={field.key} className="mt-field-group">
                        <span className="mt-field-label">
                          <span>
                            {field.label}
                            {field.required && <span className="mt-required"> *</span>}
                          </span>
                        </span>
                        <input
                          className="mt-input"
                          type="password"
                          value={draft.secret}
                          placeholder={draft.isNew ? field.placeholder ?? '输入密钥' : '留空则不修改'}
                          onChange={(event) => setDraft({ ...draft, secret: event.target.value })}
                        />
                        {field.hint && <span className="mt-field-hint">{field.hint}</span>}
                      </label>
                    )
                  }
                  if (field.type === 'select') {
                    return (
                      <label key={field.key} className="mt-field-group">
                        <span className="mt-field-label">
                          <span>
                            {field.label}
                            {field.required && <span className="mt-required"> *</span>}
                          </span>
                        </span>
                        <select
                          className="mt-input"
                          value={draft.values[field.key] ?? field.defaultValue ?? ''}
                          onChange={(event) => updateValue(field.key, event.target.value)}
                        >
                          {field.options?.map((option) => (
                            <option key={option.value} value={option.value}>
                              {option.label}
                            </option>
                          ))}
                        </select>
                        {field.hint && <span className="mt-field-hint">{field.hint}</span>}
                      </label>
                    )
                  }
                  return (
                    <label key={field.key} className="mt-field-group">
                      <span className="mt-field-label">
                        <span>
                          {field.label}
                          {field.required && <span className="mt-required"> *</span>}
                        </span>
                      </span>
                      <input
                        className="mt-input"
                        type={field.type === 'number' ? 'number' : 'text'}
                        inputMode={field.type === 'number' ? 'numeric' : undefined}
                        min={field.min}
                        step={field.step}
                        placeholder={field.placeholder}
                        value={draft.values[field.key] ?? ''}
                        onChange={(event) => updateValue(field.key, event.target.value)}
                      />
                      {field.hint && <span className="mt-field-hint">{field.hint}</span>}
                    </label>
                  )
                })}
            </div>

            {error && <span className="mt-field-error">{error}</span>}
            {testResult && (
              <span className={testResult.tone === 'ok' ? 'mt-test-ok' : 'mt-test-error'}>
                {testResult.text}
              </span>
            )}

            <div className="mt-drawer-actions">
              {!draft.isNew && (
                <button
                  type="button"
                  className="mt-btn mt-btn-sm"
                  style={{ color: 'var(--mt-crit)', marginRight: 'auto' }}
                  onClick={() => void removeDraft()}
                  disabled={busy}
                >
                  删除
                </button>
              )}
              <button type="button" className="mt-btn mt-btn-sm" onClick={() => setDraft(null)}>
                取消
              </button>
              <button type="button" className="mt-btn mt-btn-sm" onClick={() => void testDraft()} disabled={busy}>
                测连
              </button>
              <button type="button" className="mt-btn mt-btn-primary mt-btn-sm" onClick={() => void save()} disabled={busy}>
                保存
              </button>
            </div>
          </div>
        ) : (
          <div className="mt-cred-drawer">
            <div className="mt-drawer-head">
              <div className="mt-drawer-title">凭证编辑区</div>
            </div>
            <p className="mt-field-hint" style={{ margin: 0 }}>
              选择左侧任意凭证进行编辑，或点击「新增凭证」。
            </p>
          </div>
        )}
      </div>
    </section>
  )
}

function GripIcon() {
  return (
    <svg width="10" height="14" viewBox="0 0 10 14" fill="currentColor" aria-hidden="true">
      <circle cx="3" cy="3" r="1" />
      <circle cx="7" cy="3" r="1" />
      <circle cx="3" cy="7" r="1" />
      <circle cx="7" cy="7" r="1" />
      <circle cx="3" cy="11" r="1" />
      <circle cx="7" cy="11" r="1" />
    </svg>
  )
}

function CheckIcon() {
  return (
    <svg width="12" height="12" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M3.5 8.4 6.4 11.3 12.5 5" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

function PencilIcon() {
  return (
    <svg width="12" height="12" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M3 13l.9-3.3 7-7a1.4 1.4 0 0 1 2 0l.4.4a1.4 1.4 0 0 1 0 2l-7 7L3 13Z" stroke="currentColor" strokeWidth="1.3" strokeLinejoin="round" />
      <path d="M10 3.3 12.7 6" stroke="currentColor" strokeWidth="1.3" />
    </svg>
  )
}
