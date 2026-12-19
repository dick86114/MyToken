package ai.routin.mytoken

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 「从服务器同步」需要访问用户填写的明文 http 局域网服务端，manifest 必须放行。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerSyncManifestTest {
    @Test
    fun manifestAllowsCleartextTrafficForLanServerSync() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val flags = context.applicationInfo.flags
        assertTrue(
            "AndroidManifest 应设置 usesCleartextTraffic=true 以支持局域网 http 服务端",
            flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0,
        )
    }
}
