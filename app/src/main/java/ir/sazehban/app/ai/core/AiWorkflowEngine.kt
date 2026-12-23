package ir.sazehban.app.ai.core

/**
 * Bounded, deterministic DAG scheduler for specialist-agent work.
 *
 * This is the scheduling/state-transition core only. It never invokes a model,
 * opens a database, or executes a business tool. Callers must persist snapshots
 * and enforce authorization before dispatching any external work.
 */
enum class AiWorkflowTaskStatus { PENDING, RUNNING, SUCCEEDED, FAILED, BLOCKED, CANCELLED }

data class AiWorkflowTaskDefinition(
    val id: String,
    val agentId: String,
    val objective: String,
    val dependencies: Set<String> = emptySet(),
    val attemptLimit: Int = 2,
    val requiresEvidence: Boolean = true
)

data class AiWorkflowDefinition(
    val id: String,
    val tasks: List<AiWorkflowTaskDefinition>,
    val maxParallelism: Int = 3
)

data class AiWorkflowTaskResult(
    val summary: String,
    val evidenceRefs: List<String>,
    /** Null means no calibrated confidence estimate is available. */
    val confidence: Double?
)

data class AiWorkflowTaskSnapshot(
    val definition: AiWorkflowTaskDefinition,
    val status: AiWorkflowTaskStatus = AiWorkflowTaskStatus.PENDING,
    val attempts: Int = 0,
    val result: AiWorkflowTaskResult? = null,
    val lastError: String? = null
)

data class AiWorkflowSnapshot(
    val workflowId: String,
    val maxParallelism: Int,
    val tasks: List<AiWorkflowTaskSnapshot>,
    val revision: Long = 0,
    val cancelRequested: Boolean = false
)

object AiWorkflowEngine {
    private val terminalStatuses = setOf(
        AiWorkflowTaskStatus.SUCCEEDED,
        AiWorkflowTaskStatus.FAILED,
        AiWorkflowTaskStatus.BLOCKED,
        AiWorkflowTaskStatus.CANCELLED
    )

    fun create(definition: AiWorkflowDefinition): AiWorkflowSnapshot {
        validate(definition)
        return AiWorkflowSnapshot(
            workflowId = definition.id,
            maxParallelism = definition.maxParallelism,
            tasks = definition.tasks.map { AiWorkflowTaskSnapshot(it) }
        )
    }

