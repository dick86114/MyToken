package ai.routin.mytoken.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidKeystoreSecretStorePayloadTest {

    @Test
    fun parsePayload_splitsValidPayload() {
        val iv = ByteArray(12) { it.toByte() }
        val ciphertext = ByteArray(32) { (it + 100).toByte() }
        val payload = ByteArray(1 + iv.size + ciphertext.size)
        payload[0] = iv.size.toByte()
        iv.copyInto(payload, 1)
        ciphertext.copyInto(payload, 1 + iv.size)

        val parsed = AndroidKeystoreSecretStore.parsePayload(payload)

        assertArrayEquals(iv, parsed.iv)
        assertArrayEquals(ciphertext, parsed.ciphertext)
    }

    @Test
    fun parsePayload_rejectsEmptyTruncatedOrUndersizedPayloads() {
        assertPayloadRejected(ByteArray(0))
        // 没有 IV 长度
        assertPayloadRejected(byteArrayOf(0))
        // IV 长度声明大于负载
        assertPayloadRejected(byteArrayOf(12, 1, 2, 3))
        // IV 长度为 0
        assertPayloadRejected(ByteArray(20).also { it[0] = 0 })
        // 密文不足一个 GCM tag（16 字节）
        val shortCiphertext = ByteArray(1 + 12 + 15)
        shortCiphertext[0] = 12
        assertPayloadRejected(shortCiphertext)
    }

    @Test
    fun parsePayload_acceptsLargeIvLengthByteAsUnsigned() {
        // 旧实现 `payload[0].toInt()` 会把 >=128 的长度当作负数；校验后应明确拒绝而不是越界。
        val payload = ByteArray(1 + 8) { index -> if (index == 0) 0xFF.toByte() else 1 }
        val error = assertThrows(SecretPayloadFormatException::class.java) {
            AndroidKeystoreSecretStore.parsePayload(payload)
        }
        assertEquals("secret payload is truncated", error.message)
    }

    private fun assertPayloadRejected(payload: ByteArray) {
        assertThrows(SecretPayloadFormatException::class.java) {
            AndroidKeystoreSecretStore.parsePayload(payload)
        }
    }
}
