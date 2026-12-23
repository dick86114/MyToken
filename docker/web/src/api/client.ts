import type {
  AccountDetail,
  AdminUser,
  AlertChannel,
  AlertChannelInput,
  AlertHistoryEntry,
  AlertRule,
  AlertRuleInput,
  ApiToken,
  AppSettings,
  BackupExportMode,
  BackupImportResult,
  BackupMode,
  BackupPreview,
  CreateAdminUserInput,
  CreateShareInput,
  CreateShareResult,
  CreateTokenInput,
  CreateTokenResult,
  Credential,
  CredentialInput,
  CredentialTestResult,
  EmbedOptions,
  EmbedPolicy,
  InsightsQuery,
  InsightsResponse,
  LLMSettings,
  LLMModelsInput,
  LLMModelsResult,
  LLMSettingsInput,
  LLMTestResult,
  RefreshResponse,
  SelectionAdviceRequest,
  SelectionAdviceResponse,
  SessionInfo,
  ShareLink,
  SummaryResponse,
  TrendQuery,
  TrendsResponse,
  TransferPullPreview,
  TransferPullResult,
  UpdateAdminUserInput,
  VersionInfo,
  WorkspaceMember,
  WorkspaceRole,
} from './types'
import { ApiError } from './errors'
import { buildEmbedQuery } from './embed'
import {
  isRecord,
  normalizeAccountDetail,
  normalizeAdminUser,
  normalizeAdminUsers,
  normalizeBackupImportResult,
  normalizeBackupPreview,
  normalizeCredential,
  normalizeCredentials,
  normalizeCredentialTestResult,
  normalizeEmbedPolicy,
  normalizeInsights,
  normalizeLLMSettings,
  normalizeLLMModelsResult,
  normalizeLLMTestResult,
  normalizeRefresh,
  normalizeSelectionAdvice,
  normalizeSession,
  normalizeSettings,
  normalizeSummary,
  normalizeTransferPullPreview,
  normalizeTransferPullResult,
  normalizeTrends,
  normalizeVersionInfo,
  normalizeWorkspaceMember,
  normalizeWorkspaceMembers,
} from './normalize'
import {
  MOCK_MODE,
  mockAccountDetail,
  mockAddWorkspaceMember,
  mockAdminUsers,
  mockBackupBlob,
  mockBackupDryRun,
  mockBackupImport,
  mockChangePassword,
  mockCreateAdminUser,
  mockCreateCredential,
  mockDeleteCredential,
  mockListCredentials,
  mockLogout,
  mockRemoveWorkspaceMember,
  mockResetAdminUserPassword,
  mockSwitchWorkspace,
  mockTestCredential,
  mockUpdateAdminUser,
  mockUpdateCredential,
  mockUpdateWorkspaceMemberRole,
  mockReorderCredentials,
  mockGetEmbedPolicy,
  mockUpdateEmbedPolicy,
  mockExportDiagnostics,
  mockGetLLMSettings,
  mockListLLMModels,
  mockWorkspaceMembers,
  mockInsights,
  mockLogin,
  mockRefresh,
  mockSaveLLMSettings,
  mockSelectionAdvice,
  mockSaveSettings,
  mockTestLLMSettings,
  mockSession,
  mockSummary,
  mockTokens,
  mockCreateShare,
  mockCreateToken,
  mockEmbedSummary,
  mockRevokeShare,
  mockRevokeToken,
  mockDeleteRevokedToken,
  mockClearRevokedTokens,
  mockShares,
  mockShareSummary,
  mockTransferPullConfirm,
  mockTransferPullPreview,
  mockTrends,
  mockTrendsCsv,
  mockVersionCheck,
  mockAlertChannels,
  mockAlertHistory,
  mockAlertRules,
  mockCreateAlertChannel,
  mockCreateAlertRule,
  mockDeleteAlertChannel,
  mockDeleteAlertRule,
  mockTestAlertChannel,
  mockUpdateAlertChannel,
  mockUpdateAlertRule,
} from './mock'

