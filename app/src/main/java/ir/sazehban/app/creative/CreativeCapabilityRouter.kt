package ir.sazehban.app.creative

/**
 * Explicit signal that an adapter is unavailable before accepting a task.
 * Routers may fall back only for this signal; arbitrary timeouts/errors are
 * ambiguous and must not silently trigger a second provider invocation.
 */
class CreativeEngineUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * Adds a capability-level route to a registry. A route pins its candidate
 * ordering at execution start and falls back only when an adapter explicitly
 * rejects the task as unavailable before execution.
 *
 * The route itself is registered under a private route capability, so it never
 * appears as a candidate for its own underlying capability.
 */
object CreativeCapabilityRouter {
    fun registerRoute(
        registry: CreativeEngineRegistry,
        routeId: String,
        capability: String,
        routeVersion: String = "1.0.0",
        revision: Long = 1L,
        priority: Int = 100,
        contractVersion: Int = 1
    ): CreativeTaskEngine {
        require(routeId.matches(Regex("[A-Za-z0-9._:-]{1,128}")))
        require(capability.matches(Regex("[A-Za-z0-9._:-]{1,90}")))
        val routeCapability = "route.$capability"
        val routed = object : CreativeTaskEngine {
            override val engineId: String = routeId

            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                val candidates = registry.candidates(capability)
                    .filterNot { it.descriptor.engineId == routeId }
                if (candidates.isEmpty()) {
                    throw CreativeEngineUnavailableException("هیچ موتور فعالی برای قابلیت $capability ثبت نشده است.")
                }
                var lastUnavailable: CreativeEngineUnavailableException? = null
                for (candidate in candidates) {
                    try {
                        val providerInput = input.copy(
                            task = input.task.copy(engineId = candidate.descriptor.engineId)
                        )
                        return candidate.engine.execute(providerInput).also { it.validate() }
                    } catch (unavailable: CreativeEngineUnavailableException) {
                        lastUnavailable = unavailable
                    }
                }
                throw CreativeEngineUnavailableException(
                    "تمام موتورهای سازگار برای $capability پیش از پذیرش وظیفه در دسترس نبودند.",
                    lastUnavailable
                )
            }
        }
        registry.register(
            routed,
            CreativeEngineDescriptor(
                engineId = routeId,
                engineVersion = routeVersion,
                contractVersion = contractVersion,
                revision = revision,
                capabilities = setOf(routeCapability),
                priority = priority,
                enabled = true,
                executionMode = CreativeEngineExecutionMode.HYBRID
            )
        )
        return routed
    }
}
