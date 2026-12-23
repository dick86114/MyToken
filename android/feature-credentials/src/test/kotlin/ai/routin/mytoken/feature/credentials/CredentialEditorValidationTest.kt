package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aligned with the macOS CredentialEditorValidation (RoutinUsage/Views/CredentialEditorView.swift)
 * and KeyEditorValidationTests. Only the Android metadata allowlist keys are persisted
 * (baseURL, userID, region, planType, usageKind, websiteURL, balanceWarningThreshold).
 */
class CredentialEditorValidationTest {

    private fun validate(
        providerId: ProviderId,
        name: String,
        apiKey: String = "",
        accessKeyID: String = "",
        secretAccessKey: String = "",
        region: String = "",
        newAPIBaseURL: String = "",
        newAPIUserID: String = "",
        xiaomiUsageKind: String = "api",
        websiteURL: String = "",
        balanceWarningThreshold: String = "",
        workspaceId: String = "",
    ) = CredentialEditorValidation.validate(
        providerId = providerId,
        fields = CredentialEditorValidation.FormFields(
            name = name,
            apiKey = apiKey,
            accessKeyID = accessKeyID,
            secretAccessKey = secretAccessKey,
            region = region,
            newAPIBaseURL = newAPIBaseURL,
            newAPIUserID = newAPIUserID,
            xiaomiUsageKind = xiaomiUsageKind,
            websiteURL = websiteURL,
            balanceWarningThreshold = balanceWarningThreshold,
            workspaceId = workspaceId,
        ),
    )

    private fun failure(
        providerId: ProviderId,
        name: String,
        apiKey: String = "",
        accessKeyID: String = "",
        secretAccessKey: String = "",
        region: String = "",
        newAPIBaseURL: String = "",
        newAPIUserID: String = "",
        xiaomiUsageKind: String = "api",
        websiteURL: String = "",
        balanceWarningThreshold: String = "",
        workspaceId: String = "",
    ): String = try {
        validate(
            providerId, name, apiKey, accessKeyID, secretAccessKey,
            region, newAPIBaseURL, newAPIUserID, xiaomiUsageKind, websiteURL,
            balanceWarningThreshold, workspaceId,
        )
        ""
    } catch (error: CredentialValidationException) {
        requireNotNull(error.message)
    }

    @Test
    fun emptyNameFailsWithChineseError() {
        assertEquals("请输入 Key 名称", failure(ProviderId.Routin, name = " \n "))
    }

    @Test
    fun emptyPlanKeyFailsWithChineseError() {
        assertEquals("请输入 plan Key", failure(ProviderId.Routin, name = "主账号"))
    }

    @Test
    fun nonPlanKeyFailsWithChineseError() {
        assertEquals("Key 必须以 plan- 开头", failure(ProviderId.Routin, name = "主账号", apiKey = "sk-invalid"))
    }

    @Test
    fun shortPlanKeyPayloadFailsWithChineseError() {
        assertEquals("plan Key 内容至少需要 4 位", failure(ProviderId.Routin, name = "主账号", apiKey = "plan-abc"))
    }

    @Test
    fun displayNameMatchingPlanSecretFailsWithChineseError() {
        assertEquals(
            "显示名称不能是 plan Key",
            failure(ProviderId.Routin, name = "plan-sensitive-8F2A", apiKey = "plan-sensitive-8F2A"),
        )
    }

    @Test
    fun validRoutinKeyNormalizesNameKeepsSecretAndSetsPlanType() {
        val input = validate(ProviderId.Routin, name = "  主账号 \n", apiKey = "plan-AbC-8F2A ")
        assertEquals("主账号", input.name)
        assertEquals(CredentialKind.BearerApiKey, input.credentialKind)
        assertEquals("plan-AbC-8F2A ", (input.secret as CredentialSecret.BearerToken).token)
        assertEquals("agent", input.metadata[CredentialMetadataKey.PlanType])
    }

    @Test
    fun routinKeySupportsWebsiteMetadata() {
        val input = validate(
            ProviderId.Routin,
            name = "主账号",
            apiKey = "plan-main-8F2A",
            websiteURL = "https://routin.ai/pricing",
        )
        assertEquals("https://routin.ai/pricing", input.metadata[CredentialMetadataKey.WebsiteURL])
    }

