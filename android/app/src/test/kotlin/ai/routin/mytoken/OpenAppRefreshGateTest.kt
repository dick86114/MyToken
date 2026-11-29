package ai.routin.mytoken

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAppRefreshGateTest {

    @Test
    fun 打开应用刷新每次进程只触发一次() {
        val gate = OpenAppRefreshGate()

        assertTrue("首次启动且开关开启时应刷新", gate.consume(enabled = true))
        // 旋转/折叠展开重建 Activity 后，同一个 AppGraph 再次询问必须保持静默。
        assertFalse("配置变化重建后不应重复刷新", gate.consume(enabled = true))
        assertFalse("后续重新加载设置也不应重复刷新", gate.consume(enabled = true))
    }

    @Test
    fun 关闭开关时消费机会但不再刷新() {
        val gate = OpenAppRefreshGate()

        assertFalse("开关关闭时不刷新", gate.consume(enabled = false))
        // 即便之后在设置里打开开关，本次进程的「打开应用」时机已经过去，
        // 不应该因为一次配置变化补触发全量刷新。
        assertFalse("开关后开也不补触发", gate.consume(enabled = true))
    }

    @Test
    fun 应用层的打开刷新必须走进程级闸门() {
        val source = File(System.getProperty("user.dir") ?: ".")
            .resolve("src/main/kotlin/ai/routin/mytoken/MyTokenApp.kt")
        assertTrue(
            "MyTokenApp 应通过 AppGraph 的闸门触发打开应用刷新",
            source.readText().contains(
                "graph.openAppRefreshGate.consume(settingsState.refresh.openAppRefresh)",
            ),
        )
    }
}
