package ai.routin.mytoken.core.crypto

import java.io.File
import java.security.SecureRandom
import java.util.Base64
import kotlin.random.asJavaRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AND-01 回归：握手临时密钥与 GCM nonce 的生产默认随机源必须是
 * [SecureRandom]；固定 random 注入仍能复现确定性测试向量。
 */
class CryptoSessionRandomTest {

    private val sessionId = "5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30"

    @Test
    fun `default random source is backed by SecureRandom`() {
        assertTrue(
            "CryptoSession.defaultRandom 必须由 java.security.SecureRandom 支撑",
            CryptoSession.defaultRandom.asJavaRandom() is SecureRandom,
        )
    }

    @Test
    fun `default ephemeral key pairs are valid and distinct`() {
        val first = CryptoSession.generateEphemeralKeyPair()
        val second = CryptoSession.generateEphemeralKeyPair()

        assertEquals(CryptoSession.PUBLIC_KEY_BYTE_SIZE, first.privateKey.size)
        assertEquals(CryptoSession.PUBLIC_KEY_BYTE_SIZE, first.publicKey.size)
        assertFalse("默认随机源不应重复生成同一私钥", first.privateKey.contentEquals(second.privateKey))
        assertFalse("默认随机源不应重复生成同一公钥", first.publicKey.contentEquals(second.publicKey))
        assertArrayEquals(CryptoSession.publicKeyFromPrivate(first.privateKey), first.publicKey)

        val ab = CryptoSession.x25519SharedSecret(first.privateKey, second.publicKey)
        val ba = CryptoSession.x25519SharedSecret(second.privateKey, first.publicKey)
        assertArrayEquals(ab, ba)
    }

    @Test
    fun `default seal uses fresh nonces that open back`() {
        val key = ByteArray(CryptoSession.KEY_BYTE_SIZE) { (it + 1).toByte() }
        val associatedData = CryptoSession.associatedData(sessionId, CryptoSession.PROTOCOL_VERSION)
        val plaintext = """{"synthetic":"test payload"}""".toByteArray(Charsets.UTF_8)

        val first = CryptoSession.seal(plaintext, key, associatedData)
        val second = CryptoSession.seal(plaintext, key, associatedData)

        assertEquals(CryptoSession.NONCE_BYTE_SIZE, first.nonce.size)
        assertFalse("默认 nonce 不应在两次加密间复用", first.nonce.contentEquals(second.nonce))
        assertEquals(
            String(
                CryptoSession.open(first.nonce, first.ciphertext, first.authenticationTag, key, associatedData),
                Charsets.UTF_8,
            ),
            String(plaintext, Charsets.UTF_8),
        )
    }

    @Test
    fun `injected seeded random reproduces the same key pair and nonce`() {
        val seed = 0x5EED
        val keyPairA = CryptoSession.generateEphemeralKeyPair(kotlin.random.Random(seed))
        val keyPairB = CryptoSession.generateEphemeralKeyPair(kotlin.random.Random(seed))
        assertArrayEquals(keyPairA.privateKey, keyPairB.privateKey)
        assertArrayEquals(keyPairA.publicKey, keyPairB.publicKey)

        val otherSeed = CryptoSession.generateEphemeralKeyPair(kotlin.random.Random(seed + 1))
        assertFalse(keyPairA.privateKey.contentEquals(otherSeed.privateKey))

        val key = ByteArray(CryptoSession.KEY_BYTE_SIZE) { 7 }
        val associatedData = CryptoSession.associatedData(sessionId, CryptoSession.PROTOCOL_VERSION)
        val plaintext = "vector".toByteArray(Charsets.UTF_8)
        val sealedA = CryptoSession.seal(plaintext, key, associatedData, kotlin.random.Random(seed))
        val sealedB = CryptoSession.seal(plaintext, key, associatedData, kotlin.random.Random(seed))
        assertArrayEquals(sealedA.nonce, sealedB.nonce)
        assertArrayEquals(sealedA.ciphertext, sealedB.ciphertext)
        assertArrayEquals(sealedA.authenticationTag, sealedB.authenticationTag)
        // 固定随机源生成 12 字节 nonce（base64 长度可核对），结果保持可复现。
        assertEquals(CryptoSession.NONCE_BYTE_SIZE, sealedA.nonce.size)
        assertEquals(Base64.getEncoder().encodeToString(sealedA.nonce), Base64.getEncoder().encodeToString(sealedB.nonce))
    }

    @Test
    fun `production main sources never use kotlin default random`() {
        val androidRoot = androidRoot()
        val mainSources = androidRoot.walkTopDown()
            .onEnter { dir -> dir.name != "build" && dir.name != ".gradle" }
            .filter { file ->
                file.isFile && file.extension == "kt" &&
                    file.path.contains("${File.separator}src${File.separator}main${File.separator}")
            }
            .toList()
        assertTrue("未找到 Android 主源码文件：$androidRoot", mainSources.isNotEmpty())

        val offenders = mainSources.filter { file ->
            file.readText().contains("Random.Default")
        }
        assertTrue(
            "主源码不应使用非密码学默认随机源：${offenders.map { it.relativeTo(androidRoot).path }}",
            offenders.isEmpty(),
        )

        val cryptoSource = File(
            androidRoot,
            "core/src/main/kotlin/ai/routin/mytoken/core/crypto/CryptoSession.kt",
        ).readText()
        assertTrue("CryptoSession 必须绑定 SecureRandom", cryptoSource.contains("SecureRandom"))
        assertEquals(
            "generateEphemeralKeyPair 与 seal 的默认 random 必须是 defaultRandom",
            2,
            Regex("""random: Random = defaultRandom""").findAll(cryptoSource).count(),
        )

        val transferSource = File(
            androidRoot,
            "feature-transfer/src/main/kotlin/ai/routin/mytoken/feature/transfer/TransferClient.kt",
        ).readText()
        assertTrue(
            "TransferClient 默认密钥对工厂必须调用 CryptoSession.generateEphemeralKeyPair()",
            transferSource.contains("CryptoSession.generateEphemeralKeyPair()"),
        )
    }

    private fun androidRoot(): File {
        val start = File(System.getProperty("user.dir") ?: ".").absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { it.name == "android" }
            ?: error("无法从 $start 定位 android 工程根目录")
    }
}
