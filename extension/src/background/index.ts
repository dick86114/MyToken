import type { AccountSnapshot, Credential, ExtensionSettings, StoredConfig } from '../domain/types'
import { isTrustedSender } from '../domain/messages'
import type {
  BackgroundRequest,
  BackgroundResponse,
  ConnectDockerResult,
  ExportBackupResult,
  ImportBackupResult,
  SystemThemeQueryResult,
} from '../domain/messages'
import {
  applyImport,
  backupToJSON,
  buildBackup,
  parseBackup,
  previewImport,
} from '../domain/backup'
import { missingProviderOriginPermission, providerOriginPattern } from '../domain/permissions'
import { redactError } from '../domain/redact'
import { ServerSyncError } from '../domain/serverSync'
import { fetchCredentialSnapshot } from '../providers/registry'
import {
  dockerConnectionSettings,
  fetchDockerSummary,
  normalizeDockerSummary,
  sanitizeDockerSettingsPatch,
  testDockerConnection,
  triggerDockerRefresh,
} from '../docker/client'
import { secretVault } from '../storage/secretVault'
import {
  createServerSyncService,
  serverSyncErrorResponse,
} from './serverSync'
import {
  DOCKER_SECRET_ID,
  deleteCredential,
  loadAlertState,
  loadConfig,
  loadDockerCache,
  loadDockerState,
  loadIconState,
  loadLastRefreshAt,
  loadRuntimeState,
  loadSnapshots,
  loadSystemTheme,
  mutateConfig,
  saveAlertState,
  saveCredential,
  saveDockerCache,
  saveDockerState,
  saveIconState,
  saveLastRefreshAt,
  saveSnapshots,
  saveSystemTheme,
  setCredentialEnabled,
  setDisplayOrder,
  updateSettings,
} from '../storage/localStore'
import {
  evaluateAutoSwitch,
  resolveDisplayStyle,
  sampleFromMetric,
} from '../icon/autoSwitch'
import {
  formatIconNumber,
  renderIconImageData,
  toneForPercent,
  type GaugeTone,
} from '../icon/renderer'
import { buildTooltip } from '../icon/tooltip'
import {
  iconThemeIsDark,
  normalizeIconColorScheme,
  shouldRedrawForSystemTheme,
} from '../icon/theme'
import {
  mostUrgentCredential,
  balanceMetric,
  formatCompactNumber,
  gaugeMetric,
  isUnknownCurrency,
} from '../domain/health'
import { runStandaloneRefresh, resetCredentialHealth } from './scheduler'
import {
  collectNotifications,
  dispatchNotifications,
  pruneAlertState,
} from './notifications'

const ALARM_NAME = 'mytoken-sync'

// ---------------------------------------------------------------------------
// Toolbar color scheme
// ---------------------------------------------------------------------------

/**
 * The MV3 service worker has no `matchMedia`. An offscreen document watches
 * `prefers-color-scheme` (reason MATCH_MEDIA), caches the answer in
 * `chrome.storage.local`, and messages us on every change so the toolbar icon
 * repaints without reopening the browser.
 */
let systemThemeDark = false
let themeObserverPromise: Promise<void> | null = null

const OFFSCREEN_THEME_JUSTIFICATION =
  'Chrome exposes no toolbar theme API; an offscreen document reads prefers-color-scheme so the toolbar icon can invert with the system theme.'

async function handleSystemTheme(message: { dark: boolean }): Promise<void> {
  const previous = systemThemeDark
  systemThemeDark = message.dark
  await saveSystemTheme({ dark: message.dark, updatedAt: Date.now() })
  const config = await loadConfig()
  if (
    shouldRedrawForSystemTheme(
      normalizeIconColorScheme(config.settings.iconColorScheme),
      previous,
      message.dark,
    )
  ) {
    await updateToolbarIcon()
  }
}

