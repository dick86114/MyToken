package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipeDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h1100dp")
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val refreshStore = FakeRefreshSettingsStore()
    private val displayStore = FakeDisplaySettingsStore()

    private fun setContent(
        onOpenTransfer: () -> Unit = {},
        onOpenServerSync: () -> Unit = {},
        updateState: AppUpdateUiState = AppUpdateUiState.Idle,
        onOpenInstallPermissionSettings: () -> Unit = {},
        onCheckForUpdates: () -> Unit = {},
        tokenMask: String? = null,
        onDownloadAndInstall: (String, String) -> Unit = { _, _ -> },
        onInstallDownloadedUpdate: () -> Unit = {},
        onGitHubTokenSave: (String) -> Unit = {},
        onGitHubTokenRemove: () -> Unit = {},
        usageAnalyticsEnabled: Boolean = false,
        onUsageAnalyticsEnabledChange: (Boolean) -> Unit = {},
        logExportState: LogExportUiState = LogExportUiState.Idle,
        onExportLogs: () -> Unit = {},
        onShareLogs: () -> Unit = {},
        drawerMode: Boolean = false,
        onClose: (() -> Unit)? = null,
        uriHandler: UriHandler? = null,
    ) {
        val refreshState = refreshStore.state.value
        val displayState = displayStore.state.value
        val releaseHistoryState = AppReleaseHistoryUiState.Loaded(
            listOf(
                AppReleaseHistoryItem(
                    version = "0.1.0",
                    releaseNotes = "当前版本修复内容",
                    releaseUrl = "https://example.com/0.1.0",
                    publishedAt = "2026-09-11T00:00:00Z",
                ),
                AppReleaseHistoryItem(
                    version = "0.0.9",
                    releaseNotes = "历史版本修复内容",
                    releaseUrl = "https://example.com/0.0.9",
                    publishedAt = "2026-09-01T00:00:00Z",
                ),
            ),
        )
        val screen: @androidx.compose.runtime.Composable () -> Unit = {
            MaterialTheme {
                SettingsScreen(
                    state = SettingsUiState(
                        isLoading = false,
                        refresh = refreshState,
                        display = displayState,
                        update = UpdateSettings(
                            githubTokenMask = tokenMask,
                            usageAnalyticsEnabled = usageAnalyticsEnabled,
                        ),
                    ),
                    appVersion = "0.1.0",
                    updateState = updateState,
                    releaseHistoryState = releaseHistoryState,
                    onOpenAppRefreshChange = { refreshStore.state.value = refreshStore.state.value.copy(openAppRefresh = it) },
                    onRetryOnFailureChange = { refreshStore.state.value = refreshStore.state.value.copy(retryOnFailure = it) },
                    onThemeModeChange = { displayStore.state.value = displayStore.state.value.copy(themeMode = it) },
                    onThemeFamilyChange = { displayStore.state.value = displayStore.state.value.copy(themeFamily = it) },
                    onDecorationChange = { displayStore.state.value = displayStore.state.value.copy(decoration = it) },
                    onOpenTransfer = onOpenTransfer,
                    onOpenServerSync = onOpenServerSync,
                    onOpenInstallPermissionSettings = onOpenInstallPermissionSettings,
                    onCheckForUpdates = onCheckForUpdates,
                    onDownloadAndInstall = onDownloadAndInstall,
                    onInstallDownloadedUpdate = onInstallDownloadedUpdate,
                    onGitHubTokenSave = onGitHubTokenSave,
                    onGitHubTokenRemove = onGitHubTokenRemove,
                    onUsageAnalyticsEnabledChange = onUsageAnalyticsEnabledChange,
                    logExportState = logExportState,
                    onExportLogs = onExportLogs,
                    onShareLogs = onShareLogs,
                    drawerMode = drawerMode,
                    onClose = onClose,
                )
            }
        }
        composeRule.setContent {
            if (uriHandler != null) {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    screen()
                }
            } else {
                screen()
            }
        }
    }

    @Test
    fun rendersRefreshAndDisplaySections() {
        setContent()

        composeRule.onNodeWithText("刷新").assertIsDisplayed()
        composeRule.onNodeWithText("自动刷新").assertDoesNotExist()
        composeRule.onNodeWithText("刷新频率（分钟）").assertDoesNotExist()
        composeRule.onNodeWithText("仅 Wi-Fi 下刷新").assertDoesNotExist()
        composeRule.onNodeWithText("打开应用时刷新").assertIsDisplayed()
        composeRule.onNodeWithText("失败后自动重试").assertIsDisplayed()
        listOf("外观", "通知", "数据", "关于").forEach { group ->
            composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText(group))
            composeRule.onNodeWithText(group).assertIsDisplayed()
        }
    }

    @Test
    fun switchInteractionPersists() {
        setContent()

        composeRule.onNodeWithContentDescription("打开应用时刷新").performClick()
        composeRule.waitUntil(5_000) { !refreshStore.state.value.openAppRefresh }

        assertFalse(refreshStore.state.value.openAppRefresh)
    }

    @Test
    fun dataEntryInvokesTransferCallback() {
        var opened = 0
        setContent(onOpenTransfer = { opened++ })

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("数据"))
        composeRule.onNodeWithText("从 Mac 导入").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun dataEntryInvokesServerSyncCallback() {
        var opened = 0
        setContent(onOpenServerSync = { opened++ })

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("数据"))
        composeRule.onNodeWithTag("settings_server_sync").performClick()

        assertEquals(1, opened)
        composeRule.onNodeWithText("同步服务器凭证").assertExists()
    }

    @Test
    fun dataGroupExportsLogs() {
        var exportCalls = 0
        setContent(onExportLogs = { exportCalls++ })

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("数据"))
        composeRule.onNodeWithTag("settings_export_logs").performClick()

        assertEquals(1, exportCalls)
    }

    @Test
    fun themeSettingsOpensInsideSettingsAndBackReturns() {
        setContent()

        composeRule.onNodeWithTag("settings_theme_settings").performClick()
        composeRule.onNodeWithTag("theme_settings_header").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list").assertDoesNotExist()

        composeRule.onNodeWithTag("theme_settings_back").performClick()
        composeRule.onNodeWithTag("settings_list").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_settings_header").assertDoesNotExist()
    }

    @Test
    fun drawerShowsCloseButton() {
        var closed = 0
        setContent(drawerMode = true, onClose = { closed++ })

        composeRule.onNodeWithContentDescription("关闭设置", useUnmergedTree = true).assertIsDisplayed()
        val closeBounds = composeRule.onNodeWithTag("settings_close", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("settings_title", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "关闭按钮应位于标题右侧，实际 close.left=${closeBounds.left.value} title.right=${titleBounds.right.value}",
            closeBounds.left.value >= titleBounds.right.value,
        )
        composeRule.onNodeWithTag("settings_close", useUnmergedTree = true).performClick()

        assertEquals(1, closed)
    }

    @Test
    @Config(qualifiers = "w343dp-h800dp")
    fun drawerSettingsSurvivesLargeFontAndGestureInsets() {
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    androidx.compose.ui.platform.LocalDensity.current.density,
                    1.3f,
                ),
            ) {
                MaterialTheme {
                    SettingsScreen(
                        state = SettingsUiState(isLoading = false),
                        appVersion = "0.1.0",
                        onOpenAppRefreshChange = {},
                        onRetryOnFailureChange = {},
                                                onOpenTransfer = {},
                        drawerMode = true,
                        onClose = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("settings_close", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_drawer_content")
            .performScrollToNode(hasTestTag("settings_theme_cell"))
        composeRule.onNodeWithTag("settings_theme_cell").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_drawer_content")
            .performScrollToNode(hasTestTag("settings_refresh_cell"))
        composeRule.onNodeWithTag("settings_refresh_cell").assertIsDisplayed()
        // 列表可滚动到底部的数据/关于分组，说明底部留白与手势区不遮挡内容。
        composeRule.onNodeWithTag("settings_drawer_content").performScrollToNode(hasText("关于"))
        composeRule.onNodeWithText("关于").assertIsDisplayed()
    }

    @Test
    fun longPressAboutVersionExportsLogs() {
        var exportCalls = 0
        setContent(onExportLogs = { exportCalls++ })

        scrollToAbout()
        composeRule.onNodeWithTag("settings_about_version")
            .performScrollTo()
            .performTouchInput { longClick() }

        assertEquals(1, exportCalls)
    }

    @Test
    fun exportedLogDialogOffersShare() {
        var shareCalls = 0
        setContent(
            logExportState = LogExportUiState.Done(
                fileName = "MyToken-logs-20261015-220000.zip",
                savedLocation = "下载/MyToken/MyToken-logs-20261015-220000.zip",
                sizeBytes = 2048,
            ),
            onShareLogs = { shareCalls++ },
        )

        composeRule.onNodeWithText("日志已导出").assertIsDisplayed()
        composeRule.onNodeWithText("分享").performClick()

        assertEquals(1, shareCalls)
    }

    @Test
    fun aboutSectionMatchesDesignRows() {
        setContent()

        scrollToAbout()
        composeRule.onNodeWithText("关于").assertIsDisplayed()
        composeRule.onNodeWithText("关于与更新").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_about_version").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("当前版本").assertIsDisplayed()
        composeRule.onNodeWithText("v0.1.0").assertIsDisplayed()
        composeRule.onNodeWithText("查看历史版本").assertIsDisplayed()
        composeRule.onNodeWithText("支持项目").assertIsDisplayed()
        composeRule.onNodeWithText("更新设置").assertIsDisplayed()
        composeRule.onNodeWithText("阿里云分发优先，回退 GitHub 官方直连").assertIsDisplayed()
        composeRule.onNodeWithText("CDN 镜像").assertDoesNotExist()
        composeRule.onNodeWithText("GitHub 直连").assertDoesNotExist()
        composeRule.onNodeWithText("版本").assertDoesNotExist()
        composeRule.onNodeWithText("检查更新").assertDoesNotExist()
        composeRule.onNodeWithText("更新日志").assertDoesNotExist()
        composeRule.onNodeWithText("更新源与令牌").assertDoesNotExist()
        composeRule.onNodeWithText("发现新版本").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_check_updates").assertDoesNotExist()
        composeRule.onNodeWithTag("check_updates_button").assertDoesNotExist()

        // macOS-only settings must not appear on Android.
        composeRule.onNodeWithText("菜单栏").assertDoesNotExist()
        composeRule.onNodeWithText("登录项").assertDoesNotExist()
        assertTrue(displayStore.state.value.showDisabledCredentials)
    }

    @Test
    fun settingsProfileUsesProductLogo() {
        setContent()

        val logo = composeRule.onNodeWithTag("settings_brand_logo", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("品牌 logo 应保持 44dp", 44f, (logo.bottom - logo.top).value, 1f)
        composeRule.onNodeWithText("M").assertDoesNotExist()
    }

    @Test
    fun settingsRowsAndSectionsUseDesignRhythm() {
        setContent()

        // 先量首屏几何：滚到后续分组后，懒加载网格可能回收页头与资料卡。
        val header = composeRule.onNodeWithTag("settings_header").getUnclippedBoundsInRoot()
        val profile = composeRule.onNodeWithTag("settings_profile").getUnclippedBoundsInRoot()
        val headerGap = profile.top.value - header.bottom.value
        assertTrue("资料卡应贴近页头，实际 ${headerGap}dp", headerGap <= 8f)

        val appearance = composeRule.onNodeWithText("外观").getUnclippedBoundsInRoot()
        val groupGap = appearance.top.value - profile.bottom.value
        assertTrue("资料卡与首个分组间距应≤18dp，实际 ${groupGap}dp", groupGap <= 18f)

        // 设计稿为开关行补了说明文案；两行行高不再显得空旷。
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("启动后立即拉取一次用量"))
        composeRule.onNodeWithText("启动后立即拉取一次用量").assertIsDisplayed()
        composeRule.onNodeWithText("网络波动时静默重试一次").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasText("Key 失效或权限不足时通知"))
        composeRule.onNodeWithText("Key 失效或权限不足时通知").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("通知"))
        val refresh = composeRule.onNodeWithTag("settings_refresh_cell").getUnclippedBoundsInRoot()
        val notification = composeRule.onNodeWithText("通知").getUnclippedBoundsInRoot()
        val sectionGap = notification.top.value - refresh.bottom.value
        assertTrue("设置分组间距应≤18dp，实际 ${sectionGap}dp", sectionGap <= 18f)
    }

    @Test
    fun tappingVersionStartsCheck() {
        var checks = 0
        setContent(onCheckForUpdates = { checks++ })

        scrollToAbout()
        composeRule.onNodeWithTag("settings_version_value")
            .performScrollTo()
            .performClick()

        assertEquals(1, checks)
    }

    @Test
    fun historyRowOpensReleaseHistoryDialogDirectly() {
        setContent()
        scrollToAbout()

        composeRule.onNodeWithTag("settings_release_history")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithText("历史版本").assertIsDisplayed()
        composeRule.onNodeWithText("历史版本修复内容").assertIsDisplayed()
    }

    @Test
    fun updateAvailableArrowOpensInstallDialog() {
        var installs = 0
        setContent(
            updateState = AppUpdateUiState.NeedsInstallPermission("0.2.0"),
            onInstallDownloadedUpdate = { installs++ },
        )
        scrollToAbout()

        composeRule.onNodeWithTag("settings_update_available_arrow", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings_update_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_update_confirm", useUnmergedTree = true)
            .performClick()

        assertEquals(1, installs)
    }

    @Test
    fun updateSettingsDialogOnlyOffersOptionalGitHubTokenAndExplainsFallback() {
        var savedToken: String? = null
        setContent(onGitHubTokenSave = { savedToken = it })

        scrollToAbout()
        composeRule.onNodeWithTag("settings_update_settings")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("update_source_github").assertDoesNotExist()
        composeRule.onNodeWithTag("update_source_cdn").assertDoesNotExist()
        composeRule.onNodeWithTag("update_mirror_0").assertDoesNotExist()
        composeRule.onNodeWithText("CDN 镜像").assertDoesNotExist()
        composeRule.onNodeWithTag("update_source_policy", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "更新优先走阿里云分发源，失败自动回退 GitHub 官方直连",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("github_token_input").assertExists()

        composeRule.onNodeWithTag("github_token_input").performTextInput("ghp_test_token")
        composeRule.onNodeWithTag("update_settings_save").performClick()

        assertEquals("ghp_test_token", savedToken)
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun updateSettingsDialogSavesEmptyTokenWithoutRequiringInput() {
        var savedToken: String? = null
        setContent(onGitHubTokenSave = { savedToken = it })

        scrollToAbout()
        composeRule.onNodeWithTag("settings_update_settings")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("update_settings_save").performClick()

        assertEquals(null, savedToken)
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun updateSettingsDialogHasUsageAnalyticsSwitchOffByDefaultAndTogglesImmediately() {
        var toggled: Boolean? = null
        setContent(onUsageAnalyticsEnabledChange = { toggled = it })

        scrollToAbout()
        composeRule.onNodeWithTag("settings_update_settings")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("usage_analytics_setting", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "开启后发送匿名设备 ID、平台、版本、架构、系统版本与语言，用于统计版本分布与更新节奏；不包含账号、密钥、用量或任何个人数据",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("匿名使用统计").assertIsOff()

        composeRule.onNodeWithContentDescription("匿名使用统计").performClick()

        assertEquals(true, toggled)
        // 开关实时生效，无需点击保存按钮，弹窗也不会被关闭。
        composeRule.onNodeWithTag("settings_update_settings_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun aboutRowSurfacesAvailableUpdate() {
        var downloaded = false
        setContent(
            updateState = AppUpdateUiState.Available(
                version = "0.2.0",
                releaseNotes = "新版本说明",
                downloadUrl = "https://example.com/MyToken.apk",
            ),
            onDownloadAndInstall = { version, url ->
                downloaded = version == "0.2.0" && url == "https://example.com/MyToken.apk"
            },
        )

        scrollToAbout()
        composeRule.onNodeWithText("发现新版本").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_update_available_arrow", useUnmergedTree = true)
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithTag("settings_update_available_arrow", useUnmergedTree = true)
            .performClick()
        composeRule.onNodeWithTag("settings_update_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("新版本说明", substring = true, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("settings_update_confirm", useUnmergedTree = true)
            .performClick()

        assertTrue(downloaded)
    }

    @Test
    fun needsInstallPermissionDialogExplainsAndTriggersInstall() {
        var installCalls = 0
        setContent(
            updateState = AppUpdateUiState.NeedsInstallPermission("0.2.0"),
            onInstallDownloadedUpdate = { installCalls++ },
        )

        scrollToAbout()
        composeRule.onNodeWithTag("settings_update_available_arrow", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings_update_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("安装包已下载，请先允许安装未知来源应用", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("settings_update_confirm", useUnmergedTree = true)
            .performClick()

        assertEquals(1, installCalls)
    }

    @Test
    fun exportedLogSizeAlwaysUsesUsDecimalPoint() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            setContent(
                logExportState = LogExportUiState.Done(
                    fileName = "MyToken-logs.zip",
                    savedLocation = "下载/MyToken/MyToken-logs.zip",
                    sizeBytes = 2048,
                ),
            )
            composeRule.onNodeWithText("2.0 KB").assertIsDisplayed()
            composeRule.onNodeWithText("2,0 KB").assertDoesNotExist()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun supportProjectLinkFailureShowsToastInsteadOfCrashing() {
        val failingHandler = object : UriHandler {
            override fun openUri(uri: String) {
                throw IllegalArgumentException("no browser")
            }
        }
        setContent(uriHandler = failingHandler)
        scrollToAbout()

        composeRule.onNodeWithTag("settings_support_project")
            .performScrollTo()
            .performClick()

        assertEquals("无法打开浏览器", ShadowToast.getTextOfLatestToast())
    }

    private fun scrollToAbout() {
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("关于"))
        composeRule.waitForIdle()
    }

}