const API_BASE = (import.meta.env.VITE_API_BASE ?? '').replace(/\/+$/, '')
export const UNAUTHORIZED_EVENT = 'mytoken:unauthorized'
export const MOCK_ENABLED = MOCK_MODE

interface RequestOptions {
  method?: string
  body?: unknown
  signal?: AbortSignal
  skipUnauthorizedEvent?: boolean
  /** Extra request headers (for example an embed Authorization token). */
  headers?: Record<string, string>
}

function apiUrl(path: string): string {
  return `${API_BASE}${path}`
}

async function toApiError(response: Response): Promise<ApiError> {
  let code: string | null = null
  let message = `HTTP ${response.status}`
  let retryAfterSeconds: number | null = null
  const retryAfterHeader = response.headers.get('Retry-After')
  if (retryAfterHeader) {
    const parsed = Number(retryAfterHeader)
    if (Number.isFinite(parsed)) retryAfterSeconds = parsed
  }
  try {
    const text = await response.text()
    if (text) {
      try {
        const body = JSON.parse(text) as unknown
        if (isRecord(body)) {
          const nestedError = isRecord(body.error) ? body.error : null
          code =
            (nestedError && typeof nestedError.code === 'string' ? nestedError.code : null) ??
            (typeof body.error === 'string'
              ? body.error
              : typeof body.code === 'string'
                ? body.code
                : null)
          const bodyMessage =
            (nestedError && typeof nestedError.message === 'string'
              ? nestedError.message
              : null) ??
            (typeof body.message === 'string'
              ? body.message
              : typeof body.error_description === 'string'
                ? body.error_description
                : typeof body.error === 'string'
                  ? body.error
                  : null)
          if (bodyMessage) message = bodyMessage
          const bodyRetry = body.retryAfterSeconds ?? body.retry_after_seconds ?? body.cooldownRemainingSeconds
          if (typeof bodyRetry === 'number' && Number.isFinite(bodyRetry)) {
            retryAfterSeconds = bodyRetry
          }
        } else if (typeof body === 'string') {
          message = body
        }
      } catch {
        message = text.slice(0, 300)
      }
    }
  } catch {
    // Keep the status-based fallback message.
  }
  return new ApiError(response.status, message, { code, retryAfterSeconds })
}

async function requestJson<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (options.headers) Object.assign(headers, options.headers)
  const init: RequestInit = {
    method: options.method ?? 'GET',
    credentials: 'include',
    headers,
    signal: options.signal,
  }
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json'
    init.body = JSON.stringify(options.body)
  }

  const response = await fetch(apiUrl(path), init)
  if (!response.ok) {
    const error = await toApiError(response)
    if (response.status === 401 && !options.skipUnauthorizedEvent) {
      window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
    }
    throw error
  }
  if (response.status === 204) return undefined as T
  const text = await response.text()
  if (!text) return {} as T
  return JSON.parse(text) as T
}

