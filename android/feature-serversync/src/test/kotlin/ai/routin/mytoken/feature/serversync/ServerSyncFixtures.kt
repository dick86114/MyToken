package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Shared synthetic fixtures for server-sync tests. No real credentials. */
object ServerSyncFixtures {
    const val ADDRESS = "http://192.168.1.10:8080"
    const val PASSWORD = "Correct-Horse-Password-9"
    const val SESSION_TOKEN = "session-token-abc123"
    const val SECRET_MARKER = "vela_ctrl_super_secret_marker"

    fun credential(
        id: UUID = UUID.randomUUID(),
        name: String = "DeepSeek Key",
        secret: String = "sk-test-secret",
        sortOrder: Int = 0,
        isEnabled: Boolean = true,
        providerId: ProviderId = ProviderId.DeepSeek,
        credentialKind: CredentialKind = CredentialKind.ApiKey,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
        accessKeyId: String? = null,
    ): ServerSyncCredential = ServerSyncCredential(
        id = id,
        name = name,
        providerId = providerId,
        credentialKind = credentialKind,
        secret = secret,
        sortOrder = sortOrder,
        isEnabled = isEnabled,
        metadata = metadata,
        accessKeyId = accessKeyId,
    )

    fun localCredential(
        id: UUID = UUID.randomUUID(),
        name: String = "Local Key",
        sortOrder: Int = 0,
        isEnabled: Boolean = true,
        providerId: ProviderId = ProviderId.DeepSeek,
        credentialKind: CredentialKind = CredentialKind.ApiKey,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ): Credential = Credential(
        id = id,
        name = name,
        providerId = providerId,
        credentialKind = credentialKind,
        sortOrder = sortOrder,
        isEnabled = isEnabled,
        metadata = metadata,
    )

    fun credentialJson(
        id: String = UUID.randomUUID().toString().uppercase(),
        name: String = "DeepSeek Key",
        secret: String = "sk-test-secret",
        sortOrder: Int = 0,
        isEnabled: Boolean = true,
        providerId: String = "deepseek",
        credentialKind: String = "apiKey",
        metadata: Map<String, String> = emptyMap(),
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("name", name)
        put("secret", secret)
        put("sortOrder", sortOrder)
        put("isEnabled", isEnabled)
        put("providerID", providerId)
        put("credentialKind", credentialKind)
        put("metadata", buildJsonObject { metadata.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })
    }

    fun backupJson(
        credentials: List<JsonObject>,
        schemaVersion: Int = 1,
        includeSettings: Boolean = false,
    ): ByteArray {
        val root = buildJsonObject {
            put("schemaVersion", schemaVersion)
            put("exportedAt", "2026-12-19T00:00:00Z")
            if (includeSettings) {
                put("settings", buildJsonObject { put("refreshMinutes", 15) })
            }
            put("credentials", buildJsonArray { credentials.forEach { add(it) } })
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun successTransport(
        exportBody: ByteArray,
        sessionToken: String = SESSION_TOKEN,
        loginHeaders: List<String> = listOf(
            "mytoken_session=$sessionToken; Path=/; HttpOnly; SameSite=Lax; Max-Age=604800"
        ),
        healthStatus: Int = 200,
        loginStatus: Int = 200,
        exportStatus: Int = 200,
    ): FakeServerSyncTransport = FakeServerSyncTransport { request ->
        when {
            request.url.endsWith("/healthz") -> ServerSyncHttpResponse(healthStatus)
            request.url.endsWith("/api/auth/login") -> ServerSyncHttpResponse(
                statusCode = loginStatus,
                headers = if (loginStatus == 200) mapOf("Set-Cookie" to loginHeaders) else emptyMap(),
                body = """{"authenticated":true}""".toByteArray(),
            )
            request.url.contains("/api/v1/backup/export") -> ServerSyncHttpResponse(
                statusCode = exportStatus,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = exportBody,
            )
            else -> ServerSyncHttpResponse(404)
        }
    }

    fun base64Url(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    fun accessKeyPairJson(
        id: String = UUID.randomUUID().toString().uppercase(),
        name: String = "Volc Key",
        secretAccessKey: String = "sk-secret-access",
        accessKeyId: String = "AKLT-test-id",
        sortOrder: Int = 0,
    ): JsonObject = credentialJson(
        id = id,
        name = name,
        secret = secretAccessKey,
        sortOrder = sortOrder,
        providerId = "volcengine",
        credentialKind = "accessKeyPair",
        metadata = mapOf("accessKeyID" to accessKeyId, "region" to "cn-beijing"),
    )
}

class FakeServerSyncTransport(
    private val handler: (ServerSyncHttpRequest) -> ServerSyncHttpResponse,
) : ServerSyncTransport {
    val requests = mutableListOf<ServerSyncHttpRequest>()
    val limits = mutableListOf<Int>()

    override suspend fun execute(
        request: ServerSyncHttpRequest,
        maxResponseBytes: Int,
    ): ServerSyncHttpResponse {
        requests.add(request)
        limits.add(maxResponseBytes)
        val response = handler(request)
        if (response.body.size > maxResponseBytes) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.TOO_LARGE)
        }
        return response
    }
}