async function ensureThemeObserver(): Promise<void> {
  if (typeof chrome === 'undefined' || !chrome.offscreen) return
  if (themeObserverPromise) return themeObserverPromise
  themeObserverPromise = (async () => {
    try {
      if (!(await chrome.offscreen.hasDocument())) {
        await chrome.offscreen.createDocument({
          url: 'offscreen.html',
          reasons: [chrome.offscreen.Reason.MATCH_MEDIA],
          justification: OFFSCREEN_THEME_JUSTIFICATION,
        })
      }
    } catch {
      // Concurrent creation or an older Chrome: the cached value still works.
    }
    const cached = await loadSystemTheme()
    if (cached) systemThemeDark = cached.dark
    try {
      const reply = (await chrome.runtime.sendMessage({
        type: 'querySystemTheme',
      })) as SystemThemeQueryResult | undefined
      if (reply && typeof reply.dark === 'boolean' && reply.dark !== systemThemeDark) {
        await handleSystemTheme({ dark: reply.dark })
      }
    } catch {
      // The observer did not answer; keep the cached scheme.
    }
  })().finally(() => {
    themeObserverPromise = null
  })
  return themeObserverPromise
}

// ---------------------------------------------------------------------------
// Icon + tooltip
// ---------------------------------------------------------------------------

export function balanceIconText(snapshot: AccountSnapshot, hideUnits: boolean): string {
  const balance = balanceMetric(snapshot.metrics)
  if (!balance || balance.balanceValue === null) return hideUnits ? '—' : '—%'
  // Unknown units such as Grsai credits are unitless compact numbers; the
  // toolbar icon is only 16/32px, so raw values would shrink to illegible text.
  if (isUnknownCurrency(balance.currency)) return formatCompactNumber(balance.balanceValue)
  const rounded = Math.round(balance.balanceValue)
  if (hideUnits) return `${rounded}`
  const symbol =
    balance.currency === 'CNY' || balance.currency === '¥'
      ? '¥'
      : balance.currency === 'USD' || balance.currency === '$'
        ? '$'
        : ''
  return `${symbol}${rounded}`
}

async function setActionImage(
  imageData: Record<number, ImageData>,
  title: string,
): Promise<void> {
  if (typeof chrome === 'undefined' || !chrome.action) return
  try {
    await chrome.action.setIcon({ imageData })
    await chrome.action.setTitle({ title })
  } catch {
    // A missing canvas implementation or icon call must never break refresh.
  }
}

async function updateToolbarIcon(): Promise<void> {
  const state = await loadRuntimeState()
  const { settings, credentials, snapshots } = state
  const primary =
    (settings.pinnedCredentialId
      ? credentials.find(
          (credential) => credential.id === settings.pinnedCredentialId && credential.isEnabled,
        )
      : null) ??
    mostUrgentCredential(credentials, snapshots, {
      warning: settings.warningThreshold,
      critical: settings.criticalThreshold,
    })
  const snapshot = primary ? snapshots[primary.id] : undefined
  const metric = snapshot ? gaugeMetric(snapshot.metrics) : null
  const percent = metric?.usedPercent ?? 0
  const hint = snapshot ? gaugeMetric(snapshot.metrics) : null

  const iconState = await loadIconState()
  const nextIconState = evaluateAutoSwitch(
    iconState,
    snapshot ? sampleFromMetric(hint) : null,
    settings.autoSwitchThreshold,
  )
  await saveIconState(nextIconState)

  let style = resolveDisplayStyle(settings.menuBarStyle, nextIconState, settings.autoSwitchThreshold)
  let numberText = formatIconNumber(percent, settings.hideUnits)
  let tone: GaugeTone = toneForPercent(
    percent,
    settings.warningThreshold,
    settings.criticalThreshold,
  )

  if (!metric && snapshot) {
    const balance = balanceMetric(snapshot.metrics)
    if (balance) {
      style = 'number'
      numberText = balanceIconText(snapshot, settings.hideUnits)
      tone = snapshot.healthStatus === 'critical' ? 'critical' : snapshot.healthStatus === 'warning' ? 'warning' : 'normal'
    }
  }

  const iconDark = iconThemeIsDark(
    normalizeIconColorScheme(settings.iconColorScheme),
    systemThemeDark,
  )
  const render = (size: 16 | 32): ImageData =>
    renderIconImageData({
      size,
      style,
      percent,
      tone,
      dark: iconDark,
      numberText,
    })

  let imageData: Record<number, ImageData>
  try {
    imageData = { 16: render(16), 32: render(32) }
  } catch {
    return
  }

  const refreshAt = state.mode === 'docker' ? state.docker.refreshedAt : state.lastRefreshAt
  const title = buildTooltip({
    credentials,
    snapshots,
    refreshAt,
    mode: state.mode === 'docker' ? 'docker' : 'standalone',
  })
  await setActionImage(imageData, title)
}

