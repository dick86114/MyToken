package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 严格解码 Docker 服务端 `GET /api/v1/backup/export?mode=full` 返回的
 * `ConfigurationBackupV1` 文档：
 * - `schemaVersion` 必须为 1（缺失或类型错误 -> invalidResponse，非 1 -> unsupportedServer）；
 * - 凭证 UUID 必须合法且唯一（大小写视为同一 UUID）；
 * - `providerID` 必须能被本端 [ProviderId] 识别（否则 unsupportedServer）；
 * - `credentialKind` 合法、name/secret 非空；`accessKeyPair` 必须带 metadata.accessKeyID；
 * - `metadata` 只保留 [CredentialMetadataKey] 白名单键，未知键忽略；
 * - `settings` 等其余字段整体忽略。
 *
 * 校验失败时抛出的 [ServerSyncFailure] 只包含固定中文文案，不携带响应体片段。
 */
object ServerSyncBackupCodec {
    const val SUPPORTED_SCHEMA_VERSION = 1

    private val metadataAllowlist: Map<String, CredentialMetadataKey> =
        CredentialMetadataKey.entries.associateBy { it.rawValue }

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = false
    }

    fun decode(data: ByteArray): ServerSyncBackup {
        val wire = try {
            json.decodeFromString(BackupWire.serializer(), String(data, Charsets.UTF_8))
        } catch (_: Exception) {
            throw ServerSyncFailure.InvalidResponse
        }
        val schemaVersion = wire.schemaVersion ?: throw ServerSyncFailure.InvalidResponse
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw ServerSyncFailure.UnsupportedServer
        }
        val wireCredentials = wire.credentials ?: throw ServerSyncFailure.InvalidResponse
        val seenIds = HashSet<UUID>()
        val credentials = wireCredentials.map { credential ->
            decodeCredential(credential, seenIds)
        }
        return ServerSyncBackup(schemaVersion = schemaVersion, credentials = credentials)
    }

    private fun decodeCredential(
        wire: CredentialWire,
        seenIds: MutableSet<UUID>,
    ): ServerSyncCredential {
        val id = parseUuid(wire.id) ?: throw ServerSyncFailure.InvalidResponse
        if (!seenIds.add(id)) throw ServerSyncFailure.InvalidResponse

        val name = wire.name.trim()
        if (name.isEmpty() || wire.secret.isBlank()) {
            throw ServerSyncFailure.InvalidResponse
        }
        val providerId = ProviderId.fromRawValue(wire.providerID)
            ?: throw ServerSyncFailure.UnsupportedServer
        val credentialKind = CredentialKind.fromRawValue(wire.credentialKind)
            ?: throw ServerSyncFailure.InvalidResponse

        val filteredMetadata = buildMap {
            wire.metadata.forEach { (rawKey, value) ->
                metadataAllowlist[rawKey]?.let { key -> put(key, value) }
            }
        }
        val accessKeyId = if (credentialKind == CredentialKind.AccessKeyPair) {
            wire.metadata["accessKeyID"]?.takeIf { it.isNotBlank() }
                ?: throw ServerSyncFailure.InvalidResponse
        } else {
            null
        }

        val credential = ServerSyncCredential(
            id = id,
            name = name,
            providerId = providerId,
            credentialKind = credentialKind,
            secret = wire.secret,
            sortOrder = wire.sortOrder,
            isEnabled = wire.isEnabled,
            metadata = filteredMetadata,
            accessKeyId = accessKeyId,
        )
        if (credential.toSecret() == null) {
            throw ServerSyncFailure.InvalidResponse
        }
        return credential
    }

    /** 只接受标准 36 字符连字符 UUID（忽略大小写），拒绝 Java 宽松短格式。 */
    private fun parseUuid(raw: String): UUID? {
        if (raw.length != 36) return null
        val uuid = try {
            UUID.fromString(raw)
        } catch (_: Exception) {
            null
        } ?: return null
        return if (uuid.toString().equals(raw, ignoreCase = true)) uuid else null
    }

    @Serializable
    private data class BackupWire(
        val schemaVersion: Int? = null,
        val credentials: List<CredentialWire>? = null,
    )

    @Serializable
    private data class CredentialWire(
        val id: String,
        val name: String = "",
        val secret: String = "",
        val sortOrder: Int = 0,
        val isEnabled: Boolean = true,
        val providerID: String = "",
        val credentialKind: String = "",
        val metadata: Map<String, String> = emptyMap(),
    )
}
