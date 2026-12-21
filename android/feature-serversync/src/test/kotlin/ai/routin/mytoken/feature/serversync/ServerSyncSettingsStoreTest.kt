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
    fun `last address last username and encrypted password storage lifecycle`() = runTest {
        // Defaults: nothing stored.
        val defaultAddress = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS)
        assertNull(store.readLastAddress())
        assertNull(store.readLastUsername(defaultAddress))
        assertNull(store.readPassword(defaultAddress, ""))
        assertNull(store.readPassword(defaultAddress, "alice"))

        // Last address is stored canonically in an independent DataStore key.
        val parsed = ServerSyncAddress.parse("  HTTP://Example.COM:80/mytoken/  ")
        store.saveLastAddress(parsed)
        val addressRawText = dataStoreFileText()
        assertTrue(addressRawText.contains("http://example.com/mytoken"))
        assertEquals(parsed, store.readLastAddress())

        // Last username is remembered per address; blank clears the record.
        store.saveLastUsername(parsed, "  Alice  ")
        assertEquals("Alice", store.readLastUsername(parsed))
        val otherAddress = ServerSyncAddress.parse("http://other.example.com")
        assertNull(store.readLastUsername(otherAddress))
        store.saveLastUsername(parsed, "   ")
        assertNull(store.readLastUsername(parsed))
        store.saveLastUsername(parsed, "admin")
        assertEquals("admin", store.readLastUsername(parsed))
        store.removeLastUsername(parsed)
        assertNull(store.readLastUsername(parsed))

        // Passwords are stored only through SecretStore, keyed by canonical address + username.
        val addressA = ServerSyncAddress.parse("http://192.168.1.10:8080/")
        val addressAAlias = ServerSyncAddress.parse("HTTP://192.168.1.10:8080")
        val addressB = ServerSyncAddress.parse("http://192.168.1.10:8081")
        val addressSubpath = ServerSyncAddress.parse("http://192.168.1.10:8080/mytoken")
        val addressHttps = ServerSyncAddress.parse("https://192.168.1.10:8080")

        store.savePassword(addressA, "", "password-a")
        store.savePassword(addressA, "Alice", "password-alice")
        store.savePassword(addressB, "", "password-b")
        store.savePassword(addressSubpath, "", "password-subpath")
        store.savePassword(addressHttps, "", "password-https")

        assertEquals("password-a", store.readPassword(addressA, ""))
        assertEquals("password-a", store.readPassword(addressAAlias, ""))
        // Same address with different accounts must not overwrite each other.
        assertEquals("password-alice", store.readPassword(addressA, "alice"))
        assertEquals("password-alice", store.readPassword(addressAAlias, "  ALICE "))
        assertNull(store.readPassword(addressA, "bob"))
        assertNull(store.readPassword(addressB, "alice"))
        assertEquals("password-b", store.readPassword(addressB, ""))
        assertEquals("password-subpath", store.readPassword(addressSubpath, ""))
        assertEquals("password-https", store.readPassword(addressHttps, ""))

        assertTrue(secretStore.savedIds.contains(DataStoreServerSyncSettingsStore.passwordSecretId(addressA, "Alice")))
        val rawDataStore = dataStoreFileText()
        for (plaintext in listOf(
            "password-a",
            "password-alice",
            "password-b",
            "password-subpath",
            "password-https",
        )) {
            assertFalse("密码明文不应出现在 DataStore 文件中", rawDataStore.contains(plaintext))
        }

        // Legacy v1 (address-only) password still loads for blank username only.
        val legacyAddress = ServerSyncAddress.parse("http://legacy.example.com")
        secretStore.save(
            DataStoreServerSyncSettingsStore.legacyPasswordSecretId(legacyAddress),
            "password-legacy".toByteArray(Charsets.UTF_8),
        )
        assertEquals("password-legacy", store.readPassword(legacyAddress, ""))
        assertNull(store.readPassword(legacyAddress, "alice"))
        // Saving a v2 blank-username password takes precedence over the legacy entry.
        store.savePassword(legacyAddress, "", "password-new")
        assertEquals("password-new", store.readPassword(legacyAddress, ""))
        // Removing blank-username credentials clears both v2 and legacy records.
        store.removePassword(legacyAddress, "")
        assertNull(store.readPassword(legacyAddress, ""))
        assertTrue(
            secretStore.deletedIds.contains(
                DataStoreServerSyncSettingsStore.legacyPasswordSecretId(legacyAddress)
            )
        )

        // Removing one account's password does not affect siblings on the same address.
        store.removePassword(addressA, "Alice")
        assertNull(store.readPassword(addressA, "alice"))
        assertNull(store.readPassword(addressAAlias, "ALICE"))
        assertEquals("password-a", store.readPassword(addressA, ""))
        assertEquals("password-b", store.readPassword(addressB, ""))
        assertEquals("password-subpath", store.readPassword(addressSubpath, ""))
        assertEquals("password-https", store.readPassword(addressHttps, ""))
        assertTrue(secretStore.deletedIds.contains(DataStoreServerSyncSettingsStore.passwordSecretId(addressA, "Alice")))

        // Saving an empty password removes the existing record.
        store.savePassword(addressB, "", "")
        assertNull(store.readPassword(addressB, ""))

        // Removing the last address clears only the address record; password removal is
        // orchestrated by the ViewModel when clearing the address field.
        store.savePassword(addressHttps, "", "password-https")
        store.removeLastAddress()
        assertNull(store.readLastAddress())
        assertFalse(dataStoreFileText().contains("http://example.com/mytoken"))
        store.removePassword(addressHttps, "")
        assertNull(store.readPassword(addressHttps, ""))
    }
}
