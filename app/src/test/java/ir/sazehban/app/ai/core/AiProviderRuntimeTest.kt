package ir.sazehban.app.ai.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderRuntimeTest {
    private class FakeAdapter(
        override val descriptor: AiProviderDescriptor,
        private val response: String
    ) : AiProviderAdapter {
        var calls: Int = 0
            private set

        override suspend fun execute(prompt: String): String {
            calls++
            return "$response:$prompt"
        }
    }

    @Test fun runtimeInvokesOnlyTheProviderSelectedByPolicy() = runBlocking {
        val local = FakeAdapter(
            AiProviderDescriptor(
                id = "local", displayName = "Local", mode = AiExecutionMode.ON_DEVICE,
                capabilities = setOf(AiCapability.CHAT), priority = 1
            ), "local-result"
        )
        val remote = FakeAdapter(
            AiProviderDescriptor(
                id = "remote", displayName = "Remote", mode = AiExecutionMode.REMOTE,
                capabilities = setOf(AiCapability.CHAT), priority = 10
            ), "remote-result"
        )
        val runtime = AiProviderRuntime(listOf(local, remote))
        val answer = runtime.execute(
            AiTaskRequest(
                taskId = "runtime-local", capability = AiCapability.CHAT,
                dataClass = AiDataClass.PROJECT_INTERNAL, requiresOffline = true,
                remoteDataConsent = true
            ),
            "hello"
        )
        assertEquals("local-result:hello", answer)
        assertEquals(1, local.calls)
        assertEquals(0, remote.calls)
    }

    @Test fun sensitiveRemoteRequestIsRejectedBeforeAdapterRuns() = runBlocking {
        val remote = FakeAdapter(
            AiProviderDescriptor(
                id = "remote", displayName = "Remote", mode = AiExecutionMode.REMOTE,
                capabilities = setOf(AiCapability.CHAT)
            ), "should-not-run"
        )
        val runtime = AiProviderRuntime(listOf(remote))
        val failure = runCatching {
            runtime.execute(
                AiTaskRequest(
                    taskId = "runtime-sensitive", capability = AiCapability.CHAT,
                    dataClass = AiDataClass.FINANCIAL, remoteDataConsent = true,
                    humanApproved = false
                ),
                "financial data"
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(0, remote.calls)
    }

    @Test fun runtimeFallsBackFromFailedLocalEngineToExplicitlyFreeRemoteEngine() = runBlocking {
        val local = object : AiProviderAdapter {
            override val descriptor = AiProviderDescriptor(
                id = "local", displayName = "Local", mode = AiExecutionMode.ON_DEVICE,
                capabilities = setOf(AiCapability.CHAT), estimatedCostMicros = 0L, priority = 100
            )
            override suspend fun execute(prompt: String): String {
                throw IllegalStateException("local engine unavailable")
            }
        }
        val freeRemote = FakeAdapter(
            AiProviderDescriptor(
                id = "free-remote", displayName = "Free remote", mode = AiExecutionMode.REMOTE,
                capabilities = setOf(AiCapability.CHAT), estimatedCostMicros = 0L, priority = 1
            ), "remote-fallback"
        )
        val runtime = AiProviderRuntime(listOf(local, freeRemote))
        val answer = runtime.execute(
            AiTaskRequest(
                taskId = "fallback-free", capability = AiCapability.CHAT,
                dataClass = AiDataClass.PUBLIC, remoteDataConsent = true,
                maxEstimatedCostMicros = 0L
            ),
            "hello"
        )
        assertEquals("remote-fallback:hello", answer)
        assertEquals(1, freeRemote.calls)
    }

    @Test fun runtimeDoesNotUseRemoteProviderWithUnknownCostUnderZeroBudget() = runBlocking {
        val remote = FakeAdapter(
            AiProviderDescriptor(
                id = "unknown-remote", displayName = "Unknown cost", mode = AiExecutionMode.REMOTE,
                capabilities = setOf(AiCapability.CHAT), estimatedCostMicros = null
            ), "must-not-run"
        )
        val failure = runCatching {
            AiProviderRuntime(listOf(remote)).execute(
                AiTaskRequest(
                    taskId = "unknown-cost", capability = AiCapability.CHAT,
                    dataClass = AiDataClass.PUBLIC, remoteDataConsent = true,
                    maxEstimatedCostMicros = 0L
                ),
                "hello"
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(0, remote.calls)
    }

    @Test fun duplicateAdapterIdsAreRejected() {
        val descriptor = AiProviderDescriptor(
            id = "duplicate", displayName = "Adapter", mode = AiExecutionMode.REMOTE,
            capabilities = setOf(AiCapability.CHAT)
        )
        val failure = runCatching {
            AiProviderRuntime(listOf(FakeAdapter(descriptor, "a"), FakeAdapter(descriptor, "b")))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
