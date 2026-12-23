package ir.sazehban.app.ai.core

import kotlinx.coroutines.runBlocking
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
        private val action: suspend (AiAgentExecutionRequest) -> AiWorkflowTaskResult
    ) : AiAgentAdapter {
        override val id = "document-agent"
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

    @Test(expected = IllegalArgumentException::class)
    fun registryRejectsDuplicateAgentIds() {
        val agent = TestAgent { AiWorkflowTaskResult("ok", listOf("evidence"), 1.0) }
        AiAgentRegistry(listOf(agent, agent))
    }
}
