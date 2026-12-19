package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.core.security.SecretStore
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * DataStore 的 `preferencesDataStore` 委托在进程内按文件缓存单一实例；把断言放在
 * 同一个测试方法里，确保文件检查使用与本实例相同的 Robolectric 数据目录。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerSyncSettingsStoreTest {

    private class RecordingSecretStore : SecretStore {
        val storage = LinkedHashMap<UUID, ByteArray>()
        val savedIds = mutableListOf<UUID>()
        val deletedIds = mutableListOf<UUID>()

        override suspend fun save(id: UUID, secret: ByteArray) {
            savedIds.add(id)
            storage[id] = secret.copyOf()
        }

        override suspend fun read(id: UUID): ByteArray? = storage[id]?.copyOf()

        override suspend fun delete(id: UUID) {
            deletedIds.add(id)
            storage.remove(id)
        }
    }

    private lateinit var context: Context
    private lateinit var secretStore: RecordingSecretStore
    private lateinit var store: DataStoreServerSyncSettingsStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        secretStore = RecordingSecretStore()
        store = DataStoreServerSyncSettingsStore(context, secretStore)
    }

    private fun dataStoreFileText(): String {
        val file = File(
            context.filesDir,
            "datastore/${DataStoreServerSyncSettingsStore.DATASTORE_NAME}.preferences_pb",
        )
        assertTrue("DataStore 文件应存在：$file", file.isFile)
        return String(file.readBytes(), Charsets.ISO_8859_1)
    }

    @Test
    fun `last address and encrypted password storage lifecycle`() = runTest {
        // Defaults: nothing stored.
        assertNull(store.readLastAddress())
        assertNull(store.readPassword(ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS)))

        // Last address is stored canonically in an independent DataStore key.
        val parsed = ServerSyncAddress.parse("  HTTP://Example.COM:80/mytoken/  ")
        store.saveLastAddress(parsed)
        val addressRawText = dataStoreFileText()
        assertTrue(addressRawText.contains("http://example.com/mytoken"))
        assertEquals(parsed, store.readLastAddress())

        // Passwords are stored only through SecretStore, keyed by canonical address.
        val addressA = ServerSyncAddress.parse("http://192.168.1.10:8080/")
        val addressAAlias = ServerSyncAddress.parse("HTTP://192.168.1.10:8080")
        val addressB = ServerSyncAddress.parse("http://192.168.1.10:8081")
        val addressSubpath = ServerSyncAddress.parse("http://192.168.1.10:8080/mytoken")
        val addressHttps = ServerSyncAddress.parse("https://192.168.1.10:8080")

        store.savePassword(addressA, "password-a")
        store.savePassword(addressB, "password-b")
        store.savePassword(addressSubpath, "password-subpath")
        store.savePassword(addressHttps, "password-https")

        assertEquals("password-a", store.readPassword(addressA))
        assertEquals("password-a", store.readPassword(addressAAlias))
        assertEquals("password-b", store.readPassword(addressB))
        assertEquals("password-subpath", store.readPassword(addressSubpath))
        assertEquals("password-https", store.readPassword(addressHttps))

        assertTrue(secretStore.savedIds.contains(DataStoreServerSyncSettingsStore.passwordSecretId(addressA)))
        val rawDataStore = dataStoreFileText()
        for (plaintext in listOf("password-a", "password-b", "password-subpath", "password-https")) {
            assertFalse("密码明文不应出现在 DataStore 文件中", rawDataStore.contains(plaintext))
        }

        // Removing one address's password does not affect others.
        store.removePassword(addressA)
        assertNull(store.readPassword(addressA))
        assertNull(store.readPassword(addressAAlias))
        assertEquals("password-b", store.readPassword(addressB))
        assertEquals("password-subpath", store.readPassword(addressSubpath))
        assertEquals("password-https", store.readPassword(addressHttps))
        assertTrue(secretStore.deletedIds.contains(DataStoreServerSyncSettingsStore.passwordSecretId(addressA)))

        // Saving an empty password removes the existing record.
        store.savePassword(addressB, "")
        assertNull(store.readPassword(addressB))

        // Removing the last address clears only the address record; password removal is
        // orchestrated by the ViewModel when clearing the address field.
        store.savePassword(addressHttps, "password-https")
        store.removeLastAddress()
        assertNull(store.readLastAddress())
        assertFalse(dataStoreFileText().contains("http://example.com/mytoken"))
        store.removePassword(addressHttps)
        assertNull(store.readPassword(addressHttps))
    }
}
