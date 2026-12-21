package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 服务端导出包及其原始 `settings` JSON（保留未知字段，推送时原样回填）。 */
data class ServerSyncExportedBackup(
    val backup: ServerSyncBackup,
    val rawSettings: JsonObject?,
)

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

    fun decode(data: ByteArray): ServerSyncBackup = decodeExport(data).backup

    /**
     * 与 [decode] 相同的严格校验，同时原样保留根文档中的 `settings` 对象
     * （含未知字段），供推送方向回填服务端自己的偏好设置。
     */
    fun decodeExport(data: ByteArray): ServerSyncExportedBackup {
        val text = String(data, Charsets.UTF_8)
        val wire = try {
            json.decodeFromString(BackupWire.serializer(), text)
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
        val rawSettings = try {
            (json.parseToJsonElement(text) as? JsonObject)?.get("settings") as? JsonObject
        } catch (_: Exception) {
            null
        }
        return ServerSyncExportedBackup(
            backup = ServerSyncBackup(schemaVersion = schemaVersion, credentials = credentials),
            rawSettings = rawSettings,
        )
    }

    /**
     * 编码推送到服务端的 `ConfigurationBackupV1` 上传文档：
     * - `schemaVersion=1`，`exportedAt` 为 ISO-8601；
     * - `settings` 原样嵌入服务端导出包的原始 JSON 对象（保留未知字段）；
     * - `credentials` 按传入顺序输出，`sortOrder` 从 0 递增；
     * - secret 反向映射：bearerAPIKey/apiKey → `secret`；accessKeyPair →
     *   `secret=secretAccessKey` 且 `metadata.accessKeyID=accessKeyID`；
     * - `metadata` 只输出白名单键；`name`/`isEnabled` 原样，provider/kind 用 rawValue。
     *
     * 本机密钥缺失、为空或与凭证类型不一致时抛出 [ServerSyncFailure.LocalCredentialUnavailable]，
     * 错误文案不包含任何密钥内容。
     */
    fun encodePushDocument(
        rawSettings: JsonObject,
        localCredentials: List<ServerSyncLocalCredential>,
        exportedAt: Instant = Instant.now(),
    ): ByteArray {
        val root = buildJsonObject {
            put("schemaVersion", SUPPORTED_SCHEMA_VERSION)
            put(
                "exportedAt",
                DateTimeFormatter.ISO_INSTANT.format(exportedAt.truncatedTo(ChronoUnit.SECONDS)),
            )
            put("settings", rawSettings)
            put(
                "credentials",
                buildJsonArray {
                    localCredentials.forEachIndexed { index, local ->
                        add(encodeCredential(local, index))
                    }
                },
            )
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    private fun encodeCredential(local: ServerSyncLocalCredential, index: Int): JsonObject {
        val credential = local.credential
        val secret = local.secret ?: throw ServerSyncFailure.LocalCredentialUnavailable
        if (secret.kind != credential.credentialKind) {
            throw ServerSyncFailure.LocalCredentialUnavailable
        }
        val rawSecret: String
        val accessKeyId: String?
        when (secret) {
            is CredentialSecret.BearerToken -> {
                rawSecret = secret.token
                accessKeyId = null
            }
            is CredentialSecret.ApiKey -> {
                rawSecret = secret.key
                accessKeyId = null
            }
            is CredentialSecret.AccessKeyPair -> {
                rawSecret = secret.secretAccessKey
                accessKeyId = secret.accessKeyID
            }
        }
        if (rawSecret.isBlank()) throw ServerSyncFailure.LocalCredentialUnavailable
        if (credential.credentialKind == CredentialKind.AccessKeyPair && accessKeyId.isNullOrBlank()) {
            throw ServerSyncFailure.LocalCredentialUnavailable
        }
        val metadata = buildMap {
            credential.metadata.forEach { (key, value) ->
                if (key.rawValue in metadataAllowlist) {
                    put(key.rawValue, value)
                }
            }
            if (credential.credentialKind == CredentialKind.AccessKeyPair) {
                put("accessKeyID", accessKeyId!!)
            }
        }
        return buildJsonObject {
            put("id", credential.id.toString().uppercase(Locale.US))
            put("name", credential.name)
            put("secret", rawSecret)
            put("sortOrder", index)
            put("isEnabled", credential.isEnabled)
            put("providerID", credential.providerId.rawValue)
            put("credentialKind", credential.credentialKind.rawValue)
            put(
                "metadata",
                buildJsonObject {
                    metadata.toSortedMap().forEach { (key, value) -> put(key, value) }
                },
            )
        }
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
