package ai.routin.mytoken.feature.transfer

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

internal class TransferAddressRejectedException(message: String) : Exception(message)

/**
 * 与 Docker 端 `resolveLANTransferIPs` 对齐的扫码迁移地址策略：
 * 仅允许 loopback 与 RFC 1918 IPv4（127/8、10/8、192.168/16、172.16–31/12），
 * 以及 IPv6 loopback `::1`。link-local（含 169.254.169.254 metadata）、CGNAT
 * （100.64.0.0/10）、组播、未指定地址与所有公网地址一律拒绝。
 */
internal object TransferAddressPolicy {

    fun isAllowed(address: InetAddress): Boolean {
        val bytes = address.address
        return when {
            address is Inet4Address && bytes.size == 4 -> isAllowedIpv4(bytes)
            address is Inet6Address && bytes.size == 16 -> {
                if (isIpv4Mapped(bytes)) {
                    isAllowedIpv4(bytes.copyOfRange(12, 16))
                } else {
                    isIpv6Loopback(bytes)
                }
            }
            bytes.size == 4 -> isAllowedIpv4(bytes)
            bytes.size == 16 -> isIpv4Mapped(bytes) && isAllowedIpv4(bytes.copyOfRange(12, 16)) ||
                isIpv6Loopback(bytes)
            else -> false
        }
    }

    /** 校验 DNS 解析结果的全部地址；任一非私有/空结果都整组拒绝，随后只连接已验证 IP。 */
    fun validateResolved(host: String, addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.isEmpty()) {
            throw TransferAddressRejectedException("transfer host did not resolve: $host")
        }
        if (addresses.any { !isAllowed(it) }) {
            throw TransferAddressRejectedException(
                "transfer host must be a loopback or RFC 1918 address"
            )
        }
        return addresses
    }

    fun isAllowedIpv4Literal(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return false
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        return isAllowedIpv4(byteArrayOf(
            octets[0].toByte(),
            octets[1].toByte(),
            octets[2].toByte(),
            octets[3].toByte(),
        ))
    }

    private fun isAllowedIpv4(bytes: ByteArray): Boolean {
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return when {
            first == 127 -> true // loopback
            first == 10 -> true
            first == 192 && second == 168 -> true
            first == 172 && second in 16..31 -> true
            else -> false
        }
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        for (index in 0 until 10) if (bytes[index].toInt() != 0) return false
        return (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
    }

    private fun isIpv6Loopback(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        for (index in 0 until 15) if (bytes[index].toInt() != 0) return false
        return bytes[15].toInt() == 1
    }
}
