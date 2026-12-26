package ir.sazehban.app.creative

import java.util.concurrent.Callable
import java.util.concurrent.CompletionService
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutorService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deterministic, provider-neutral DAG orchestrator.
 *
 * The orchestrator owns dependency ordering, bounded parallelism, resource
 * reservations, retries, circuit breaking and checkpoints. Heavy media work
 * remains inside registered engine adapters; the coordinator never performs
 * model inference itself.
 */
data class CreativeResourceBudget(
    val maxParallelTasks: Int,
    val cpuUnits: Int,
    val ramMb: Int,
    val gpuUnits: Int,
    val networkSlots: Int
) {
    fun validate() {
        require(maxParallelTasks in 1..64)
        require(cpuUnits > 0 && ramMb > 0 && gpuUnits >= 0 && networkSlots >= 0)
    }
}

data class CreativeResourceDemand(
    val cpuUnits: Int = 1,
    val ramMb: Int = 128,
    val gpuUnits: Int = 0,
    val networkSlots: Int = 0
) {
    fun validateWithin(budget: CreativeResourceBudget) {
        require(cpuUnits in 1..budget.cpuUnits)
        require(ramMb in 1..budget.ramMb)
        require(gpuUnits in 0..budget.gpuUnits)
        require(networkSlots in 0..budget.networkSlots)
    }
}

data class CreativeTaskSpec(
    val taskId: String,
    val engineId: String,
    val dependencies: Set<String> = emptySet(),
    val demand: CreativeResourceDemand = CreativeResourceDemand(),
    val maxAttempts: Int = 2,
    val idempotencyKey: String,
    val parameters: Map<String, String> = emptyMap()
) {
    fun validate(budget: CreativeResourceBudget) {
        require(taskId.matches(Regex("[A-Za-z0-9._:-]{1,128}")))
        require(parameters.size <= 32 && parameters.all { (key, value) ->
            key.matches(Regex("[A-Za-z0-9._:-]{1,96}")) && value.length <= 8_192
        }) { "پارامترهای وظیفه از محدوده مجاز فراتر رفته‌اند." }
        require(engineId.isNotBlank())
        require(dependencies.none { it == taskId })
        require(maxAttempts in 1..5)
        require(idempotencyKey.matches(Regex("[A-Za-z0-9._:-]{16,128}")))
        demand.validateWithin(budget)
    }
}

data class CreativeTaskInput(
    val projectId: String,
    val task: CreativeTaskSpec,
    val dependencyOutputs: Map<String, String>
)

data class CreativeTaskOutput(
    val outputReference: String,
    val qualityScore: Int,
    val metadata: Map<String, String> = emptyMap()
) {
    fun validate() {
        require(outputReference.isNotBlank() && outputReference.length <= 2_048)
        require(qualityScore in 0..100)
        require(metadata.size <= 100)
        require(metadata.all { (key, value) ->
            key.isNotBlank() && key.length <= 128 && value.length <= 2_048
        }) { "metadata خروجی از محدوده مجاز فراتر رفته است." }
    }
}

interface CreativeTaskEngine {
    val engineId: String
    fun execute(input: CreativeTaskInput): CreativeTaskOutput
}

interface CreativeOrchestrationCheckpoint {
    fun completed(projectId: String, taskId: String, idempotencyKey: String): CreativeTaskOutput?
    fun markCompleted(projectId: String, taskId: String, idempotencyKey: String, output: CreativeTaskOutput)
    fun markFailed(projectId: String, taskId: String, reason: String, retryable: Boolean)
}

/**
 * The engine produced a valid output, but durable checkpoint persistence failed.
 * This must not be counted as an engine/provider failure or retried as generation.
 */
class CreativeCheckpointPersistenceException(
    message: String,
    cause: Throwable
) : Exception(message, cause)

data class CreativeTaskFailure(
    val taskId: String,
    val reason: String,
    val attempts: Int
)