function downloadFilename(response: Response, mode: BackupExportMode): string {
  const disposition = response.headers.get('Content-Disposition') ?? ''
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (encoded?.[1]) {
    try {
      return decodeURIComponent(encoded[1])
    } catch {
      return encoded[1]
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain?.[1]) return plain[1]
  const date = new Date().toISOString().slice(0, 10)
  return `mytoken-backup-${mode}-${date}.json`
}

/** Builds the trends query string; exported for tests. */
export function buildTrendQueryString(query: TrendQuery): string {
  const search = new URLSearchParams()
  if (query.accountId) search.set('account_id', query.accountId)
  if (query.windowMinutes !== undefined) {
    search.set('windowMinutes', String(Math.round(query.windowMinutes)))
  } else if (query.range) {
    search.set('range', query.range)
  } else {
    search.set('range', '24h')
  }
  if (query.scope === 'all') search.set('scope', 'all')
  if (query.metricId) search.set('metric_id', query.metricId)
  if (query.compare) search.set('compare', '1')
  return search.toString()
}

/** Builds the AI insights query string; exported for tests. */
export function buildInsightsQueryString(query: InsightsQuery): string {
  const search = new URLSearchParams()
  if (query.accountId) search.set('account_id', query.accountId)
  if (query.windowMinutes !== undefined) {
    search.set('windowMinutes', String(Math.round(query.windowMinutes)))
  } else if (query.range) {
    search.set('range', query.range)
  } else {
    search.set('range', '24h')
  }
  if (query.scope === 'all') search.set('scope', 'all')
  if (query.refresh) search.set('refresh', '1')
  return search.toString()
}

function trendCsvFilename(response: Response, range: string): string {
  const disposition = response.headers.get('Content-Disposition') ?? ''
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (encoded?.[1]) {
    try {
      return decodeURIComponent(encoded[1])
    } catch {
      return encoded[1]
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain?.[1]) return plain[1]
  const date = new Date().toISOString().slice(0, 10).replaceAll('-', '')
  return `mytoken-trends-${range}-${date}.csv`
}

export const api = {
  isMock: MOCK_MODE,

  async getSession(): Promise<SessionInfo> {
    if (MOCK_MODE) return mockSession()
    try {
      const raw = await requestJson<unknown>('/api/auth/session', {
        skipUnauthorizedEvent: true,
      })
      return normalizeSession(raw)
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        return { authenticated: false }
      }
      throw error
    }
  },

  // `username` stays optional so single-admin deployments and older backends
  // keep working; only a non-empty name is sent.
  async login(password: string, username?: string): Promise<SessionInfo> {
    if (MOCK_MODE) return mockLogin(password, username)
    const name = username?.trim()
    const raw = await requestJson<unknown>('/api/auth/login', {
      method: 'POST',
      body: name ? { username: name, password } : { password },
      skipUnauthorizedEvent: true,
    })
    const session = normalizeSession(raw)
    return { ...session, authenticated: true }
  },

  async setup(password: string, username?: string): Promise<SessionInfo> {
    if (MOCK_MODE) return mockLogin(password, username)
    const name = username?.trim()
    const raw = await requestJson<unknown>('/api/auth/setup', {
      method: 'POST',
      body: name ? { username: name, password } : { password },
      skipUnauthorizedEvent: true,
    })
    const session = normalizeSession(raw)
    return { ...session, authenticated: true }
  },

  /** Clears the session cookie and revokes this session server-side; other devices stay signed in. */
  async logout(): Promise<void> {
    if (MOCK_MODE) {
      mockLogout()
      return
    }
    await requestJson<unknown>('/api/auth/logout', {
      method: 'POST',
      skipUnauthorizedEvent: true,
    })
  },

  /**
   * Switches the active workspace, re-issuing the session cookie scoped to it.
   * Non-members receive 404 (existence is not disclosed).
   */
  async switchWorkspace(workspaceId: string): Promise<SessionInfo> {
    if (MOCK_MODE) return mockSwitchWorkspace(workspaceId)
    const raw = await requestJson<unknown>('/api/auth/workspace', {
      method: 'POST',
      body: { workspaceId },
    })
    const session = normalizeSession(raw)
    return { ...session, authenticated: true }
  },

  /**
   * Rotates the admin password from a signed-in session. The backend invalidates
   * every other session and sets a fresh cookie for this one; success returns
   * the same session shape as login. A wrong current password is a 401, but it
   * must not sign the user out, so the global unauthorized event is skipped.
   */
  async changePassword(currentPassword: string, newPassword: string): Promise<SessionInfo> {
    if (MOCK_MODE) return mockChangePassword(currentPassword, newPassword)
    const raw = await requestJson<unknown>('/api/v1/auth/password', {
      method: 'POST',
      body: { currentPassword, newPassword },
      skipUnauthorizedEvent: true,
    })
    const session = normalizeSession(raw)
    return { ...session, authenticated: true }
  },

  /** Instance-admin account management: list every account (never passwords). */
  async listAdminUsers(): Promise<AdminUser[]> {
    if (MOCK_MODE) return mockAdminUsers()
    const raw = await requestJson<unknown>('/api/v1/admin/users')
    return normalizeAdminUsers(raw)
  },

  async createAdminUser(input: CreateAdminUserInput): Promise<AdminUser | null> {
    if (MOCK_MODE) return mockCreateAdminUser(input)
    const raw = await requestJson<unknown>('/api/v1/admin/users', {
      method: 'POST',
      body: input,
    })
    return normalizeAdminUser(raw)
  },

  async updateAdminUser(id: string, input: UpdateAdminUserInput): Promise<AdminUser | null> {
    if (MOCK_MODE) return mockUpdateAdminUser(id, input)
    const raw = await requestJson<unknown>(`/api/v1/admin/users/${encodeURIComponent(id)}`, {
      method: 'PATCH',
      body: input,
    })
    return normalizeAdminUser(raw)
  },

  async resetAdminUserPassword(id: string, password: string): Promise<void> {
    if (MOCK_MODE) {
      mockResetAdminUserPassword(id, password)
      return
    }
    await requestJson<unknown>(
      `/api/v1/admin/users/${encodeURIComponent(id)}/reset-password`,
      { method: 'POST', body: { password } },
    )
  },

  /** Current workspace membership: read for every role, mutations for owner/admin. */
  async listWorkspaceMembers(): Promise<WorkspaceMember[]> {
    if (MOCK_MODE) return mockWorkspaceMembers()
    const raw = await requestJson<unknown>('/api/v1/workspace/members')
    return normalizeWorkspaceMembers(raw)
  },

  async addWorkspaceMember(username: string, role: WorkspaceRole): Promise<WorkspaceMember | null> {
    if (MOCK_MODE) return mockAddWorkspaceMember(username, role)
    const raw = await requestJson<unknown>('/api/v1/workspace/members', {
      method: 'POST',
      body: { username, role },
    })
    return normalizeWorkspaceMember(raw)
  },

  async updateWorkspaceMemberRole(
    userId: string,
    role: WorkspaceRole,
  ): Promise<WorkspaceMember | null> {
    if (MOCK_MODE) return mockUpdateWorkspaceMemberRole(userId, role)
    const raw = await requestJson<unknown>(
      `/api/v1/workspace/members/${encodeURIComponent(userId)}`,
      { method: 'PATCH', body: { role } },
    )
    return normalizeWorkspaceMember(raw)
  },

  async removeWorkspaceMember(userId: string): Promise<void> {
    if (MOCK_MODE) {
      mockRemoveWorkspaceMember(userId)
      return
    }
    await requestJson<unknown>(`/api/v1/workspace/members/${encodeURIComponent(userId)}`, {
      method: 'DELETE',
    })
  },

  async getSummary(signal?: AbortSignal): Promise<SummaryResponse> {
    if (MOCK_MODE) return mockSummary()
    const raw = await requestJson<unknown>('/api/v1/summary', { signal })
    return normalizeSummary(raw)
  },

  /** Newest stable Docker Hub tag; failures are surfaced as no update. */
  async getVersionCheck(signal?: AbortSignal): Promise<VersionInfo> {
    if (MOCK_MODE) return mockVersionCheck()
    const raw = await requestJson<unknown>('/api/v1/version', { signal })
    return normalizeVersionInfo(raw)
  },

  async getAccount(id: string, signal?: AbortSignal): Promise<AccountDetail> {
    if (MOCK_MODE) return mockAccountDetail(id)
    const raw = await requestJson<unknown>(`/api/v1/accounts/${encodeURIComponent(id)}`, { signal })
    const account = normalizeAccountDetail(raw)
    if (!account) throw new ApiError(404, 'account_not_found')
    return account
  },

  /**
   * Anonymous cache-only board for the chrome-less /embed page. When
   * embed.requireToken is enabled the /embed?token= value is supplied as an
   * Authorization: Bearer header (never as a query parameter on this request).
   */
  async getEmbedSummary(
    options: EmbedOptions,
    signal?: AbortSignal,
    token?: string,
  ): Promise<SummaryResponse> {
    if (MOCK_MODE) return mockEmbedSummary(options)
    const headers: Record<string, string> = {}
    const bearer = token?.trim()
    if (bearer) headers.Authorization = `Bearer ${bearer}`
    const raw = await requestJson<unknown>(`/api/v1/embed/summary?${buildEmbedQuery(options)}`, {
      signal,
      headers,
    })
    return normalizeSummary(raw)
  },

  /** Anonymous read-only board behind /share/<token>. */
  async getShareSummary(token: string, signal?: AbortSignal): Promise<SummaryResponse> {
    if (MOCK_MODE) return mockShareSummary(token)
    const raw = await requestJson<unknown>(
      `/api/v1/share/${encodeURIComponent(token)}/summary`,
      { signal },
    )
    return normalizeSummary(raw)
  },

  async listShares(): Promise<ShareLink[]> {
    if (MOCK_MODE) return mockShares()
    const raw = await requestJson<{ shares?: ShareLink[] }>('/api/v1/shares')
    return Array.isArray(raw.shares) ? raw.shares : []
  },

  async createShare(input: CreateShareInput): Promise<CreateShareResult> {
    if (MOCK_MODE) return mockCreateShare(input)
    return requestJson<CreateShareResult>('/api/v1/shares', { method: 'POST', body: input })
  },

  async revokeShare(id: string): Promise<void> {
    if (MOCK_MODE) return mockRevokeShare(id)
    await requestJson<unknown>(`/api/v1/shares/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  async getTrends(query: TrendQuery, signal?: AbortSignal): Promise<TrendsResponse> {
    if (MOCK_MODE) return mockTrends(query)
    const raw = await requestJson<unknown>(`/api/v1/trends?${buildTrendQueryString(query)}`, {
      signal,
    })
    return normalizeTrends(raw)
  },

  /**
   * Fetches the read-only AI analysis for the current trend filter. The
   * response is cached server-side for 10 minutes unless refresh is set.
   */
  async getInsights(query: InsightsQuery, signal?: AbortSignal): Promise<InsightsResponse> {
    if (MOCK_MODE) return mockInsights(query)
    const raw = await requestJson<unknown>(`/api/v1/insights?${buildInsightsQueryString(query)}`, {
      signal,
    })
    return normalizeInsights(raw)
  },

  /**
   * Downloads the selected account's downsampled series as CSV. Mock mode
   * builds the same file locally.
   */
  async exportTrendsCsv(query: TrendQuery): Promise<{ blob: Blob; filename: string }> {
    if (MOCK_MODE) return mockTrendsCsv(query)
    const response = await fetch(apiUrl(`/api/v1/trends/export.csv?${buildTrendQueryString(query)}`), {
      credentials: 'include',
      headers: { Accept: 'text/csv' },
    })
    if (!response.ok) {
      const error = await toApiError(response)
      if (response.status === 401) window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
      throw error
    }
    const label =
      query.windowMinutes !== undefined ? `${Math.round(query.windowMinutes)}m` : (query.range ?? '24h')
    return { blob: await response.blob(), filename: trendCsvFilename(response, label) }
  },

  async refresh(accountId?: string): Promise<RefreshResponse> {
    if (MOCK_MODE) return mockRefresh()
    const raw = await requestJson<unknown>('/api/v1/refresh', {
      method: 'POST',
      body: accountId ? { accountId } : {},
    })
    return normalizeRefresh(raw)
  },

  async listCredentials(): Promise<Credential[]> {
    if (MOCK_MODE) return mockListCredentials()
    const raw = await requestJson<unknown>('/api/v1/credentials')
    return normalizeCredentials(raw)
  },

  async createCredential(input: CredentialInput): Promise<Credential> {
    if (MOCK_MODE) return mockCreateCredential(input)
    const raw = await requestJson<unknown>('/api/v1/credentials', {
      method: 'POST',
      body: input,
    })
    const credential = normalizeCredential(raw)
    if (!credential) throw new ApiError(500, 'invalid credential response')
    return credential
  },

  async updateCredential(
    id: string,
    input: Partial<CredentialInput>,
  ): Promise<Credential> {
    if (MOCK_MODE) return mockUpdateCredential(id, input)
    const raw = await requestJson<unknown>(`/api/v1/credentials/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: input,
    })
    const credential = normalizeCredential(raw)
    if (!credential) throw new ApiError(500, 'invalid credential response')
    return credential
  },

  async deleteCredential(id: string): Promise<void> {
    if (MOCK_MODE) {
      mockDeleteCredential(id)
      return
    }
    await requestJson<unknown>(`/api/v1/credentials/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
  },

  async testCredential(id: string): Promise<CredentialTestResult> {
    if (MOCK_MODE) return mockTestCredential(id)
    const raw = await requestJson<unknown>(
      `/api/v1/credentials/${encodeURIComponent(id)}/test`,
      { method: 'POST' },
    )
    return normalizeCredentialTestResult(raw)
  },

  async reorderCredentials(ids: string[]): Promise<Credential[]> {
    if (MOCK_MODE) return mockReorderCredentials(ids)
    const raw = await requestJson<unknown>('/api/v1/credentials/reorder', {
      method: 'PUT',
      body: { ids },
    })
    return normalizeCredentials(raw)
  },

  async getEmbedPolicy(): Promise<EmbedPolicy> {
    if (MOCK_MODE) return mockGetEmbedPolicy()
    const raw = await requestJson<unknown>('/api/v1/embed/policy')
    return normalizeEmbedPolicy(raw)
  },

  async updateEmbedPolicy(patch: Partial<EmbedPolicy>): Promise<EmbedPolicy> {
    if (MOCK_MODE) return mockUpdateEmbedPolicy(patch)
    const raw = await requestJson<unknown>('/api/v1/embed/policy', {
      method: 'PUT',
      body: patch,
    })
    return normalizeEmbedPolicy(raw)
  },

  async exportDiagnostics(): Promise<{ blob: Blob; filename: string }> {
    if (MOCK_MODE) return mockExportDiagnostics()
    const response = await fetch(apiUrl('/api/v1/diagnostics/export'), {
      credentials: 'include',
      headers: { Accept: 'application/json' },
    })
    if (!response.ok) {
      const error = await toApiError(response)
      if (response.status === 401) window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
      throw error
    }
    const disposition = response.headers.get('Content-Disposition') ?? ''
    const plain = /filename="?([^";]+)"?/i.exec(disposition)
    const date = new Date().toISOString().slice(0, 10).replaceAll('-', '')
    return {
      blob: await response.blob(),
      filename: plain?.[1] || `mytoken-diagnostics-${date}.json`,
    }
  },

  async backupDryRun(backup: unknown): Promise<BackupPreview> {
    if (MOCK_MODE) return mockBackupDryRun(backup)
    const raw = await requestJson<unknown>('/api/v1/backup/import?dryRun=true', {
      method: 'POST',
      body: backup,
    })
    return normalizeBackupPreview(raw)
  },

  async backupImport(backup: unknown, mode: BackupMode): Promise<BackupImportResult> {
    if (MOCK_MODE) return mockBackupImport(backup, mode)
    const raw = await requestJson<unknown>(
      `/api/v1/backup/import?mode=${mode === 'overwrite' ? 'overwrite' : 'merge'}`,
      { method: 'POST', body: backup },
    )
    return normalizeBackupImportResult(raw)
  },

  async backupExport(mode: BackupExportMode): Promise<{ blob: Blob; filename: string }> {
    if (MOCK_MODE) {
      const date = new Date().toISOString().slice(0, 10)
      return { blob: mockBackupBlob(mode), filename: `mytoken-backup-${mode}-${date}.json` }
    }
    const response = await fetch(apiUrl(`/api/v1/backup/export?mode=${mode}`), {
      credentials: 'include',
      headers: { Accept: 'application/json' },
    })
    if (!response.ok) {
      const error = await toApiError(response)
      if (response.status === 401) window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
      throw error
    }
    return { blob: await response.blob(), filename: downloadFilename(response, mode) }
  },

  /**
   * Phase 1 of the LAN transfer: connects to the Mac, returns the six-digit
   * confirmation code and the pending import summary without writing.
   */
  async transferPullPreview(uri: string): Promise<TransferPullPreview> {
    if (MOCK_MODE) return mockTransferPullPreview(uri)
    const raw = await requestJson<unknown>('/api/v1/transfer/pull', {
      method: 'POST',
      body: { uri },
    })
    return normalizeTransferPullPreview(raw)
  },

  /** Phase 2: confirms the code and imports the held package. */
  async transferPullConfirm(uri: string, confirmCode: string): Promise<TransferPullResult> {
    if (MOCK_MODE) return mockTransferPullConfirm(uri, confirmCode)
    const raw = await requestJson<unknown>('/api/v1/transfer/pull', {
      method: 'POST',
      body: { uri, confirmCode },
    })
    return normalizeTransferPullResult(raw)
  },

  async listTokens(): Promise<ApiToken[]> {
    if (MOCK_MODE) return mockTokens()
    const raw = await requestJson<{ tokens?: ApiToken[] }>('/api/v1/tokens')
    return Array.isArray(raw.tokens) ? raw.tokens : []
  },

  async createToken(input: CreateTokenInput): Promise<CreateTokenResult> {
    if (MOCK_MODE) return mockCreateToken(input)
    return requestJson<CreateTokenResult>('/api/v1/tokens', {
      method: 'POST',
      body: input,
    })
  },

  async revokeToken(id: string): Promise<void> {
    if (MOCK_MODE) return mockRevokeToken(id)
    await requestJson<unknown>(`/api/v1/tokens/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
  },

  async deleteRevokedToken(id: string): Promise<void> {
    if (MOCK_MODE) return mockDeleteRevokedToken(id)
    await requestJson<unknown>(`/api/v1/tokens/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
  },

  async clearRevokedTokens(): Promise<{ deleted: number }> {
    if (MOCK_MODE) return mockClearRevokedTokens()
    const raw = await requestJson<{ deleted?: number }>('/api/v1/tokens/revoked', {
      method: 'DELETE',
    })
    return { deleted: typeof raw.deleted === 'number' ? raw.deleted : 0 }
  },

  /**
   * Persists the UI preferences through PUT /api/v1/settings (admin session).
   * Older Phase 1 builds return 404/405/501; the settings page then keeps the
   * local preference and reports it instead of failing the edit.
   */
  async saveSettings(settings: Partial<AppSettings>): Promise<void> {
    if (MOCK_MODE) {
      mockSaveSettings(settings)
      return
    }
    await requestJson<unknown>('/api/v1/settings', { method: 'PUT', body: settings })
  },

  /**
   * Web-configured AI analysis settings. GET returns the saved values (or the
   * env fallback shape); PUT saves and applies immediately; test performs one
   * minimal model call without persisting anything. The API key is only ever
   * represented by a mask.
   */
  async getLLMSettings(): Promise<LLMSettings> {
    if (MOCK_MODE) return mockGetLLMSettings()
    const raw = await requestJson<unknown>('/api/v1/settings/llm')
    return normalizeLLMSettings(raw)
  },

  async saveLLMSettings(input: LLMSettingsInput): Promise<LLMSettings> {
    if (MOCK_MODE) return mockSaveLLMSettings(input)
    const raw = await requestJson<unknown>('/api/v1/settings/llm', {
      method: 'PUT',
      body: input,
    })
    return normalizeLLMSettings(raw)
  },

  async testLLMSettings(input: LLMSettingsInput): Promise<LLMTestResult> {
    if (MOCK_MODE) return mockTestLLMSettings(input)
    const raw = await requestJson<unknown>('/api/v1/settings/llm/test', {
      method: 'POST',
      body: input,
    })
    return normalizeLLMTestResult(raw)
  },

  /**
   * Lists the models visible to the submitted provider/key without saving.
   * An unsaved key travels only in this request body.
   */
  async listLLMModels(input: LLMModelsInput): Promise<LLMModelsResult> {
    if (MOCK_MODE) return mockListLLMModels(input)
    const raw = await requestJson<unknown>('/api/v1/settings/llm/models', {
      method: 'POST',
      body: input,
    })
    return normalizeLLMModelsResult(raw)
  },

  async listAlertChannels(): Promise<AlertChannel[]> {
    if (MOCK_MODE) return mockAlertChannels()
    const raw = await requestJson<{ channels?: AlertChannel[] }>('/api/v1/alerts/channels')
    return Array.isArray(raw.channels) ? raw.channels : []
  },

  async createAlertChannel(input: AlertChannelInput): Promise<AlertChannel> {
    if (MOCK_MODE) return mockCreateAlertChannel(input)
    return requestJson<AlertChannel>('/api/v1/alerts/channels', { method: 'POST', body: input })
  },

  async updateAlertChannel(id: string, input: AlertChannelInput): Promise<AlertChannel> {
    if (MOCK_MODE) return mockUpdateAlertChannel(id, input)
    return requestJson<AlertChannel>(`/api/v1/alerts/channels/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: input,
    })
  },

  async deleteAlertChannel(id: string): Promise<void> {
    if (MOCK_MODE) return mockDeleteAlertChannel(id)
    await requestJson<unknown>(`/api/v1/alerts/channels/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
  },

  async testAlertChannel(id: string): Promise<{ sent: boolean }> {
    if (MOCK_MODE) return mockTestAlertChannel(id)
    return requestJson<{ sent: boolean }>(
      `/api/v1/alerts/channels/${encodeURIComponent(id)}/test`,
      { method: 'POST' },
    )
  },

  async listAlertRules(): Promise<AlertRule[]> {
    if (MOCK_MODE) return mockAlertRules()
    const raw = await requestJson<{ rules?: AlertRule[] }>('/api/v1/alerts/rules')
    return Array.isArray(raw.rules) ? raw.rules : []
  },

  async createAlertRule(input: AlertRuleInput): Promise<AlertRule> {
    if (MOCK_MODE) return mockCreateAlertRule(input)
    return requestJson<AlertRule>('/api/v1/alerts/rules', { method: 'POST', body: input })
  },

  async updateAlertRule(id: string, input: AlertRuleInput): Promise<AlertRule> {
    if (MOCK_MODE) return mockUpdateAlertRule(id, input)
    return requestJson<AlertRule>(`/api/v1/alerts/rules/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: input,
    })
  },

  async deleteAlertRule(id: string): Promise<void> {
    if (MOCK_MODE) return mockDeleteAlertRule(id)
    await requestJson<unknown>(`/api/v1/alerts/rules/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    })
  },

  async listAlertHistory(limit = 200): Promise<AlertHistoryEntry[]> {
    if (MOCK_MODE) return mockAlertHistory()
    const raw = await requestJson<{ history?: AlertHistoryEntry[]; alerts?: AlertHistoryEntry[] }>(
      `/api/v1/alerts/history?limit=${limit}`,
    )
    const list = raw.history ?? raw.alerts
    return Array.isArray(list) ? list : []
  },


  /**
   * Optional AI interpretation of the deterministic selection-guide results.
   * The backend returns `{ enabled: false, reason: "not_configured" }` when no
   * LLM is configured; upstream failures reuse the insights 502 `llm_*` shape.
   */
  async getSelectionAdvice(
    request: SelectionAdviceRequest,
    options: { signal?: AbortSignal; refresh?: boolean } = {},
  ): Promise<SelectionAdviceResponse> {
    if (MOCK_MODE) return mockSelectionAdvice(request)
    const path = options.refresh ? '/api/v1/selection/advice?refresh=1' : '/api/v1/selection/advice'
    const raw = await requestJson<unknown>(path, {
      method: 'POST',
      body: request,
      signal: options.signal,
    })
    return normalizeSelectionAdvice(raw)
  },

  eventStreamUrl(): string {
    return apiUrl('/api/v1/events')
  },
}

export { normalizeSettings }
