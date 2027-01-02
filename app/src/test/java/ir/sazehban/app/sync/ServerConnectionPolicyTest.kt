package ir.sazehban.app.sync

import org.junit.Assert.*
import org.junit.Test

class ServerConnectionPolicyTest {
    @Test fun acceptsHttpsAndRejectsPlainHttpByDefault() {
        assertEquals("https://temporary.example", ServerEndpoint.parse(" https://temporary.example/ ")?.baseUrl)
        assertNull(ServerEndpoint.parse("http://temporary.example"))
    }

    @Test fun permitsLoopbackHttpOnlyWhenExplicitlyEnabled() {
        assertEquals("http://127.0.0.1:8080", ServerEndpoint.parse("http://127.0.0.1:8080", true)?.baseUrl)
        assertNull(ServerEndpoint.parse("http://127.0.0.1:8080"))
        assertNull(ServerEndpoint.parse("http://localhost:8080"))
        assertNull(ServerEndpoint.parse("http://temporary.example:8080", true))
    }

    @Test fun permitsIpv6LoopbackHttpOnlyWhenExplicitlyEnabled() {
        assertEquals(
            "http://[::1]:8080",
            ServerEndpoint.parse("http://[::1]:8080", true)?.baseUrl
        )
        assertNull(ServerEndpoint.parse("http://[::1]:8080"))
    }

    @Test fun loopbackHttpAllowlistRejectsOtherLocalAndLookalikeHosts() {
        listOf(
            "http://localhost:8080",
            "http://127.0.0.1:8080",
            "http://[::1]:8080"
        ).forEach { endpoint ->
            assertNotNull("Explicitly approved loopback endpoint should be accepted: $endpoint",
                ServerEndpoint.parse(endpoint, allowLoopbackHttp = true))
        }

        listOf(
            "http://127.0.0.2:8080",
            "http://192.168.1.10:8080",
            "http://localhost.evil:8080",
            "http://127.0.0.1.evil:8080"
        ).forEach { endpoint ->
            assertNull("Non-allowlisted or lookalike endpoint must be rejected: $endpoint",
                ServerEndpoint.parse(endpoint, allowLoopbackHttp = true))
        }
    }

    @Test fun rejectsCredentialsQueryAndFragment() {
        assertNull(ServerEndpoint.parse("https://user:pass@example.com"))
        assertNull(ServerEndpoint.parse("https://example.com?token=secret"))
        assertNull(ServerEndpoint.parse("https://example.com#fragment"))
    }

    @Test fun acceptsOnlyValidExplicitPortRange() {
        assertEquals("https://temporary.example:1", ServerEndpoint.parse("https://temporary.example:1")?.baseUrl)
        assertEquals("https://temporary.example:65535", ServerEndpoint.parse("https://temporary.example:65535")?.baseUrl)
        assertNull(ServerEndpoint.parse("https://temporary.example:0"))
        assertNull(ServerEndpoint.parse("https://temporary.example:65536"))
        assertNull(ServerEndpoint.parse("https://temporary.example:"))
    }

    @Test fun rejectsMalformedExplicitPorts() {
        listOf(
            "https://temporary.example:abc",
            "https://temporary.example:-1",
            "https://temporary.example:+80",
            "https://temporary.example:80:90"
        ).forEach { endpoint ->
            assertNull("Malformed explicit port must be rejected: $endpoint", ServerEndpoint.parse(endpoint))
        }
    }

    @Test fun offlineOnlyNeverAttemptsRemoteServer() {
        val endpoint = ServerEndpoint.parse("https://temporary.example")
        val decision = ServerConnectionPolicy.decide(SyncExecutionMode.OFFLINE_ONLY, endpoint, true)
        assertTrue(decision.useLocalStorage)
        assertFalse(decision.mayAttemptServer)
        assertNull(decision.endpoint)
    }

    @Test fun offlineFirstKeepsLocalStorageAndUsesServerOnlyWhenReachable() {
        val endpoint = ServerEndpoint.parse("https://temporary.example")
        val online = ServerConnectionPolicy.decide(SyncExecutionMode.OFFLINE_FIRST, endpoint, true)
        val offline = ServerConnectionPolicy.decide(SyncExecutionMode.OFFLINE_FIRST, endpoint, false)
        assertTrue(online.useLocalStorage)
        assertTrue(online.mayAttemptServer)
        assertEquals(endpoint, online.endpoint)
        assertTrue(offline.useLocalStorage)
        assertFalse(offline.mayAttemptServer)
        assertNull(offline.endpoint)
    }

    @Test fun missingEndpointNeverAttemptsServer() {
        val decision = ServerConnectionPolicy.decide(SyncExecutionMode.SERVER_PREFERRED, null, true)
        assertTrue(decision.useLocalStorage)
        assertFalse(decision.mayAttemptServer)
    }
}