    @Test
    fun balanceWarningThresholdIsStoredForBalanceProvidersOnly() {
        val deepSeek = validate(
            ProviderId.DeepSeek, name = "DeepSeek", apiKey = "sk-x", balanceWarningThreshold = " 20 ",
        )
        assertEquals("20", deepSeek.metadata[CredentialMetadataKey.BalanceWarningThreshold])

        val glm = validate(
            ProviderId.Glm, name = "GLM", apiKey = "sk-x", balanceWarningThreshold = "10",
        )
        assertFalse(glm.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))

        val glmInvalidValue = validate(
            ProviderId.Glm, name = "GLM", apiKey = "sk-x", balanceWarningThreshold = "abc",
        )
        assertFalse(
            glmInvalidValue.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold)
        )

        val newApi = validate(
            ProviderId.NewAPI,
            name = "New API",
            apiKey = "sk-x",
            newAPIBaseURL = "https://api.example.com",
            newAPIUserID = "42",
            balanceWarningThreshold = "1000000",
        )
        assertEquals("1000000", newApi.metadata[CredentialMetadataKey.BalanceWarningThreshold])

        val xiaomiApi = validate(
            ProviderId.Xiaomi, name = "小米", apiKey = "sk-x", balanceWarningThreshold = "5",
        )
        assertEquals("5", xiaomiApi.metadata[CredentialMetadataKey.BalanceWarningThreshold])

        val xiaomiPlan = validate(
            ProviderId.Xiaomi,
            name = "小米",
            apiKey = "tp-x",
            xiaomiUsageKind = "plan",
            balanceWarningThreshold = "5",
        )
        assertFalse(xiaomiPlan.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))

        val openCode = validate(
            ProviderId.OpenCode, name = "OpenCode", apiKey = "oc_x", balanceWarningThreshold = "5",
        )
        assertFalse(openCode.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))
    }

    @Test
    fun invalidBalanceWarningThresholdFails() {
        assertEquals(
            "请输入有效的低余额预警值",
            failure(ProviderId.DeepSeek, name = "DeepSeek", apiKey = "sk-x", balanceWarningThreshold = "abc"),
        )
    }

    @Test
    fun invalidWebsiteURLFails() {
        assertEquals("请输入有效的网址", failure(ProviderId.Routin, name = "主账号", apiKey = "plan-main-8F2A", websiteURL = "not a url"))
    }

    @Test
    fun overlongWebsiteURLFailsFor3000And4000Characters() {
        val expected = "网址长度不能超过 ${ai.routin.mytoken.domain.model.CredentialMetadataConstraints.MAX_WEBSITE_URL_CHARS} 个字符"
        for (length in listOf(3000, 4000)) {
            val url = "https://x.test/" + "a".repeat(length)
            assertEquals(
                expected,
                failure(
                    ProviderId.Routin,
                    name = "主账号",
                    apiKey = "plan-main-8F2A",
                    websiteURL = url,
                ),
            )
        }
        // 2048 字符以内仍可通过。
        val maxAllowed = "https://x.test/" + "a".repeat(
            ai.routin.mytoken.domain.model.CredentialMetadataConstraints.MAX_WEBSITE_URL_CHARS -
                "https://x.test/".length,
        )
        val input = validate(
            ProviderId.Routin,
            name = "主账号",
            apiKey = "plan-main-8F2A",
            websiteURL = maxAllowed,
        )
        assertEquals(maxAllowed, input.metadata[CredentialMetadataKey.WebsiteURL])
    }

    @Test
    fun deepSeekAndGlmRequireNonEmptyApiKey() {
        assertEquals("请输入 API Key", failure(ProviderId.DeepSeek, name = "备用"))
        assertEquals("请输入 API Key", failure(ProviderId.Glm, name = "备用"))
        val input = validate(ProviderId.DeepSeek, name = "备用", apiKey = "  sk-abc  ")
        assertEquals(CredentialKind.ApiKey, input.credentialKind)
        assertEquals("sk-abc", (input.secret as CredentialSecret.ApiKey).key)
    }

    @Test
    fun volcengineRequiresAccessKeyPairWithDefaultRegion() {
        assertEquals("请输入 Access Key ID", failure(ProviderId.Volcengine, name = "方舟", secretAccessKey = "sk"))
        assertEquals("请输入 Secret Access Key", failure(ProviderId.Volcengine, name = "方舟", accessKeyID = "AK"))
        val input = validate(
            ProviderId.Volcengine,
            name = "方舟",
            accessKeyID = " AKTP ",
            secretAccessKey = " c2VjcmV0 ",
        )
        assertEquals(CredentialKind.AccessKeyPair, input.credentialKind)
        assertEquals("AKTP", (input.secret as CredentialSecret.AccessKeyPair).accessKeyID)
        assertEquals("c2VjcmV0", (input.secret as CredentialSecret.AccessKeyPair).secretAccessKey)
        assertEquals("cn-beijing", input.metadata[CredentialMetadataKey.Region])
        assertEquals("agent", input.metadata[CredentialMetadataKey.PlanType])
        val withRegion = validate(
            ProviderId.Volcengine,
            name = "方舟",
            accessKeyID = "AKTP",
            secretAccessKey = "c2VjcmV0",
            region = "cn-shanghai",
        )
        assertEquals("cn-shanghai", withRegion.metadata[CredentialMetadataKey.Region])
    }

    @Test
    fun newAPIRequiresKeyUserIDAndBaseURL() {
        assertEquals("请输入 API Key", failure(ProviderId.NewAPI, name = "中转", newAPIBaseURL = "https://api.example.com", newAPIUserID = "1"))
        assertEquals("请输入有效的用户 ID", failure(ProviderId.NewAPI, name = "中转", apiKey = "sk-1", newAPIBaseURL = "https://api.example.com", newAPIUserID = "0"))
        assertEquals("请输入有效的用户 ID", failure(ProviderId.NewAPI, name = "中转", apiKey = "sk-1", newAPIBaseURL = "https://api.example.com", newAPIUserID = "abc"))
        assertEquals("请输入有效的接口地址", failure(ProviderId.NewAPI, name = "中转", apiKey = "sk-1", newAPIBaseURL = "not-a-url", newAPIUserID = "1"))
        assertEquals("请输入有效的接口地址", failure(ProviderId.NewAPI, name = "中转", apiKey = "sk-1", newAPIBaseURL = "ftp://api.example.com", newAPIUserID = "1"))
    }

    @Test
    fun validNewAPINormalizesBaseURLAndStoresUserID() {
        val input = validate(
            ProviderId.NewAPI,
            name = "中转",
            apiKey = "sk-1",
            newAPIBaseURL = "https://api.example.com/api/",
            newAPIUserID = "42",
        )
        assertEquals(CredentialKind.BearerApiKey, input.credentialKind)
        assertEquals("https://api.example.com", input.metadata[CredentialMetadataKey.BaseURL])
        assertEquals("42", input.metadata[CredentialMetadataKey.UserID])
        assertEquals("sk-1", (input.secret as CredentialSecret.BearerToken).token)
    }

    @Test
    fun plainHttpNewAPIBaseURLIsAcceptedAndDetectedForWarning() {
        // 协议仅允许 http/https：http 仍可规范化保存（已有/新增凭证不失效），
        // 但编辑页需据此显示「连接未加密」警告并在保存前要求显式确认。
        val input = validate(
            ProviderId.NewAPI,
            name = "中转",
            apiKey = "sk-1",
            newAPIBaseURL = "http://192.168.1.10:3000/api/",
            newAPIUserID = "42",
        )
        assertEquals("http://192.168.1.10:3000", input.metadata[CredentialMetadataKey.BaseURL])

        assertTrue(CredentialEditorValidation.isPlainHttpBaseURL("http://192.168.1.10:3000"))
        assertTrue(CredentialEditorValidation.isPlainHttpBaseURL("  HTTP://api.example.com/v1  "))
        assertFalse(CredentialEditorValidation.isPlainHttpBaseURL("https://api.example.com"))
        assertFalse(CredentialEditorValidation.isPlainHttpBaseURL("ftp://api.example.com"))
        assertFalse(CredentialEditorValidation.isPlainHttpBaseURL("not-a-url"))
        assertFalse(CredentialEditorValidation.isPlainHttpBaseURL(""))
        assertFalse(CredentialEditorValidation.isPlainHttpBaseURL("http://"))
    }

    @Test
    fun onlyAllowlistedMetadataKeysAreEmitted() {
        val allowlist = CredentialMetadataKey.entries.map { it.rawValue }.toSet()
        val input = validate(ProviderId.NewAPI, name = "中转", apiKey = "sk-1", newAPIBaseURL = "https://api.example.com", newAPIUserID = "42")
        assertTrue(input.metadata.keys.all { it.rawValue in allowlist })
        assertFalse(input.metadata.isEmpty())
    }

    @Test
    fun commandCodeRequiresBearerKeyAndKeepsWebsite() {
        assertEquals("请输入 API Key", failure(ProviderId.CommandCode, name = "Command Code"))
        val input = validate(
            ProviderId.CommandCode,
            name = "Command Code",
            apiKey = "  cmd-key  ",
            websiteURL = "https://commandcode.ai/",
        )
        assertEquals(CredentialKind.BearerApiKey, input.credentialKind)
        assertEquals("cmd-key", (input.secret as CredentialSecret.BearerToken).token)
        assertEquals("https://commandcode.ai/", input.metadata[CredentialMetadataKey.WebsiteURL])
    }

    @Test
    fun xiaomiRequiresOfficialApiKeyAndStoresQueryMode() {
        assertEquals("请输入 API Key", failure(ProviderId.Xiaomi, name = "小米 MiMo"))
        val input = validate(
            ProviderId.Xiaomi,
            name = "小米 MiMo",
            apiKey = "tp-plan-key",
            xiaomiUsageKind = "plan",
        )
        assertEquals(CredentialKind.BearerApiKey, input.credentialKind)
        assertEquals("plan", input.metadata[CredentialMetadataKey.UsageKind])
        assertEquals(
            "tp-plan-key",
            (input.secret as CredentialSecret.BearerToken).token,
        )
        assertEquals(
            "API 按量请输入 sk- 开头的普通 API Key",
            failure(ProviderId.Xiaomi, name = "小米 MiMo", apiKey = "tp-plan-key", xiaomiUsageKind = "api"),
        )
        assertEquals(
            "Token Plan 请输入 tp- 开头的专用 API Key",
            failure(ProviderId.Xiaomi, name = "小米 MiMo", apiKey = "sk-api-key", xiaomiUsageKind = "plan"),
        )
    }

    @Test
    fun stepFunStoresQueryModeAndBalanceThresholdForApiOnly() {
        assertEquals("请输入 API Key", failure(ProviderId.StepFun, name = "阶跃星辰"))
        assertEquals(
            "请选择有效的查询方式",
            failure(ProviderId.StepFun, name = "阶跃星辰", apiKey = "sk-step", xiaomiUsageKind = "weekly"),
        )

        val apiInput = validate(
            ProviderId.StepFun,
            name = "阶跃星辰",
            apiKey = " sk-stepfun ",
            xiaomiUsageKind = "api",
            balanceWarningThreshold = "20",
        )
        assertEquals(CredentialKind.ApiKey, apiInput.credentialKind)
        assertEquals("sk-stepfun", (apiInput.secret as CredentialSecret.ApiKey).key)
        assertEquals("api", apiInput.metadata[CredentialMetadataKey.UsageKind])
        assertEquals("20", apiInput.metadata[CredentialMetadataKey.BalanceWarningThreshold])

        val planInput = validate(
            ProviderId.StepFun,
            name = "阶跃星辰 Plan",
            apiKey = "sk-stepfun",
            xiaomiUsageKind = "plan",
            balanceWarningThreshold = "20",
        )
        assertEquals("plan", planInput.metadata[CredentialMetadataKey.UsageKind])
        assertTrue(CredentialMetadataKey.BalanceWarningThreshold !in planInput.metadata)
    }

    @Test
    fun miniMaxStoresBillingModeAndAdminBalanceThreshold() {
        assertEquals(
            "请输入订阅 Key",
            failure(ProviderId.MiniMax, name = "MiniMax", xiaomiUsageKind = "plan"),
        )
        assertEquals(
            "请输入 Admin Key",
            failure(ProviderId.MiniMax, name = "MiniMax", xiaomiUsageKind = "api"),
        )
        assertEquals(
            "请选择有效的计费方式",
            failure(
                ProviderId.MiniMax,
                name = "MiniMax",
                apiKey = "mm-key",
                xiaomiUsageKind = "weekly",
            ),
        )

        val planInput = validate(
            ProviderId.MiniMax,
            name = "MiniMax M Plan",
            apiKey = " mm-subscription-key ",
            xiaomiUsageKind = "plan",
            balanceWarningThreshold = "20",
        )
        assertEquals(CredentialKind.ApiKey, planInput.credentialKind)
        assertEquals("mm-subscription-key", (planInput.secret as CredentialSecret.ApiKey).key)
        assertEquals("plan", planInput.metadata[CredentialMetadataKey.UsageKind])
        assertFalse(planInput.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))

        val apiInput = validate(
            ProviderId.MiniMax,
            name = "MiniMax Admin",
            apiKey = "mm-admin-key",
            xiaomiUsageKind = "api",
            balanceWarningThreshold = "20",
        )
        assertEquals("api", apiInput.metadata[CredentialMetadataKey.UsageKind])
        assertEquals("20", apiInput.metadata[CredentialMetadataKey.BalanceWarningThreshold])
        // 官方未公布可识别前缀，不做 Key 前缀硬校验。
        assertEquals(
            "api",
            validate(
                ProviderId.MiniMax,
                name = "MiniMax Admin",
                apiKey = "anything",
                xiaomiUsageKind = "api",
            ).metadata[CredentialMetadataKey.UsageKind],
        )
    }

    @Test
    fun opencodeRequiresConsoleBearerKey() {        assertEquals("请输入 Console API Key", failure(ProviderId.OpenCode, name = "OpenCode"))
        val input = validate(
            ProviderId.OpenCode,
            name = "OpenCode",
            apiKey = "  oc_sk_test  ",
            websiteURL = "https://opencode.ai/",
        )
        assertEquals(CredentialKind.BearerApiKey, input.credentialKind)
        assertEquals("oc_sk_test", (input.secret as CredentialSecret.BearerToken).token)
        assertEquals("https://opencode.ai/", input.metadata[CredentialMetadataKey.WebsiteURL])
    }

    @Test
    fun openDesignRequiresControlKeyPrefixAndKeepsOptionalWorkspace() {
        assertEquals("请输入 Control Key", failure(ProviderId.OpenDesign, name = "OpenDesign"))
        assertEquals(
            "Control Key 必须以 vela_ctrl_ 开头",
            failure(ProviderId.OpenDesign, name = "OpenDesign", apiKey = "sk-not-a-control-key"),
        )

        // 大小写不敏感前缀；secret 只 trim 不改大小写。
        val input = validate(
            ProviderId.OpenDesign,
            name = "OpenDesign",
            apiKey = "  VELA_CTRL_key-0001  ",
            workspaceId = "  ws-manual  ",
            balanceWarningThreshold = "5",
        )
        assertEquals(CredentialKind.ApiKey, input.credentialKind)
        assertEquals("VELA_CTRL_key-0001", (input.secret as CredentialSecret.ApiKey).key)
        assertEquals("ws-manual", input.metadata[CredentialMetadataKey.WorkspaceID])
        assertEquals("5", input.metadata[CredentialMetadataKey.BalanceWarningThreshold])
        // OpenDesign 单凭证无 usageKind。
        assertFalse(input.metadata.containsKey(CredentialMetadataKey.UsageKind))

        // 留空 Workspace ID 时由请求期自动识别，不落库。
        val auto = validate(
            ProviderId.OpenDesign,
            name = "OpenDesign",
            apiKey = "vela_ctrl_key-0001",
            balanceWarningThreshold = "5",
        )
        assertFalse(auto.metadata.containsKey(CredentialMetadataKey.WorkspaceID))
        assertEquals("5", auto.metadata[CredentialMetadataKey.BalanceWarningThreshold])
    }

    @Test
    fun grsaiAcceptsAnyApiKeyWithoutPrefixAndKeepsBalanceThreshold() {
        assertEquals("请输入 API Key", failure(ProviderId.Grsai, name = "Grsai"))
        val input = validate(
            ProviderId.Grsai,
            name = "  Grsai 主力 ",
            apiKey = "  not-sk-key  ",
            balanceWarningThreshold = "100",
            websiteURL = "https://grsai.com",
        )
        assertEquals("Grsai 主力", input.name)
        assertEquals(CredentialKind.ApiKey, input.credentialKind)
        assertEquals("not-sk-key", (input.secret as CredentialSecret.ApiKey).key)
        assertEquals("100", input.metadata[CredentialMetadataKey.BalanceWarningThreshold])
        assertEquals("https://grsai.com", input.metadata[CredentialMetadataKey.WebsiteURL])
        // 无 usageKind、无 workspaceId 等额外 metadata。
        assertEquals(
            setOf(
                CredentialMetadataKey.BalanceWarningThreshold,
                CredentialMetadataKey.WebsiteURL,
            ),
            input.metadata.keys,
        )

        // sk- 常见但非强制前缀；余额预警 0 视为不提醒。
        val skInput = validate(
            ProviderId.Grsai,
            name = "Grsai",
            apiKey = "sk-grsai-fake",
            balanceWarningThreshold = "0",
        )
        assertEquals("sk-grsai-fake", (skInput.secret as CredentialSecret.ApiKey).key)
        assertFalse(skInput.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))
        assertEquals(CredentialKind.ApiKey, defaultKind(ProviderId.Grsai))
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.Grsai, "api"))
        assertTrue(CredentialEditorValidation.supportsBalanceWarningThreshold(ProviderId.Grsai, "api"))
    }

    // ---- per-credential alert thresholds ---------------------------------------

    @Test
    fun percentAlertThresholdsOnlyForProvidersWithQuotaMetrics() {
        // Providers whose snapshots contain usedQuota / remainingQuota metrics.
        listOf(
            ProviderId.Routin,
            ProviderId.Glm,
            ProviderId.Volcengine,
            ProviderId.NewAPI,
            ProviderId.CommandCode,
            ProviderId.OpenCode,
        ).forEach { provider ->
            assertTrue(
                "expected percent metrics for $provider",
                CredentialEditorValidation.supportsPercentAlertThreshold(provider, "api"),
            )
        }
        // Balance-only: DeepSeek always, Xiaomi API 按量.
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.DeepSeek, "api"))
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.DeepSeek, "plan"))
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.Xiaomi, "api"))
        assertTrue(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.Xiaomi, "plan"))
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.StepFun, "api"))
        assertTrue(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.StepFun, "plan"))
        assertFalse(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.MiniMax, "api"))
        assertTrue(CredentialEditorValidation.supportsPercentAlertThreshold(ProviderId.MiniMax, "plan"))
        assertFalse(
            CredentialEditorValidation.supportsBalanceWarningThreshold(ProviderId.MiniMax, "plan")
        )
        assertTrue(
            CredentialEditorValidation.supportsBalanceWarningThreshold(ProviderId.MiniMax, "api")
        )
    }

    @Test
    fun zeroBalanceWarningThresholdMeansNoReminder() {
        val input = validate(
            ProviderId.DeepSeek,
            name = "DeepSeek",
            apiKey = "sk-x",
            balanceWarningThreshold = "0",
        )
        assertFalse(input.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))

        val negative = validate(
            ProviderId.DeepSeek,
            name = "DeepSeek",
            apiKey = "sk-x",
            balanceWarningThreshold = "-5",
        )
        assertFalse(negative.metadata.containsKey(CredentialMetadataKey.BalanceWarningThreshold))
    }

    @Test
    fun decimalBalanceWarningThresholdIsPreservedUntilSliderMoves() {
        val input = validate(
            ProviderId.DeepSeek,
            name = "DeepSeek",
            apiKey = "sk-x",
            balanceWarningThreshold = "8.5",
        )
        assertEquals("8.5", input.metadata[CredentialMetadataKey.BalanceWarningThreshold])
    }
}
