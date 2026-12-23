package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 集成测试：凭证仓储流变化（删除/启停/改名、删除最后一条）会清理失效组件配置
 * 并触发组件重绘。使用真实 [WidgetConfigStore] 与内存凭证列表。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetCredentialChangeIntegrationTest {

    private lateinit var context: Context
    private lateinit var store: WidgetConfigStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = WidgetConfigStore(context)
    }

    private fun credential(id: UUID, name: String, enabled: Boolean = true) = Credential(
        id = id,
        providerId = ProviderId.Routin,
        credentialKind = CredentialKind.BearerApiKey,
        name = name,
        isEnabled = enabled,
    )

    @Test
    fun `credential changes redraw widgets and prune deleted ids including last credential`() = runTest {
        val first = credential(UUID.randomUUID(), "主账号")
        val second = credential(UUID.randomUUID(), "备用")
        store.save(1, WidgetConfig(kind = WidgetKind.Credential, credentialId = first.id))
        store.save(2, WidgetConfig(kind = WidgetKind.Credential, credentialId = second.id))
        store.save(
            3,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(first.id, second.id),
            ),
        )

        val credentials = MutableStateFlow(listOf(first, second))
        var redraws = 0
        val job = syncWidgetsOnCredentialChanges(
            credentials = credentials,
            debounceMillis = 100,
            pruneConfig = { ids -> store.pruneMissingCredentials(ids) },
            redrawAll = { redraws++ },
        )
        advanceTimeBy(200)
        assertEquals("初始加载不应视为凭证变更", 0, redraws)

        // 改名 + 启停：触发重绘。
        credentials.value = listOf(first.copy(name = "主账号-改名"), second.copy(isEnabled = false))
        advanceTimeBy(200)
        assertEquals(1, redraws)

        // 删除第一条：组件配置中该 ID 被清理，总览手动列表同步收缩。
        credentials.value = listOf(second.copy(isEnabled = false))
        advanceTimeBy(200)
        assertEquals(2, redraws)
        assertEquals(null, store.load(1, WidgetKind.Credential).credentialId)
        assertEquals(second.id, store.load(2, WidgetKind.Credential).credentialId)
        assertEquals(listOf(second.id), store.load(3, WidgetKind.Overview).overviewCredentialIds)

        // 删除最后一条：列表为空也仍触发重绘并清空全部失效配置。
        credentials.value = emptyList()
        advanceTimeBy(200)
        assertEquals(3, redraws)
        assertEquals(null, store.load(2, WidgetKind.Credential).credentialId)
        assertEquals(emptyList<UUID>(), store.load(3, WidgetKind.Overview).overviewCredentialIds)

        job.cancel()
    }
}
