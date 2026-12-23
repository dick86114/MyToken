package ai.routin.mytoken.feature.transfer

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferAddressPolicyTest {

    private fun ipv4(vararg octets: Int): InetAddress =
        InetAddress.getByAddress(byteArrayOf(
            octets[0].toByte(),
            octets[1].toByte(),
            octets[2].toByte(),
            octets[3].toByte(),
        ))

    private fun ipv6(vararg bytes: Int): InetAddress =
        InetAddress.getByAddress(ByteArray(16) { index ->
            if (index < bytes.size) bytes[index].toByte() else 0
        })

    @Test
    fun `allowed addresses match the Docker LAN policy exactly`() {
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(127, 0, 0, 1)))
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(127, 255, 255, 254)))
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(10, 0, 0, 1)))
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(192, 168, 1, 10)))
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(172, 16, 0, 1)))
        assertTrue(TransferAddressPolicy.isAllowed(ipv4(172, 31, 255, 254)))
        // IPv6 loopback only (QR 默认只发布 IPv4；::1 用于测试与 localhost)。
        assertTrue(TransferAddressPolicy.isAllowed(ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)))
        // IPv4-mapped IPv6 按 IPv4 规则处理。
        assertTrue(TransferAddressPolicy.isAllowed(
            ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 192, 168, 1, 1),
        ))
    }

    @Test
    fun `rejects public link-local cgnat multicast unspecified and public IPv6`() {
        listOf(
            ipv4(8, 8, 8, 8),
            ipv4(169, 254, 169, 254),
            ipv4(169, 254, 1, 1),
            ipv4(100, 64, 0, 1),
            ipv4(100, 100, 100, 200),
            ipv4(0, 0, 0, 0),
            ipv4(224, 0, 0, 1),
            ipv4(172, 32, 0, 1),
            ipv4(11, 0, 0, 1),
            ipv4(192, 169, 0, 1),
            ipv6(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2),
            ipv6(0xFD, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            ipv6(0xFE, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            ipv6(0x20, 0x01, 0x48, 0x60, 0x48, 0x60, 0, 0, 0, 0, 0, 0, 0, 0, 0x88, 0x88),
        ).forEach { address ->
            assertFalse("应拒绝 ${address.hostAddress}", TransferAddressPolicy.isAllowed(address))
        }
    }

    @Test
    fun `validateResolved requires non empty and every answer private`() {
        val privateOnly = listOf(ipv4(127, 0, 0, 1), ipv4(192, 168, 1, 10))
        assertEquals(privateOnly, TransferAddressPolicy.validateResolved("mac.local", privateOnly))

        assertThrows(TransferAddressRejectedException::class.java) {
            TransferAddressPolicy.validateResolved("empty.local", emptyList())
        }
        assertThrows(TransferAddressRejectedException::class.java) {
            TransferAddressPolicy.validateResolved(
                "mixed.local",
                listOf(ipv4(192, 168, 1, 10), ipv4(8, 8, 8, 8)),
            )
        }
        assertThrows(TransferAddressRejectedException::class.java) {
            TransferAddressPolicy.validateResolved("public.local", listOf(ipv4(1, 1, 1, 1)))
        }
    }
}
