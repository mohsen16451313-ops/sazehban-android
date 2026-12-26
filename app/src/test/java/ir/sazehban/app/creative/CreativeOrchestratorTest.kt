package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CreativeOrchestratorTest {
    private class MemoryCheckpoint : CreativeOrchestrationCheckpoint {
        private fun key(projectId: String, taskId: String, idempotencyKey: String) =
            "$projectId::$taskId::$idempotencyKey"
        private val done = mutableMapOf<String, CreativeTaskOutput>()
        override fun completed(projectId: String, taskId: String, idempotencyKey: String): CreativeTaskOutput? =
            synchronized(done) { done[key(projectId, taskId, idempotencyKey)] }
        override fun markCompleted(projectId: String, taskId: String, idempotencyKey: String, output: CreativeTaskOutput) {
            synchronized(done) { done[key(projectId, taskId, idempotencyKey)] = output }
        }
        override fun markFailed(projectId: String, taskId: String, reason: String, retryable: Boolean) = Unit
    }

    private val budget = CreativeResourceBudget(
        maxParallelTasks = 2, cpuUnits = 4, ramMb = 2048, gpuUnits = 1, networkSlots = 2
    )

    private fun task(
        id: String,
        dependencies: Set<String> = emptySet(),
        attempts: Int = 2
    ) = CreativeTaskSpec(
        taskId = id,
        engineId = "engine",
        dependencies = dependencies,
        demand = CreativeResourceDemand(cpuUnits = 1, ramMb = 256),
        maxAttempts = attempts,
        idempotencyKey = "idempotency-$id-0001"
    )

    @Test fun independentTasksRunInParallelAndDependentWaits() {
        val bothStarted = CountDownLatch(2)
        val parallelEngine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                if (input.task.taskId == "a" || input.task.taskId == "b") {
                    bothStarted.countDown()
                    check(bothStarted.await(2, TimeUnit.SECONDS)) { "parallel tasks did not overlap" }
                }
                if (input.task.taskId == "c") {
                    assertTrue(input.dependencyOutputs.keys.containsAll(setOf("a", "b")))
                }
                return CreativeTaskOutput("asset-${input.task.taskId}", 95)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(parallelEngine), MemoryCheckpoint())
        try {
            val result = orchestrator.execute("project-1", listOf(
                task("a"), task("b"), task("c", setOf("a", "b"))
            ))
            assertTrue(result.successful)
            assertEquals(3, result.outputs.size)
            assertEquals(2, result.peakParallelTasks)
        } finally {
            orchestrator.close()
        }
    }

    @Test fun failedBranchDoesNotStopIndependentBranch() {
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                if (input.task.taskId == "broken") error("provider unavailable")
                return CreativeTaskOutput("asset-${input.task.taskId}", 90)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint(), retryBaseDelayMs = 0)
        try {
            val result = orchestrator.execute("project-2", listOf(
                task("broken", attempts = 1),
                task("dependent", setOf("broken")),
                task("independent")
            ))
            assertFalse(result.successful)
            assertTrue(result.outputs.containsKey("independent"))
            assertTrue(result.skippedTaskIds.contains("dependent"))
            assertTrue(result.failures.any { it.taskId == "broken" })
        } finally {
            orchestrator.close()
        }
    }

    @Test fun retriesTransientEngineFailure() {
        val calls = AtomicInteger()
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                if (calls.incrementAndGet() == 1) error("temporary failure")
                return CreativeTaskOutput("recovered", 88)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint(), retryBaseDelayMs = 0)
        try {
            val result = orchestrator.execute("project-3", listOf(task("retry-me", attempts = 2)))
            assertTrue(result.successful)
            assertEquals(2, calls.get())
        } finally {
            orchestrator.close()
        }
    }

    @Test fun rejectsDeepDependencyCyclesWithoutRecursiveStackGrowth() {
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput = CreativeTaskOutput("unused", 100)
        }
        val count = 4_000
        val tasks = (0 until count).map { index ->
            val id = "node-" + index
            val dependency = if (index == 0) "node-" + (count - 1) else "node-" + (index - 1)
            task(id, setOf(dependency))
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint())
        try {
            try {
                orchestrator.execute("project-deep-cycle", tasks)
                fail("deep cycle must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("چرخه"))
            }
        } finally {
            orchestrator.close()
        }
    }

    @Test fun schedulesLongCriticalPathBeforeShortLexicallyEarlierBranch() {
        val started = mutableListOf<String>()
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                started += input.task.taskId
                return CreativeTaskOutput("asset-" + input.task.taskId, 90)
            }
        }
        val serialBudget = budget.copy(maxParallelTasks = 1)
        val orchestrator = CreativeOrchestrator(serialBudget, listOf(engine), MemoryCheckpoint())
        try {
            val result = orchestrator.execute("project-critical-path", listOf(
                task("z-long-root"),
                task("z-long-mid", setOf("z-long-root")),
                task("z-long-last", setOf("z-long-mid")),
                task("z-long-final", setOf("z-long-last")),
                task("a-short-root"),
                task("a-short-last", setOf("a-short-root"))
            ))
            assertTrue(result.successful)
            assertEquals("z-long-root", started.first())
        } finally {
            orchestrator.close()
        }
    }

    @Test fun rejectsDependencyCyclesBeforeStartingEngines() {
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput =
                CreativeTaskOutput("unused", 100)
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint())
        try {
            try {
                orchestrator.execute("project-4", listOf(
                    task("a", setOf("b")), task("b", setOf("a"))
                ))
                fail("cycle should be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("چرخه"))
            }
        } finally {
            orchestrator.close()
        }
    }

    @Test fun cancellationInterruptsWorkersAndIsReported() {
        val started = CountDownLatch(1)
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                started.countDown()
                CountDownLatch(1).await()
                return CreativeTaskOutput("should-not-complete", 1)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint())
        var result: CreativeOrchestrationResult? = null
        val worker = Thread {
            result = orchestrator.execute("project-cancel", listOf(task("long-running")), cancelled)
        }
        try {
            worker.start()
            assertTrue(started.await(2, TimeUnit.SECONDS))
            cancelled.set(true)
            worker.join(3_000)
            assertFalse("orchestration should stop after cancellation", worker.isAlive)
            assertNotNull(result)
            assertTrue(result!!.cancelled)
            assertFalse(result!!.successful)
            assertTrue(result!!.skippedTaskIds.contains("long-running"))
        } finally {
            cancelled.set(true)
            orchestrator.close()
            worker.join(1_000)
        }
    }


    @Test fun closeInterruptsActiveWorkersAndReturnsCancelledResult() {
        val started = CountDownLatch(1)
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                started.countDown()
                CountDownLatch(1).await()
                return CreativeTaskOutput("must-not-complete", 1)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint())
        var result: CreativeOrchestrationResult? = null
        val worker = Thread {
            result = orchestrator.execute("project-close", listOf(task("close-worker")))
        }
        worker.start()
        try {
            assertTrue("engine did not start", started.await(2, TimeUnit.SECONDS))
            orchestrator.close()
            worker.join(3_000)
            assertFalse("execute must finish after close", worker.isAlive)
            assertNotNull(result)
            assertTrue(result!!.cancelled)
            assertFalse(result!!.successful)
            assertTrue(result!!.skippedTaskIds.contains("close-worker"))
        } finally {
            orchestrator.close()
            worker.join(1_000)
        }
    }



    @Test fun openCircuitWaitsForCooldownAndAllowsSingleProbe() {
        val calls = AtomicInteger()
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                calls.incrementAndGet()
                if (input.task.taskId == "a-first") error("temporary provider outage")
                return CreativeTaskOutput("recovered-after-cooldown", 90)
            }
        }
        // Serialize tasks so the second task becomes ready only after the
        // first failure opens the circuit; otherwise both may start concurrently.
        val serialBudget = budget.copy(maxParallelTasks = 1)
        val orchestrator = CreativeOrchestrator(
            serialBudget, listOf(engine), MemoryCheckpoint(),
            retryBaseDelayMs = 0,
            maxConsecutiveEngineFailures = 1,
            circuitCooldownMs = 1_000L
        )
        val startedAt = System.currentTimeMillis()
        try {
            val result = orchestrator.execute("project-circuit", listOf(
                task("a-first", attempts = 1),
                task("b-after-cooldown", attempts = 1)
            ))
            val elapsed = System.currentTimeMillis() - startedAt
            assertFalse(result.successful) // The first task remains a recorded failure.
            assertTrue(result.outputs.containsKey("b-after-cooldown"))
            assertTrue("scheduler must wait for cooldown, elapsed=$elapsed", elapsed >= 800L)
            assertEquals(2, calls.get())
        } finally {
            orchestrator.close()
        }
    }

    @Test fun checkpointPersistenceFailureDoesNotPenalizeEngineOrCallMarkFailed() {
        val firstTaskCalls = AtomicInteger()
        val markFailedCalls = AtomicInteger()
        val secondTaskStarted = CountDownLatch(1)
        val checkpoint = object : CreativeOrchestrationCheckpoint {
            private val saved = mutableMapOf<String, CreativeTaskOutput>()
            override fun completed(projectId: String, taskId: String, idempotencyKey: String): CreativeTaskOutput? =
                synchronized(saved) { saved["$projectId::$taskId::$idempotencyKey"] }

            override fun markCompleted(
                projectId: String, taskId: String, idempotencyKey: String, output: CreativeTaskOutput
            ) {
                if (taskId == "checkpoint-fails") error("disk unavailable")
                synchronized(saved) { saved["$projectId::$taskId::$idempotencyKey"] = output }
            }

            override fun markFailed(projectId: String, taskId: String, reason: String, retryable: Boolean) {
                markFailedCalls.incrementAndGet()
            }
        }
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                if (input.task.taskId == "checkpoint-fails") firstTaskCalls.incrementAndGet()
                if (input.task.taskId == "must-still-run") secondTaskStarted.countDown()
                return CreativeTaskOutput("generated-${input.task.taskId}", 90)
            }
        }
        val serialBudget = budget.copy(maxParallelTasks = 1)
        val orchestrator = CreativeOrchestrator(
            serialBudget,
            listOf(engine),
            checkpoint,
            retryBaseDelayMs = 0,
            maxConsecutiveEngineFailures = 1,
            circuitCooldownMs = 10_000L
        )
        var result: CreativeOrchestrationResult? = null
        val worker = Thread {
            result = orchestrator.execute(
                "project-checkpoint",
                listOf(task("checkpoint-fails", attempts = 3), task("must-still-run", attempts = 1))
            )
        }
        try {
            worker.start()
            val secondTaskWasScheduled = secondTaskStarted.await(2, TimeUnit.SECONDS)
            if (!secondTaskWasScheduled) orchestrator.close()
            assertTrue(
                "checkpoint persistence failure must not open the engine circuit",
                secondTaskWasScheduled
            )
            worker.join(2_000)
            assertFalse("orchestration should finish after both tasks", worker.isAlive)
            assertNotNull(result)
            assertFalse(result!!.successful)
            assertEquals("successful generation must not be retried after checkpoint failure", 1, firstTaskCalls.get())
            assertEquals("persistence failure must not call markFailed", 0, markFailedCalls.get())
            assertTrue(result!!.failures.any {
                it.taskId == "checkpoint-fails" && it.reason.contains("checkpoint")
            })
            assertTrue(result!!.outputs.containsKey("must-still-run"))
        } finally {
            orchestrator.close()
            worker.join(1_000)
        }
    }

    @Test fun taskParametersArePassedToEngineAndValidatedAtBoundary() {
        val engine = object : CreativeTaskEngine {
            override val engineId = "engine"
            override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
                assertEquals("hello", input.task.parameters["payload"])
                return CreativeTaskOutput("parameter-output", 90)
            }
        }
        val orchestrator = CreativeOrchestrator(budget, listOf(engine), MemoryCheckpoint())
        try {
            val result = orchestrator.execute("project-parameters", listOf(
                task("parameter-task").copy(parameters = mapOf("payload" to "hello"))
            ))
            assertTrue(result.successful)
            assertEquals("parameter-output", result.outputs["parameter-task"]?.outputReference)
            try {
                task("too-large").copy(parameters = mapOf("payload" to "x".repeat(8_193)))
                    .validate(budget)
                fail("oversized task parameter must be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected: bounded immutable engine input contract.
            }
        } finally {
            orchestrator.close()
        }
    }


}