// ---------------------------------------------------------------------------
// Refresh
// ---------------------------------------------------------------------------

let refreshInFlight: Promise<unknown> | null = null

async function runNotifications(config: StoredConfig, snapshots: Record<string, AccountSnapshot>): Promise<void> {
  const thresholds = {
    warning: config.settings.warningThreshold,
    critical: config.settings.criticalThreshold,
  }
  const state = pruneAlertState(await loadAlertState())
  const candidates = collectNotifications(
    config.credentials,
    snapshots,
    config.settings,
    state,
    thresholds,
  )
  const sent = await dispatchNotifications(candidates)
  await saveAlertState({ ...state, ...sent })
}

async function refreshStandalone(force = false): Promise<{ refreshedAt: number; count: number }> {
  const config = await loadConfig()
  const secrets: Record<string, string | null> = {}
  const knownSecrets: string[] = []
  for (const credential of config.credentials) {
    const envelope = config.secrets[credential.id]
    if (!envelope) {
      secrets[credential.id] = null
      continue
    }
    try {
      const plaintext = await secretVault.decrypt(envelope)
      secrets[credential.id] = plaintext
      knownSecrets.push(plaintext)
    } catch {
      secrets[credential.id] = null
    }
  }

  const previous = await loadSnapshots()
  const result = await runStandaloneRefresh({
    plans: config.credentials.map((credential) => ({
      credential,
      secret: secrets[credential.id] ?? null,
    })),
    previous,
    fetcher: async (credential, secret) => {
      const missingPermission = await missingProviderOriginPermission(
        credential.providerId,
        credential.metadata,
      )
      if (missingPermission) throw new Error(missingPermission)
      return fetchCredentialSnapshot(credential, secret)
    },
    knownSecrets,
    force,
  })

  await saveSnapshots(result.snapshots)
  const refreshedAt = Math.floor(Date.now() / 1000)
  await saveLastRefreshAt(refreshedAt)
  await runNotifications(config, result.snapshots)
  await updateToolbarIcon()
  return { refreshedAt, count: config.credentials.filter((credential) => credential.isEnabled).length }
}

async function dockerToken(): Promise<string> {
  const config = await loadConfig()
  const envelope = config.secrets[DOCKER_SECRET_ID]
  if (!envelope) return ''
  try {
    return await secretVault.decrypt(envelope)
  } catch {
    return ''
  }
}

