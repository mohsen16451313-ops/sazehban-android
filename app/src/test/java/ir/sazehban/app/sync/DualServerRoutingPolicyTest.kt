package ir.sazehban.app.sync

import org.junit.Assert.*
import org.junit.Test

class DualServerRoutingPolicyTest {
    private val iranian = ServerEndpoint.parse("https://iran-api.example")!!
    private val foreign = ServerEndpoint.parse("https://foreign-ai.example")!!

    @Test fun businessSyncCanOnlyUseIranianServer() {
        val topology = DualServerTopology(iranian, foreign)
        val route = DualServerRoutingPolicy.route(RemoteWorkload.BUSINESS_DATA_SYNC, topology, true)
        assertEquals(RouteDestination.IRANIAN_BUSINESS_SERVER, route.destination)
        assertEquals(iranian, route.endpoint)
        assertTrue(route.localStorageRemainsEnabled)
    }

    @Test fun aiAndMediaCanOnlyUseForeignComputeServer() {
        val topology = DualServerTopology(iranian, foreign)
        listOf(
            RemoteWorkload.AI_TEXT_INFERENCE,
            RemoteWorkload.AI_IMAGE_GENERATION,
            RemoteWorkload.AI_VIDEO_RENDER
        ).forEach { workload ->
            val route = DualServerRoutingPolicy.route(workload, topology, true)
            assertEquals(RouteDestination.FOREIGN_AI_SERVER, route.destination)
            assertEquals(foreign, route.endpoint)
            assertTrue(route.localStorageRemainsEnabled)
        }
    }

    @Test fun noCrossRoleFallbackWhenOneServerIsMissing() {
        val onlyForeign = DualServerTopology(null, foreign)
        val onlyIranian = DualServerTopology(iranian, null)
        val business = DualServerRoutingPolicy.route(RemoteWorkload.BUSINESS_DATA_SYNC, onlyForeign, true)
        val ai = DualServerRoutingPolicy.route(RemoteWorkload.AI_IMAGE_GENERATION, onlyIranian, true)
        assertEquals(RouteDestination.LOCAL_DEVICE, business.destination)
        assertNull(business.endpoint)
        assertEquals(RouteDestination.LOCAL_DEVICE, ai.destination)
        assertNull(ai.endpoint)
    }

    @Test fun offlineAlwaysRoutesToLocalDevice() {
        val topology = DualServerTopology(iranian, foreign)
        listOf(
            RemoteWorkload.BUSINESS_DATA_SYNC,
            RemoteWorkload.AI_TEXT_INFERENCE,
            RemoteWorkload.AI_IMAGE_GENERATION,
            RemoteWorkload.AI_VIDEO_RENDER
        ).forEach { workload ->
            val route = DualServerRoutingPolicy.route(workload, topology, false)
            assertEquals(RouteDestination.LOCAL_DEVICE, route.destination)
            assertNull(route.endpoint)
            assertTrue(route.localStorageRemainsEnabled)
        }
    }

    @Test fun missingRequiredEndpointFallsBackToLocal() {
        val route = DualServerRoutingPolicy.route(
            RemoteWorkload.AI_TEXT_INFERENCE, DualServerTopology(null, null), true
        )
        assertEquals(RouteDestination.LOCAL_DEVICE, route.destination)
        assertNull(route.endpoint)
    }
}
