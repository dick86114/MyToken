package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.core.security.SecretStore
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.first

/**
 * 服务器同步的「上次地址 / 上次账号」与「记住密码」存储。
 *
 * - 上次地址与按地址记忆的上次用户名：普通偏好（非密钥），独立 DataStore 文件与 key，
 *   不碰 AppPreferences/其他设置；
 * - 记住密码：默认不保存，只经 [SecretStore]（生产为 Android Keystore AES-GCM）加密落盘，
 *   绝不写入 DataStore/SharedPreferences 明文，并按「规范化服务端地址 + 账号」隔离，
 *   同一地址的多个账号互不覆盖。用户名按服务端规则大小写不敏感归一化；
 * - 旧版仅按地址保存的 v1 密码记录在账号为空时仍可读取，升级后已记住的密码不丢失。
 */
interface ServerSyncSettingsStore {
    suspend fun readLastAddress(): ServerSyncAddress?
    suspend fun saveLastAddress(address: ServerSyncAddress)
    suspend fun removeLastAddress()
    suspend fun readLastUsername(address: ServerSyncAddress): String?
    suspend fun saveLastUsername(address: ServerSyncAddress, username: String)
    suspend fun removeLastUsername(address: ServerSyncAddress)
    suspend fun readPassword(address: ServerSyncAddress, username: String): String?
    suspend fun savePassword(address: ServerSyncAddress, username: String, password: String)
    suspend fun removePassword(address: ServerSyncAddress, username: String)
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

    override suspend fun readLastUsername(address: ServerSyncAddress): String? {
        val raw = context.serverSyncDataStore.data.first()[lastUsernameKey(address)] ?: return null
        return raw.trim().takeIf { it.isNotEmpty() }
    }

    override suspend fun saveLastUsername(address: ServerSyncAddress, username: String) {
        val trimmed = username.trim()
        context.serverSyncDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(lastUsernameKey(address))
            } else {
                prefs[lastUsernameKey(address)] = trimmed
            }
        }
    }

    override suspend fun removeLastUsername(address: ServerSyncAddress) {
        context.serverSyncDataStore.edit { prefs ->
            prefs.remove(lastUsernameKey(address))
        }
    }

    override suspend fun readPassword(address: ServerSyncAddress, username: String): String? {
        val current = secretStore.read(passwordSecretId(address, username))
            ?.let { String(it, Charsets.UTF_8).takeIf { text -> text.isNotEmpty() } }
        if (current != null) return current
        // 账号为空时兼容旧版仅按地址保存的密码记录；有明确账号时不回退，避免串号。
        if (normalizeUsername(username).isNotEmpty()) return null
        val legacy = secretStore.read(legacyPasswordSecretId(address)) ?: return null
        return String(legacy, Charsets.UTF_8).takeIf { it.isNotEmpty() }
    }

    override suspend fun savePassword(
        address: ServerSyncAddress,
        username: String,
        password: String,
    ) {
        if (password.isEmpty()) {
            removePassword(address, username)
            return
        }
        secretStore.save(
            passwordSecretId(address, username),
            password.toByteArray(Charsets.UTF_8),
        )
    }

    override suspend fun removePassword(address: ServerSyncAddress, username: String) {
        secretStore.delete(passwordSecretId(address, username))
        if (normalizeUsername(username).isEmpty()) {
            secretStore.delete(legacyPasswordSecretId(address))
        }
    }

    companion object {
        const val DATASTORE_NAME = "mytoken_server_sync"
        const val LAST_ADDRESS_KEY = "serverSyncLastAddress"
        const val LAST_USERNAME_KEY_PREFIX = "serverSyncLastUsername.v1:"
        const val PASSWORD_SECRET_PREFIX = "mytoken.serverSync.password.v2:"
        const val LEGACY_PASSWORD_SECRET_PREFIX = "mytoken.serverSync.password.v1:"

        private val LAST_ADDRESS = stringPreferencesKey(LAST_ADDRESS_KEY)

        private fun lastUsernameKey(address: ServerSyncAddress): Preferences.Key<String> =
            stringPreferencesKey(LAST_USERNAME_KEY_PREFIX + address.canonicalString)

        /** 服务端用户名大小写不敏感且唯一；存储键同样归一化，避免 Admin/admin 重复记密码。 */
        fun normalizeUsername(username: String): String =
            username.trim().lowercase(Locale.ROOT)

        /** 按规范化地址 + 归一化账号派生稳定的 SecretStore 条目 ID。 */
        fun passwordSecretId(address: ServerSyncAddress, username: String): UUID =
            UUID.nameUUIDFromBytes(
                (
                    PASSWORD_SECRET_PREFIX +
                        address.canonicalString +
                        "|" +
                        normalizeUsername(username)
                    ).toByteArray(Charsets.UTF_8)
            )

        /** 旧版仅按规范化地址派生的条目 ID，只在账号为空时作为读取/删除兼容使用。 */
        fun legacyPasswordSecretId(address: ServerSyncAddress): UUID =
            UUID.nameUUIDFromBytes(
                (LEGACY_PASSWORD_SECRET_PREFIX + address.canonicalString).toByteArray(Charsets.UTF_8)
            )
    }
}
