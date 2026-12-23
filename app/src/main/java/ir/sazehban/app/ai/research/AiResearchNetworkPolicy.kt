package ir.sazehban.app.ai.research

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import okhttp3.Dns
import java.util.Locale

/**
 * Validates research URLs and resolves their destination exactly once per request.
 * The returned addresses are supplied directly to OkHttp's DNS interface so the
 * HTTP client cannot perform a second, attacker-controlled DNS lookup.
 */
internal object AiResearchNetworkPolicy {
    fun parseAndValidate(rawUrl: String): URI {
        val uri = URI(rawUrl.trim())
        require(uri.isAbsolute && uri.scheme.equals("https", ignoreCase = true)) {
            "فقط نشانی امن HTTPS پذیرفته می‌شود."
        }
        require(uri.port == -1 || uri.port == 443) {
            "برای دریافت امن فقط پورت استاندارد HTTPS مجاز است."
        }
        val host = uri.host?.lowercase(Locale.ROOT)
        require(!host.isNullOrBlank() && uri.userInfo == null) {
            "نشانی منبع معتبر نیست."
        }
        require(!host.endsWith('.') && !host.contains(':') && host.contains('.')) {
            "نام میزبان منبع معتبر نیست."
        }
        require(host.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.matches(Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"))
        }) { "نام میزبان منبع معتبر نیست." }
        require(uri.rawQuery.isNullOrBlank() && uri.rawFragment.isNullOrBlank()) {
            "برای حفظ حریم خصوصی، نشانی دارای پارامتر یا fragment پذیرفته نمی‌شود."
        }
        return uri
    }

    fun pinnedDns(expectedHost: String, addresses: List<InetAddress>): Dns {
        require(addresses.isNotEmpty() && addresses.all(::isPublicAddress)) {
            "فقط نشانی‌های عمومی تأییدشده مجاز هستند."
        }
        val normalizedHost = expectedHost.lowercase(Locale.ROOT)
        val immutableAddresses = addresses.toList()
        return object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (!hostname.equals(normalizedHost, ignoreCase = true)) {
                    throw UnknownHostException("Research request attempted to resolve an unexpected host.")
                }
                return immutableAddresses
            }
        }
    }

    /**
     * Fail closed: every A/AAAA answer must be globally routable. This exact list
     * is then pinned into the OkHttp DNS callback for the lifetime of the request.
     */
    fun resolvePublicAddresses(host: String): List<InetAddress> {
        val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
        require(normalized != "localhost" && normalized.contains('.')) {
            "نشانی محلی یا شبکه خصوصی مجاز نیست."
        }
        val addresses = InetAddress.getAllByName(normalized).toList()
        require(addresses.isNotEmpty() && addresses.all(::isPublicAddress)) {
            "نشانی محلی، رزروشده یا شبکه خصوصی مجاز نیست."
        }
        return addresses
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress) return false

        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> isPublicIpv4(bytes)
            is Inet6Address -> isPublicIpv6(bytes)
            else -> false
        }
    }

    private fun isPublicIpv4(b: List<Int>): Boolean {
        val a = b[0]
        val second = b[1]
        val third = b[2]
        return when {
            a == 0 || a == 10 || a == 127 || a >= 224 -> false
            a == 100 && second in 64..127 -> false
            a == 169 && second == 254 -> false
            a == 172 && second in 16..31 -> false
            a == 192 && (second == 0 || second == 168) -> false
            a == 192 && second == 88 && third == 99 -> false
            a == 198 && second in 18..19 -> false
            a == 198 && second == 51 && third == 100 -> false
            a == 203 && second == 0 && third == 113 -> false
            else -> true
        }
    }

    private fun isPublicIpv6(b: List<Int>): Boolean {
        // Accept only global-unicast space, then explicitly deny special-purpose
        // allocations that are not suitable as public research destinations.
        if ((b[0] and 0xe0) != 0x20) return false
        if ((b[0] and 0xfe) == 0xfc) return false // Unique-local
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8) return false // Documentation
        if (b[0] == 0x20 && b[1] == 0x02) return false // 6to4
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00) return false // Teredo
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x02) return false
        // IETF protocol-assignment and benchmarking ranges.
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x02) return false
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x10) return false
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x20) return false
        if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b &&
            b.subList(4, 12).all { it == 0 }) return false // Well-known NAT64 prefix
        return true
    }
}
