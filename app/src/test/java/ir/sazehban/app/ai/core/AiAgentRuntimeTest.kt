package ir.sazehban.app.ai.core

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAgentRuntimeTest {
    private class MemoryStore(var snapshot: AiWorkflowSnapshot?) : AiWorkflowStore {
        override suspend fun load(organizationId: String, projectId: String?, workflowId: String) = snapshot
        override suspend fun save(organizationId: String, projectId: String?, snapshot: AiWorkflowSnapshot) {
            this.snapshot = snapshot
        }
    }

    private fun initialSnapshot(attemptLimit: Int = 2): AiWorkflowSnapshot =
        AiWorkflowEngine.create(
            AiWorkflowDefinition(
                id = "workflow-agent-test",
                tasks = listOf(
                    AiWorkflowTaskDefinition(
                        id = "inspect",
                        agentId = "document-agent",
                        objective = "بررسی سند",
                        attemptLimit = attemptLimit,
                        requiresEvidence = true
                    )
                )
            )
        )

    private class TestAgent(
        override val id: String = "document-agent",
        private val action: suspend (AiAgentExecutionRequest) -> AiWorkflowTaskResult
    ) : AiAgentAdapter {
        override val capabilities = setOf(AiAgentCapability.DOCUMENT_READ)
        override suspend fun execute(request: AiAgentExecutionRequest) = action(request)
    }

    @Test
    fun successfulAgentExecutionIsPersisted() = runBlocking {
        val store = MemoryStore(initialSnapshot())
        val agent = TestAgent {
            AiWorkflowTaskResult("سند بررسی شد", listOf("document:sha256:abc"), 0.92)
        }
        val dispatcher = AiWorkflowDispatcher(
            store,
            AiAgentRegistry(listOf(agent)),
            AiAgentExecutionPolicy { _, _, _, _ -> true }
        )

        val result = dispatcher.dispatchNext("org-1", "project-1", "workflow-agent-test")
        assertTrue(result is AiWorkflowDispatchResult.Completed)
        assertEquals(AiWorkflowTaskStatus.SUCCEEDED, store.snapshot!!.tasks.single().status)
        assertEquals(2, store.snapshot!!.revision)
    }

    @Test
    fun deniedAgentDoesNotStartOrChangeWorkflow() = runBlocking {
        val store = MemoryStore(initialSnapshot())
        val dispatcher = AiWorkflowDispatcher(
            store,
            AiAgentRegistry(listOf(TestAgent {
                error("عامل نباید اجرا شود")
            })),
            AiAgentExecutionPolicy { _, _, _, _ -> false }
        )

        val result = dispatcher.dispatchNext("org-1", "project-1", "workflow-agent-test")
        assertTrue(result is AiWorkflowDispatchResult.PermissionDenied)
        assertEquals(AiWorkflowTaskStatus.PENDING, store.snapshot!!.tasks.single().status)
        assertEquals(0, store.snapshot!!.revision)
    }

    @Test
    fun transientFailureUsesBoundedRetryBudget() = runBlocking {
        val store = MemoryStore(initialSnapshot(attemptLimit = 2))
        val dispatcher = AiWorkflowDispatcher(
            store,
            AiAgentRegistry(listOf(TestAgent { throw IllegalStateException("temporary failure") })),
            AiAgentExecutionPolicy { _, _, _, _ -> true }
        )

        val result = dispatcher.dispatchNext("org-1", "project-1", "workflow-agent-test")
        assertTrue(result is AiWorkflowDispatchResult.RetryScheduled)
        assertEquals(AiWorkflowTaskStatus.PENDING, store.snapshot!!.tasks.single().status)
        assertEquals(1, store.snapshot!!.tasks.single().attempts)
    }

    @Test
    fun deniedReadyAgentDoesNotConsumeCapacityForAuthorizedAgent() = runBlocking {
        val definition = AiWorkflowDefinition(
            id = "authorization-skip-workflow",
            maxParallelism = 1,
            tasks = listOf(
                AiWorkflowTaskDefinition("blocked", "agent-denied", "وظیفه بدون مجوز"),
                AiWorkflowTaskDefinition("allowed", "agent-allowed", "وظیفه مجاز")
            )
        )
        val store = MemoryStore(AiWorkflowEngine.create(definition))
        val denied = TestAgent("agent-denied") {
            error("عامل فاقد مجوز نباید اجرا شود")
        }
        val allowed = TestAgent("agent-allowed") {
            AiWorkflowTaskResult("کار مجاز انجام شد", listOf("evidence:allowed"), 0.9)
        }
        val dispatcher = AiWorkflowDispatcher(
            store,
            AiAgentRegistry(listOf(denied, allowed)),
            AiAgentExecutionPolicy { _, _, agentId, _ -> agentId == "agent-allowed" }
        )

        val results = dispatcher.dispatchReady("org-1", "project-1", "authorization-skip-workflow")
        assertTrue(results.any { it is AiWorkflowDispatchResult.PermissionDenied })
        assertTrue(results.any { it is AiWorkflowDispatchResult.Completed })
        assertEquals(AiWorkflowTaskStatus.PENDING, store.snapshot!!.tasks[0].status)
        assertEquals(AiWorkflowTaskStatus.SUCCEEDED, store.snapshot!!.tasks[1].status)
    }

    @Test
    fun readyAgentsRunInParallelWithinWorkflowBudget() = runBlocking {
        val definition = AiWorkflowDefinition(
            id = "parallel-workflow",
            maxParallelism = 2,
            tasks = listOf(
                AiWorkflowTaskDefinition("inspect-a", "agent-a", "بررسی بخش الف"),
                AiWorkflowTaskDefinition("inspect-b", "agent-b", "بررسی بخش ب")
            )
        )
        val store = MemoryStore(AiWorkflowEngine.create(definition))
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        fun adapter(id: String) = TestAgent(id) {
            val now = active.incrementAndGet()
            maxActive.updateAndGet { previous -> maxOf(previous, now) }
            try {
                delay(80)
                AiWorkflowTaskResult("بررسی کامل شد", listOf("local-evidence:$id"), 0.9)
            } finally {
                active.decrementAndGet()
            }
        }
        val dispatcher = AiWorkflowDispatcher(
            store,
            AiAgentRegistry(listOf(adapter("agent-a"), adapter("agent-b"))),
            AiAgentExecutionPolicy { _, _, _, _ -> true }
        )

        val results = dispatcher.dispatchReady("org-1", "project-1", "parallel-workflow")
        assertEquals(2, results.size)
        assertTrue(results.all { it is AiWorkflowDispatchResult.Completed })
        assertTrue("دو عامل باید هم‌زمان اجرا شوند.", maxActive.get() >= 2)
        assertTrue(store.snapshot!!.tasks.all { it.status == AiWorkflowTaskStatus.SUCCEEDED })
        assertEquals(4, store.snapshot!!.revision)
    }

    @Test(expected = IllegalArgumentException::class)
    fun registryRejectsDuplicateAgentIds() {
        val agent = TestAgent { AiWorkflowTaskResult("ok", listOf("evidence"), 1.0) }
        AiAgentRegistry(listOf(agent, agent))
    }
}
