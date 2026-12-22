package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.core.ui.MyTokenLayoutMode
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1800dp")
class ServerSyncScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val updatedId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val addedId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val conflictId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val duplicateId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val localOnlyId = UUID.fromString("55555555-5555-4555-8555-555555555555")

    private fun mergePlan(): ServerSyncPlan {
        val updated = ServerSyncFixtures.credential(
            id = updatedId,
            name = "服务端主力",
            secret = "server-secret-updated",
            sortOrder = 0,
            providerId = ProviderId.DeepSeek,
        )
        val added = ServerSyncFixtures.credential(
            id = addedId,
            name = "服务端新增",
            secret = "server-secret-added",
            sortOrder = 1,
            providerId = ProviderId.OpenDesign,
            credentialKind = CredentialKind.BearerApiKey,
        )
        val conflict = ServerSyncFixtures.credential(
            id = conflictId,
            name = "服务端冲突",
            secret = "server-secret-conflict",
            sortOrder = 2,
            providerId = ProviderId.Glm,
        )
        val duplicate = ServerSyncFixtures.credential(
            id = duplicateId,
            name = "服务端重复",
            secret = "server-secret-duplicate",
            sortOrder = 3,
            providerId = ProviderId.Glm,
        )
        val localOnly = ServerSyncFixtures.localCredential(
            id = localOnlyId,
            name = "仅本地保留",
            sortOrder = 1,
            providerId = ProviderId.Glm,
        )
        return ServerSyncPlan(
            mode = ServerSyncMode.MERGE,
            items = listOf(
                ServerSyncPlanItem(updated, ServerSyncAction.Update),
                ServerSyncPlanItem(added, ServerSyncAction.Add),
                ServerSyncPlanItem(
                    conflict,
                    ServerSyncAction.SkipConflict(
                        localName = "本地冲突项",
                        localProviderId = ProviderId.DeepSeek,
                    ),
                ),
                ServerSyncPlanItem(
                    duplicate,
                    ServerSyncAction.SkipDuplicate(existingName = "本地重复项"),
                ),
            ),
            localOnly = listOf(localOnly),
            finalOrder = listOf(updatedId, localOnlyId, addedId),
            finalCounts = ServerSyncFinalCounts(
                added = 1,
                updated = 1,
                skippedConflict = 1,
                skippedDuplicate = 1,
                localOnly = 1,
                removed = 0,
                resultingTotal = 3,
            ),
        )
    }

    private fun overwritePlan(): ServerSyncPlan {
        val added = ServerSyncFixtures.credential(
            id = addedId,
            name = "服务端新增",
            secret = "server-secret-added",
            sortOrder = 1,
        )
        val updated = ServerSyncFixtures.credential(
            id = updatedId,
            name = "服务端更新",
            secret = "server-secret-updated",
            sortOrder = 0,
        )
        val removedOne = ServerSyncFixtures.localCredential(
            id = localOnlyId,
            name = "将删除的本地凭证",
            sortOrder = 0,
            providerId = ProviderId.Glm,
        )
        val removedTwo = ServerSyncFixtures.localCredential(
            id = UUID.randomUUID(),
            name = "另一条仅本地",
            sortOrder = 1,
            providerId = ProviderId.MiniMax,
        )
        return ServerSyncPlan(
            mode = ServerSyncMode.OVERWRITE,
            items = listOf(
                ServerSyncPlanItem(updated, ServerSyncAction.Update),
                ServerSyncPlanItem(added, ServerSyncAction.Add),
            ),
            localOnly = listOf(removedOne, removedTwo),
            finalOrder = listOf(updatedId, addedId),
            finalCounts = ServerSyncFinalCounts(
                added = 1,
                updated = 1,
                skippedConflict = 0,
                skippedDuplicate = 0,
                localOnly = 2,
                removed = 2,
                resultingTotal = 2,
            ),
        )
    }

    private fun setContent(
        state: ServerSyncUiState,
        onAddressChange: (String) -> Unit = {},
        onUsernameChange: (String) -> Unit = {},
        onPasswordChange: (String) -> Unit = {},
        onTogglePasswordVisibility: () -> Unit = {},
        onRememberPasswordChange: (Boolean) -> Unit = {},
        onConnect: () -> Unit = {},
        onReturnToForm: () -> Unit = {},
        onModeChange: (ServerSyncMode) -> Unit = {},
        onApply: () -> Unit = {},
        onDone: () -> Unit = {},
        onClose: () -> Unit = {},
        onDirectionChange: (ServerSyncDirection) -> Unit = {},
        layoutMode: MyTokenLayoutMode = MyTokenLayoutMode.Compact,
    ) {
        composeRule.setContent {
            MyTokenTheme {
                ServerSyncScreen(
                    state = state,
                    onAddressChange = onAddressChange,
                    onUsernameChange = onUsernameChange,
                    onPasswordChange = onPasswordChange,
                    onTogglePasswordVisibility = onTogglePasswordVisibility,
                    onRememberPasswordChange = onRememberPasswordChange,
                    onConnect = onConnect,
                    onReturnToForm = onReturnToForm,
                    onModeChange = onModeChange,
                    onApply = onApply,
                    onDone = onDone,
                    onClose = onClose,
                    onDirectionChange = onDirectionChange,
                    layoutMode = layoutMode,
                )
            }
        }
    }

    @Test
    fun `form shows fields remember off and forwards callbacks`() {
        var connectCalls = 0
        var toggleCalls = 0
        var rememberValue: Boolean? = null
        var usernameChange: String? = null
        var passwordChange: String? = null
        var closeCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "https://mytoken.example.com",
                username = "alice",
                password = "secret",
                rememberPassword = false,
            ),
            onConnect = { connectCalls++ },
            onTogglePasswordVisibility = { toggleCalls++ },
            onRememberPasswordChange = { rememberValue = it },
            onUsernameChange = { usernameChange = it },
            onPasswordChange = { passwordChange = it },
            onClose = { closeCalls++ },
        )

        composeRule.onAllNodesWithText("从服务器拉取").assertCountEquals(2)
        composeRule.onNodeWithTag("server_sync_address").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_username").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_username").assertTextContains("alice")
        composeRule.onNodeWithText("账号（用户名）").assertExists()
        composeRule.onNodeWithTag("server_sync_password").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_remember_password").assertIsOff()
        composeRule.onNodeWithContentDescription("显示密码").assertExists()
        composeRule.onNodeWithTag("server_sync_connect").performClick()
        composeRule.onNodeWithTag("server_sync_toggle_password").performClick()
        composeRule.onNodeWithTag("server_sync_remember_password").performClick()
        composeRule.onNodeWithTag("server_sync_password").performTextReplacement("new-secret")
        composeRule.onNodeWithTag("server_sync_cancel").performClick()

        assertEquals(1, connectCalls)
        assertEquals(1, toggleCalls)
        assertEquals(true, rememberValue)
        assertNull(usernameChange)
        assertEquals("new-secret", passwordChange)
        assertEquals(1, closeCalls)
    }

    @Test
    fun `username field is editable and forwards input`() {
        var latestUsername: String? = null
        composeRule.setContent {
            var state by remember {
                mutableStateOf(
                    ServerSyncUiState(
                        phase = ServerSyncPhase.FORM,
                        address = "https://mytoken.example.com",
                        username = "alice",
                        password = "secret",
                    )
                )
            }
            MyTokenTheme {
                ServerSyncScreen(
                    state = state,
                    onAddressChange = {},
                    onUsernameChange = {
                        latestUsername = it
                        state = state.copy(username = it)
                    },
                    onPasswordChange = {},
                    onTogglePasswordVisibility = {},
                    onRememberPasswordChange = {},
                    onConnect = {},
                    onReturnToForm = {},
                    onModeChange = {},
                    onApply = {},
                    onDone = {},
                    onClose = {},
                )
            }
        }
        composeRule.onNodeWithTag("server_sync_username").performTextReplacement("bob")
        assertEquals("bob", latestUsername)
        composeRule.onNodeWithTag("server_sync_username").assertTextContains("bob")
    }

    @Test
    fun `username required inline error renders multi account prompt`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "https://mytoken.example.com",
                errorMessage = ServerSyncFailure.UsernameRequired.userMessage,
            )
        )
        composeRule.onNodeWithTag("server_sync_error").assertIsDisplayed()
        composeRule.onNodeWithText("服务端已启用多账号，请填写用户名").assertIsDisplayed()
    }

    @Test
    fun `plain http address shows warning and https hides it`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "http://192.168.1.10:8080",
            )
        )
        composeRule.onNodeWithTag("server_sync_http_warning").assertIsDisplayed()
        composeRule.onNodeWithText("连接未加密").assertIsDisplayed()
        composeRule.onNodeWithText(
            "http:// 会以明文传输管理员密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。"
        ).assertExists()
    }

    @Test
    fun `https address hides plaintext warning`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "https://mytoken.example.com",
            )
        )
        composeRule.onNodeWithTag("server_sync_http_warning").assertDoesNotExist()
        composeRule.onNodeWithText("连接未加密").assertDoesNotExist()
    }

    @Test
    fun `inline error and visible password state render`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "http://192.168.1.10:8080",
                password = "wrong-password",
                rememberPassword = true,
                passwordVisible = true,
                errorMessage = "管理员密码错误，请重新输入",
            )
        )
        composeRule.onNodeWithTag("server_sync_error").assertIsDisplayed()
        composeRule.onNodeWithText("管理员密码错误，请重新输入").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_remember_password").assertIsOn()
        composeRule.onNodeWithContentDescription("隐藏密码").assertExists()
        composeRule.onNodeWithContentDescription("显示密码").assertDoesNotExist()
    }

    @Test
    fun `connecting shows progress message and callbacks`() {
        var returnCalls = 0
        var closeCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.CONNECTING,
                connectingMessage = ServerSyncProgress.DownloadingCredentials.message,
            ),
            onReturnToForm = { returnCalls++ },
            onClose = { closeCalls++ },
        )
        composeRule.onNodeWithTag("server_sync_connecting").assertTextEquals("正在拉取服务端凭证…")
        composeRule.onNodeWithTag("server_sync_return_to_form").performClick()
        composeRule.onNodeWithTag("server_sync_cancel").performClick()
        assertEquals(1, returnCalls)
        assertEquals(1, closeCalls)
    }

    @Test
    fun `merge preview shows stats items skip reasons and applies without dialog`() {
        val plan = mergePlan()
        var applyCalls = 0
        var closeCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                previewAddress = "http://192.168.1.10:8080",
                plan = plan,
                mode = ServerSyncMode.MERGE,
            ),
            onApply = { applyCalls++ },
            onClose = { closeCalls++ },
        )

        composeRule.onNodeWithTag("server_sync_summary").assertExists()
        composeRule.onNodeWithTag("server_sync_stat_added").assertExists()
        composeRule.onNodeWithText("新增 1").assertExists()
        composeRule.onNodeWithText("更新 1").assertExists()
        composeRule.onNodeWithText("冲突跳过 1").assertExists()
        composeRule.onNodeWithText("重复跳过 1").assertExists()
        composeRule.onNodeWithText("仅本地保留 1").assertExists()
        composeRule.onNodeWithText("将删除 0").assertDoesNotExist()
        composeRule.onNodeWithTag("server_sync_overwrite_warning").assertDoesNotExist()

        composeRule.onNodeWithTag("server_sync_items").performScrollTo().assertExists()
        composeRule.onNodeWithText("服务端主力").assertExists()
        composeRule.onNodeWithText("服务端新增").assertExists()
        composeRule.onNodeWithText("OpenDesign").assertExists()
        composeRule.onNodeWithText("更新").assertExists()
        composeRule.onNodeWithText("新增").assertExists()
        composeRule.onNodeWithText("冲突跳过").assertExists()
        composeRule.onNodeWithText("重复跳过").assertExists()
        composeRule.onNodeWithText(
            "本地同 ID 凭证属于DeepSeek「本地冲突项」，不会覆盖"
        ).assertExists()
        composeRule.onNodeWithText("本地已有同供应商同密钥的「本地重复项」").assertExists()
        // Secrets never appear in preview UI.
        composeRule.onNodeWithText("server-secret-updated").assertDoesNotExist()
        composeRule.onNodeWithText("server-secret-added").assertDoesNotExist()

        composeRule.onNodeWithTag("server_sync_items").performScrollTo()
        composeRule.onNodeWithTag("server_sync_local_only").assertExists()
        composeRule.onNodeWithText("仅本地保留的凭证（1）").assertExists()
        composeRule.onNodeWithText("仅本地保留").assertExists()

        composeRule.onNodeWithTag("server_sync_apply").performScrollTo().performClick()
        assertEquals(1, applyCalls)
        composeRule.onNodeWithTag("server_sync_overwrite_dialog").assertDoesNotExist()
    }

    @Test
    fun `preview mode switch invokes callback`() {
        var mode: ServerSyncMode? = null
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                previewAddress = "http://192.168.1.10:8080",
                plan = mergePlan(),
                mode = ServerSyncMode.MERGE,
            ),
            onModeChange = { mode = it },
        )
        composeRule.onNodeWithText("增量合并").assertExists()
        composeRule.onNodeWithText("覆盖本地").performClick()
        assertEquals(ServerSyncMode.OVERWRITE, mode)
    }

    @Test
    fun `overwrite preview shows destructive warning local only list and confirmation dialog`() {
        val plan = overwritePlan()
        var applyCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                previewAddress = "http://192.168.1.10:8080",
                plan = plan,
                mode = ServerSyncMode.OVERWRITE,
            ),
            onApply = { applyCalls++ },
        )

        composeRule.onNodeWithText("将删除 2").assertExists()
        composeRule.onNodeWithTag("server_sync_overwrite_warning")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("覆盖本地为破坏性操作").assertExists()
        composeRule.onNodeWithText(ServerSyncCopy.overwriteWarningMessage(plan)).assertExists()
        composeRule.onNodeWithTag("server_sync_local_only")
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithText("将删除的本地凭证（2）").assertExists()
        composeRule.onNodeWithText("将删除的本地凭证").assertExists()
        composeRule.onNodeWithText("另一条仅本地").assertExists()
        composeRule.onNodeWithText("智谱 GLM").assertExists()

        composeRule.onNodeWithTag("server_sync_apply")
            .performScrollTo()
            .performClick()
        assertEquals(0, applyCalls)
        composeRule.onNodeWithTag("server_sync_overwrite_dialog", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText("确定覆盖本地凭证？").assertExists()
        composeRule.onNodeWithText(ServerSyncCopy.overwriteConfirmationMessage(plan)).assertExists()
        composeRule.onNodeWithText("覆盖本地并导入 2 条").assertExists()

        composeRule.onNodeWithTag("server_sync_overwrite_cancel").performClick()
        composeRule.onNodeWithTag("server_sync_overwrite_dialog", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(0, applyCalls)

        composeRule.onNodeWithTag("server_sync_apply").performClick()
        composeRule.onNodeWithTag("server_sync_overwrite_confirm").performClick()
        assertEquals(1, applyCalls)
    }

    @Test
    fun `preview change server callback and empty plan loading state`() {
        var returnCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                previewAddress = "http://192.168.1.10:8080",
                plan = null,
                mode = ServerSyncMode.MERGE,
            ),
            onReturnToForm = { returnCalls++ },
        )
        composeRule.onNodeWithTag("server_sync_plan_loading").assertExists()
        composeRule.onNodeWithText("正在生成同步预览…").assertExists()
        composeRule.onNodeWithTag("server_sync_apply").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_change_server").performClick()
        assertEquals(1, returnCalls)
    }

    @Test
    fun `completed shows summary and done callback`() {
        var doneCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.COMPLETED,
                applyResult = ServerSyncApplyResult(added = 2, updated = 1, skipped = 2, removed = 1),
            ),
            onDone = { doneCalls++ },
        )
        composeRule.onNodeWithText("同步完成").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_result_summary")
            .assertTextEquals("服务器同步完成：新增 2，更新 1，跳过 2，删除 1。")
        composeRule.onNodeWithText("仅同步了凭证，未改动本机设置。").assertExists()
        composeRule.onNodeWithTag("server_sync_done").performClick()
        assertEquals(1, doneCalls)
    }

    private val pushDuplicateLocalId = UUID.fromString("66666666-6666-4666-8666-666666666666")
    private val pushDuplicateSourceId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val pushServerOnlyId = UUID.fromString("88888888-8888-4888-8888-888888888888")

    private fun pushPreparation(
        uploadIDs: List<UUID> = listOf(updatedId, conflictId, addedId),
        duplicates: List<ServerSyncPushDuplicate> = listOf(
            ServerSyncPushDuplicate(
                localID = pushDuplicateLocalId,
                name = "本机重复",
                providerId = ProviderId.Glm,
                keySuffix = "cret",
                existingServerID = pushDuplicateSourceId,
                existingServerName = "服务端已有",
            )
        ),
        added: List<ServerSyncImportItem> = listOf(
            ServerSyncImportItem(
                id = addedId,
                name = "本机新增",
                providerId = "opencode",
                credentialKind = "bearerAPIKey",
                keySuffix = "cret",
                sortOrder = 2,
                enabled = true,
            )
        ),
        conflicts: List<ServerSyncImportConflict> = listOf(
            ServerSyncImportConflict(
                id = conflictId,
                name = "本机冲突",
                providerId = "deepseek",
                credentialKind = "apiKey",
                keySuffix = "cret",
                sortOrder = 1,
                enabled = true,
                reason = "existing credential uses provider glm",
            )
        ),
        serverCredentials: List<ServerSyncSavedCredential> = listOf(
            ServerSyncSavedCredential(updatedId, "服务端旧名", "deepseek", "apiKey", "cret"),
            ServerSyncSavedCredential(conflictId, "服务端冲突", "glm", "apiKey", "cret"),
            ServerSyncSavedCredential(pushDuplicateSourceId, "服务端已有", "glm", "apiKey", "cret"),
            ServerSyncSavedCredential(pushServerOnlyId, "服务端独有", "deepseek", "apiKey", "cret"),
        ),
    ): ServerSyncPushPreparation = ServerSyncPushPreparation(
        address = ServerSyncAddress.parse("http://192.168.1.10:8080"),
        serverCredentials = serverCredentials,
        duplicates = duplicates,
        uploadCredentialIDs = uploadIDs,
        serverPreview = ServerSyncImportPreview(
            dryRun = true,
            mode = "merge",
            added = added,
            updated = listOf(
                ServerSyncImportItem(
                    id = updatedId,
                    name = "本机更新",
                    providerId = "deepseek",
                    credentialKind = "apiKey",
                    keySuffix = "cret",
                    sortOrder = 0,
                    enabled = true,
                )
            ),
            conflicts = conflicts,
            warnings = listOf("ignored metadata keys"),
        ),
        uploadDocumentData = "{}".toByteArray(),
        sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
    )

    private fun pushMergePlan(): ServerSyncPushPlan = ServerSyncPushPlanner.makePlan(
        pushPreparation(),
        ServerSyncMode.MERGE,
    )

    private fun pushOverwritePlan(): ServerSyncPushPlan = ServerSyncPushPlanner.makePlan(
        pushPreparation(),
        ServerSyncMode.OVERWRITE,
    )

    @Test
    fun `direction picker forwards selection and pull keeps no push notice`() {
        var direction: ServerSyncDirection? = null
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                direction = ServerSyncDirection.PULL,
                address = "https://mytoken.example.com",
            ),
            onDirectionChange = { direction = it },
        )
        composeRule.onNodeWithTag("server_sync_direction").assertIsDisplayed()
        composeRule.onAllNodesWithText("从服务器拉取").assertCountEquals(2)
        composeRule.onNodeWithText("推送到服务器").performClick()
        assertEquals(ServerSyncDirection.PUSH, direction)
        composeRule.onNodeWithTag("server_sync_push_notice").assertDoesNotExist()
        composeRule.onAllNodesWithText("从服务器拉取").assertCountEquals(2)
    }

    @Test
    fun `push form shows push description and blue notice`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                direction = ServerSyncDirection.PUSH,
                address = "https://mytoken.example.com",
            )
        )
        composeRule.onAllNodesWithText("推送到服务器").assertCountEquals(2)
        composeRule.onNodeWithText(
            "将本机凭证推送到 MyToken Docker 服务端；只写服务端凭证，不改服务端偏好设置"
        ).assertExists()
        composeRule.onNodeWithTag("server_sync_push_notice").assertIsDisplayed()
        composeRule.onNodeWithText("仅推送凭证").assertExists()
        composeRule.onNodeWithText(
            "推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。"
        ).assertExists()
        composeRule.onNodeWithTag("server_sync_address").assertIsDisplayed()
    }

    @Test
    fun `push merge preview shows stats rows reasons server only and applies without dialog`() {
        val plan = pushMergePlan()
        var applyCalls = 0
        var closeCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                direction = ServerSyncDirection.PUSH,
                previewAddress = "http://192.168.1.10:8080",
                pushPlan = plan,
                mode = ServerSyncMode.MERGE,
            ),
            onApply = { applyCalls++ },
            onClose = { closeCalls++ },
        )

        composeRule.onNodeWithTag("server_sync_push_notice").assertIsDisplayed()
        composeRule.onNodeWithText(
            "推送只写服务端凭证，不改服务端偏好设置；上传文档的偏好设置会原样使用服务端当前值。"
        ).assertExists()
        composeRule.onNodeWithTag("server_sync_push_summary").assertExists()
        composeRule.onNodeWithText("新增 1").assertExists()
        composeRule.onNodeWithText("更新 1").assertExists()
        composeRule.onNodeWithText("冲突跳过 1").assertExists()
        composeRule.onNodeWithText("重复跳过 1").assertExists()
        composeRule.onNodeWithText("服务端独有保留 2").assertExists()
        composeRule.onNodeWithText("服务端将删除 0").assertDoesNotExist()
        composeRule.onNodeWithTag("server_sync_push_overwrite_warning").assertDoesNotExist()
        composeRule.onNodeWithTag("server_sync_push_noop").assertDoesNotExist()

        composeRule.onNodeWithTag("server_sync_push_items").performScrollTo().assertExists()
        composeRule.onNodeWithTag("server_sync_push_item_0").assertExists()
        composeRule.onNodeWithText("本机新增").assertExists()
        composeRule.onNodeWithText("本机更新").assertExists()
        composeRule.onNodeWithText("本机冲突").assertExists()
        composeRule.onNodeWithText("本机重复").assertExists()
        composeRule.onNodeWithText("OpenCode · 尾号 cret").assertExists()
        composeRule.onNodeWithText(
            "服务端已有同 ID 但供应商不同的凭证（existing credential uses provider glm），增量合并时跳过"
        ).assertExists()
        composeRule.onNodeWithText("服务端已有同密钥凭证「服务端已有」").assertExists()
        composeRule.onNodeWithText("sk-local-updated-secret").assertDoesNotExist()
        composeRule.onNodeWithText("sk-local-new-secret").assertDoesNotExist()

        composeRule.onNodeWithTag("server_sync_push_server_only").performScrollTo().assertExists()
        composeRule.onNodeWithText("服务端独有保留的凭证（2）").assertExists()
        composeRule.onNodeWithText("服务端独有").assertExists()

        composeRule.onNodeWithTag("server_sync_apply").performScrollTo().performClick()
        assertEquals(1, applyCalls)
        composeRule.onNodeWithTag("server_sync_push_overwrite_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEquals(0, closeCalls)
    }

    @Test
    fun `push preview mode switch invokes callback`() {
        var mode: ServerSyncMode? = null
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                direction = ServerSyncDirection.PUSH,
                previewAddress = "http://192.168.1.10:8080",
                pushPlan = pushMergePlan(),
                mode = ServerSyncMode.MERGE,
            ),
            onModeChange = { mode = it },
        )
        composeRule.onNodeWithText("增量合并").assertExists()
        composeRule.onNodeWithText("覆盖服务端").performClick()
        assertEquals(ServerSyncMode.OVERWRITE, mode)
    }

    @Test
    fun `push overwrite preview shows destructive warning deletion list and confirmation with count`() {
        val plan = pushOverwritePlan()
        var applyCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                direction = ServerSyncDirection.PUSH,
                previewAddress = "http://192.168.1.10:8080",
                pushPlan = plan,
                mode = ServerSyncMode.OVERWRITE,
            ),
            onApply = { applyCalls++ },
        )

        composeRule.onNodeWithText("服务端将删除 2").assertExists()
        composeRule.onNodeWithTag("server_sync_push_overwrite_warning")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("覆盖服务端为破坏性操作").assertExists()
        composeRule.onNodeWithText(ServerSyncPushCopy.overwriteWarningMessage(plan)).assertExists()
        composeRule.onNodeWithTag("server_sync_push_server_only")
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithText("服务端将删除的凭证（2）").assertExists()
        composeRule.onNodeWithText("服务端独有").assertExists()
        composeRule.onNodeWithText("服务端已有").assertExists()

        composeRule.onNodeWithTag("server_sync_apply")
            .performScrollTo()
            .performClick()
        assertEquals(0, applyCalls)
        composeRule.onNodeWithTag("server_sync_push_overwrite_dialog", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText("确定覆盖服务端凭证？").assertExists()
        composeRule.onNodeWithText(ServerSyncPushCopy.overwriteConfirmationMessage(plan)).assertExists()
        composeRule.onNodeWithText("覆盖服务端并推送 3 条").assertExists()

        composeRule.onNodeWithTag("server_sync_push_overwrite_cancel").performClick()
        composeRule.onNodeWithTag("server_sync_push_overwrite_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
        assertEquals(0, applyCalls)

        composeRule.onNodeWithTag("server_sync_apply").performClick()
        composeRule.onNodeWithTag("server_sync_push_overwrite_confirm").performClick()
        assertEquals(1, applyCalls)
    }

    @Test
    fun `push preview all duplicates shows noop notice and disables apply`() {
        val plan = ServerSyncPushPlanner.makePlan(
            pushPreparation(
                uploadIDs = emptyList(),
                added = emptyList(),
                conflicts = emptyList(),
                serverCredentials = listOf(
                    ServerSyncSavedCredential(pushDuplicateSourceId, "服务端已有", "glm", "apiKey", "cret")
                ),
            ),
            ServerSyncMode.MERGE,
        )
        var applyCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                direction = ServerSyncDirection.PUSH,
                previewAddress = "http://192.168.1.10:8080",
                pushPlan = plan,
                mode = ServerSyncMode.MERGE,
            ),
            onApply = { applyCalls++ },
        )
        composeRule.onNodeWithTag("server_sync_push_noop").assertExists()
        composeRule.onNodeWithText("无需推送").assertExists()
        composeRule.onNodeWithText("本机凭证均已在服务端存在同密钥凭证，没有需要推送的凭证。").assertExists()
        composeRule.onNodeWithTag("server_sync_push_item_0").assertExists()
        composeRule.onNodeWithTag("server_sync_apply")
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("server_sync_apply").performClick()
        assertEquals(0, applyCalls)
    }

    @Test
    fun `push preview loading state disables apply`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.PREVIEW,
                direction = ServerSyncDirection.PUSH,
                previewAddress = "http://192.168.1.10:8080",
                pushPlan = null,
                mode = ServerSyncMode.MERGE,
            )
        )
        composeRule.onNodeWithTag("server_sync_push_plan_loading").assertExists()
        composeRule.onNodeWithText("正在生成推送预览…").assertExists()
        composeRule.onNodeWithTag("server_sync_apply").assertIsNotEnabled()
    }

    @Test
    fun `push completed shows result summary stats warnings and done`() {
        var doneCalls = 0
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.COMPLETED,
                direction = ServerSyncDirection.PUSH,
                pushApplyResult = ServerSyncPushApplyResult(
                    mode = ServerSyncMode.OVERWRITE,
                    added = 2,
                    updated = 1,
                    skippedConflict = 1,
                    skippedDuplicate = 1,
                    removed = 2,
                    warnings = listOf("metadata warning 1", "metadata warning 2"),
                ),
            ),
            onDone = { doneCalls++ },
        )
        composeRule.onNodeWithText("推送完成").assertIsDisplayed()
        composeRule.onNodeWithTag("server_sync_result_summary").assertTextEquals(
            "推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，删除服务端独有 2 条。"
        )
        composeRule.onNodeWithTag("server_sync_push_result").assertExists()
        composeRule.onNodeWithText("服务端删除 2").assertExists()
        composeRule.onNodeWithTag("server_sync_push_warnings").assertExists()
        composeRule.onNodeWithText("服务端提示（2）").assertExists()
        composeRule.onNodeWithText("metadata warning 1").assertExists()
        composeRule.onNodeWithText("metadata warning 2").assertExists()
        composeRule.onNodeWithText("推送只写服务端凭证，未改动服务端偏好设置。").assertExists()
        composeRule.onNodeWithTag("server_sync_done").performScrollTo().performClick()
        assertEquals(1, doneCalls)
    }

    @Test
    @Config(qualifiers = "w1000dp-h1100dp")
    fun `expanded layout limits content width`() {
        setContent(
            state = ServerSyncUiState(
                phase = ServerSyncPhase.FORM,
                address = "https://mytoken.example.com",
            ),
            layoutMode = MyTokenLayoutMode.Expanded,
        )
        val bounds = composeRule.onNodeWithTag("server_sync_form_content").getUnclippedBoundsInRoot()
        assertTrue("expanded 预览内容应限制最大宽度，实际 ${bounds.width}", bounds.width <= 960.dp)
    }
}
