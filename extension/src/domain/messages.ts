import type { Credential, ExtensionSettings, RuntimeState } from './types'
import type { ImportMode, ImportPreview } from './backup'
import type { ServerSyncMode } from './serverSync'
import type { DockerCache } from '../storage/localStore'
import type { TestConnectionResult } from '../docker/client'

export type BackgroundRequest =
  | { type: 'getState' }
  | { type: 'refresh' }
  | { type: 'saveSettings'; patch: Partial<ExtensionSettings> }
  | { type: 'saveCredential'; credential: Omit<Credential, 'keySuffix'>; secret?: string }
  | { type: 'deleteCredential'; id: string }
  | { type: 'setCredentialEnabled'; id: string; enabled: boolean }
  | { type: 'setDisplayOrder'; order: string[] }
  | { type: 'testCredential'; credential: Omit<Credential, 'keySuffix'>; secret: string }
  | { type: 'testSavedCredential'; id: string }
  | { type: 'testDocker'; baseUrl: string; token: string; allowInsecureLocalHttp: boolean }
  | { type: 'connectDocker'; baseUrl: string; token: string; allowInsecureLocalHttp: boolean }
  | { type: 'refreshDocker' }
  | { type: 'disconnectDocker' }
  | { type: 'importBackup'; json: string; mode: ImportMode; dryRun: boolean }
  | { type: 'exportBackup'; masked: boolean }
  | { type: 'serverSyncPreview'; baseUrl: string; password: string; username?: string }
  | {
      type: 'serverSyncApply'
      baseUrl: string
      password: string
      username?: string
      mode: ServerSyncMode
    }
  | { type: 'serverSyncPushPreview'; baseUrl: string; password: string; username?: string }
  | {
      type: 'serverSyncPushApply'
      baseUrl: string
      password: string
      username?: string
      mode: ServerSyncMode
    }
  | { type: 'openOptions'; section?: string }
  /** Offscreen theme observer → service worker. */
  | SystemThemeChangedMessage
  /** Service worker → offscreen theme observer. */
  | SystemThemeQueryMessage

export interface SystemThemeChangedMessage {
  type: 'systemThemeChanged'
  dark: boolean
}

export interface SystemThemeQueryMessage {
  type: 'querySystemTheme'
}

export interface SystemThemeQueryResult {
  dark: boolean
}

export interface ImportBackupResult {
  preview: ImportPreview
  pendingOrigins: string[]
  applied: boolean
}

export interface ExportBackupResult {
  filename: string
  json: string
  /** Credentials omitted from a full backup because their secret could not be decrypted. */
  skippedCredentials: number
  warnings: string[]
}

/**
 * Only messages sent by this extension's own pages/service worker carry the
 * extension id as `sender.id`. Reject anything else as defense-in-depth in case
 * an external message surface is added later.
 */
export function isTrustedSender(
  sender: { id?: string } | undefined,
  runtimeId: string | undefined,
): boolean {
  return Boolean(runtimeId) && sender?.id === runtimeId
}

export interface ConnectDockerResult {
  test: TestConnectionResult
  cache: DockerCache
}

export type BackgroundResponse<T = unknown> =
  | { ok: true; data: T }
  | { ok: false; error: string; code?: string; retryAfterSeconds?: number }

export type GetStateResult = RuntimeState

export async function sendBackgroundMessage<T>(
  request: BackgroundRequest,
): Promise<BackgroundResponse<T>> {
  if (typeof chrome === 'undefined' || !chrome.runtime?.sendMessage) {
    return { ok: false, error: '扩展后台不可用' }
  }
  try {
    return (await chrome.runtime.sendMessage(request)) as BackgroundResponse<T>
  } catch (error) {
    return { ok: false, error: error instanceof Error ? error.message : '后台通信失败' }
  }
}