async function syncDocker(triggerRefresh: boolean): Promise<{ refreshedAt: number; count: number }> {
  const config = await loadConfig()
  const baseUrl = config.settings.dockerBaseUrl
  const token = await dockerToken()
  if (!baseUrl || !token) throw new Error('尚未配置 Docker 服务')
  const credentials = {
    baseUrl,
    token,
    allowInsecureLocalHttp: config.settings.allowInsecureLocalHttp === true,
  }
  let refreshResult: { cooldownRemainingSeconds: number } | null = null

  if (triggerRefresh) {
    try {
      const result = await triggerDockerRefresh(credentials)
      refreshResult = result
      await saveDockerState({
        ...(await loadDockerState()),
        cooldownRemainingSeconds: result.cooldownRemainingSeconds,
        lastError: result.accepted ? '' : result.reason,
      })
      if (result.accepted) {
        await new Promise((resolve) => setTimeout(resolve, 800))
      }
    } catch (error) {
      const message = redactError(error)
      await saveDockerState({
        ...(await loadDockerState()),
        lastError: message,
      })
    }
  }

  const summary = await fetchDockerSummary(credentials)
  const normalized = normalizeDockerSummary(summary)
  const previous = await loadDockerCache()
  const displayOrder = [
    ...previous.displayOrder.filter((id) => normalized.snapshots[id]),
    ...normalized.credentials
      .map((credential) => credential.id)
      .filter((id) => !previous.displayOrder.includes(id)),
  ]
  await saveDockerCache({
    credentials: normalized.credentials,
    displayOrder,
    snapshots: normalized.snapshots,
    refreshedAt: normalized.refreshedAt,
  })
  await saveDockerState({
    refreshedAt: normalized.refreshedAt,
    cooldownRemainingSeconds: refreshResult?.cooldownRemainingSeconds ?? 0,
    lastError: '',
    connected: true,
  })
  await updateToolbarIcon()
  return {
    refreshedAt: normalized.refreshedAt,
    count: normalized.credentials.filter((credential) => credential.isEnabled).length,
  }
}

async function refreshAll(force = false): Promise<{ refreshedAt: number; count: number }> {
  if (refreshInFlight) {
    await refreshInFlight
    return { refreshedAt: await loadLastRefreshAt(), count: 0 }
  }
  const run = (async () => {
    const config = await loadConfig()
    if (config.settings.mode === 'docker') return syncDocker(false)
    return refreshStandalone(force)
  })()
  refreshInFlight = run
  try {
    return await run
  } finally {
    refreshInFlight = null
  }
}

// ---------------------------------------------------------------------------
// Alarms
// ---------------------------------------------------------------------------

async function armAlarm(settings: ExtensionSettings): Promise<void> {
  if (typeof chrome === 'undefined' || !chrome.alarms) return
  await chrome.alarms.clear(ALARM_NAME)
  if (settings.mode === 'unconfigured') return
  const period = Math.max(1, Math.round(settings.refreshMinutes))
  chrome.alarms.create(ALARM_NAME, { periodInMinutes: period })
}

function installListeners(): void {
  if (typeof chrome === 'undefined') return

  chrome.runtime.onInstalled.addListener(() => {
    void ensureThemeObserver()
    void loadConfig().then((config) => armAlarm(config.settings)).then(updateToolbarIcon)
  })
  chrome.runtime.onStartup.addListener(() => {
    void ensureThemeObserver()
    void loadConfig().then((config) => armAlarm(config.settings)).then(updateToolbarIcon)
  })
  chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === ALARM_NAME) void refreshAll().catch(() => undefined)
  })
  chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== 'local') return
    if (changes['mytoken.config'] || changes['mytoken.dockerCache']) {
      void updateToolbarIcon()
    }
  })
  chrome.runtime.onMessage.addListener(
    (
      message: BackgroundRequest,
      sender: chrome.runtime.MessageSender,
      sendResponse: (response: BackgroundResponse) => void,
    ) => {
      // Defense-in-depth: ignore messages from outside this extension.
      if (!isTrustedSender(sender, chrome.runtime.id)) return false
      if (message.type === 'systemThemeChanged') {
        // The offscreen observer reports a live OS scheme change.
        void handleSystemTheme({ dark: message.dark }).catch(() => undefined)
        return false
      }
      // The offscreen document owns this query; staying silent lets its reply
      // be the one the sender receives.
      if (message.type === 'querySystemTheme') return false
      handleMessage(message)
        .then(sendResponse)
        .catch((error) => {
          if (error instanceof ServerSyncError) {
            sendResponse(serverSyncErrorResponse(error))
            return
          }
          sendResponse({ ok: false, error: redactError(error) })
        })
      // Keep the message channel open for the async handler.
      return true
    },
  )
  void loadConfig()
    .then((config) => armAlarm(config.settings))
    .then(updateToolbarIcon)
}

// ---------------------------------------------------------------------------
// Message handlers
// ---------------------------------------------------------------------------

