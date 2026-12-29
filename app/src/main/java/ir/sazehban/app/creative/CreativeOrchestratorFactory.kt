package ir.sazehban.app.creative

import android.content.Context
import android.os.Looper
import ir.sazehban.app.data.RoomCreativeEngineHealthStore
import ir.sazehban.app.data.RoomCreativeOrchestrationCheckpoint
import ir.sazehban.app.data.SazehbanDatabase

/**
 * Production composition root for creative workflows.
 *
 * Call create() from a worker thread. It wires durable Room checkpoints and
 * durable, privacy-minimal engine health telemetry into the same orchestrator.
 */
object CreativeOrchestratorFactory {
    fun create(
        context: Context,
        organizationId: String,
        budget: CreativeResourceBudget,
        engineRegistry: CreativeEngineRegistry,
        retryBaseDelayMs: Long = 150L,
        maxConsecutiveEngineFailures: Int = 3,
        circuitCooldownMs: Long = 30_000L
    ): CreativeOrchestrator {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "ساخت هماهنگ‌کننده پایدار باید خارج از نخ اصلی انجام شود."
        }
        require(organizationId.isNotBlank())
        val database = SazehbanDatabase.get(context.applicationContext)
        val healthMonitor = CreativeEngineHealthMonitor(RoomCreativeEngineHealthStore(database))
        val checkpoint = RoomCreativeOrchestrationCheckpoint(database, organizationId)
        return CreativeOrchestrator(
            budget = budget,
            engineRegistry = engineRegistry,
            checkpoint = checkpoint,
            retryBaseDelayMs = retryBaseDelayMs,
            maxConsecutiveEngineFailures = maxConsecutiveEngineFailures,
            circuitCooldownMs = circuitCooldownMs,
            healthMonitor = healthMonitor
        )
    }


    /**
     * Creates a conservative device-aware budget for local Android execution.
     * GPU units remain logical scheduler tokens until a concrete GPU adapter
     * reports supported execution capacity; this method never invents GPU cores.
     */
    fun createForDevice(
        context: Context,
        organizationId: String,
        engineRegistry: CreativeEngineRegistry,
        retryBaseDelayMs: Long = 150L,
        maxConsecutiveEngineFailures: Int = 3,
        circuitCooldownMs: Long = 30_000L
    ): CreativeOrchestrator {
        val app = context.applicationContext
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val budget = CreativeAdaptiveBudgetPolicy.forDevice(
            availableProcessors = Runtime.getRuntime().availableProcessors(),
            memoryClassMb = activityManager.memoryClass,
            lowRamDevice = activityManager.isLowRamDevice
        )
        return create(
            context = app,
            organizationId = organizationId,
            budget = budget,
            engineRegistry = engineRegistry,
            retryBaseDelayMs = retryBaseDelayMs,
            maxConsecutiveEngineFailures = maxConsecutiveEngineFailures,
            circuitCooldownMs = circuitCooldownMs
        )
    }

    /**
     * Convenience composition root for capability-routed providers.
     * Each map entry is routeId -> required provider capability. Task specs
     * must reference routeId as engineId. Adapters remain explicit local code;
     * this method never downloads or executes remote plugin code.
     */
    fun createWithCapabilityRoutes(
        context: Context,
        organizationId: String,
        budget: CreativeResourceBudget,
        providers: List<CreativeRegisteredEngine>,
        routeCapabilities: Map<String, String>,
        retryBaseDelayMs: Long = 150L,
        maxConsecutiveEngineFailures: Int = 3,
        circuitCooldownMs: Long = 30_000L
    ): CreativeOrchestrator {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "ساخت هماهنگ‌کننده پایدار باید خارج از نخ اصلی انجام شود."
        }
        require(providers.isNotEmpty()) { "حداقل یک آداپتور باید ثبت شود." }
        require(routeCapabilities.isNotEmpty()) { "حداقل یک مسیر قابلیت باید تعریف شود." }
        val registry = CreativeEngineRegistry()
        providers.forEach { registered ->
            registry.register(registered.engine, registered.descriptor)
        }
        routeCapabilities.toSortedMap().forEach { (routeId, capability) ->
            CreativeCapabilityRouter.registerRoute(registry, routeId, capability)
        }
        return create(
            context = context,
            organizationId = organizationId,
            budget = budget,
            engineRegistry = registry,
            retryBaseDelayMs = retryBaseDelayMs,
            maxConsecutiveEngineFailures = maxConsecutiveEngineFailures,
            circuitCooldownMs = circuitCooldownMs
        )
    }
}
