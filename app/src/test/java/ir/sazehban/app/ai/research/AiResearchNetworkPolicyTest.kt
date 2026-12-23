package ir.sazehban.app.ai.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress

class AiResearchNetworkPolicyTest {
    @Test
    fun acceptsOnlyHttpsOnStandardPort() {
        assertEquals("https", AiResearchNetworkPolicy.parseAndValidate("https://example.com/feed").scheme)
        assertRejected("http://example.com/feed")
        assertRejected("https://example.com:8443/feed")
    }

    @Test
    fun rejectsCredentialsQueryAndFragment() {
        assertRejected("https://user:pass@example.com/feed")
        assertRejected("https://example.com/feed?token=secret")
        assertRejected("https://example.com/feed#private")
    }

    @Test
    fun rejectsLocalAndReservedIpv4Ranges() {
        listOf(
            "0.0.0.1", "10.1.2.3", "100.64.0.1", "127.0.0.1",
            "169.254.1.1", "172.16.0.1", "192.0.2.1", "192.168.1.1",
            "198.18.0.1", "198.51.100.1", "203.0.113.1", "224.0.0.1"
        ).forEach { ip ->
            assertFalse("$ip must not be public", AiResearchNetworkPolicy.isPublicAddress(InetAddress.getByName(ip)))
        }
    }

    @Test
    fun acceptsPublicIpv4Address() {
        assertTrue(AiResearchNetworkPolicy.isPublicAddress(InetAddress.getByName("1.1.1.1")))
    }

    @Test
    fun acceptsPublicGlobalUnicastIpv6Address() {
        assertTrue(
            AiResearchNetworkPolicy.isPublicAddress(
                InetAddress.getByName("2606:4700:4700::1111")
            )
        )
    }

    @Test
    fun rejectsPrivateAndSpecialIpv6Ranges() {
        listOf(
            "::1", "fe80::1", "fc00::1", "ff02::1", "2001:db8::1", "2002::1",
            "2001::1", "2001:2::1", "2001:10::1", "2001:20::1", "64:ff9b::1"
        ).forEach { ip ->
            assertFalse("$ip must not be public", AiResearchNetworkPolicy.isPublicAddress(InetAddress.getByName(ip)))
        }
    }


    @Test
    fun pinnedDnsRejectsAnUnvalidatedPrivateAddress() {
        try {
            AiResearchNetworkPolicy.pinnedDns(
                "example.com",
                listOf(InetAddress.getByName("127.0.0.1"))
            )
            fail("Private addresses must never be accepted by the pinned resolver")
        } catch (_: IllegalArgumentException) {
            // Expected: callers cannot bypass address validation.
        }
    }

    @Test
    fun pinnedDnsReturnsOnlyValidatedAddressesForTheExpectedHost() {
        val pinned = listOf(InetAddress.getByName("1.1.1.1"))
        val dns = AiResearchNetworkPolicy.pinnedDns("example.com", pinned)
        assertEquals(pinned, dns.lookup("example.com"))
        try {
            dns.lookup("attacker.example")
            fail("Unexpected host must not be resolved")
        } catch (_: java.net.UnknownHostException) {
            // Expected: the resolver is pinned to one validated hostname.
        }
    }

    private fun assertRejected(url: String) {
        try {
            AiResearchNetworkPolicy.parseAndValidate(url)
            fail("Expected URL to be rejected: $url")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
