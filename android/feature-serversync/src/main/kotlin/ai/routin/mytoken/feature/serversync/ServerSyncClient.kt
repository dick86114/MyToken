package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.CredentialSecret
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 供 ViewModel/仓储注入的拉取能力；生产由 [ServerSyncClient] 实现，测试可替换。 */
interface ServerSyncBackupFetcher {
    suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String = "",
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncBackup>
}

/** 供 ViewModel/仓储注入的推送能力；生产由 [ServerSyncClient] 实现，测试可替换。 */
interface ServerSyncBackupPusher {
    suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String = "",
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncPushPreparation>

    suspend fun applyPush(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): Result<ServerSyncImportPreview>
}

/**
 * MyToken Docker 服务端凭证同步客户端，流程与 macOS `ServerSyncClient` 对齐：
 * `GET /healthz` 探活 → `POST /api/auth/login` 登录 → 从 `Set-Cookie` 仅内存提取
 * `mytoken_session` → 携带 `Cookie` 拉取 `GET /api/v1/backup/export?mode=full`
 * （响应上限 10 MiB）并解码校验。
 *
 * 密码与 Cookie 只存在于内存请求/响应中，不写入磁盘或日志；所有失败都映射为
 * 固定中文文案的 [ServerSyncFailure]，不包含密码、Cookie、密钥或响应体内容。
 */
