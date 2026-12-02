import { useCallback, useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import type { AccountSummary, Credential, CredentialInput } from '../../api/types'
import { useSummary } from '../../data/SummaryProvider'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import type { Timestamp } from '../../utils/time'
import { ActionButton } from '../alerts/FormBits'
import { CredentialForm } from './CredentialFormDrawer'
import { CredentialList, type CredentialTestView } from './CredentialList'
import {
  moveCredential,
  reorderCredentialsByIds,
  sortCredentials,
  type MoveDirection,
} from './credentialOrder'

export function CredentialsPage() {
  const { palette } = useTheme()
  const { summary, reload: reloadSummary } = useSummary()
  const [credentials, setCredentials] = useState<Credential[]>([])
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [testResults, setTestResults] = useState<Record<string, CredentialTestView>>({})
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<Credential | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const reloadCredentials = useCallback(async () => {
    try {
      setCredentials(await api.listCredentials())
      setError(null)
    } catch (cause) {
      setError(describeApiError(cause))
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void reloadCredentials()
  }, [reloadCredentials])

  const fetchedAtById = useMemo(() => {
    const map: Record<string, Timestamp> = {}
    for (const account of summary?.accounts ?? []) map[account.id] = account.fetchedAt
    return map
  }, [summary])

  const accountById = useMemo(() => {
    const map: Record<string, AccountSummary> = {}
    for (const account of summary?.accounts ?? []) map[account.id] = account
    return map
  }, [summary])

  function openCreate() {
    setEditing(null)
    setFormError(null)
    setFormOpen(true)
  }

  function openEdit(credential: Credential) {
    setEditing(credential)
    setFormError(null)
    setFormOpen(true)
  }

  function closeForm() {
    setFormOpen(false)
    setFormError(null)
  }

  async function createCredential(input: CredentialInput): Promise<boolean> {
    setBusy(true)
    setFormError(null)
    try {
      const created = await api.createCredential(input)
      setCredentials((current) => sortCredentials([...current, created]))
      void reloadSummary()
      return true
    } catch (cause) {
      setFormError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function updateCredential(
    id: string,
    input: Partial<CredentialInput>,
  ): Promise<boolean> {
    setBusy(true)
    setFormError(null)
    try {
      const updated = await api.updateCredential(id, input)
      setCredentials((current) =>
        sortCredentials(current.map((item) => (item.id === id ? updated : item))),
      )
      void reloadSummary()
      return true
    } catch (cause) {
      setFormError(describeApiError(cause))
      return false
    } finally {
      setBusy(false)
    }
  }

  async function deleteCredential(id: string) {
    setBusy(true)
    setError(null)
    try {
      await api.deleteCredential(id)
      setCredentials((current) => current.filter((item) => item.id !== id))
      setTestResults((current) => {
        const next = { ...current }
        delete next[id]
        return next
      })
      await reloadCredentials()
      void reloadSummary()
    } catch (cause) {
      setError(describeApiError(cause))
    } finally {
      setBusy(false)
    }
  }

  async function toggleCredential(credential: Credential) {
    const enabled = !credential.enabled
    setBusy(true)
    setError(null)
    setCredentials((current) =>
      current.map((item) => (item.id === credential.id ? { ...item, enabled } : item)),
    )
    try {
      const updated = await api.updateCredential(credential.id, { enabled })
      setCredentials((current) =>
        current.map((item) => (item.id === credential.id ? updated : item)),
      )
      void reloadSummary()
    } catch (cause) {
      setCredentials((current) =>
        current.map((item) => (item.id === credential.id ? credential : item)),
      )
      setError(describeApiError(cause))
    } finally {
      setBusy(false)
    }
  }

  async function reorderRows(ids: string[]) {
    const previous = credentials
    const next = reorderCredentialsByIds(credentials, ids)
    setCredentials(next)
    setError(null)
    setBusy(true)
    try {
      const reordered = await api.reorderCredentials(next.map((item) => item.id))
      setCredentials(reordered)
      void reloadSummary()
    } catch (cause) {
      setCredentials(previous)
      setError(describeApiError(cause))
    } finally {
      setBusy(false)
    }
  }

  async function moveRow(id: string, direction: MoveDirection) {
    const next = moveCredential(credentials, id, direction)
    if (!next) return
    await reorderRows(next.map((item) => item.id))
  }

  async function testCredential(id: string) {
    setTestResults((current) => ({ ...current, [id]: { state: 'testing' } }))
    const started = Date.now()
    try {
      const result = await api.testCredential(id)
      setTestResults((current) => ({
        ...current,
        [id]: {
          state: 'done',
          status: result.status,
          message: result.message,
          latencyMs: Date.now() - started,
        },
      }))
      await reloadCredentials()
      void reloadSummary()
    } catch (cause) {
      setTestResults((current) => ({
        ...current,
        [id]: {
          state: 'done',
          status: 'error',
          message: describeApiError(cause),
          latencyMs: Date.now() - started,
        },
      }))
    }
  }

  return (
    <div className="h-full min-w-0 overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div className="flex items-center justify-between gap-2">
          <div>
            <h2 className="type-title" style={{ color: palette.ink }}>
              凭证管理
            </h2>
            <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
              管理 8 家供应商密钥、采样周期、原子排序与连接探测
            </p>
          </div>
          {!loading && credentials.length > 0 ? (
            <ActionButton tone="accent" onClick={openCreate} disabled={busy}>
              + 新增
            </ActionButton>
          ) : null}
        </div>

        {error ? (
          <p className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
            {error}
          </p>
        ) : null}

        <CredentialList
          credentials={credentials}
          loading={loading}
          busy={busy}
          testResults={testResults}
          fetchedAtById={fetchedAtById}
          accountById={accountById}
          onCreate={openCreate}
          onEdit={openEdit}
          onDelete={(id) => void deleteCredential(id)}
          onToggle={(credential) => void toggleCredential(credential)}
          onTest={(id) => void testCredential(id)}
          onMove={(id, direction) => void moveRow(id, direction)}
          onReorder={(ids) => void reorderRows(ids)}
        />
      </div>

      <CredentialForm
        key={`${editing ? 'edit' : 'create'}-${editing?.id ?? 'new'}-${formOpen}`}
        open={formOpen}
        mode={editing ? 'edit' : 'create'}
        credential={editing}
        saving={busy}
        serverError={formError}
        onCreate={createCredential}
        onUpdate={updateCredential}
        onClose={closeForm}
      />
    </div>
  )
}
