package ai.routin.mytoken

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * 既有 MainActivity UI 测试假设匿名统计引导弹窗已处理，避免首次启动的引导弹窗拦截点击。
 * 该规则在 Activity 启动前把持久化状态写为已处理。
 */
class MarkUsageAnalyticsPromptHandledRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                runBlocking {
                    AppPreferencesRepository(context).markUsageAnalyticsPromptAccepted()
                }
                base.evaluate()
            }
        }
}
