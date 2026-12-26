package ir.sazehban.app.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CreativeCapabilityRouterTest {
    private fun descriptor(id: String, priority: Int) = CreativeEngineDescriptor(
        engineId = id,
        engineVersion = "1.0.0",
        capabilities = setOf("image.generate"),
        priority = priority
    )

    private fun input() = CreativeTaskInput(
        projectId = "router-project",
        task = CreativeTaskSpec(
            taskId = "scene-01",
            engineId = "route.image",
            maxAttempts = 1,
            idempotencyKey = "router-idempotency-0001"
        ),
        dependencyOutputs = emptyMap()
    )

    @Test
    fun fallsBackOnlyWhenEarlierAdapterExplicitlyReportsUnavailable() {
        val registry = CreativeEngineRegistry()
        val calls = mutableListOf<String>()
        registry.register(object : CreativeTaskEngine {
            override val engineId = "provider-a"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                calls += engineId
                assertEquals(engineId, input.task.engineId)
                throw CreativeEngineUnavailableException("provider offline before acceptance")
            }
        }, descriptor("provider-a", 10))
        registry.register(object : CreativeTaskEngine {
            override val engineId = "provider-b"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                calls += engineId
                assertEquals(engineId, input.task.engineId)
                return CreativeTaskOutput("asset://provider-b/scene-01", 91)
            }
        }, descriptor("provider-b", 20))

        val route = CreativeCapabilityRouter.registerRoute(registry, "route.image", "image.generate")
        val output = route.execute(input())

        assertEquals("asset://provider-b/scene-01", output.outputReference)
        assertEquals(listOf("provider-a", "provider-b"), calls)
    }

    @Test
    fun arbitraryProviderFailureDoesNotTriggerPotentiallyDuplicateFallback() {
        val registry = CreativeEngineRegistry()
        val secondProviderCalls = AtomicInteger()
        registry.register(object : CreativeTaskEngine {
            override val engineId = "provider-a"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput =
                error("timeout after request may have been accepted")
        }, descriptor("provider-a", 10))
        registry.register(object : CreativeTaskEngine {
            override val engineId = "provider-b"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                secondProviderCalls.incrementAndGet()
                return CreativeTaskOutput("must-not-run", 90)
            }
        }, descriptor("provider-b", 20))

        val route = CreativeCapabilityRouter.registerRoute(registry, "route.image", "image.generate")
        assertThrows(IllegalStateException::class.java) { route.execute(input()) }
        assertEquals(0, secondProviderCalls.get())
    }

    @Test
    fun rejectsRouteWhenNoMatchingCapabilityExists() {
        val registry = CreativeEngineRegistry()
        val route = CreativeCapabilityRouter.registerRoute(registry, "route.video", "video.generate")
        assertThrows(CreativeEngineUnavailableException::class.java) {
            route.execute(input().copy(task = input().task.copy(engineId = "route.video")))
        }
    }
}
