package ai.routin.mytoken.feature.serversync

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 供 ViewModel/仓储注入的拉取能力；生产由 [ServerSyncClient] 实现，测试可替换。 */
interface ServerSyncBackupFetcher {
    suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncBackup>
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
) : ServerSyncBackupFetcher {

    suspend fun fetchBackup(
        rawAddress: String,
        password: String,
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncBackup> {
        val address = try {
            ServerSyncAddress.parse(rawAddress)
        } catch (failure: ServerSyncFailure) {
            return Result.failure(failure)
        }
        return fetchBackup(address, password, onProgress)
    }

    override suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncBackup> = try {
        Result.success(fetchBackupInternal(address, password, onProgress))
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
        onProgress: (ServerSyncProgress) -> Unit,
    ): ServerSyncBackup {
        onProgress(ServerSyncProgress.CheckingServer)
        checkHealth(address)
        onProgress(ServerSyncProgress.SigningIn)
        val sessionCookie = signIn(address, password)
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

    private suspend fun signIn(address: ServerSyncAddress, password: String): String {
        val requestBody = json.encodeToString(
            LoginPayload.serializer(),
            LoginPayload(password = password),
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
            401 -> throw ServerSyncFailure.InvalidPassword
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
    ): ServerSyncBackup {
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
        return ServerSyncBackupCodec.decode(response.body)
    }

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
    private data class LoginPayload(val password: String) {
        override fun toString(): String = "LoginPayload(password=<redacted>)"
    }

    @Serializable
    private data class ErrorEnvelope(val error: ErrorPayload? = null)

    @Serializable
    private data class ErrorPayload(val code: String? = null)

    companion object {
        const val DEFAULT_EXPORT_SIZE_LIMIT = 10 * 1024 * 1024
        const val DEFAULT_HEALTH_SIZE_LIMIT = 64 * 1024
        const val DEFAULT_LOGIN_SIZE_LIMIT = 128 * 1024

        private const val HEALTH_TIMEOUT_MILLIS = 10_000
        private const val LOGIN_TIMEOUT_MILLIS = 15_000
        private const val EXPORT_TIMEOUT_MILLIS = 30_000

        private val json = Json { encodeDefaults = true }
        private val lenientJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}
