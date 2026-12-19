package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.core.security.SecretStore
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.first

/**
 * 服务器同步的「上次地址」与「记住密码」存储。
 *
 * - 上次地址：普通偏好（非密钥），独立 DataStore 文件与 key，不碰 AppPreferences/其他设置；
 * - 记住密码：默认不保存，只经 [SecretStore]（生产为 Android Keystore AES-GCM）加密落盘，
 *   绝不写入 DataStore/SharedPreferences 明文，并按规范化服务端地址隔离。
 */
interface ServerSyncSettingsStore {
    suspend fun readLastAddress(): ServerSyncAddress?
    suspend fun saveLastAddress(address: ServerSyncAddress)
    suspend fun removeLastAddress()
    suspend fun readPassword(address: ServerSyncAddress): String?
    suspend fun savePassword(address: ServerSyncAddress, password: String)
    suspend fun removePassword(address: ServerSyncAddress)
}

private val Context.serverSyncDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mytoken_server_sync"
)

class DataStoreServerSyncSettingsStore(
    private val context: Context,
    private val secretStore: SecretStore,
) : ServerSyncSettingsStore {

    override suspend fun readLastAddress(): ServerSyncAddress? {
        val raw = context.serverSyncDataStore.data.first()[LAST_ADDRESS] ?: return null
        if (raw.isBlank()) return null
        return try {
            ServerSyncAddress.parse(raw)
        } catch (_: ServerSyncFailure) {
            null
        }
    }

    override suspend fun saveLastAddress(address: ServerSyncAddress) {
        context.serverSyncDataStore.edit { prefs ->
            prefs[LAST_ADDRESS] = address.canonicalString
        }
    }

    override suspend fun removeLastAddress() {
        context.serverSyncDataStore.edit { prefs ->
            prefs.remove(LAST_ADDRESS)
        }
    }

    override suspend fun readPassword(address: ServerSyncAddress): String? {
        val bytes = secretStore.read(passwordSecretId(address)) ?: return null
        return String(bytes, Charsets.UTF_8).takeIf { it.isNotEmpty() }
    }

    override suspend fun savePassword(address: ServerSyncAddress, password: String) {
        if (password.isEmpty()) {
            removePassword(address)
            return
        }
        secretStore.save(
            passwordSecretId(address),
            password.toByteArray(Charsets.UTF_8),
        )
    }

    override suspend fun removePassword(address: ServerSyncAddress) {
        secretStore.delete(passwordSecretId(address))
    }

    companion object {
        const val DATASTORE_NAME = "mytoken_server_sync"
        const val LAST_ADDRESS_KEY = "serverSyncLastAddress"
        const val PASSWORD_SECRET_PREFIX = "mytoken.serverSync.password.v1:"

        private val LAST_ADDRESS = stringPreferencesKey(LAST_ADDRESS_KEY)

        /** 按规范化地址派生稳定的 SecretStore 条目 ID。 */
        fun passwordSecretId(address: ServerSyncAddress): UUID =
            UUID.nameUUIDFromBytes(
                (PASSWORD_SECRET_PREFIX + address.canonicalString).toByteArray(Charsets.UTF_8)
            )
    }
}