    /** Throws for malformed graphs, unknown dependencies, or cycles. */
    fun validate(definition: AiWorkflowDefinition) {
        require(definition.id.isNotBlank() && definition.id.length <= 128) { "شناسه گردش‌کار خالی یا بیش از حد مجاز است." }
        require(definition.tasks.isNotEmpty() && definition.tasks.size <= 64) {
            "تعداد وظایف گردش‌کار باید بین ۱ تا ۶۴ باشد."
        }
        require(definition.maxParallelism in 1..8) { "حداکثر هم‌زمانی باید بین ۱ تا ۸ باشد." }

        val ids = definition.tasks.map { it.id }
        require(ids.all { it.isNotBlank() } && ids.distinct().size == ids.size) {
            "شناسه وظایف باید یکتا و غیرخالی باشد."
        }
        val known = ids.toSet()
        definition.tasks.forEach { task ->
            require(task.id.length <= 128 && task.agentId.isNotBlank() && task.agentId.length <= 128 &&
                task.objective.isNotBlank() && task.objective.length <= 2_000 &&
                task.dependencies.size <= 64
            ) {
                "شناسه، عامل، هدف یا تعداد وابستگی‌های وظیفه نامعتبر است."
            }
            require(task.attemptLimit in 1..5) { "محدودیت تلاش هر وظیفه باید بین ۱ تا ۵ باشد." }
            require(task.id !in task.dependencies) { "یک وظیفه نمی‌تواند وابسته به خودش باشد." }
            require(task.dependencies.all { it in known }) { "یکی از وابستگی‌های وظیفه تعریف نشده است." }
        }

        // Kahn's algorithm: every node must be visited for the graph to be acyclic.
        val indegree = definition.tasks.associate { it.id to it.dependencies.size }.toMutableMap()
        val dependents = definition.tasks.associate { it.id to mutableListOf<String>() }
        definition.tasks.forEach { task ->
            task.dependencies.forEach { dependency -> dependents.getValue(dependency).add(task.id) }
        }
        val queue = ArrayDeque(indegree.filterValues { it == 0 }.keys)
        var visited = 0
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            visited++
            dependents.getValue(current).forEach { dependent ->
                val next = indegree.getValue(dependent) - 1
                indegree[dependent] = next
                if (next == 0) queue.addLast(dependent)
            }
        }
        require(visited == definition.tasks.size) { "وابستگی دوری در گردش‌کار شناسایی شد." }
    }

    /** All dependency-ready tasks in stable definition order, before applying capacity. */
    fun eligibleTaskIds(snapshot: AiWorkflowSnapshot): List<String> {
        if (snapshot.cancelRequested) return emptyList()
        val successful = snapshot.tasks
            .filter { it.status == AiWorkflowTaskStatus.SUCCEEDED }
            .map { it.definition.id }
            .toSet()
        return snapshot.tasks.asSequence()
            .filter { it.status == AiWorkflowTaskStatus.PENDING }
            .filter { task -> task.definition.dependencies.all { it in successful } }
            .map { it.definition.id }
            .toList()
    }

    /** Returns eligible task IDs within the configured parallelism budget. */
    fun readyTaskIds(snapshot: AiWorkflowSnapshot): List<String> {
        val slots = (snapshot.maxParallelism -
            snapshot.tasks.count { it.status == AiWorkflowTaskStatus.RUNNING }).coerceAtLeast(0)
        return eligibleTaskIds(snapshot).take(slots)
    }

    fun start(snapshot: AiWorkflowSnapshot, taskId: String): AiWorkflowSnapshot {
        require(!snapshot.cancelRequested) { "گردش‌کار لغو شده و وظیفه جدید نمی‌پذیرد." }
        require(taskId in eligibleTaskIds(snapshot) &&
            snapshot.tasks.count { it.status == AiWorkflowTaskStatus.RUNNING } < snapshot.maxParallelism) {
            "وظیفه هنوز آماده اجرا نیست یا ظرفیت هم‌زمانی تکمیل است."
        }
        val updated = snapshot.tasks.map { task ->
            if (task.definition.id == taskId) {
                task.copy(status = AiWorkflowTaskStatus.RUNNING, attempts = task.attempts + 1, lastError = null)
            } else task
        }
        return snapshot.copy(tasks = updated, revision = snapshot.revision + 1)
    }

    fun complete(
        snapshot: AiWorkflowSnapshot,
        taskId: String,
        result: AiWorkflowTaskResult
    ): AiWorkflowSnapshot {
        require(result.summary.isNotBlank() && result.summary.length <= 4_000) {
            "خلاصه نتیجه خالی یا بیش از حد مجاز است."
        }
        require(result.confidence == null || result.confidence in 0.0..1.0) { "سطح اطمینان باید ناموجود یا بین صفر و یک باشد." }
        require(result.evidenceRefs.size <= 32 && result.evidenceRefs.all { it.isNotBlank() && it.length <= 512 }) {
            "ارجاع شواهد نامعتبر است."
        }
        val current = snapshot.tasks.firstOrNull { it.definition.id == taskId }
            ?: throw IllegalArgumentException("وظیفه موردنظر وجود ندارد.")
        require(current.status == AiWorkflowTaskStatus.RUNNING) { "فقط وظیفه در حال اجرا قابل تکمیل است." }
        require(!current.definition.requiresEvidence || result.evidenceRefs.isNotEmpty()) {
            "این وظیفه بدون ارجاع شواهد قابل تکمیل نیست."
        }

        val status = if (snapshot.cancelRequested) AiWorkflowTaskStatus.CANCELLED else AiWorkflowTaskStatus.SUCCEEDED
        val updated = snapshot.tasks.map { task ->
            if (task.definition.id == taskId) {
                task.copy(status = status, result = if (status == AiWorkflowTaskStatus.SUCCEEDED) result else null)
            } else task
        }
        return snapshot.copy(tasks = updated, revision = snapshot.revision + 1)
    }

    fun fail(
        snapshot: AiWorkflowSnapshot,
        taskId: String,
        reason: String,
        retryable: Boolean
    ): AiWorkflowSnapshot {
        require(reason.isNotBlank()) { "علت شکست باید ثبت شود." }
        val current = snapshot.tasks.firstOrNull { it.definition.id == taskId }
            ?: throw IllegalArgumentException("وظیفه موردنظر وجود ندارد.")
        require(current.status == AiWorkflowTaskStatus.RUNNING) { "فقط وظیفه در حال اجرا قابل ثبت شکست است." }

        val nextStatus = when {
            snapshot.cancelRequested -> AiWorkflowTaskStatus.CANCELLED
            retryable && current.attempts < current.definition.attemptLimit -> AiWorkflowTaskStatus.PENDING
            else -> AiWorkflowTaskStatus.FAILED
        }
        var updated = snapshot.tasks.map { task ->
            if (task.definition.id == taskId) {
                task.copy(status = nextStatus, result = null, lastError = reason.take(500))
            } else task
        }
        if (nextStatus == AiWorkflowTaskStatus.FAILED) {
            val blocked = descendantsOf(taskId, updated)
            updated = updated.map { task ->
                if (task.definition.id in blocked && task.status == AiWorkflowTaskStatus.PENDING) {
                    task.copy(status = AiWorkflowTaskStatus.BLOCKED, lastError = "وابستگی پیش‌نیاز با شکست مواجه شد.")
                } else task
            }
        }
        return snapshot.copy(tasks = updated, revision = snapshot.revision + 1)
    }

    /** Stops new dispatch. In-flight workers become CANCELLED when they report back. */
    fun requestCancel(snapshot: AiWorkflowSnapshot): AiWorkflowSnapshot {
        if (snapshot.cancelRequested || isTerminal(snapshot)) return snapshot
        val updated = snapshot.tasks.map { task ->
            if (task.status == AiWorkflowTaskStatus.PENDING) task.copy(status = AiWorkflowTaskStatus.CANCELLED)
            else task
        }
        return snapshot.copy(tasks = updated, cancelRequested = true, revision = snapshot.revision + 1)
    }

    fun isTerminal(snapshot: AiWorkflowSnapshot): Boolean =
        snapshot.tasks.all { it.status in terminalStatuses }

    fun isSuccessful(snapshot: AiWorkflowSnapshot): Boolean =
        snapshot.tasks.all { it.status == AiWorkflowTaskStatus.SUCCEEDED }

    private fun descendantsOf(taskId: String, tasks: List<AiWorkflowTaskSnapshot>): Set<String> {
        val blocked = mutableSetOf<String>()
        var frontier = setOf(taskId)
        while (frontier.isNotEmpty()) {
            val next = tasks.asSequence()
                .filter { it.definition.dependencies.any(frontier::contains) }
                .map { it.definition.id }
                .filter { it !in blocked }
                .toSet()
            blocked += next
            frontier = next
        }
        return blocked
    }
}