data class CreativeOrchestrationResult(
    val outputs: Map<String, CreativeTaskOutput>,
    val failures: List<CreativeTaskFailure>,
    val skippedTaskIds: Set<String>,
    val peakParallelTasks: Int,
    val cancelled: Boolean = false
) {
    val successful: Boolean get() = !cancelled && failures.isEmpty() && skippedTaskIds.isEmpty()
}

class CreativeOrchestrator(
    private val budget: CreativeResourceBudget,
    private val engineRegistry: CreativeEngineRegistry,
    private val checkpoint: CreativeOrchestrationCheckpoint,
    private val retryBaseDelayMs: Long = 150L,
    private val maxConsecutiveEngineFailures: Int = 3,
    private val circuitCooldownMs: Long = 30_000L,
    private val healthMonitor: CreativeEngineHealthMonitor = CreativeEngineHealthMonitor()
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val circuitStateLock = Any()
    private val openCircuitsUntil = mutableMapOf<String, Long>()
    private val consecutiveFailures = mutableMapOf<String, Int>()
    private val halfOpenProbes = mutableSetOf<String>()
    private val activeExecutors = ConcurrentHashMap.newKeySet<ExecutorService>()
    private val activeCancellationSignals = ConcurrentHashMap.newKeySet<AtomicBoolean>()

    constructor(
        budget: CreativeResourceBudget,
        engines: List<CreativeTaskEngine>,
        checkpoint: CreativeOrchestrationCheckpoint,
        retryBaseDelayMs: Long = 150L,
        maxConsecutiveEngineFailures: Int = 3,
        circuitCooldownMs: Long = 30_000L
    ) : this(
        budget, CreativeEngineRegistry.from(engines), checkpoint,
        retryBaseDelayMs, maxConsecutiveEngineFailures, circuitCooldownMs
    )

    init {
        budget.validate()
        require(retryBaseDelayMs in 0L..10_000L)
        require(maxConsecutiveEngineFailures in 1..20)
        require(circuitCooldownMs in 1_000L..600_000L)
    }

    /**
     * Executes independent ready tasks concurrently. A failed dependency
     * blocks only its descendants; unrelated branches continue.
     * Checkpoint implementations must be durable and transaction-safe.
     */
    fun execute(
        projectId: String,
        tasks: List<CreativeTaskSpec>,
        cancelled: AtomicBoolean = AtomicBoolean(false)
    ): CreativeOrchestrationResult {
        check(!closed.get()) { "هماهنگ‌کننده بسته شده است." }
        require(projectId.isNotBlank() && projectId.length <= 256)
        require(tasks.size <= 10_000) { "تعداد وظایف از سقف ۱۰٬۰۰۰ بیشتر است." }
        require(tasks.sumOf { it.dependencies.size.toLong() } <= 100_000L) { "تعداد وابستگی‌ها از سقف ۱۰۰٬۰۰۰ بیشتر است." }
        val byId = tasks.associateBy { it.taskId }
        require(byId.size == tasks.size) { "شناسه وظیفه تکراری است." }
        // Pin one immutable engine adapter per id for this execution. Registry
        // upgrades become visible to the next workflow, never halfway through one.
        val enginesForRun = tasks.map { it.engineId }.distinct().associateWith { engineId ->
            engineRegistry.resolve(engineId)
                ?: throw IllegalArgumentException("موتور $engineId ثبت نشده یا غیرفعال است.")
        }
        tasks.forEach { task ->
            task.validate(budget)
            require(task.dependencies.all { byId.containsKey(it) }) {
                "وابستگی ناشناخته در وظیفه ${task.taskId}"
            }
        }
        val criticalPathPriority = calculateCriticalPathPriorities(byId)

        val outputs = linkedMapOf<String, CreativeTaskOutput>()
        val failures = mutableListOf<CreativeTaskFailure>()
        val skipped = linkedSetOf<String>()
        val pending = byId.keys.toMutableSet()
        val running = linkedMapOf<java.util.concurrent.Future<CompletedTask>, CreativeTaskSpec>()
        val executionCancellation = AtomicBoolean(false)
        val executor = Executors.newFixedThreadPool(budget.maxParallelTasks)
        activeCancellationSignals.add(executionCancellation)
        activeExecutors.add(executor)
        if (closed.get()) {
            executionCancellation.set(true)
            executor.shutdownNow()
        }
        val completion: CompletionService<CompletedTask> = ExecutorCompletionService(executor)
        var usedCpu = 0
        var usedRam = 0
        var usedGpu = 0
        var usedNetwork = 0
        var peakParallel = 0

        fun canReserve(task: CreativeTaskSpec): Boolean =
            usedCpu + task.demand.cpuUnits <= budget.cpuUnits &&
                usedRam + task.demand.ramMb <= budget.ramMb &&
                usedGpu + task.demand.gpuUnits <= budget.gpuUnits &&
                usedNetwork + task.demand.networkSlots <= budget.networkSlots

        fun reserve(task: CreativeTaskSpec, add: Boolean) {
            val sign = if (add) 1 else -1
            usedCpu += sign * task.demand.cpuUnits
            usedRam += sign * task.demand.ramMb
            usedGpu += sign * task.demand.gpuUnits
            usedNetwork += sign * task.demand.networkSlots
            check(usedCpu >= 0 && usedRam >= 0 && usedGpu >= 0 && usedNetwork >= 0)
        }

        try {
            while (pending.isNotEmpty() || running.isNotEmpty()) {
                if (cancelled.get() || closed.get()) {
                    executionCancellation.set(true)
                    break
                }

                // Restore successful tasks before scheduling new work.
                val restored = pending.toList().filter { id ->
                    checkpoint.completed(projectId, id, byId.getValue(id).idempotencyKey)?.let { output ->
                        output.validate()
                        outputs[id] = output
                        true
                    } ?: false
                }
                pending.removeAll(restored.toSet())

                // Propagate blocked descendants without blocking unrelated work.
                val blocked = pending.filter { id ->
                    byId.getValue(id).dependencies.any { dep ->
                        failures.any { it.taskId == dep } || dep in skipped
                    }
                }
                skipped.addAll(blocked)
                pending.removeAll(blocked.toSet())

                val ready = pending.map { byId.getValue(it) }
                    .filter { task -> task.dependencies.all { outputs.containsKey(it) } }
                    .sortedWith(compareByDescending<CreativeTaskSpec> { criticalPathPriority.getValue(it.taskId) }.thenBy { it.taskId })

                var launched = false
                for (task in ready) {
                    if (running.size >= budget.maxParallelTasks || !canReserve(task)) continue
                    val circuitAllowsTask = synchronized(circuitStateLock) {
                        val openUntil = openCircuitsUntil[task.engineId]
                        when {
                            openUntil == null -> true
                            System.currentTimeMillis() < openUntil -> false
                            else -> halfOpenProbes.add(task.engineId)
                        }
                    }
                    if (!circuitAllowsTask) continue
                    val engine = enginesForRun.getValue(task.engineId)
                    val dependencyOutputs = task.dependencies.associateWith { outputs.getValue(it).outputReference }
                    reserve(task, true)
                    pending.remove(task.taskId)
                    val future = completion.submit(Callable {
                        runTask(projectId, task, engine, dependencyOutputs, executionCancellation, healthMonitor)
                    })
                    running[future] = task
                    peakParallel = maxOf(peakParallel, running.size)
                    launched = true
                }

                if (running.isEmpty()) {
                    if (pending.isNotEmpty() && !launched) {
                        val now = System.currentTimeMillis()
                        val readyBlockedByCircuit = synchronized(circuitStateLock) {
                            pending.asSequence()
                                .map { byId.getValue(it) }
                                .filter { task -> task.dependencies.all { outputs.containsKey(it) } }
                                .mapNotNull { task -> openCircuitsUntil[task.engineId] }
                                .filter { it > now }
                                .minOrNull()
                        }
                        if (readyBlockedByCircuit != null) {
                            // Wait in short, interruptible intervals; do not spin or
                            // misclassify a temporarily open circuit as resource starvation.
                            val waitMs = (readyBlockedByCircuit - now).coerceIn(1L, 200L)
                            try {
                                Thread.sleep(waitMs)
                            } catch (interrupted: InterruptedException) {
                                Thread.currentThread().interrupt()
                                executionCancellation.set(true)
                                break
                            }
                            continue
                        }
                        pending.forEach { id ->
                            failures += CreativeTaskFailure(id, "منابع یا وابستگی‌ها اجازه اجرای وظیفه را ندادند.", 0)
                            checkpoint.markFailed(projectId, id, "SCHEDULER_BLOCKED", false)
                        }
                        pending.clear()
                    }
                    continue
                }

                val future = completion.poll(200L, TimeUnit.MILLISECONDS) ?: continue
                val task = running.remove(future) ?: continue
                reserve(task, false)
                try {
                    val completed = future.get()
                    outputs[task.taskId] = completed.output
                    synchronized(circuitStateLock) {
                        consecutiveFailures[task.engineId] = 0
                        openCircuitsUntil.remove(task.engineId)
                        halfOpenProbes.remove(task.engineId)
                    }
                } catch (error: ExecutionException) {
                    val cause = error.cause ?: error
                    if (cause is Error) throw cause
                    if (executionCancellation.get() || cause is InterruptedException) {
                        executionCancellation.set(true)
                        skipped.add(task.taskId)
                        continue
                    }
                    if (cause is CreativeCheckpointPersistenceException) {
                        // Generation succeeded. Only durable persistence failed:
                        // do not penalize the engine, open its circuit, or call markFailed
                        // against the same persistence backend that just failed.
                        synchronized(circuitStateLock) {
                            consecutiveFailures[task.engineId] = 0
                            openCircuitsUntil.remove(task.engineId)
                            halfOpenProbes.remove(task.engineId)
                        }
                        val message = cause.message?.take(500) ?: "ذخیره checkpoint ناموفق بود."
                        failures += CreativeTaskFailure(task.taskId, message, 1)
                        continue
                    }
                    synchronized(circuitStateLock) {
                        halfOpenProbes.remove(task.engineId)
                        val count = consecutiveFailures.getOrDefault(task.engineId, 0) + 1
                        consecutiveFailures[task.engineId] = count
                        if (count >= maxConsecutiveEngineFailures) {
                            openCircuitsUntil[task.engineId] = System.currentTimeMillis() + circuitCooldownMs
                        }
                    }
                    val message = cause.message?.take(500) ?: cause.javaClass.simpleName
                    failures += CreativeTaskFailure(task.taskId, message, task.maxAttempts)
                    checkpoint.markFailed(projectId, task.taskId, message, true)
                }
            }
        } finally {
            if (cancelled.get() || closed.get()) executionCancellation.set(true)
            if (executionCancellation.get()) skipped.addAll(running.values.map { it.taskId })
            // A cancelled half-open probe must not permanently reserve the engine.
            synchronized(circuitStateLock) {
                running.values.forEach { halfOpenProbes.remove(it.engineId) }
            }
            running.keys.forEach { it.cancel(true) }
            executor.shutdownNow()
            activeExecutors.remove(executor)
            activeCancellationSignals.remove(executionCancellation)
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    // Engine adapters must honor interruption for prompt shutdown.
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        if (executionCancellation.get() || cancelled.get() || closed.get()) {
            pending.forEach { skipped.add(it) }
        }
        return CreativeOrchestrationResult(outputs.toMap(), failures.toList(), skipped.toSet(), peakParallel,
            executionCancellation.get() || cancelled.get() || closed.get())
    }

    private fun runTask(
        projectId: String,
        task: CreativeTaskSpec,
        engine: CreativeTaskEngine,
        dependencies: Map<String, String>,
        cancelled: AtomicBoolean,
        healthMonitor: CreativeEngineHealthMonitor
    ): CompletedTask {
        var last: Exception? = null
        repeat(task.maxAttempts) { attempt ->
            val startedAtNanos = System.nanoTime()
            if (cancelled.get() || Thread.currentThread().isInterrupted) {
                throw InterruptedException("وظیفه لغو شد.")
            }
            val output = try {
                engine.execute(CreativeTaskInput(projectId, task, dependencies)).also {
                    it.validate()
                    if (cancelled.get() || Thread.currentThread().isInterrupted) {
                        throw InterruptedException("وظیفه پس از لغو نتیجه تولید کرد؛ checkpoint انجام نشد.")
                    }
                }
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            } catch (error: Exception) {
                last = error
                healthMonitor.recordFailure(
                    task.engineId,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos).coerceAtLeast(0L)
                )
                if (attempt + 1 < task.maxAttempts) {
                    val delay = retryBaseDelayMs * (1L shl attempt.coerceAtMost(10))
                    if (delay > 0L) {
                        try {
                            Thread.sleep(delay)
                        } catch (interrupted: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw interrupted
                        }
                    }
                }
                return@repeat
            }

            // Record engine quality separately from checkpoint persistence.
            // A storage failure must not rewrite a successful engine observation.
            healthMonitor.recordSuccess(
                task.engineId,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos).coerceAtLeast(0L),
                output.qualityScore
            )
            // Checkpoint failure is not an engine failure: never regenerate immediately.
            // A later resume must reuse the same idempotency key at the provider boundary.
            try {
                checkpoint.markCompleted(projectId, task.taskId, task.idempotencyKey, output)
            } catch (error: Exception) {
                throw CreativeCheckpointPersistenceException(
                    "خروجی موتور تولید شد اما ثبت checkpoint ناموفق بود؛ تلاش بعدی باید همان کلید idempotency را استفاده کند.",
                    error
                )
            }
            return CompletedTask(task.taskId, output)
        }
        throw IllegalStateException(last?.message ?: "اجرای موتور ناموفق بود.", last)
    }

    /**
     * Kahn topological traversal plus a reverse longest-path pass.
     * O(V + E), bounded, deterministic and non-recursive. The priority is a
     * critical-path list-scheduling heuristic, not an exact RCPSP optimizer.
     */
    private fun calculateCriticalPathPriorities(tasks: Map<String, CreativeTaskSpec>): Map<String, Int> {
        val indegree = tasks.mapValues { (_, task) -> task.dependencies.size }.toMutableMap()
        val dependents = HashMap<String, MutableList<String>>(tasks.size)
        tasks.forEach { (taskId, task) ->
            task.dependencies.forEach { dependency ->
                dependents.getOrPut(dependency) { mutableListOf() }.add(taskId)
            }
        }
        val ready = java.util.ArrayDeque<String>()
        tasks.keys.forEach { id -> if (indegree.getValue(id) == 0) ready.addLast(id) }
        val topologicalOrder = ArrayList<String>(tasks.size)
        while (ready.isNotEmpty()) {
            val completed = ready.removeFirst()
            topologicalOrder += completed
            dependents[completed].orEmpty().forEach { dependent ->
                val remaining = indegree.getValue(dependent) - 1
                indegree[dependent] = remaining
                if (remaining == 0) ready.addLast(dependent)
            }
        }
        require(topologicalOrder.size == tasks.size) { "چرخه در گراف وظایف شناسایی شد." }
        val priority = HashMap<String, Int>(tasks.size)
        topologicalOrder.asReversed().forEach { taskId ->
            val longestDescendant = dependents[taskId].orEmpty().maxOfOrNull { priority.getValue(it) } ?: 0
            priority[taskId] = longestDescendant + 1
        }
        return priority
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeCancellationSignals.forEach { it.set(true) }
        activeExecutors.forEach { it.shutdownNow() }
    }

    private data class CompletedTask(val taskId: String, val output: CreativeTaskOutput)
}
