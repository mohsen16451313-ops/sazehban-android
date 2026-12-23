package ir.sazehban.app.ai.core

import org.junit.Assert.*
import org.junit.Test

class AiWorkflowEngineTest {
    private fun definition(
        maxParallelism: Int = 2,
        tasks: List<AiWorkflowTaskDefinition> = listOf(
            AiWorkflowTaskDefinition("research", "researcher", "جمع‌آوری شواهد"),
            AiWorkflowTaskDefinition("review", "auditor", "بازبینی شواهد", setOf("research")),
            AiWorkflowTaskDefinition("report", "manager", "تهیه گزارش", setOf("review"))
        )
    ) = AiWorkflowDefinition("workflow-1", tasks, maxParallelism)

    private fun result(ref: String = "document:page-1") =
        AiWorkflowTaskResult("نتیجه مستند", listOf(ref), 0.92)

    @Test
    fun rejectsCyclicDependencies() {
        val invalid = definition(tasks = listOf(
            AiWorkflowTaskDefinition("a", "agent-a", "A", setOf("b")),
            AiWorkflowTaskDefinition("b", "agent-b", "B", setOf("a"))
        ))
        assertThrows(IllegalArgumentException::class.java) { AiWorkflowEngine.create(invalid) }
    }

    @Test
    fun onlyReadyTasksAreDispatchedAndParallelismIsBounded() {
        var state = AiWorkflowEngine.create(definition(maxParallelism = 1))
        assertEquals(listOf("research"), AiWorkflowEngine.readyTaskIds(state))
        state = AiWorkflowEngine.start(state, "research")
        assertTrue(AiWorkflowEngine.readyTaskIds(state).isEmpty())
        state = AiWorkflowEngine.complete(state, "research", result())
        assertEquals(listOf("review"), AiWorkflowEngine.readyTaskIds(state))
    }

    @Test
    fun eligibleCandidatesAreNotTruncatedByParallelCapacity() {
        val state = AiWorkflowEngine.create(
            definition(
                maxParallelism = 1,
                tasks = listOf(
                    AiWorkflowTaskDefinition("a", "agent-a", "الف"),
                    AiWorkflowTaskDefinition("b", "agent-b", "ب")
                )
            )
        )
        assertEquals(listOf("a", "b"), AiWorkflowEngine.eligibleTaskIds(state))
        assertEquals(listOf("a"), AiWorkflowEngine.readyTaskIds(state))
    }

    @Test
    fun cancellationAfterTerminalCompletionIsNoOp() {
        var state = AiWorkflowEngine.create(
            definition(tasks = listOf(AiWorkflowTaskDefinition("only", "agent", "کار")))
        )
        state = AiWorkflowEngine.start(state, "only")
        state = AiWorkflowEngine.complete(state, "only", result())
        val cancelled = AiWorkflowEngine.requestCancel(state)
        assertEquals(state, cancelled)
        assertTrue(AiWorkflowEngine.isSuccessful(cancelled))
    }

    @Test
    fun dependentTaskCannotStartBeforePrerequisiteSucceeds() {
        val state = AiWorkflowEngine.create(definition())
        assertThrows(IllegalArgumentException::class.java) {
            AiWorkflowEngine.start(state, "review")
        }
    }

    @Test
    fun retryIsBoundedAndDoesNotLoseAttemptCount() {
        var state = AiWorkflowEngine.create(
            definition(tasks = listOf(AiWorkflowTaskDefinition("only", "agent", "کار", attemptLimit = 2)))
        )
        state = AiWorkflowEngine.start(state, "only")
        state = AiWorkflowEngine.fail(state, "only", "خطای موقت", retryable = true)
        assertEquals(AiWorkflowTaskStatus.PENDING, state.tasks.single().status)
        assertEquals(1, state.tasks.single().attempts)
        state = AiWorkflowEngine.start(state, "only")
        state = AiWorkflowEngine.fail(state, "only", "خطای دوم", retryable = true)
        assertEquals(AiWorkflowTaskStatus.FAILED, state.tasks.single().status)
        assertTrue(AiWorkflowEngine.isTerminal(state))
    }

    @Test
    fun permanentFailureBlocksAllDownstreamTasks() {
        var state = AiWorkflowEngine.create(definition())
        state = AiWorkflowEngine.start(state, "research")
        state = AiWorkflowEngine.fail(state, "research", "منبع در دسترس نیست", retryable = false)
        assertEquals(
            listOf(AiWorkflowTaskStatus.FAILED, AiWorkflowTaskStatus.BLOCKED, AiWorkflowTaskStatus.BLOCKED),
            state.tasks.map { it.status }
        )
        assertFalse(AiWorkflowEngine.isSuccessful(state))
        assertTrue(AiWorkflowEngine.isTerminal(state))
    }

    @Test
    fun evidenceIsRequiredBeforeTaskCanComplete() {
        var state = AiWorkflowEngine.create(
            definition(tasks = listOf(AiWorkflowTaskDefinition("only", "agent", "تحقیق", requiresEvidence = true)))
        )
        state = AiWorkflowEngine.start(state, "only")
        assertThrows(IllegalArgumentException::class.java) {
            AiWorkflowEngine.complete(state, "only", AiWorkflowTaskResult("پاسخ", emptyList(), 0.8))
        }
    }

    @Test
    fun cancellationStopsNewWorkAndDiscardsLateResult() {
        var state = AiWorkflowEngine.create(definition())
        state = AiWorkflowEngine.start(state, "research")
        state = AiWorkflowEngine.requestCancel(state)
        assertTrue(AiWorkflowEngine.readyTaskIds(state).isEmpty())
        assertEquals(AiWorkflowTaskStatus.CANCELLED, state.tasks[1].status)
        state = AiWorkflowEngine.complete(state, "research", result())
        assertEquals(AiWorkflowTaskStatus.CANCELLED, state.tasks[0].status)
        assertTrue(AiWorkflowEngine.isTerminal(state))
        assertFalse(AiWorkflowEngine.isSuccessful(state))
    }

    @Test
    fun unknownConfidenceIsPreservedAsUnknown() {
        var state = AiWorkflowEngine.create(
            definition(tasks = listOf(AiWorkflowTaskDefinition("only", "agent", "تحلیل")))
        )
        state = AiWorkflowEngine.start(state, "only")
        state = AiWorkflowEngine.complete(
            state, "only", AiWorkflowTaskResult("نتیجه مستند", listOf("source:1"), null)
        )
        assertNull(state.tasks.single().result?.confidence)
    }

    @Test
    fun resultConfidenceAndEvidenceAreValidated() {
        var state = AiWorkflowEngine.create(
            definition(tasks = listOf(AiWorkflowTaskDefinition("only", "agent", "تحلیل")))
        )
        state = AiWorkflowEngine.start(state, "only")
        assertThrows(IllegalArgumentException::class.java) {
            AiWorkflowEngine.complete(state, "only", AiWorkflowTaskResult("نتیجه", listOf("ref"), 1.5))
        }
    }
}