function success<T>(data: T): BackgroundResponse<T> {
  return { ok: true, data }
}

const serverSyncService = createServerSyncService({
  afterApply: async (config) => {
    await armAlarm(config.settings)
    await updateToolbarIcon()
  },
})

async function hasOriginPermission(pattern: string): Promise<boolean> {
  if (typeof chrome === 'undefined' || !chrome.permissions) return true
  return chrome.permissions.contains({ origins: [pattern] })
}

async function handleImport(message: Extract<BackgroundRequest, { type: 'importBackup' }>): Promise<BackgroundResponse<ImportBackupResult>> {
  const parsed = parseBackup(message.json)
  const config = await loadConfig()
  const preview = previewImport(parsed, config.credentials, message.mode, message.dryRun)
  if (message.dryRun) {
    return success({ preview, pendingOrigins: [], applied: false })
  }

  const result = applyImport(parsed, config.credentials, message.mode)
  const encryptedSecrets = { ...config.secrets }
  if (message.mode === 'overwrite') {
    // Only credential secrets are replaced; reserved keys such as the Docker
    // companion token are not part of a backup and must survive an overwrite.
    const previousCredentialIds = new Set(config.credentials.map((credential) => credential.id))
    const retainedCredentialIds = new Set(result.credentials.map((credential) => credential.id))
    for (const id of Object.keys(encryptedSecrets)) {
      if (id === DOCKER_SECRET_ID) continue
      if (previousCredentialIds.has(id) && !retainedCredentialIds.has(id)) delete encryptedSecrets[id]
    }
  }
  for (const [id, plaintext] of Object.entries(result.secretsToEncrypt)) {
    encryptedSecrets[id] = await secretVault.encrypt(plaintext)
  }

  const nextConfig = await mutateConfig((current) => ({
    ...current,
    credentials: result.credentials,
    displayOrder: result.displayOrder,
    secrets: encryptedSecrets,
    settings: {
      ...current.settings,
      ...result.settings,
      mode: current.settings.mode === 'unconfigured' ? 'standalone' : current.settings.mode,
    },
    backupSettings: result.backupSettings as Record<string, unknown>,
  }))
  await armAlarm(nextConfig.settings)

  const pendingOrigins: string[] = []
  for (const credential of result.credentials) {
    const pattern = providerOriginPattern(credential.providerId, credential.metadata)
    if (!pattern) continue
    if (!(await hasOriginPermission(pattern)) && !pendingOrigins.includes(pattern)) {
      pendingOrigins.push(pattern)
    }
  }
  await updateToolbarIcon()
  return success({ preview: { ...preview, dryRun: false }, pendingOrigins, applied: true })
}

