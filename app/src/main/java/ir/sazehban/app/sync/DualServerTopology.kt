package ir.sazehban.app.sync

import android.content.Context

/**
 * Provider-neutral two-server topology.
 * Iranian endpoint: business data and synchronization.
 * Foreign endpoint: explicitly selected AI/media workloads.
 * Local Room remains enabled for every route.
 */
data class DualServerTopology(
    val iranianBusinessApi: ServerEndpoint?,
    val foreignAiCompute: ServerEndpoint?
)

enum class RemoteWorkload {
    BUSINESS_DATA_SYNC,
    AI_TEXT_INFERENCE,
    AI_IMAGE_GENERATION,
    AI_VIDEO_RENDER
}

enum class RouteDestination {
    LOCAL_DEVICE,
    IRANIAN_BUSINESS_SERVER,
    FOREIGN_AI_SERVER
}

data class WorkloadRoute(
    val destination: RouteDestination,
    val endpoint: ServerEndpoint?,
    val localStorageRemainsEnabled: Boolean = true
)

object DualServerRoutingPolicy {
    /**
     * Fail closed to local execution. Business data is never routed to the
     * foreign AI host, and AI/media jobs are never routed to the Iranian
     * business-data host by implicit fallback.
     */
    fun route(
        workload: RemoteWorkload,
        topology: DualServerTopology,
        networkAvailable: Boolean
    ): WorkloadRoute {
        if (!networkAvailable) return WorkloadRoute(RouteDestination.LOCAL_DEVICE, null)

        return when (workload) {
            RemoteWorkload.BUSINESS_DATA_SYNC ->
                topology.iranianBusinessApi?.let {
                    WorkloadRoute(RouteDestination.IRANIAN_BUSINESS_SERVER, it)
                } ?: WorkloadRoute(RouteDestination.LOCAL_DEVICE, null)

            RemoteWorkload.AI_TEXT_INFERENCE,
            RemoteWorkload.AI_IMAGE_GENERATION,
            RemoteWorkload.AI_VIDEO_RENDER ->
                topology.foreignAiCompute?.let {
                    WorkloadRoute(RouteDestination.FOREIGN_AI_SERVER, it)
                } ?: WorkloadRoute(RouteDestination.LOCAL_DEVICE, null)
        }
    }
}

/** Stores only validated HTTPS base URLs; credentials never belong in endpoint URLs. */
object DualServerTopologyStore {
    private const val PREFERENCES_FILE = "sazehban_server_topology"
    private const val IRANIAN_API_KEY = "iranian_business_api_url"
    private const val FOREIGN_AI_KEY = "foreign_ai_compute_url"

    fun load(context: Context): DualServerTopology {
        val preferences = context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
        return DualServerTopology(
            iranianBusinessApi = ServerEndpoint.parse(preferences.getString(IRANIAN_API_KEY, "").orEmpty()),
            foreignAiCompute = ServerEndpoint.parse(preferences.getString(FOREIGN_AI_KEY, "").orEmpty())
        )
    }

    /** Blank values clear endpoints. Both URLs validate before the atomic commit. */
    fun save(
        context: Context,
        iranianBusinessApiUrl: String,
        foreignAiComputeUrl: String
    ): Boolean {
        val iranian = iranianBusinessApiUrl.trim()
        val foreign = foreignAiComputeUrl.trim()
        if (iranian.isNotEmpty() && ServerEndpoint.parse(iranian) == null) return false
        if (foreign.isNotEmpty() && ServerEndpoint.parse(foreign) == null) return false

        return context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(IRANIAN_API_KEY, iranian)
            .putString(FOREIGN_AI_KEY, foreign)
            .commit()
    }
}
