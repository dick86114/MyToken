package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerSyncPushCodecTest {
    private val json = Json

    private val localUpdatedId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val localBearerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val localAccessPairId = UUID.fromString("33333333-3333-4333-8333-333333333333")

    private fun exportDocument(settingsJson: String?): ByteArray {
        val settings = settingsJson?.let { ",\"settings\":$it" } ?: ""
        return (
            """{"schemaVersion":1,"exportedAt":"2026-12-21T00:00:00Z"$settings,""" +
                """"credentials":[{"id":"${localUpdatedId.toString().uppercase()}","name":"服务端旧名",""" +
                """"secret":"sk-server-secret","sortOrder":0,"isEnabled":true,"providerID":"deepseek",""" +
                """"credentialKind":"apiKey","metadata":{}}]}"""
            ).toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `encode preserves raw settings verbatim including unknown nested fields`() {
        val settingsJson =
            """{"refreshMinutes":17,"futureServerFlag":"keep-me",""" +
                """"nestedUnknown":{"flag":true,"values":[1,2]},""" +
                """"thresholds":{"low":80,"high":95},"appTheme":"fjord"}"""
        val exported = ServerSyncBackupCodec.decodeExport(exportDocument(settingsJson))
        val rawSettings = exported.rawSettings
        assertEquals(
            json.parseToJsonElement(settingsJson).jsonObject,
            rawSettings,
        )

        val document = ServerSyncBackupCodec.encodePushDocument(
            rawSettings = rawSettings!!,
            localCredentials = listOf(
                ServerSyncLocalCredential(
                    credential = ServerSyncFixtures.localCredential(
                        id = localUpdatedId,
                        name = "本机更新",
                        providerId = ProviderId.DeepSeek,
                        credentialKind = CredentialKind.ApiKey,
                    ),
                    secret = CredentialSecret.ApiKey("sk-local-updated-secret"),
                )
            ),
            exportedAt = Instant.parse("2026-12-22T08:00:00Z"),
        )
        val root = json.parseToJsonElement(String(document, Charsets.UTF_8)).jsonObject
        assertEquals(1, root["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals("2026-12-22T08:00:00Z", root["exportedAt"]!!.jsonPrimitive.content)
        assertEquals(rawSettings, root["settings"]?.jsonObject)
        val uploadSettings = root["settings"]!!.jsonObject
        assertEquals("keep-me", uploadSettings["futureServerFlag"]!!.jsonPrimitive.content)
        assertEquals(17, uploadSettings["refreshMinutes"]!!.jsonPrimitive.int)
        assertEquals(
            json.parseToJsonElement("""{"flag":true,"values":[1,2]}""").jsonObject,
            uploadSettings["nestedUnknown"]!!.jsonObject,
        )
        assertEquals(true, uploadSettings["nestedUnknown"]!!.jsonObject["flag"]!!.jsonPrimitive.boolean)
        assertEquals(
            listOf("1", "2"),
            uploadSettings["nestedUnknown"]!!.jsonObject["values"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `encode orders credentials maps secrets and filters metadata to allowlist`() {
        val localCredentials = listOf(
            ServerSyncLocalCredential(
                credential = Credential(
                    id = localUpdatedId,
                    providerId = ProviderId.DeepSeek,
                    credentialKind = CredentialKind.ApiKey,
                    name = "本机更新",
                    isEnabled = false,
                    sortOrder = 9,
                    metadata = mapOf(
                        CredentialMetadataKey.BaseURL to "https://api.example.com/v1",
                        CredentialMetadataKey.WorkspaceID to "ws-local",
                    ),
                ),
                secret = CredentialSecret.ApiKey("sk-local-updated-secret"),
            ),
            ServerSyncLocalCredential(
                credential = Credential(
                    id = localBearerId,
                    providerId = ProviderId.OpenCode,
                    credentialKind = CredentialKind.BearerApiKey,
                    name = "本机新增",
                    isEnabled = true,
                    sortOrder = 2,
                    metadata = mapOf(
                        CredentialMetadataKey.WebsiteURL to "https://example.com",
                    ),
                ),
                secret = CredentialSecret.BearerToken("sk-local-new-secret"),
            ),
            ServerSyncLocalCredential(
                credential = Credential(
                    id = localAccessPairId,
                    providerId = ProviderId.Volcengine,
                    credentialKind = CredentialKind.AccessKeyPair,
                    name = "火山方舟",
                    isEnabled = true,
                    sortOrder = 1,
                    metadata = mapOf(
                        CredentialMetadataKey.Region to "cn-beijing",
                        CredentialMetadataKey.PlanType to "coding",
                    ),
                ),
                secret = CredentialSecret.AccessKeyPair(
                    accessKeyID = "AKLT-test-id",
                    secretAccessKey = "sk-secret-access",
                ),
            ),
        )
        val document = ServerSyncBackupCodec.encodePushDocument(
            rawSettings = json.parseToJsonElement("""{"refreshMinutes":15}""").jsonObject,
            localCredentials = localCredentials,
            exportedAt = Instant.parse("2026-12-22T00:00:00Z"),
        )
        val credentials = json.parseToJsonElement(String(document, Charsets.UTF_8))
            .jsonObject["credentials"]!!.jsonArray
        assertEquals(3, credentials.size)

        val first = credentials[0].jsonObject
        assertEquals(localUpdatedId.toString().uppercase(), first["id"]!!.jsonPrimitive.content)
        assertEquals("本机更新", first["name"]!!.jsonPrimitive.content)
        assertEquals("sk-local-updated-secret", first["secret"]!!.jsonPrimitive.content)
        assertEquals(0, first["sortOrder"]!!.jsonPrimitive.int)
        assertFalse(first["isEnabled"]!!.jsonPrimitive.boolean)
        assertEquals("deepseek", first["providerID"]!!.jsonPrimitive.content)
        assertEquals("apiKey", first["credentialKind"]!!.jsonPrimitive.content)
        assertEquals(
            mapOf("baseURL" to "https://api.example.com/v1", "workspaceId" to "ws-local"),
            first["metadata"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
        )

        val second = credentials[1].jsonObject
        assertEquals(localBearerId.toString().uppercase(), second["id"]!!.jsonPrimitive.content)
        assertEquals("sk-local-new-secret", second["secret"]!!.jsonPrimitive.content)
        assertEquals(1, second["sortOrder"]!!.jsonPrimitive.int)
        assertEquals("opencode", second["providerID"]!!.jsonPrimitive.content)
        assertEquals("bearerAPIKey", second["credentialKind"]!!.jsonPrimitive.content)
        assertEquals(
            mapOf("websiteURL" to "https://example.com"),
            second["metadata"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
        )

        val third = credentials[2].jsonObject
        assertEquals(localAccessPairId.toString().uppercase(), third["id"]!!.jsonPrimitive.content)
        assertEquals("sk-secret-access", third["secret"]!!.jsonPrimitive.content)
        assertEquals(2, third["sortOrder"]!!.jsonPrimitive.int)
        assertEquals("volcengine", third["providerID"]!!.jsonPrimitive.content)
        assertEquals("accessKeyPair", third["credentialKind"]!!.jsonPrimitive.content)
        assertEquals(
            mapOf(
                "accessKeyID" to "AKLT-test-id",
                "planType" to "coding",
                "region" to "cn-beijing",
            ),
            third["metadata"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content },
        )

        val allowlist = setOf(
            "accessKeyID",
            "balanceWarningThreshold",
            "baseURL",
            "region",
            "planType",
            "usageKind",
            "userID",
            "websiteURL",
            "workspaceId",
        )
        credentials.forEach { credential ->
            val metadata = credential.jsonObject["metadata"]!!.jsonObject
            assertTrue(metadata.keys.all { it in allowlist })
        }
    }

    @Test
    fun `encode rejects missing blank or mismatched local secrets without leaking content`() {
        val credential = Credential(
            id = localUpdatedId,
            providerId = ProviderId.DeepSeek,
            credentialKind = CredentialKind.ApiKey,
            name = "本机",
        )
        val settings = json.parseToJsonElement("""{"refreshMinutes":15}""").jsonObject

        fun expectUnavailable(local: ServerSyncLocalCredential) {
            try {
                ServerSyncBackupCodec.encodePushDocument(settings, listOf(local))
                fail("expected LocalCredentialUnavailable")
            } catch (failure: ServerSyncFailure) {
                assertEquals(ServerSyncFailure.LocalCredentialUnavailable, failure)
                assertFalse(failure.userMessage.contains(ServerSyncFixtures.SECRET_MARKER))
            }
        }

        expectUnavailable(ServerSyncLocalCredential(credential, null))
        expectUnavailable(
            ServerSyncLocalCredential(credential, CredentialSecret.ApiKey("   "))
        )
        expectUnavailable(
            ServerSyncLocalCredential(
                credential,
                CredentialSecret.BearerToken(ServerSyncFixtures.SECRET_MARKER),
            )
        )
        expectUnavailable(
            ServerSyncLocalCredential(
                Credential(
                    id = localAccessPairId,
                    providerId = ProviderId.Volcengine,
                    credentialKind = CredentialKind.AccessKeyPair,
                    name = "火山",
                ),
                CredentialSecret.AccessKeyPair("", ServerSyncFixtures.SECRET_MARKER),
            )
        )
    }

    @Test
    fun `decodeExport keeps raw settings null when export has no settings and pull decode still works`() {
        val exported = ServerSyncBackupCodec.decodeExport(exportDocument(settingsJson = null))
        assertNull(exported.rawSettings)
        assertEquals(1, exported.backup.credentials.size)
        assertEquals("sk-server-secret", exported.backup.credentials.single().secret)
    }

    @Test
    fun `import preview codec parses rows conflicts warnings and defaults missing arrays`() {
        val id = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val conflictId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val payload = (
            """{"dryRun":true,"mode":"merge","added":[{"id":"${id.toString().lowercase()}","name":"本机新增",""" +
                """"providerId":"opencode","credentialKind":"bearerAPIKey","keySuffix":"cret","sortOrder":2,"enabled":true}],""" +
                """"updated":[],"conflicts":[{"id":"${conflictId.toString().lowercase()}","name":"本机冲突",""" +
                """"providerId":"deepseek","credentialKind":"apiKey","keySuffix":"ffff","sortOrder":1,"enabled":false,""" +
                """"reason":"existing credential uses provider glm"}],"settings":{"theme":"fjord"},"warnings":["ignored metadata keys"]}"""
            ).toByteArray(Charsets.UTF_8)
        val preview = ServerSyncImportPreviewCodec.decode(payload)
        assertTrue(preview.dryRun)
        assertEquals("merge", preview.mode)
        assertEquals(1, preview.added.size)
        assertEquals(id, preview.added.single().id)
        assertEquals("本机新增", preview.added.single().name)
        assertEquals("opencode", preview.added.single().providerId)
        assertEquals("bearerAPIKey", preview.added.single().credentialKind)
        assertEquals("cret", preview.added.single().keySuffix)
        assertEquals(2, preview.added.single().sortOrder)
        assertEquals(1, preview.conflicts.size)
        assertEquals(conflictId, preview.conflicts.single().id)
        assertFalse(preview.conflicts.single().enabled)
        assertEquals("existing credential uses provider glm", preview.conflicts.single().reason)
        assertEquals(listOf("ignored metadata keys"), preview.warnings)

        val minimal = ServerSyncImportPreviewCodec.decode(
            """{"dryRun":false,"mode":"overwrite"}""".toByteArray()
        )
        assertFalse(minimal.dryRun)
        assertEquals("overwrite", minimal.mode)
        assertTrue(minimal.added.isEmpty())
        assertTrue(minimal.updated.isEmpty())
        assertTrue(minimal.conflicts.isEmpty())
        assertTrue(minimal.warnings.isEmpty())
    }

    @Test
    fun `import preview codec rejects malformed payloads and invalid ids`() {
        fun expectInvalid(payload: ByteArray) {
            try {
                ServerSyncImportPreviewCodec.decode(payload)
                fail("expected InvalidResponse")
            } catch (failure: ServerSyncFailure) {
                assertEquals(ServerSyncFailure.InvalidResponse, failure)
            }
        }
        expectInvalid("not-json ${ServerSyncFixtures.SECRET_MARKER}".toByteArray())
        expectInvalid("""{"dryRun":true}""".toByteArray())
        expectInvalid("""{"mode":"merge"}""".toByteArray())
        expectInvalid(
            """{"dryRun":true,"mode":"merge","added":[{"id":"1-1-1-1-1"}]}""".toByteArray()
        )
        expectInvalid(
            """{"dryRun":true,"mode":"merge","added":[{"id":"11111111-1111-4111-8111-11111111111z"}]}""".toByteArray()
        )
    }

    @Test
    fun `push preparation and local credential toString redact sensitive material`() {
        val preparation = ServerSyncPushPreparation(
            address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            serverCredentials = emptyList(),
            duplicates = emptyList(),
            uploadCredentialIDs = emptyList(),
            serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
            uploadDocumentData = """{"secret":"${ServerSyncFixtures.SECRET_MARKER}"}""".toByteArray(),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
        val text = preparation.toString()
        assertFalse(text.contains(ServerSyncFixtures.SESSION_TOKEN))
        assertFalse(text.contains(ServerSyncFixtures.SECRET_MARKER))
        assertTrue(text.contains("sessionCookie=<redacted>"))

        val local = ServerSyncLocalCredential(
            credential = ServerSyncFixtures.localCredential(name = "本机"),
            secret = CredentialSecret.ApiKey(ServerSyncFixtures.SECRET_MARKER),
        )
        assertFalse(local.toString().contains(ServerSyncFixtures.SECRET_MARKER))
        assertTrue(local.toString().contains("secret=<redacted>"))
    }
}