export async function handleMessage(message: BackgroundRequest): Promise<BackgroundResponse> {
  switch (message.type) {
    case 'getState':
      return success(await loadRuntimeState())

    case 'refresh': {
      // The popup refresh button is a manual user action: bypass the 429
      // cooldown while still honoring disabled/auto_paused credentials.
      const result = await refreshAll(true)
      return success(result)
    }

    case 'saveSettings': {
      const currentSettings = (await loadConfig()).settings
      const patch: Partial<ExtensionSettings> = {
        ...message.patch,
        ...sanitizeDockerSettingsPatch(currentSettings, message.patch),
      }
      const config = await updateSettings(patch)
      if (patch.mode === 'docker') {
        await syncDocker(false).catch(() => undefined)
      }
      await armAlarm(config.settings)
      await updateToolbarIcon()
      return success(await loadRuntimeState())
    }

    case 'saveCredential': {
      const config = await saveCredential(
        { credential: message.credential, secret: message.secret },
        secretVault,
      )
      const snapshots = await loadSnapshots()
      const resetSnapshot = resetCredentialHealth(snapshots[message.credential.id])
      if (resetSnapshot) {
        snapshots[message.credential.id] = resetSnapshot
        await saveSnapshots(snapshots)
      }
      const modePatch: Partial<ExtensionSettings> =
        config.settings.mode === 'unconfigured' ? { mode: 'standalone' } : {}
      const next = await mutateConfig((current) => ({
        ...current,
        credentials: config.credentials,
        displayOrder: config.displayOrder,
        secrets: config.secrets,
        settings: { ...current.settings, ...modePatch },
      }))
      await armAlarm(next.settings)
      await updateToolbarIcon()
      return success(await loadRuntimeState())
    }

    case 'deleteCredential': {
      await deleteCredential(message.id)
      const snapshots = await loadSnapshots()
      delete snapshots[message.id]
      await saveSnapshots(snapshots)
      await updateToolbarIcon()
      return success(await loadRuntimeState())
    }

    case 'setCredentialEnabled': {
      await setCredentialEnabled(message.id, message.enabled)
      await updateToolbarIcon()
      return success(await loadRuntimeState())
    }

    case 'setDisplayOrder': {
      await setDisplayOrder(message.order)
      return success(await loadRuntimeState())
    }

    case 'testCredential': {
      try {
        const missingPermission = await missingProviderOriginPermission(
          message.credential.providerId,
          message.credential.metadata,
        )
        if (missingPermission) {
          return success({ ok: false, planName: '', healthStatus: '', metricCount: 0, error: missingPermission })
        }
        const snapshot = await fetchCredentialSnapshot({ ...message.credential, keySuffix: '' }, message.secret)
        return success({
          ok: true,
          planName: snapshot.planName,
          healthStatus: snapshot.healthStatus,
          metricCount: snapshot.metrics.length,
          error: '',
        })
      } catch (error) {
        return success({
          ok: false,
          planName: '',
          healthStatus: '',
          metricCount: 0,
          error: redactError(error, [message.secret]),
        })
      }
    }

    case 'testSavedCredential': {
      const config = await loadConfig()
      const credential = config.credentials.find((item) => item.id === message.id)
      if (!credential) return { ok: false, error: '凭证不存在' }
      const envelope = config.secrets[credential.id]
      if (!envelope) return { ok: false, error: '凭证尚未保存密钥' }
      const missingPermission = await missingProviderOriginPermission(
        credential.providerId,
        credential.metadata,
      )
      if (missingPermission) {
        return success({ ok: false, planName: '', healthStatus: '', metricCount: 0, error: missingPermission })
      }
      let secret = ''
      try {
        secret = await secretVault.decrypt(envelope)
        const snapshot = await fetchCredentialSnapshot(credential, secret)
        return success({
          ok: true,
          planName: snapshot.planName,
          healthStatus: snapshot.healthStatus,
          metricCount: snapshot.metrics.length,
          error: '',
        })
      } catch (error) {
        return success({
          ok: false,
          planName: '',
          healthStatus: '',
          metricCount: 0,
          error: redactError(error, secret ? [secret] : []),
        })
      }
    }

    case 'testDocker': {
      const test = await testDockerConnection({
        baseUrl: message.baseUrl,
        token: message.token,
        allowInsecureLocalHttp: message.allowInsecureLocalHttp === true,
      })
      return success(test)
    }

    case 'connectDocker': {
      const allowInsecureLocalHttp = message.allowInsecureLocalHttp === true
      const credentials = {
        baseUrl: message.baseUrl.trim(),
        token: message.token,
        allowInsecureLocalHttp,
      }
      const test = await testDockerConnection(credentials)
      if (!test.ok) {
        return success<ConnectDockerResult>({
          test,
          cache: await loadDockerCache(),
        })
      }
      const envelope = await secretVault.encrypt(message.token)
      const connectionSettings = dockerConnectionSettings(message.baseUrl, allowInsecureLocalHttp)
      const config = await mutateConfig((current) => ({
        ...current,
        settings: {
          ...current.settings,
          mode: 'docker',
          ...connectionSettings,
        },
        secrets: { ...current.secrets, [DOCKER_SECRET_ID]: envelope },
      }))
      await armAlarm(config.settings)
      const summary = await fetchDockerSummary(credentials)
      const normalized = normalizeDockerSummary(summary)
      const cache = {
        credentials: normalized.credentials,
        displayOrder: normalized.credentials.map((credential) => credential.id),
        snapshots: normalized.snapshots,
        refreshedAt: normalized.refreshedAt,
      }
      await saveDockerCache(cache)
      await saveDockerState({
        refreshedAt: normalized.refreshedAt,
        cooldownRemainingSeconds: 0,
        lastError: '',
        connected: true,
      })
      await updateToolbarIcon()
      return success<ConnectDockerResult>({ test, cache })
    }

    case 'refreshDocker': {
      const result = await syncDocker(true)
      return success(result)
    }

    case 'disconnectDocker': {
      const config = await updateSettings({ mode: 'standalone' })
      await armAlarm(config.settings)
      await updateToolbarIcon()
      return success(await loadRuntimeState())
    }

    case 'importBackup':
      return handleImport(message)

    case 'serverSyncPreview': {
      const result = await serverSyncService.preview({
        baseUrl: message.baseUrl,
        password: message.password,
        username: message.username,
      })
      return success(result)
    }

    case 'serverSyncApply': {
      const result = await serverSyncService.apply({
        baseUrl: message.baseUrl,
        password: message.password,
        username: message.username,
        mode: message.mode,
      })
      return success(result)
    }

    case 'serverSyncPushPreview': {
      const result = await serverSyncService.pushPreview({
        baseUrl: message.baseUrl,
        password: message.password,
        username: message.username,
      })
      return success(result)
    }

    case 'serverSyncPushApply': {
      const result = await serverSyncService.pushApply({
        baseUrl: message.baseUrl,
        password: message.password,
        username: message.username,
        mode: message.mode,
      })
      return success(result)
    }

    case 'exportBackup': {
      const config = await loadConfig()
      const secrets: Record<string, string> = {}
      const exportableCredentials: Credential[] = []
      const warnings: string[] = []
      let skippedCredentials = 0
      if (message.masked) {
        exportableCredentials.push(...config.credentials)
      } else {
        for (const credential of config.credentials) {
          const envelope = config.secrets[credential.id]
          if (!envelope) {
            skippedCredentials += 1
            warnings.push(`凭证「${credential.name}」尚未保存密钥，已从完整备份中跳过`)
            continue
          }
          try {
            const plaintext = await secretVault.decrypt(envelope)
            if (!plaintext.trim()) {
              skippedCredentials += 1
              warnings.push(`凭证「${credential.name}」的密钥为空，已从完整备份中跳过`)
              continue
            }
            secrets[credential.id] = plaintext
            exportableCredentials.push(credential)
          } catch {
            // Never write an empty secret into a full backup: skip the row,
            // count it and surface an explicit warning instead.
            skippedCredentials += 1
            warnings.push(`凭证「${credential.name}」的密钥无法解密，已从完整备份中跳过`)
          }
        }
      }
      const document = buildBackup(
        {
          settings: config.settings,
          credentials: exportableCredentials,
          displayOrder: config.displayOrder,
          secrets,
          backupSettings: config.backupSettings,
        },
        message.masked ? 'masked' : 'full',
      )
      const stamp = new Date().toISOString().slice(0, 10)
      return success<ExportBackupResult>({
        filename: `mytoken-backup-${stamp}${message.masked ? '-masked' : ''}.json`,
        json: backupToJSON(document),
        skippedCredentials,
        warnings,
      })
    }

    case 'openOptions': {
      if (typeof chrome !== 'undefined' && chrome.runtime?.openOptionsPage) {
        await chrome.runtime.openOptionsPage()
      }
      return success(null)
    }

    default:
      return { ok: false, error: '未知请求' }
  }
}

// ---------------------------------------------------------------------------
// Alerts on state change + boot
// ---------------------------------------------------------------------------

async function boot(): Promise<void> {
  installListeners()
  await ensureThemeObserver()
  const config = await loadConfig()
  await armAlarm(config.settings)
  await updateToolbarIcon()
}

void boot().catch(() => undefined)

