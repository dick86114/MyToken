package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerSyncClientTest {

    private val credentialId = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d")

    private fun client(
        transport: ServerSyncTransport,
        exportSizeLimit: Int = ServerSyncClient.DEFAULT_EXPORT_SIZE_LIMIT,
        healthSizeLimit: Int = ServerSyncClient.DEFAULT_HEALTH_SIZE_LIMIT,
        loginSizeLimit: Int = ServerSyncClient.DEFAULT_LOGIN_SIZE_LIMIT,
    ) = ServerSyncClient(transport, exportSizeLimit, healthSizeLimit, loginSizeLimit)

    private fun backupBytes(
        credentials: List<kotlinx.serialization.json.JsonObject> = listOf(
            ServerSyncFixtures.credentialJson(
                id = credentialId.toString().uppercase(),
                name = "主力",
                secret = "sk-main-secret",
                sortOrder = 0,
                providerId = "deepseek",
                credentialKind = "apiKey",
                metadata = mapOf(
                    "baseURL" to "https://api.example.com/v1",
                    "unknownKey" to "filtered-out",
                ),
            )
        ),
        schemaVersion: Int = 1,
    ): ByteArray = ServerSyncFixtures.backupJson(credentials, schemaVersion = schemaVersion)

    private suspend fun expectFailure(result: Result<ServerSyncBackup>): ServerSyncFailure {
        assertTrue("expected failure but was $result", result.isFailure)
        return result.exceptionOrNull() as ServerSyncFailure
    }

    @Test
    fun `login cookie is captured in memory and sent on export`() = runTest {
        val transport = ServerSyncFixtures.successTransport(backupBytes())
        val progress = mutableListOf<ServerSyncProgress>()

        val backup = client(transport)
            .fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD) { progress.add(it) }
            .getOrThrow()

        assertEquals(1, backup.credentials.size)
        val credential = backup.credentials.single()
        assertEquals(credentialId, credential.id)
        assertEquals("主力", credential.name)
        assertEquals(ProviderId.DeepSeek, credential.providerId)
        assertEquals(CredentialKind.ApiKey, credential.credentialKind)
        assertEquals("sk-main-secret", credential.secret)
        assertEquals(
            mapOf(CredentialMetadataKey.BaseURL to "https://api.example.com/v1"),
            credential.metadata,
        )
        assertEquals(
            listOf(
                ServerSyncProgress.CheckingServer,
                ServerSyncProgress.SigningIn,
                ServerSyncProgress.DownloadingCredentials,
            ),
            progress,
        )

        assertEquals(3, transport.requests.size)
        val health = transport.requests[0]
        assertEquals("GET", health.method)
        assertEquals("http://192.168.1.10:8080/healthz", health.url)
        assertTrue(health.headers.keys.none { it.equals("Cookie", ignoreCase = true) })

        val login = transport.requests[1]
        assertEquals("POST", login.method)
        assertEquals("http://192.168.1.10:8080/api/auth/login", login.url)
        assertEquals("application/json", login.headers["Accept"])
        assertEquals("application/json", login.headers["Content-Type"])
        assertTrue(login.headers.keys.none { it.equals("Cookie", ignoreCase = true) })
        val loginJson = Json.parseToJsonElement(String(login.body!!, Charsets.UTF_8)).jsonObject
        assertEquals(
            ServerSyncFixtures.PASSWORD,
            loginJson["password"]!!.jsonPrimitive.content,
        )

        val export = transport.requests[2]
        assertEquals("GET", export.method)
        assertEquals(
            "http://192.168.1.10:8080/api/v1/backup/export?mode=full",
            export.url,
        )
        assertEquals("application/json", export.headers["Accept"])
        assertEquals(
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
            export.headers["Cookie"],
        )
        assertEquals(
            listOf(
                ServerSyncClient.DEFAULT_HEALTH_SIZE_LIMIT,
                ServerSyncClient.DEFAULT_LOGIN_SIZE_LIMIT,
                ServerSyncClient.DEFAULT_EXPORT_SIZE_LIMIT,
            ),
            transport.limits,
        )
        assertFalse(export.toString().contains(ServerSyncFixtures.SESSION_TOKEN))
        assertFalse(login.toString().contains(ServerSyncFixtures.PASSWORD))
    }

    @Test
    fun `extracts session cookie from multiple or combined set-cookie headers`() = runTest {
        val combined = listOf(
            "other=1; Path=/",
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}; Path=/; HttpOnly",
        )
        val transport = ServerSyncFixtures.successTransport(
            backupBytes(),
            loginHeaders = combined,
        )
        val backup = client(transport).fetchBackup(
            ServerSyncFixtures.ADDRESS,
            ServerSyncFixtures.PASSWORD,
        )
        assertTrue(backup.isSuccess)
        assertEquals(
            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}",
            transport.requests.last().headers["Cookie"],
        )
    }

    @Test
    fun `parses access key pair with accessKeyID metadata and filters unknown metadata`() = runTest {
        val akId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val transport = ServerSyncFixtures.successTransport(
            ServerSyncFixtures.backupJson(
                listOf(
                    ServerSyncFixtures.accessKeyPairJson(
                        id = akId.toString().uppercase(),
                        name = "Volc Key",
                        secretAccessKey = "sk-secret-access",
                        accessKeyId = "AKLT-test-id",
                    )
                )
            )
        )
        val credential = client(transport)
            .fetchBackup("https://mytoken.example.com", "pw")
            .getOrThrow()
            .credentials
            .single()
        assertEquals(CredentialKind.AccessKeyPair, credential.credentialKind)
        assertEquals("AKLT-test-id", credential.accessKeyId)
        assertEquals(
            CredentialSecret.AccessKeyPair("AKLT-test-id", "sk-secret-access"),
            credential.toSecret(),
        )
        assertEquals(
            mapOf(CredentialMetadataKey.Region to "cn-beijing"),
            credential.metadata,
        )
        assertEquals(
            "https://mytoken.example.com/api/v1/backup/export?mode=full",
            transport.requests.last().url,
        )
    }

    @Test
    fun `rejects invalid address without sending any request`() = runTest {
        val transport = FakeServerSyncTransport { error("should not send request") }
        val result = client(transport).fetchBackup("ftp://host", "pw")
        val failure = expectFailure(result)
        assertEquals(ServerSyncFailure.InvalidAddress, failure)
        assertTrue(failure.userMessage.contains("地址"))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun `health check failure maps to unreachable and stops before login`() = runTest {
        val transport = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) ServerSyncHttpResponse(503) else error("unexpected")
        }
        val failure = expectFailure(
            client(transport).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.Unreachable, failure)
        assertTrue(failure.userMessage.contains("无法连接"))
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `health too large maps to unreachable`() = runTest {
        val transport = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200, body = ByteArray(2_000))
            } else {
                error("unexpected")
            }
        }
        val failure = expectFailure(
            client(transport, healthSizeLimit = 128)
                .fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.Unreachable, failure)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `login 401 maps to invalid password without leaking password or body`() = runTest {
        val transport = FakeServerSyncTransport { request ->
            when {
                request.url.endsWith("/healthz") -> ServerSyncHttpResponse(200)
                else -> ServerSyncHttpResponse(
                    statusCode = 401,
                    body = """{"error":{"code":"invalid_credentials","message":"bad ${ServerSyncFixtures.PASSWORD}"}}"""
                        .toByteArray(),
                )
            }
        }
        val failure = expectFailure(
            client(transport).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.InvalidPassword, failure)
        val text = "${failure.userMessage} $failure"
        assertTrue(text.contains("管理员密码错误"))
        assertFalse(text.contains(ServerSyncFixtures.PASSWORD))
        assertFalse(text.contains("bad "))
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `login 429 locked parses retry after header`() = runTest {
        val body = """{"error":{"code":"locked","message":"too many attempts"}}""".toByteArray()
        val withHeader = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(
                    statusCode = 429,
                    headers = mapOf("Retry-After" to listOf("125")),
                    body = body,
                )
            }
        }
        val locked = expectFailure(
            client(withHeader).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.Locked(125), locked)
        assertTrue(locked.userMessage.contains("锁定"))
        assertTrue(locked.userMessage.contains("3 分钟"))
        assertFalse(locked.userMessage.contains(ServerSyncFixtures.PASSWORD))

        val withoutHeader = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(statusCode = 429, body = body)
            }
        }
        val lockedNoTime = expectFailure(
            client(withoutHeader).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.Locked(null), lockedNoTime)
        assertTrue(lockedNoTime.userMessage.contains("稍后重试"))
    }

    @Test
    fun `login sends username only when non blank`() = runTest {
        val usernameTransport = ServerSyncFixtures.successTransport(backupBytes())
        client(usernameTransport)
            .fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD, "  alice  ")
            .getOrThrow()
        val loginWithUsername = usernameTransport.requests[1]
        val usernameJson = Json.parseToJsonElement(
            String(loginWithUsername.body!!, Charsets.UTF_8)
        ).jsonObject
        assertEquals("alice", usernameJson["username"]!!.jsonPrimitive.content)
        assertEquals(
            ServerSyncFixtures.PASSWORD,
            usernameJson["password"]!!.jsonPrimitive.content,
        )
        assertFalse(loginWithUsername.toString().contains(ServerSyncFixtures.PASSWORD))

        val blankTransport = ServerSyncFixtures.successTransport(backupBytes())
        client(blankTransport)
            .fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD, "   ")
            .getOrThrow()
        val blankJson = Json.parseToJsonElement(
            String(blankTransport.requests[1].body!!, Charsets.UTF_8)
        ).jsonObject
        assertNull(blankJson["username"])
        assertEquals(
            ServerSyncFixtures.PASSWORD,
            blankJson["password"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `login 400 username required maps to username required without leaking input`() = runTest {
        val transport = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(
                    statusCode = 400,
                    body = """{"error":{"code":"username_required","message":"需要 ${ServerSyncFixtures.PASSWORD}"}}"""
                        .toByteArray(),
                )
            }
        }
        val failure = expectFailure(
            client(transport).fetchBackup(
                ServerSyncFixtures.ADDRESS,
                ServerSyncFixtures.PASSWORD,
                "alice",
            )
        )
        assertEquals(ServerSyncFailure.UsernameRequired, failure)
        assertEquals("服务端已启用多账号，请填写用户名", failure.userMessage)
        val text = "${failure.userMessage} $failure"
        assertFalse(text.contains(ServerSyncFixtures.PASSWORD))
        assertFalse(text.contains("alice"))
        assertEquals(2, transport.requests.size)

        val otherTransport = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(
                    statusCode = 400,
                    body = """{"error":{"code":"invalid_request","message":"x"}}""".toByteArray(),
                )
            }
        }
        assertEquals(
            ServerSyncFailure.ServerError(400),
            expectFailure(
                client(otherTransport).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
            ),
        )
    }

    @Test
    fun `login 403 account disabled maps to account disabled and other 403 to server error`() = runTest {
        fun transport(code: String) = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(
                    statusCode = 403,
                    body = """{"error":{"code":"$code","message":"blocked ${ServerSyncFixtures.PASSWORD}"}}"""
                        .toByteArray(),
                )
            }
        }
        val disabledTransport = transport("account_disabled")
        val disabled = expectFailure(
            client(disabledTransport).fetchBackup(
                ServerSyncFixtures.ADDRESS,
                ServerSyncFixtures.PASSWORD,
                "alice",
            )
        )
        assertEquals(ServerSyncFailure.AccountDisabled, disabled)
        assertTrue(disabled.userMessage.contains("禁用"))
        val text = "${disabled.userMessage} $disabled"
        assertFalse(text.contains(ServerSyncFixtures.PASSWORD))
        assertFalse(text.contains("alice"))
        assertEquals(2, disabledTransport.requests.size)

        val other = expectFailure(
            client(transport("forbidden")).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.ServerError(403), other)
    }

    @Test
    fun `login 409 setup required and other 409`() = runTest {
        fun transport(code: String) = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) {
                ServerSyncHttpResponse(200)
            } else {
                ServerSyncHttpResponse(
                    statusCode = 409,
                    body = """{"error":{"code":"$code","message":"x"}}""".toByteArray(),
                )
            }
        }
        val setup = expectFailure(
            client(transport("setup_required")).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.SetupRequired, setup)
        assertTrue(setup.userMessage.contains("初始化"))

        val other = expectFailure(
            client(transport("other_conflict")).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.ServerError(409), other)
    }

    @Test
    fun `login 404 maps unsupported server and 5xx maps server error without body`() = runTest {
        val notFound = FakeServerSyncTransport { request ->
            if (request.url.endsWith("/healthz")) ServerSyncHttpResponse(200) else ServerSyncHttpResponse(404)
        }
        assertEquals(
            ServerSyncFailure.UnsupportedServer,
            expectFailure(client(notFound).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )

        val serverError = FakeServerSyncTransport { request ->
            when {
                request.url.endsWith("/healthz") -> ServerSyncHttpResponse(200)
                else -> ServerSyncHttpResponse(
                    statusCode = 503,
                    body = "login failed ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(),
                )
            }
        }
        val failure = expectFailure(
            client(serverError).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.ServerError(503), failure)
        assertTrue(failure.userMessage.contains("503"))
        val text = "${failure.userMessage} $failure"
        assertFalse(text.contains(ServerSyncFixtures.SECRET_MARKER))
        assertFalse(text.contains(ServerSyncFixtures.PASSWORD))
    }

    @Test
    fun `login without session cookie is invalid response`() = runTest {
        val transport = ServerSyncFixtures.successTransport(
            backupBytes(),
            loginHeaders = listOf("other_cookie=value; Path=/"),
        )
        val failure = expectFailure(
            client(transport).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.InvalidResponse, failure)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `login response too large maps to invalid response`() = runTest {
        val transport = ServerSyncFixtures.successTransport(backupBytes())
        val failure = expectFailure(
            client(transport, loginSizeLimit = 4)
                .fetchBackup(ServerSyncFixtures.ADDRESS, "pw")
        )
        assertEquals(ServerSyncFailure.InvalidResponse, failure)
    }

    @Test
    fun `export 401 and 403 map to session expired`() = runTest {
        for (status in listOf(401, 403)) {
            val transport = ServerSyncFixtures.successTransport(backupBytes(), exportStatus = status)
            val failure = expectFailure(
                client(transport).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
            )
            assertEquals(ServerSyncFailure.SessionExpired, failure)
            val text = "${failure.userMessage} $failure"
            assertTrue(text.contains("会话"))
            assertFalse(text.contains(ServerSyncFixtures.SESSION_TOKEN))
            assertEquals(3, transport.requests.size)
        }
    }

    @Test
    fun `export 404 maps to unsupported server and 500 to server error`() = runTest {
        val notFound = ServerSyncFixtures.successTransport(backupBytes(), exportStatus = 404)
        assertEquals(
            ServerSyncFailure.UnsupportedServer,
            expectFailure(client(notFound).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )

        val failing = FakeServerSyncTransport { request ->
            when {
                request.url.endsWith("/healthz") -> ServerSyncHttpResponse(200)
                request.url.endsWith("/api/auth/login") -> ServerSyncHttpResponse(
                    200,
                    headers = mapOf(
                        "Set-Cookie" to listOf(
                            "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}; Path=/"
                        )
                    ),
                )
                else -> ServerSyncHttpResponse(
                    statusCode = 500,
                    body = "boom ${ServerSyncFixtures.SECRET_MARKER}".toByteArray(),
                )
            }
        }
        val failure = expectFailure(
            client(failing).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.ServerError(500), failure)
        assertFalse(failure.userMessage.contains(ServerSyncFixtures.SECRET_MARKER))
        assertFalse(failure.userMessage.contains(ServerSyncFixtures.SESSION_TOKEN))
    }

    @Test
    fun `export response exceeding limit aborts with response too large`() = runTest {
        val transport = ServerSyncFixtures.successTransport(backupBytes())
        val failure = expectFailure(
            client(transport, exportSizeLimit = 64)
                .fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
        )
        assertEquals(ServerSyncFailure.ResponseTooLarge, failure)
        assertTrue(failure.userMessage.contains("超过大小限制"))
        assertEquals(
            ServerSyncClient.DEFAULT_EXPORT_SIZE_LIMIT,
            10 * 1024 * 1024,
        )
    }

    @Test
    fun `transport timeout and unreachable map to corresponding failures`() = runTest {
        val timeout = FakeServerSyncTransport {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.TIMEOUT)
        }
        assertEquals(
            ServerSyncFailure.Timeout,
            expectFailure(client(timeout).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )

        val socketTimeout = FakeServerSyncTransport { throw SocketTimeoutException("slow") }
        assertEquals(
            ServerSyncFailure.Timeout,
            expectFailure(client(socketTimeout).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )

        val ioFailure = FakeServerSyncTransport { throw IOException("refused") }
        assertEquals(
            ServerSyncFailure.Unreachable,
            expectFailure(client(ioFailure).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )

        val transportFailure = FakeServerSyncTransport {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.UNREACHABLE)
        }
        assertEquals(
            ServerSyncFailure.Unreachable,
            expectFailure(client(transportFailure).fetchBackup(ServerSyncFixtures.ADDRESS, "pw")),
        )
    }

    @Test
    fun `invalid export payloads map to invalid response or unsupported server`() = runTest {
        suspend fun failureFor(body: ByteArray, schemaVersion: Int? = null): ServerSyncFailure {
            val transport = ServerSyncFixtures.successTransport(body)
            return expectFailure(
                client(transport).fetchBackup(ServerSyncFixtures.ADDRESS, ServerSyncFixtures.PASSWORD)
            )
        }

        // non-JSON and malformed schema
        val nonJson = failureFor("not-json-${ServerSyncFixtures.SECRET_MARKER}".toByteArray())
        assertEquals(ServerSyncFailure.InvalidResponse, nonJson)
        assertFalse(nonJson.userMessage.contains(ServerSyncFixtures.SECRET_MARKER))

        val malformed = failureFor("""{"schemaVersion":1}""".toByteArray())
        assertEquals(ServerSyncFailure.InvalidResponse, malformed)

        val missingSchema = failureFor("""{"credentials":[]}""".toByteArray())
        assertEquals(ServerSyncFailure.InvalidResponse, missingSchema)

        // unsupported schema version
        val schema2 = failureFor(backupBytes(schemaVersion = 2))
        assertEquals(ServerSyncFailure.UnsupportedServer, schema2)

        // duplicate UUID (case-insensitive)
        val duplicateId = UUID.randomUUID()
        val dup = failureFor(
            backupBytes(
                listOf(
                    ServerSyncFixtures.credentialJson(
                        id = duplicateId.toString().uppercase(),
                        secret = "key-1",
                    ),
                    ServerSyncFixtures.credentialJson(
                        id = duplicateId.toString().lowercase(),
                        secret = "key-2",
                    ),
                )
            )
        )
        assertEquals(ServerSyncFailure.InvalidResponse, dup)

        // non-canonical UUID
        val badUuid = failureFor(
            backupBytes(
                listOf(ServerSyncFixtures.credentialJson(id = "1-1-1-1-1"))
            )
        )
        assertEquals(ServerSyncFailure.InvalidResponse, badUuid)

        // unknown provider
        val unknownProvider = failureFor(
            backupBytes(
                listOf(ServerSyncFixtures.credentialJson(providerId = "not-a-provider"))
            )
        )
        assertEquals(ServerSyncFailure.UnsupportedServer, unknownProvider)

        // invalid kind / empty name / empty secret / missing accessKeyID
        assertEquals(
            ServerSyncFailure.InvalidResponse,
            failureFor(backupBytes(listOf(ServerSyncFixtures.credentialJson(credentialKind = "weird")))),
        )
        assertEquals(
            ServerSyncFailure.InvalidResponse,
            failureFor(backupBytes(listOf(ServerSyncFixtures.credentialJson(name = "   ")))),
        )
        assertEquals(
            ServerSyncFailure.InvalidResponse,
            failureFor(backupBytes(listOf(ServerSyncFixtures.credentialJson(secret = " ")))),
        )
        val missingAk = failureFor(
            backupBytes(
                listOf(
                    ServerSyncFixtures.credentialJson(
                        providerId = "volcengine",
                        credentialKind = "accessKeyPair",
                        secret = "sk",
                        metadata = mapOf("region" to "cn-beijing"),
                    )
                )
            )
        )
        assertEquals(ServerSyncFailure.InvalidResponse, missingAk)
    }

    @Test
    fun `error messages never contain password secret marker or session token`() = runTest {
        val secrets = listOf(
            ServerSyncFixtures.PASSWORD,
            ServerSyncFixtures.SECRET_MARKER,
            ServerSyncFixtures.SESSION_TOKEN,
        )
        val scenarios = listOf(
            Triple(401, 200, "invalid ${ServerSyncFixtures.PASSWORD}"),
            Triple(500, 200, "login error ${ServerSyncFixtures.PASSWORD} ${ServerSyncFixtures.SECRET_MARKER}"),
            Triple(200, 500, "export error ${ServerSyncFixtures.SECRET_MARKER}"),
            Triple(200, 200, "not json ${ServerSyncFixtures.SECRET_MARKER}"),
        )
        for ((loginStatus, exportStatus, bodyText) in scenarios) {
            val transport = FakeServerSyncTransport { request ->
                when {
                    request.url.endsWith("/healthz") -> ServerSyncHttpResponse(200)
                    request.url.endsWith("/api/auth/login") -> ServerSyncHttpResponse(
                        statusCode = loginStatus,
                        headers = if (loginStatus == 200) {
                            mapOf(
                                "Set-Cookie" to listOf(
                                    "mytoken_session=${ServerSyncFixtures.SESSION_TOKEN}; Path=/"
                                )
                            )
                        } else {
                            emptyMap()
                        },
                        body = bodyText.toByteArray(),
                    )
                    else -> ServerSyncHttpResponse(
                        statusCode = exportStatus,
                        body = bodyText.toByteArray(),
                    )
                }
            }
            val result = client(transport).fetchBackup(
                ServerSyncFixtures.ADDRESS,
                ServerSyncFixtures.PASSWORD,
            )
            val failure = expectFailure(result)
            val text = "${failure.userMessage} $failure"
            for (secret in secrets) {
                assertFalse("错误文案泄露敏感内容", text.contains(secret))
            }
        }
    }

    @Test
    fun `credential toString redacts secret`() {
        val credential = ServerSyncFixtures.credential(secret = ServerSyncFixtures.SECRET_MARKER)
        assertNotNull(credential)
        assertFalse(credential.toString().contains(ServerSyncFixtures.SECRET_MARKER))
        assertTrue(credential.toString().contains("<redacted>"))
    }
}