class ServerSyncClient(
    private val transport: ServerSyncTransport = HttpUrlConnectionServerSyncTransport(),
    private val exportSizeLimit: Int = DEFAULT_EXPORT_SIZE_LIMIT,
    private val healthSizeLimit: Int = DEFAULT_HEALTH_SIZE_LIMIT,
    private val loginSizeLimit: Int = DEFAULT_LOGIN_SIZE_LIMIT,
    private val pushSizeLimit: Int = DEFAULT_PUSH_DOCUMENT_SIZE_LIMIT,
) : ServerSyncBackupFetcher, ServerSyncBackupPusher {

    suspend fun fetchBackup(
        rawAddress: String,
        password: String,
        username: String = "",
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncBackup> {
        val address = try {
            ServerSyncAddress.parse(rawAddress)
        } catch (failure: ServerSyncFailure) {
            return Result.failure(failure)
        }
        return fetchBackup(address, password, username, onProgress)
    }

    override suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncBackup> = try {
        Result.success(fetchBackupInternal(address, password, username, onProgress))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: ServerSyncFailure) {
        Result.failure(failure)
    } catch (_: Throwable) {
        Result.failure(ServerSyncFailure.InvalidResponse)
    }

    private suspend fun fetchBackupInternal(
        address: ServerSyncAddress,
        password: String,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): ServerSyncBackup {
        onProgress(ServerSyncProgress.CheckingServer)
        checkHealth(address)
        onProgress(ServerSyncProgress.SigningIn)
        val sessionCookie = signIn(address, password, username)
        onProgress(ServerSyncProgress.DownloadingCredentials)
        return downloadBackup(address, sessionCookie)
    }

    private suspend fun checkHealth(address: ServerSyncAddress) {
        val request = ServerSyncHttpRequest(
            method = "GET",
            url = address.endpointUrl("healthz"),
            headers = mapOf("Accept" to "application/json"),
            timeoutMillis = HEALTH_TIMEOUT_MILLIS,
        )
        val response = try {
            send(request, healthSizeLimit)
        } catch (failure: ServerSyncFailure) {
            if (failure is ServerSyncFailure.ResponseTooLarge) {
                throw ServerSyncFailure.Unreachable
            }
            throw failure
        }
        if (response.statusCode !in 200..299) {
            throw ServerSyncFailure.Unreachable
        }
    }

    private suspend fun signIn(
        address: ServerSyncAddress,
        password: String,
        username: String,
    ): String {
        val normalizedUsername = username.trim().takeIf { it.isNotEmpty() }
        val requestBody = json.encodeToString(
            LoginPayload.serializer(),
            LoginPayload(username = normalizedUsername, password = password),
        ).toByteArray(Charsets.UTF_8)
        val request = ServerSyncHttpRequest(
            method = "POST",
            url = address.endpointUrl("api/auth/login"),
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
            ),
            body = requestBody,
            timeoutMillis = LOGIN_TIMEOUT_MILLIS,
        )
        val response = try {
            send(request, loginSizeLimit)
        } catch (failure: ServerSyncFailure) {
            if (failure is ServerSyncFailure.ResponseTooLarge) {
                throw ServerSyncFailure.InvalidResponse
            }
            throw failure
        }
        return when (response.statusCode) {
            in 200..299 -> extractSessionCookie(response)
                ?: throw ServerSyncFailure.InvalidResponse
            400 -> {
                if (errorCode(response) == "username_required") {
                    throw ServerSyncFailure.UsernameRequired
                }
                throw ServerSyncFailure.ServerError(400)
            }
            401 -> throw ServerSyncFailure.InvalidPassword
            403 -> {
                if (errorCode(response) == "account_disabled") {
                    throw ServerSyncFailure.AccountDisabled
                }
                throw ServerSyncFailure.ServerError(403)
            }
            409 -> {
                if (errorCode(response) == "setup_required") {
                    throw ServerSyncFailure.SetupRequired
                }
                throw ServerSyncFailure.ServerError(409)
            }
            429 -> throw ServerSyncFailure.Locked(retryAfterSeconds(response))
            404 -> throw ServerSyncFailure.UnsupportedServer
            else -> throw ServerSyncFailure.ServerError(response.statusCode)
        }
    }

    private suspend fun downloadBackup(
        address: ServerSyncAddress,
        sessionCookie: String,
    ): ServerSyncBackup = downloadBackupDocument(address, sessionCookie).backup

    /** 拉取完整导出包，同时原样保留服务端 `settings` 的 JSON 对象，供推送时原样回填。 */
    private suspend fun downloadBackupDocument(
        address: ServerSyncAddress,
        sessionCookie: String,
    ): ServerSyncExportedBackup {
        val request = ServerSyncHttpRequest(
            method = "GET",
            url = address.endpointUrl("api/v1/backup/export", "mode=full"),
            headers = mapOf(
                "Accept" to "application/json",
                "Cookie" to "mytoken_session=$sessionCookie",
            ),
            timeoutMillis = EXPORT_TIMEOUT_MILLIS,
        )
        val response = send(request, exportSizeLimit)
        when (response.statusCode) {
            in 200..299 -> Unit
            401, 403 -> throw ServerSyncFailure.SessionExpired
            404 -> throw ServerSyncFailure.UnsupportedServer
            else -> throw ServerSyncFailure.ServerError(response.statusCode)
        }
        return ServerSyncBackupCodec.decodeExport(response.body)
    }

    override suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncPushPreparation> = try {
        Result.success(preparePushInternal(address, password, username, localCredentials, onProgress))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: ServerSyncFailure) {
        Result.failure(failure)
    } catch (_: Throwable) {
        Result.failure(ServerSyncFailure.InvalidResponse)
    }

    private suspend fun preparePushInternal(
        address: ServerSyncAddress,
        password: String,
        username: String,
        localCredentials: List<ServerSyncLocalCredential>,
        onProgress: (ServerSyncProgress) -> Unit,
    ): ServerSyncPushPreparation {
        onProgress(ServerSyncProgress.CheckingServer)
        checkHealth(address)
        onProgress(ServerSyncProgress.SigningIn)
        val sessionCookie = signIn(address, password, username)
        onProgress(ServerSyncProgress.DownloadingCredentials)
        val exported = downloadBackupDocument(address, sessionCookie)
        onProgress(ServerSyncProgress.PreparingPush)

        val rawSettings = exported.rawSettings ?: throw ServerSyncFailure.InvalidResponse
        val serverCredentials = exported.backup.credentials

        val secretsById = HashMap<UUID, String>()
        for (local in localCredentials) {
            val secret = local.secret ?: throw ServerSyncFailure.LocalCredentialUnavailable
            if (secret.kind != local.credential.credentialKind) {
                throw ServerSyncFailure.LocalCredentialUnavailable
            }
            val rawSecret = when (secret) {
                is CredentialSecret.BearerToken -> secret.token
                is CredentialSecret.ApiKey -> secret.key
                is CredentialSecret.AccessKeyPair -> {
                    if (secret.accessKeyID.isBlank()) throw ServerSyncFailure.LocalCredentialUnavailable
                    secret.secretAccessKey
                }
            }
            if (rawSecret.isBlank()) throw ServerSyncFailure.LocalCredentialUnavailable
            if (secretsById.put(local.credential.id, rawSecret) != null) {
                throw ServerSyncFailure.LocalCredentialUnavailable
            }
        }

        val duplicates = ArrayList<ServerSyncPushDuplicate>()
        val uploadLocals = ArrayList<ServerSyncLocalCredential>(localCredentials.size)
        for (local in localCredentials) {
            val rawSecret = secretsById.getValue(local.credential.id)
            val existing = serverCredentials.firstOrNull { server ->
                server.id != local.credential.id &&
                    server.providerId == local.credential.providerId &&
                    server.secret.isNotEmpty() &&
                    server.secret == rawSecret
            }
            if (existing != null) {
                duplicates.add(
                    ServerSyncPushDuplicate(
                        localID = local.credential.id,
                        name = local.credential.name,
                        providerId = local.credential.providerId,
                        keySuffix = keySuffix(rawSecret),
                        existingServerID = existing.id,
                        existingServerName = existing.name,
                    )
                )
            } else {
                uploadLocals.add(local)
            }
        }

        val savedServerCredentials = serverCredentials.map { credential ->
            ServerSyncSavedCredential(
                id = credential.id,
                name = credential.name,
                providerId = credential.providerId.rawValue,
                credentialKind = credential.credentialKind.rawValue,
                keySuffix = keySuffix(credential.secret),
            )
        }

        val preview: ServerSyncImportPreview
        val documentData: ByteArray
        if (uploadLocals.isEmpty()) {
            // 服务端会以 no_credentials 拒绝空凭证文档：
            // 全部本地凭证都在重复预检中剔除时，直接返回本地预览，不发起 import。
            documentData = ByteArray(0)
            preview = ServerSyncImportPreview(
                dryRun = true,
                mode = ServerSyncMode.MERGE.wireValue,
            )
        } else {
            val document = ServerSyncBackupCodec.encodePushDocument(rawSettings, uploadLocals)
            if (document.size > pushSizeLimit) {
                throw ServerSyncFailure.BackupTooLarge
            }
            documentData = document
            preview = postImport(
                address = address,
                sessionCookie = sessionCookie,
                documentData = document,
                dryRun = true,
                mode = ServerSyncMode.MERGE,
            )
        }

        return ServerSyncPushPreparation(
            address = address,
            serverCredentials = savedServerCredentials,
            duplicates = duplicates,
            uploadCredentialIDs = uploadLocals.map { it.credential.id },
            serverPreview = preview,
            uploadDocumentData = documentData,
            sessionCookie = sessionCookie,
        )
    }

    override suspend fun applyPush(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): Result<ServerSyncImportPreview> = try {
        if (preparation.uploadCredentialIDs.isEmpty()) {
            throw ServerSyncFailure.PushRejected
        }
        Result.success(
            postImport(
                address = preparation.address,
                sessionCookie = preparation.sessionCookie,
                documentData = preparation.uploadDocumentData,
                dryRun = false,
                mode = mode,
            )
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: ServerSyncFailure) {
        Result.failure(failure)
    } catch (_: Throwable) {
        Result.failure(ServerSyncFailure.InvalidResponse)
    }

    private suspend fun postImport(
        address: ServerSyncAddress,
        sessionCookie: String,
        documentData: ByteArray,
        dryRun: Boolean,
        mode: ServerSyncMode,
    ): ServerSyncImportPreview {
        val query = "dryRun=${if (dryRun) "true" else "false"}&mode=${mode.wireValue}"
        val request = ServerSyncHttpRequest(
            method = "POST",
            url = address.endpointUrl("api/v1/backup/import", query),
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/json",
                "Cookie" to "mytoken_session=$sessionCookie",
            ),
            body = documentData,
            timeoutMillis = IMPORT_TIMEOUT_MILLIS,
        )
        val response = send(request, exportSizeLimit)
        when (response.statusCode) {
            in 200..299 -> Unit
            401, 403 -> throw ServerSyncFailure.SessionExpired
            404 -> throw ServerSyncFailure.UnsupportedServer
            413 -> throw ServerSyncFailure.BackupTooLarge
            400 -> throw mapImportBadRequest(response)
            429 -> throw ServerSyncFailure.Locked(retryAfterSeconds(response))
            else -> throw ServerSyncFailure.ServerError(response.statusCode)
        }
        val preview = ServerSyncImportPreviewCodec.decode(response.body)
        if (preview.dryRun != dryRun || preview.mode != mode.wireValue) {
            throw ServerSyncFailure.InvalidResponse
        }
        return preview
    }

    /** 只读取错误码与固定错误短语用于分类，不把服务端消息放进用户可见文案。 */
    private fun mapImportBadRequest(response: ServerSyncHttpResponse): ServerSyncFailure {
        val payload = try {
            lenientJson.decodeFromString(
                ErrorEnvelope.serializer(),
                String(response.body, Charsets.UTF_8),
            ).error
        } catch (_: Exception) {
            null
        }
        return when (payload?.code) {
            "unsupported_schema", "invalid_settings" -> ServerSyncFailure.UnsupportedServer
            "backup_too_large" -> ServerSyncFailure.BackupTooLarge
            "invalid_credential" -> {
                val message = payload.message?.lowercase(Locale.US).orEmpty()
                if (message.contains("unsupported providerid") ||
                    message.contains("unsupported credentialkind")
                ) {
                    ServerSyncFailure.UnsupportedServer
                } else {
                    ServerSyncFailure.PushRejected
                }
            }
            else -> ServerSyncFailure.PushRejected
        }
    }

    /** 与服务端预览一致的尾号：取密钥末 4 位，不足 4 位返回空串。 */
    private fun keySuffix(secret: String): String =
        if (secret.length < 4) "" else secret.takeLast(4)

    private suspend fun send(
        request: ServerSyncHttpRequest,
        maxResponseBytes: Int,
    ): ServerSyncHttpResponse = try {
        transport.execute(request, maxResponseBytes)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: ServerSyncTransportException) {
        when (error.kind) {
            ServerSyncTransportException.Kind.TOO_LARGE -> throw ServerSyncFailure.ResponseTooLarge
            ServerSyncTransportException.Kind.TIMEOUT -> throw ServerSyncFailure.Timeout
            ServerSyncTransportException.Kind.UNREACHABLE -> throw ServerSyncFailure.Unreachable
        }
    } catch (error: SocketTimeoutException) {
        throw ServerSyncFailure.Timeout
    } catch (error: IOException) {
        throw ServerSyncFailure.Unreachable
    }

    /** 解析所有 Set-Cookie 响应头（兼容代理把多条 Cookie 合并进一个头）。 */
    private fun extractSessionCookie(response: ServerSyncHttpResponse): String? {
        val prefix = "mytoken_session="
        for (headerValue in response.headerValues("Set-Cookie")) {
            for (segment in headerValue.split(',')) {
                val part = segment.trim()
                if (!part.startsWith(prefix)) continue
                val token = part.removePrefix(prefix).substringBefore(';').trim()
                if (token.isNotEmpty()) return token
            }
        }
        return null
    }

    /** 只读取错误码，从不把服务端 message/响应体放进本地错误文案。 */
    private fun errorCode(response: ServerSyncHttpResponse): String? = try {
        val envelope = lenientJson.decodeFromString(
            ErrorEnvelope.serializer(),
            String(response.body, Charsets.UTF_8),
        )
        envelope.error?.code
    } catch (_: Exception) {
        null
    }

    private fun retryAfterSeconds(response: ServerSyncHttpResponse): Int? {
        val raw = response.firstHeader("Retry-After")?.trim() ?: return null
        val seconds = raw.toIntOrNull() ?: return null
        return seconds.takeIf { it > 0 }
    }

    @Serializable
    private data class LoginPayload(
        val username: String? = null,
        val password: String,
    ) {
        override fun toString(): String =
            "LoginPayload(username=<redacted>, password=<redacted>)"
    }

    @Serializable
    private data class ErrorEnvelope(val error: ErrorPayload? = null)

    @Serializable
    private data class ErrorPayload(
        val code: String? = null,
        val message: String? = null,
    )

    companion object {
        const val DEFAULT_EXPORT_SIZE_LIMIT = 10 * 1024 * 1024
        const val DEFAULT_HEALTH_SIZE_LIMIT = 64 * 1024
        const val DEFAULT_LOGIN_SIZE_LIMIT = 128 * 1024
        const val DEFAULT_PUSH_DOCUMENT_SIZE_LIMIT = 10 * 1024 * 1024

        private const val HEALTH_TIMEOUT_MILLIS = 10_000
        private const val LOGIN_TIMEOUT_MILLIS = 15_000
        private const val EXPORT_TIMEOUT_MILLIS = 30_000
        private const val IMPORT_TIMEOUT_MILLIS = 60_000

        private val json = Json {
            encodeDefaults = false
            explicitNulls = false
        }
        private val lenientJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
