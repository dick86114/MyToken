package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncClientPushTest {
    private val json = Json
    private val password = "Correct-Horse-Push-Password-9"

    private val updatedId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val conflictId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val duplicateLocalId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val newId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val duplicateSourceId = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val serverOnlyId = UUID.fromString("66666666-6666-4666-8666-666666666666")

    private fun client(
        transport: ServerSyncTransport,
        exportSizeLimit: Int = ServerSyncClient.DEFAULT_EXPORT_SIZE_LIMIT,
        pushSizeLimit: Int = ServerSyncClient.DEFAULT_PUSH_DOCUMENT_SIZE_LIMIT,
    ) = ServerSyncClient(
        transport = transport,
        exportSizeLimit = exportSizeLimit,
        pushSizeLimit = pushSizeLimit,
    )

    private fun exportJson(
        credentials: List<JsonObject>,
        settings: JsonObject? = defaultSettings(),
    ): ByteArray = buildJsonObject {
        put("schemaVersion", 1)
        put("exportedAt", "2026-12-21T00:00:00Z")
        if (settings != null) put("settings", settings)
        put("credentials", buildJsonArray { credentials.forEach { add(it) } })
    }.toString().toByteArray(Charsets.UTF_8)

    private fun defaultSettings(): JsonObject = buildJsonObject {
        put("refreshMinutes", 17)
        put("futureServerFlag", "keep-me")
        put(
            "nestedUnknown",
            buildJsonObject {
                put("flag", true)
                put("values", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(2)) })
            },
        )
    }

    private fun previewJson(
        dryRun: Boolean,
        mode: String,
        added: List<JsonObject> = emptyList(),
        updated: List<JsonObject> = emptyList(),
        conflicts: List<JsonObject> = emptyList(),
        warnings: List<String> = emptyList(),
    ): ByteArray = buildJsonObject {
        put("dryRun", dryRun)
        put("mode", mode)
        put("added", buildJsonArray { added.forEach { add(it) } })
        put("updated", buildJsonArray { updated.forEach { add(it) } })
        put("conflicts", buildJsonArray { conflicts.forEach { add(it) } })
        put("settings", buildJsonObject { put("theme", "fjord") })
        put("warnings", buildJsonArray { warnings.forEach { add(JsonPrimitive(it)) } })
    }.toString().toByteArray(Charsets.UTF_8)

    private fun rowJson(
        id: UUID,
        name: String,
        providerId: String,
        credentialKind: String = "apiKey",
        keySuffix: String = "cret",
        sortOrder: Int = 0,
        enabled: Boolean = true,
        reason: String? = null,
    ): JsonObject = buildJsonObject {
        put("id", id.toString().lowercase())
        put("name", name)
        put("providerId", providerId)
        put("credentialKind", credentialKind)
        put("keySuffix", keySuffix)
        put("sortOrder", sortOrder)
        put("enabled", enabled)
        if (reason != null) put("reason", reason)
    }

    private fun pushTransport(
        exportBody: ByteArray,
        importHandler: (ServerSyncHttpRequest) -> ServerSyncHttpResponse,
    ): FakeServerSyncTransport = FakeServerSyncTransport { request ->
        when {
            request.url.endsWith("/healthz") -> ServerSyncHttpResponse(200)
            request.url.endsWith("/api/auth/login") -> ServerSyncHttpResponse(
                statusCode = 200,
                headers = mapOf(
                    "Set-Cookie" to listOf(
                        "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}; Path=/; HttpOnly; SameSite=Lax"
                    )
                ),
            )
            request.url.contains("/api/v1/backup/export") -> ServerSyncHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = exportBody,
            )
            request.url.contains("/api/v1/backup/import") -> importHandler(request)
            else -> ServerSyncHttpResponse(404)
        }
    }

    private fun local(
        id: UUID,
        name: String,
        providerId: ProviderId,
        credentialKind: CredentialKind,
        secret: CredentialSecret?,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
        isEnabled: Boolean = true,
    ): ServerSyncLocalCredential = ServerSyncLocalCredential(
        credential = Credential(
            id = id,
            providerId = providerId,
            credentialKind = credentialKind,
            name = name,
            isEnabled = isEnabled,
            sortOrder = 0,
            metadata = metadata,
        ),
        secret = secret,
    )

    private fun serverCredentialJson(
        id: UUID,
        name: String,
        secret: String,
        providerId: String = "deepseek",
        credentialKind: String = "apiKey",
        sortOrder: Int = 0,
        metadata: Map<String, String> = emptyMap(),
    ): JsonObject = ServerSyncFixtures.credentialJson(
        id = id.toString().uppercase(),
        name = name,
        secret = secret,
        sortOrder = sortOrder,
        providerId = providerId,
        credentialKind = credentialKind,
        metadata = metadata,
    )

    private fun mainExport(): ByteArray = exportJson(
        listOf(
            serverCredentialJson(updatedId, "服务端旧名", "sk-server-old-secret", sortOrder = 0),
            serverCredentialJson(conflictId, "服务端冲突", "sk-server-conflict-secret", providerId = "glm", sortOrder = 1),
            serverCredentialJson(duplicateSourceId, "服务端已有", "sk-shared-secret", providerId = "glm", sortOrder = 2),
            serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret", sortOrder = 3),
        )
    )

    private fun mainLocalCredentials(): List<ServerSyncLocalCredential> = listOf(
        local(
            id = updatedId,
            name = "本机更新",
            providerId = ProviderId.DeepSeek,
            credentialKind = CredentialKind.ApiKey,
            secret = CredentialSecret.ApiKey("sk-local-updated-secret"),
            metadata = mapOf(
                CredentialMetadataKey.WorkspaceID to "ws-local",
                CredentialMetadataKey.Region to "cn-beijing",
            ),
        ),
        local(
            id = conflictId,
            name = "本机冲突",
            providerId = ProviderId.DeepSeek,
            credentialKind = CredentialKind.ApiKey,
            secret = CredentialSecret.ApiKey("sk-local-conflict-secret"),
        ),
        local(
            id = duplicateLocalId,
            name = "本机重复",
            providerId = ProviderId.Glm,
            credentialKind = CredentialKind.ApiKey,
            secret = CredentialSecret.ApiKey("sk-shared-secret"),
        ),
        local(
            id = newId,
            name = "本机新增",
            providerId = ProviderId.OpenCode,
            credentialKind = CredentialKind.BearerApiKey,
            secret = CredentialSecret.BearerToken("sk-local-new-secret"),
            metadata = mapOf(CredentialMetadataKey.WebsiteURL to "https://example.com"),
        ),
    )

    private fun mainPreview(): ByteArray = previewJson(
        dryRun = true,
        mode = "merge",
        added = listOf(
            rowJson(
                id = newId,
                name = "本机新增",
                providerId = "opencode",
                credentialKind = "bearerAPIKey",
                sortOrder = 2,
            )
        ),
        updated = listOf(
            rowJson(id = updatedId, name = "本机更新", providerId = "deepseek", sortOrder = 0)
        ),
        conflicts = listOf(
            rowJson(
                id = conflictId,
                name = "本机冲突",
                providerId = "deepseek",
                sortOrder = 1,
                reason = "existing credential uses provider glm",
            )
        ),
        warnings = listOf("credential ignored metadata keys: internalUnsafe"),
    )

    @Test
    fun `preparePush login sends username only when non blank`() = runTest {
        fun transport() = pushTransport(mainExport()) {
            ServerSyncHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = mainPreview(),
            )
        }
        val usernameTransport = transport()
        client(usernameTransport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            mainLocalCredentials(),
            "  alice  ",
        ).getOrThrow()
        val loginWithUsername = json.parseToJsonElement(
            String(usernameTransport.requests[1].body!!, Charsets.UTF_8)
        ).jsonObject
        assertEquals("alice", loginWithUsername["username"]!!.jsonPrimitive.content)
        assertEquals(password, loginWithUsername["password"]!!.jsonPrimitive.content)

        val blankTransport = transport()
        client(blankTransport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            mainLocalCredentials(),
        ).getOrThrow()
        val loginBlank = json.parseToJsonElement(
            String(blankTransport.requests[1].body!!, Charsets.UTF_8)
        ).jsonObject
        assertNull(loginBlank["username"])
        assertEquals(password, loginBlank["password"]!!.jsonPrimitive.content)
    }

    @Test
    fun `preparePush runs health login export dryRun and uploads raw settings with ordered credentials`() = runTest {
        val transport = pushTransport(mainExport()) { request ->
            assertTrue(request.url.contains("dryRun=true"))
            ServerSyncHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = mainPreview(),
            )
        }
        val progress = mutableListOf<ServerSyncProgress>()
        val preparation = client(transport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            mainLocalCredentials(),
        ) { progress.add(it) }.getOrThrow()

        assertEquals(
            listOf(
                ServerSyncProgress.CheckingServer,
                ServerSyncProgress.SigningIn,
                ServerSyncProgress.DownloadingCredentials,
                ServerSyncProgress.PreparingPush,
            ),
            progress,
        )
        assertEquals(4, transport.requests.size)
        assertEquals("GET", transport.requests[0].method)
        assertEquals("http://192.168.1.10:8080/healthz", transport.requests[0].url)
        assertEquals("POST", transport.requests[1].method)
        assertEquals("http://192.168.1.10:8080/api/auth/login", transport.requests[1].url)
        assertEquals("GET", transport.requests[2].method)
        assertEquals(
            "http://192.168.1.10:8080/api/v1/backup/export?mode=full",
            transport.requests[2].url,
        )
        assertEquals(
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
            transport.requests[2].headers["Cookie"],
        )

        val importRequest = transport.requests[3]
        assertEquals("POST", importRequest.method)
        assertEquals(
            "http://192.168.1.10:8080/api/v1/backup/import?dryRun=true&mode=merge",
            importRequest.url,
        )
        assertEquals("application/json", importRequest.headers["Accept"])
        assertEquals("application/json", importRequest.headers["Content-Type"])
        assertEquals(
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
            importRequest.headers["Cookie"],
        )
        assertEquals(60_000, importRequest.timeoutMillis)

        val uploadRoot = json.parseToJsonElement(String(importRequest.body!!, Charsets.UTF_8)).jsonObject
        val exportRoot = json.parseToJsonElement(String(mainExport(), Charsets.UTF_8)).jsonObject
        assertEquals(1, uploadRoot["schemaVersion"]!!.jsonPrimitive.int)
        assertTrue(uploadRoot["exportedAt"]!!.jsonPrimitive.content.isNotBlank())
        assertEquals(exportRoot["settings"], uploadRoot["settings"])
        assertEquals("keep-me", uploadRoot["settings"]!!.jsonObject["futureServerFlag"]!!.jsonPrimitive.content)
        assertEquals(
            json.parseToJsonElement("""{"flag":true,"values":[1,2]}"""),
            uploadRoot["settings"]!!.jsonObject["nestedUnknown"],
        )

        val uploadCredentials = uploadRoot["credentials"]!!.jsonArray
        assertEquals(3, uploadCredentials.size)
        assertEquals(
            listOf(updatedId, conflictId, newId),
            uploadCredentials.map { UUID.fromString(it.jsonObject["id"]!!.jsonPrimitive.content) },
        )
        assertEquals(listOf(0, 1, 2), uploadCredentials.map { it.jsonObject["sortOrder"]!!.jsonPrimitive.int })
        assertEquals(
            listOf("sk-local-updated-secret", "sk-local-conflict-secret", "sk-local-new-secret"),
            uploadCredentials.map { it.jsonObject["secret"]!!.jsonPrimitive.content },
        )
        assertEquals(
            listOf("本机更新", "本机冲突", "本机新增"),
            uploadCredentials.map { it.jsonObject["name"]!!.jsonPrimitive.content },
        )
        assertEquals(
            listOf("deepseek", "deepseek", "opencode"),
            uploadCredentials.map { it.jsonObject["providerID"]!!.jsonPrimitive.content },
        )
        assertEquals(
            listOf("apiKey", "apiKey", "bearerAPIKey"),
            uploadCredentials.map { it.jsonObject["credentialKind"]!!.jsonPrimitive.content },
        )
        assertEquals(
            mapOf("region" to "cn-beijing", "workspaceId" to "ws-local"),
            uploadCredentials[0].jsonObject["metadata"]!!.jsonObject
                .mapValues { it.value.jsonPrimitive.content },
        )
        assertTrue(uploadCredentials[1].jsonObject["metadata"]!!.jsonObject.isEmpty())
        assertEquals(
            mapOf("websiteURL" to "https://example.com"),
            uploadCredentials[2].jsonObject["metadata"]!!.jsonObject
                .mapValues { it.value.jsonPrimitive.content },
        )
        assertFalse(String(importRequest.body!!, Charsets.UTF_8).contains(duplicateLocalId.toString(), ignoreCase = true))
        assertFalse(String(importRequest.body!!, Charsets.UTF_8).contains("sk-shared-secret"))

        assertEquals(1, preparation.duplicates.size)
        val duplicate = preparation.duplicates.single()
        assertEquals(duplicateLocalId, duplicate.localID)
        assertEquals("本机重复", duplicate.name)
        assertEquals(ProviderId.Glm, duplicate.providerId)
        assertEquals("cret", duplicate.keySuffix)
        assertEquals(duplicateSourceId, duplicate.existingServerID)
        assertEquals("服务端已有", duplicate.existingServerName)
        assertEquals(listOf(updatedId, conflictId, newId), preparation.uploadCredentialIDs)
        assertEquals(
            listOf(updatedId, conflictId, duplicateSourceId, serverOnlyId),
            preparation.serverCredentials.map { it.id },
        )
        assertEquals(
            listOf("服务端旧名", "服务端冲突", "服务端已有", "服务端独有"),
            preparation.serverCredentials.map { it.name },
        )
        assertEquals(listOf("cret", "cret", "cret", "cret"), preparation.serverCredentials.map { it.keySuffix })
        assertEquals(listOf("本机新增"), preparation.serverPreview.added.map { it.name })
        assertEquals(listOf("本机更新"), preparation.serverPreview.updated.map { it.name })
        assertEquals(
            listOf("existing credential uses provider glm"),
            preparation.serverPreview.conflicts.map { it.reason },
        )
        assertEquals(
            listOf("credential ignored metadata keys: internalUnsafe"),
            preparation.serverPreview.warnings,
        )

        val appliedPreview = previewJson(
            dryRun = false,
            mode = "overwrite",
            added = listOf(
                rowJson(
                    id = newId,
                    name = "本机新增",
                    providerId = "opencode",
                    credentialKind = "bearerAPIKey",
                    sortOrder = 2,
                )
            ),
            updated = listOf(
                rowJson(id = updatedId, name = "本机更新", providerId = "deepseek", sortOrder = 0)
            ),
            conflicts = listOf(
                rowJson(
                    id = conflictId,
                    name = "本机冲突",
                    providerId = "deepseek",
                    sortOrder = 1,
                    reason = "existing credential uses provider glm",
                )
            ),
        )
        val applyTransport = pushTransport(mainExport()) { request ->
            if (request.url.contains("dryRun=true")) {
                ServerSyncHttpResponse(200, body = mainPreview())
            } else {
                ServerSyncHttpResponse(200, body = appliedPreview)
            }
        }
        val preparedForApply = client(applyTransport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            mainLocalCredentials(),
        ).getOrThrow()
        val applied = client(applyTransport)
            .applyPush(preparedForApply, ServerSyncMode.OVERWRITE)
            .getOrThrow()
        assertEquals(5, applyTransport.requests.size)
        val applyRequest = applyTransport.requests[4]
        assertEquals(
            "http://192.168.1.10:8080/api/v1/backup/import?dryRun=false&mode=overwrite",
            applyRequest.url,
        )
        assertEquals(
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
            applyRequest.headers["Cookie"],
        )
        assertTrue(applyRequest.body!!.contentEquals(preparedForApply.uploadDocumentData))
        // 两次 prepare 的 exportedAt 截断到秒，跨秒时会不同；其余字段必须与预览上传完全一致。
        val previewDocument = json.parseToJsonElement(String(importRequest.body!!, Charsets.UTF_8))
            .jsonObject.toMutableMap().apply { remove("exportedAt") }
        val appliedDocument = json.parseToJsonElement(String(applyRequest.body!!, Charsets.UTF_8))
            .jsonObject.toMutableMap().apply { remove("exportedAt") }
        assertEquals(previewDocument, appliedDocument)
        assertFalse(applied.dryRun)
        assertEquals("overwrite", applied.mode)
        assertEquals(listOf("本机新增"), applied.added.map { it.name })
        assertEquals(listOf("本机更新"), applied.updated.map { it.name })
        assertEquals(listOf("本机冲突"), applied.conflicts.map { it.name })
    }

    @Test
    fun `duplicate precheck matches same provider and secret for different UUID including access key pair`() = runTest {
        val sameId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val dupId = UUID.fromString("88888888-8888-4888-8888-888888888888")
        val otherProviderId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val dupAccessId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val otherAccessId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val serverVolcId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
        val exportBody = exportJson(
            listOf(
                serverCredentialJson(sameId, "服务端 DeepSeek", "sk-shared-secret", sortOrder = 0),
                serverCredentialJson(
                    id = serverVolcId,
                    name = "服务端火山",
                    secret = "sk-shared-ak",
                    providerId = "volcengine",
                    credentialKind = "accessKeyPair",
                    sortOrder = 1,
                    metadata = mapOf("accessKeyID" to "AKLT-server", "region" to "cn-beijing", "planType" to "coding"),
                ),
            )
        )
        val transport = pushTransport(exportBody) {
            ServerSyncHttpResponse(200, body = previewJson(dryRun = true, mode = "merge"))
        }
        val locals = listOf(
            local(sameId, "同 UUID 更新", ProviderId.DeepSeek, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-shared-secret")),
            local(dupId, "重复项", ProviderId.DeepSeek, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-shared-secret")),
            local(otherProviderId, "不同供应商", ProviderId.Glm, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-shared-secret")),
            local(
                dupAccessId,
                "重复火山",
                ProviderId.Volcengine,
                CredentialKind.AccessKeyPair,
                CredentialSecret.AccessKeyPair("AKLT-local", "sk-shared-ak"),
            ),
            local(
                otherAccessId,
                "不同火山密钥",
                ProviderId.Volcengine,
                CredentialKind.AccessKeyPair,
                CredentialSecret.AccessKeyPair("AKLT-local-2", "sk-other-ak"),
            ),
        )
        val preparation = client(transport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            locals,
        ).getOrThrow()

        assertEquals(listOf(dupId, dupAccessId), preparation.duplicates.map { it.localID })
        assertEquals(listOf(sameId, serverVolcId), preparation.duplicates.map { it.existingServerID })
        assertEquals(listOf("服务端 DeepSeek", "服务端火山"), preparation.duplicates.map { it.existingServerName })
        assertEquals(listOf("cret", "d-ak"), preparation.duplicates.map { it.keySuffix })
        assertEquals(
            listOf(sameId, otherProviderId, otherAccessId),
            preparation.uploadCredentialIDs,
        )
        val upload = json.parseToJsonElement(
            String(transport.requests[3].body!!, Charsets.UTF_8)
        ).jsonObject["credentials"]!!.jsonArray
        assertEquals(
            listOf(sameId, otherProviderId, otherAccessId),
            upload.map { UUID.fromString(it.jsonObject["id"]!!.jsonPrimitive.content) },
        )
        assertEquals(
            listOf("sk-shared-secret", "sk-shared-secret", "sk-other-ak"),
            upload.map { it.jsonObject["secret"]!!.jsonPrimitive.content },
        )
        val accessPair = upload[2].jsonObject
        assertEquals("AKLT-local-2", accessPair["metadata"]!!.jsonObject["accessKeyID"]!!.jsonPrimitive.content)
    }

    @Test
    fun `all local credentials duplicates skips import and applyPush rejects without sending`() = runTest {
        val serverId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
        val localId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
        val exportBody = exportJson(
            listOf(serverCredentialJson(serverId, "服务端已有", "sk-shared-secret", providerId = "glm"))
        )
        val transport = pushTransport(exportBody) { error("should not call import") }
        val preparation = client(transport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            listOf(
                local(localId, "本机重复", ProviderId.Glm, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-shared-secret"))
            ),
        ).getOrThrow()

        assertEquals(3, transport.requests.size)
        assertTrue(preparation.uploadCredentialIDs.isEmpty())
        assertEquals(1, preparation.duplicates.size)
        assertTrue(preparation.uploadDocumentData.isEmpty())
        assertTrue(preparation.serverPreview.added.isEmpty())
        assertTrue(preparation.serverPreview.updated.isEmpty())
        assertTrue(preparation.serverPreview.conflicts.isEmpty())

        val plan = ServerSyncPushPlanner.makePlan(preparation, ServerSyncMode.MERGE)
        assertFalse(plan.canApply)
        assertEquals(1, plan.rows.size)
        assertEquals("重复跳过", plan.rows.single().action.title)
        assertEquals(1, plan.counts.skippedDuplicate)
        assertEquals(0, plan.counts.uploadTotal)
        assertEquals(listOf(serverId), plan.serverOnly.map { it.id })

        val failure = client(transport).applyPush(preparation, ServerSyncMode.MERGE).exceptionOrNull()
        assertEquals(ServerSyncFailure.PushRejected, failure)
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun `push document exceeding size limit fails with backupTooLarge before import`() = runTest {
        val exportBody = exportJson(
            listOf(serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret"))
        )
        val transport = pushTransport(exportBody) { error("should not call import") }
        val failure = client(transport, pushSizeLimit = 64).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            listOf(
                local(
                    id = newId,
                    name = "本机新增",
                    providerId = ProviderId.DeepSeek,
                    credentialKind = CredentialKind.ApiKey,
                    secret = CredentialSecret.ApiKey("sk-" + "x".repeat(200)),
                )
            ),
        ).exceptionOrNull()
        assertEquals(ServerSyncFailure.BackupTooLarge, failure)
        assertTrue((failure as ServerSyncFailure).userMessage.contains("10 MB"))
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun `export without settings or invalid local credentials fail without import`() = runTest {
        val exportNoSettings = exportJson(
            listOf(serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret")),
            settings = null,
        )
        val noSettingsTransport = pushTransport(exportNoSettings) { error("should not call import") }
        val noSettingsFailure = client(noSettingsTransport).preparePush(
            ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            password,
            mainLocalCredentials(),
        ).exceptionOrNull()
        assertEquals(ServerSyncFailure.InvalidResponse, noSettingsFailure)
        assertEquals(3, noSettingsTransport.requests.size)

        val exportBody = exportJson(
            listOf(serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret"))
        )
        val invalidLocals = listOf(
            listOf(
                local(newId, "缺密钥", ProviderId.DeepSeek, CredentialKind.ApiKey, null)
            ),
            listOf(
                local(newId, "空密钥", ProviderId.DeepSeek, CredentialKind.ApiKey, CredentialSecret.ApiKey("   "))
            ),
            listOf(
                local(newId, "重复 UUID 1", ProviderId.DeepSeek, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-a")),
                local(newId, "重复 UUID 2", ProviderId.DeepSeek, CredentialKind.ApiKey, CredentialSecret.ApiKey("sk-b")),
            ),
            listOf(
                local(
                    newId,
                    "类型不匹配",
                    ProviderId.DeepSeek,
                    CredentialKind.ApiKey,
                    CredentialSecret.BearerToken("sk-mismatch"),
                )
            ),
            listOf(
                local(
                    newId,
                    "缺 accessKeyID",
                    ProviderId.Volcengine,
                    CredentialKind.AccessKeyPair,
                    CredentialSecret.AccessKeyPair("", "sk-access"),
                )
            ),
        )
        for (locals in invalidLocals) {
            val transport = pushTransport(exportBody) { error("should not call import") }
            val failure = client(transport).preparePush(
                ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
                password,
                locals,
            ).exceptionOrNull()
            assertEquals(ServerSyncFailure.LocalCredentialUnavailable, failure)
            assertFalse((failure as ServerSyncFailure).userMessage.contains("sk-"))
            assertEquals(3, transport.requests.size)
        }
    }

    @Test
    fun `import error responses map to readable failures without leaking secrets`() = runTest {
        val exportBody = exportJson(
            listOf(serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret"))
        )
        val locals = listOf(
            local(
                newId,
                "本机新增",
                ProviderId.DeepSeek,
                CredentialKind.ApiKey,
                CredentialSecret.ApiKey("sk-local-new-secret"),
            )
        )
        data class Scenario(
            val name: String,
            val status: Int,
            val body: ByteArray,
            val expected: ServerSyncFailure,
            val expectedText: String,
            val retryAfter: String? = null,
        )
        fun errorBody(code: String, message: String): ByteArray =
            """{"error":{"code":"$code","message":"$message"}}""".toByteArray()

        val scenarios = listOf(
            Scenario("invalid_json", 400, errorBody("invalid_json", "bad json ${ServerSyncFixtures.SECRET_MARKER}"), ServerSyncFailure.PushRejected, "拒绝"),
            Scenario(
                "invalid_credential unsupported provider",
                400,
                errorBody("invalid_credential", "credential ${ServerSyncFixtures.SECRET_MARKER} has an unsupported providerID"),
                ServerSyncFailure.UnsupportedServer,
                "服务端版本不支持",
            ),
            Scenario(
                "invalid_credential unsupported kind",
                400,
                errorBody("invalid_credential", "credential has an unsupported credentialKind"),
                ServerSyncFailure.UnsupportedServer,
                "请先升级 MyToken Docker 服务端",
            ),
            Scenario(
                "invalid_credential invalid name",
                400,
                errorBody("invalid_credential", "credential has an invalid name"),
                ServerSyncFailure.PushRejected,
                "请先升级 MyToken Docker 服务端",
            ),
            Scenario("duplicate_credential_id", 400, errorBody("duplicate_credential_id", "duplicated ${ServerSyncFixtures.SECRET_MARKER}"), ServerSyncFailure.PushRejected, "拒绝"),
            Scenario("unsupported_schema", 400, errorBody("unsupported_schema", "unsupported schemaVersion"), ServerSyncFailure.UnsupportedServer, "服务端版本不支持"),
            Scenario("invalid_settings", 400, errorBody("invalid_settings", "invalid settings"), ServerSyncFailure.UnsupportedServer, "请先升级 MyToken Docker 服务端"),
            Scenario("no_credentials", 400, errorBody("no_credentials", "backup contains no credentials"), ServerSyncFailure.PushRejected, "拒绝"),
            Scenario("backup_too_large 400", 400, errorBody("backup_too_large", "too large ${ServerSyncFixtures.SECRET_MARKER}"), ServerSyncFailure.BackupTooLarge, "10 MB"),
            Scenario("backup_too_large 413", 413, errorBody("backup_too_large", "backup exceeds 10 MiB ${ServerSyncFixtures.SECRET_MARKER}"), ServerSyncFailure.BackupTooLarge, "10 MB"),
            Scenario("unauthorized 401", 401, errorBody("unauthorized", "session ${ServerSyncFixtures.SECRET_MARKER}"), ServerSyncFailure.SessionExpired, "会话"),
            Scenario("forbidden 403", 403, ByteArray(0), ServerSyncFailure.SessionExpired, "会话"),
            Scenario("not found 404", 404, ByteArray(0), ServerSyncFailure.UnsupportedServer, "请先升级 MyToken Docker 服务端"),
            Scenario("locked 429", 429, errorBody("locked", "too many"), ServerSyncFailure.Locked(30), "锁定", retryAfter = "30"),
            Scenario("server error 500", 500, "boom ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(), ServerSyncFailure.ServerError(500), "500"),
            Scenario("server error 409", 409, "conflict ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(), ServerSyncFailure.ServerError(409), "409"),
            Scenario("invalid response json", 200, "not-json ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(), ServerSyncFailure.InvalidResponse, "数据无效"),
            Scenario("invalid response dryRun flag", 200, previewJson(dryRun = false, mode = "merge"), ServerSyncFailure.InvalidResponse, "数据无效"),
            Scenario("invalid response mode", 200, previewJson(dryRun = true, mode = "overwrite"), ServerSyncFailure.InvalidResponse, "数据无效"),
        )
        val secrets = listOf(
            password,
            ServerSyncFixtures.SESSION_TOKEN,
            ServerSyncFixtures.SECRET_MARKER,
            "sk-local-new-secret",
            "sk-server-only-secret",
        )
        for (scenario in scenarios) {
            val transport = pushTransport(exportBody) {
                ServerSyncHttpResponse(
                    statusCode = scenario.status,
                    headers = scenario.retryAfter?.let { mapOf("Retry-After" to listOf(it)) } ?: emptyMap(),
                    body = scenario.body,
                )
            }
            val result = client(transport).preparePush(
                ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
                password,
                locals,
            )
            assertTrue("场景 ${scenario.name} 应失败", result.isFailure)
            val failure = result.exceptionOrNull() as ServerSyncFailure
            assertEquals("场景 ${scenario.name} 映射错误", scenario.expected, failure)
            val text = "${failure.userMessage} $failure"
            assertTrue(
                "场景 ${scenario.name} 文案应包含「${scenario.expectedText}」，实际：$text",
                text.contains(scenario.expectedText),
            )
            for (secret in secrets) {
                assertFalse("场景 ${scenario.name} 错误文案泄露敏感内容", text.contains(secret))
            }
        }
    }

    @Test
    fun `apply push errors reuse session cookie and map codes`() = runTest {
        val exportBody = exportJson(
            listOf(serverCredentialJson(serverOnlyId, "服务端独有", "sk-server-only-secret"))
        )
        val locals = listOf(
            local(
                newId,
                "本机新增",
                ProviderId.DeepSeek,
                CredentialKind.ApiKey,
                CredentialSecret.ApiKey("sk-local-new-secret"),
            )
        )
        data class Scenario(
            val name: String,
            val status: Int,
            val body: ByteArray,
            val expected: ServerSyncFailure,
            val expectedText: String,
        )
        fun errorBody(code: String, message: String): ByteArray =
            """{"error":{"code":"$code","message":"$message"}}""".toByteArray()
        val scenarios = listOf(
            Scenario("apply 401", 401, ByteArray(0), ServerSyncFailure.SessionExpired, "会话"),
            Scenario("apply 413", 413, errorBody("backup_too_large", "too large"), ServerSyncFailure.BackupTooLarge, "10 MB"),
            Scenario(
                "apply 400 unsupported provider",
                400,
                errorBody("invalid_credential", "credential has an unsupported providerID"),
                ServerSyncFailure.UnsupportedServer,
                "服务端版本不支持",
            ),
            Scenario("apply 404", 404, ByteArray(0), ServerSyncFailure.UnsupportedServer, "请先升级 MyToken Docker 服务端"),
            Scenario("apply 429", 429, ByteArray(0), ServerSyncFailure.Locked(null), "锁定"),
            Scenario("apply 500", 500, "boom ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(), ServerSyncFailure.ServerError(500), "500"),
            Scenario("apply invalid response", 200, previewJson(dryRun = true, mode = "merge"), ServerSyncFailure.InvalidResponse, "数据无效"),
        )
        for (scenario in scenarios) {
            val transport = pushTransport(exportBody) { request ->
                if (request.url.contains("dryRun=true")) {
                    ServerSyncHttpResponse(200, body = previewJson(dryRun = true, mode = "merge"))
                } else {
                    ServerSyncHttpResponse(statusCode = scenario.status, body = scenario.body)
                }
            }
            val preparation = client(transport).preparePush(
                ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
                password,
                locals,
            ).getOrThrow()
            val result = client(transport).applyPush(preparation, ServerSyncMode.MERGE)
            val failure = result.exceptionOrNull() as ServerSyncFailure
            assertEquals("场景 ${scenario.name} 映射错误", scenario.expected, failure)
            assertTrue(failure.userMessage.contains(scenario.expectedText))
            val text = "${failure.userMessage} $failure"
            for (secret in listOf(password, ServerSyncFixtures.SESSION_TOKEN, ServerSyncFixtures.SECRET_MARKER, "sk-local-new-secret")) {
                assertFalse("场景 ${scenario.name} 错误文案泄露敏感内容", text.contains(secret))
            }
            val applyRequest = transport.requests.last()
            assertEquals(
                "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
                applyRequest.headers["Cookie"],
            )
        }
    }

    @Test
    fun `applyPush rejects without upload credentials and preparation toString redacts cookie`() = runTest {
        val preparation = ServerSyncPushPreparation(
            address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            serverCredentials = emptyList(),
            duplicates = emptyList(),
            uploadCredentialIDs = emptyList(),
            serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
            uploadDocumentData = ByteArray(0),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
        val transport = FakeServerSyncTransport { error("should not send request") }
        val failure = client(transport).applyPush(preparation, ServerSyncMode.MERGE).exceptionOrNull()
        assertEquals(ServerSyncFailure.PushRejected, failure)
        assertTrue(transport.requests.isEmpty())
        assertNotNull(preparation.toString())
        assertFalse(preparation.toString().contains(ServerSyncFixtures.SESSION_TOKEN))
    }
}
