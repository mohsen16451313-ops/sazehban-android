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
        assertNull(ServerEndpoint.parse("http://temporary.example:8080", true))
    }

    @Test fun permitsIpv6LoopbackHttpOnlyWhenExplicitlyEnabled() {
        assertEquals(
            "http://[::1]:8080",
            ServerEndpoint.parse("http://[::1]:8080", true)?.baseUrl
        )
        assertNull(ServerEndpoint.parse("http://[::1]:8080"))
    }

    @Test fun rejectsCredentialsQueryAndFragment() {
        assertNull(ServerEndpoint.parse("https://user:pass@example.com"))
        assertNull(ServerEndpoint.parse("https://example.com?token=secret"))
        assertNull(ServerEndpoint.parse("https://example.com#fragment"))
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
