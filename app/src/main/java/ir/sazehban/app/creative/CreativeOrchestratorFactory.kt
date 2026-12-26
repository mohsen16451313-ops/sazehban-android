package ir.sazehban.app.creative

import android.content.Context
import android.os.Looper
import ir.sazehban.app.data.RoomCreativeEngineHealthStore
import ir.sazehban.app.data.RoomCreativeOrchestrationCheckpoint
import ir.sazehban.app.data.SazehbanDatabase
import ir.sazehban.app.ai.runtime.LocalWhisperAsrTaskEngine
import ir.sazehban.app.ai.runtime.LocalDiffusionImageTaskEngine
import ir.sazehban.app.ai.runtime.LocalSpeechSynthesisTaskEngine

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
        // Register the built-in metric geometry renderer unless the host has
        // explicitly supplied/disabled that engine in its reviewed registry.
        if (engineRegistry.snapshot().none { it.engineId == ArchitecturalGeometryTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                ArchitecturalGeometryTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = ArchitecturalGeometryTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("architecture.geometry.render", "architecture.room.preview"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalGifTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalGifTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalGifTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("media.gif.encode", "media.animation.local"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalWhisperAsrTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalWhisperAsrTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalWhisperAsrTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("speech.asr.transcribe", "speech.asr.offline"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalDxfTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalDxfTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalDxfTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("cad.dxf.parse", "cad.takeoff.basic"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalIfcTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalIfcTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalIfcTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("bim.ifc.parse", "bim.spatial.structure", "bim.units.inspect"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalAudioMasteringTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalAudioMasteringTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalAudioMasteringTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("audio.mix.local", "audio.master.local", "audio.wav.export"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }

        if (engineRegistry.snapshot().none { it.engineId == LocalSpeechSynthesisTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalSpeechSynthesisTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalSpeechSynthesisTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("speech.tts.synthesize", "speech.tts.persian", "speech.tts.offline"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }
        if (engineRegistry.snapshot().none { it.engineId == LocalDiffusionImageTaskEngine.ENGINE_ID }) {
            engineRegistry.register(
                LocalDiffusionImageTaskEngine(context.applicationContext),
                CreativeEngineDescriptor(
                    engineId = LocalDiffusionImageTaskEngine.ENGINE_ID,
                    engineVersion = "1.0.0",
                    capabilities = setOf("image.generate", "image.generate.local", "image.diffusion"),
                    priority = 10,
                    executionMode = CreativeEngineExecutionMode.LOCAL
                )
            )
        }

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
