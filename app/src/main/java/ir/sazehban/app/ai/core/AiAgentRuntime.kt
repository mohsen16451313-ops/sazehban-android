package ir.sazehban.app.ai.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Capabilities are read-only by design; business mutations require separate approved tools. */
enum class AiAgentCapability {
    PROJECT_READ,
    DOCUMENT_READ,
    FINANCE_READ,
    PROCUREMENT_READ,
    INVENTORY_READ,
    HUMAN_RESOURCES_READ,
    REPORT_READ
}

data class AiAgentExecutionRequest(
    val workflowId: String,
    val taskId: String,
    val organizationId: String,
    val projectId: String?,
    val objective: String,
    val dependencyResults: Map<String, AiWorkflowTaskResult>,
    val deadlineAt: Long
)

interface AiAgentAdapter {
    val id: String
    val capabilities: Set<AiAgentCapability>

    suspend fun execute(request: AiAgentExecutionRequest): AiWorkflowTaskResult
}

/** Implementations must consult the active account, role, project scope and policy. */
fun interface AiAgentExecutionPolicy {
    suspend fun authorize(
        organizationId: String,
        projectId: String?,
        agentId: String,
        capabilities: Set<AiAgentCapability>
    ): Boolean
}

interface AiWorkflowStore {
    suspend fun load(organizationId: String, projectId: String?, workflowId: String): AiWorkflowSnapshot?
    suspend fun save(organizationId: String, projectId: String?, snapshot: AiWorkflowSnapshot)
}

class AiAgentRegistry(adapters: Collection<AiAgentAdapter>) {
    private val byId: Map<String, AiAgentAdapter>

    init {
        require(adapters.all { it.id.isNotBlank() }) { "شناسه هر عامل باید مشخص باشد." }
        require(adapters.map { it.id }.distinct().size == adapters.size) { "شناسه عامل تکراری است." }
        byId = adapters.associateBy { it.id }
    }

    fun find(agentId: String): AiAgentAdapter? = byId[agentId]
    fun ids(): Set<String> = byId.keys
}

sealed interface AiWorkflowDispatchResult {
    data object WorkflowMissing : AiWorkflowDispatchResult
    data object NoReadyTask : AiWorkflowDispatchResult
    data class AgentUnavailable(val agentId: String) : AiWorkflowDispatchResult
    data class PermissionDenied(val agentId: String) : AiWorkflowDispatchResult
    data class Completed(val snapshot: AiWorkflowSnapshot, val taskId: String) : AiWorkflowDispatchResult
    data class RetryScheduled(val snapshot: AiWorkflowSnapshot, val taskId: String) : AiWorkflowDispatchResult
    data class Failed(val snapshot: AiWorkflowSnapshot, val taskId: String, val reason: String) : AiWorkflowDispatchResult
}

/**
 * Claims ready tasks atomically, runs them concurrently within the workflow budget,
 * and persists every terminal transition. Model execution never holds the persistence lock.
 */
class AiWorkflowDispatcher(
    private val store: AiWorkflowStore,
    private val registry: AiAgentRegistry,
    private val policy: AiAgentExecutionPolicy,
    private val timeoutMs: Long = 60_000L
) {
    init {
        require(timeoutMs in 1_000L..120_000L) { "مهلت اجرای عامل باید بین ۱ تا ۱۲۰ ثانیه باشد." }
    }

    private val persistenceMutex = Mutex()

    /** Dispatches every currently-ready task up to the configured parallelism budget. */
    suspend fun dispatchReady(
        organizationId: String,
        projectId: String?,
        workflowId: String
    ): List<AiWorkflowDispatchResult> {
        require(organizationId.isNotBlank() && workflowId.isNotBlank()) {
            "شناسه سازمان و گردش‌کار الزامی است."
        }
        val immediateResults = mutableListOf<AiWorkflowDispatchResult>()
        val claims = persistenceMutex.withLock {
            var current = store.load(organizationId, projectId, workflowId)
                ?: return listOf(AiWorkflowDispatchResult.WorkflowMissing)
            val claimed = mutableListOf<Pair<AiWorkflowTaskSnapshot, AiAgentAdapter>>()
            val freeSlots = (current.maxParallelism -
                current.tasks.count { it.status == AiWorkflowTaskStatus.RUNNING }).coerceAtLeast(0)
            for (taskId in AiWorkflowEngine.eligibleTaskIds(current)) {
                if (claimed.size >= freeSlots) break
                val task = current.tasks.first { it.definition.id == taskId }
                val adapter = registry.find(task.definition.agentId)
                if (adapter == null) {
                    immediateResults += AiWorkflowDispatchResult.AgentUnavailable(task.definition.agentId)
                    continue
                }
                val allowed = policy.authorize(organizationId, projectId, adapter.id, adapter.capabilities)
                if (!allowed) {
                    immediateResults += AiWorkflowDispatchResult.PermissionDenied(adapter.id)
                    continue
                }
                current = AiWorkflowEngine.start(current, taskId)
                claimed += task to adapter
            }
            if (claimed.isNotEmpty()) {
                // All claims are committed before any adapter starts; a crash is recoverable.
                store.save(organizationId, projectId, current)
            }
            claimed.map { (task, adapter) ->
                val latest = current.tasks.first { it.definition.id == task.definition.id }
                val dependencies = current.tasks
                    .filter { it.definition.id in task.definition.dependencies }
                    .mapNotNull { item -> item.result?.let { item.definition.id to it } }
                    .toMap()
                Triple(latest, adapter, dependencies)
            }
        }

        if (claims.isEmpty()) {
            if (immediateResults.isNotEmpty()) return immediateResults
            return listOf(AiWorkflowDispatchResult.NoReadyTask)
        }

        val executed = coroutineScope {
            claims.map { (task, adapter, dependencies) ->
                async {
                    executeClaimed(
                        organizationId, projectId, workflowId, task, adapter, dependencies
                    )
                }
            }.awaitAll()
        }
        return immediateResults + executed
    }

    /** Compatibility helper for callers that intentionally want a single task. */
    suspend fun dispatchNext(
        organizationId: String,
        projectId: String?,
        workflowId: String
    ): AiWorkflowDispatchResult {
        val results = dispatchReady(organizationId, projectId, workflowId)
        return results.firstOrNull {
            it is AiWorkflowDispatchResult.Completed ||
                it is AiWorkflowDispatchResult.RetryScheduled ||
                it is AiWorkflowDispatchResult.Failed
        } ?: results.first()
    }

    private suspend fun executeClaimed(
        organizationId: String,
        projectId: String?,
        workflowId: String,
        task: AiWorkflowTaskSnapshot,
        adapter: AiAgentAdapter,
        dependencies: Map<String, AiWorkflowTaskResult>
    ): AiWorkflowDispatchResult {
        val taskId = task.definition.id
        val request = AiAgentExecutionRequest(
            workflowId = workflowId,
            taskId = taskId,
            organizationId = organizationId,
            projectId = projectId,
            objective = task.definition.objective,
            dependencyResults = dependencies,
            deadlineAt = System.currentTimeMillis() + timeoutMs
        )
        return try {
            val result = withTimeout(timeoutMs) { adapter.execute(request) }
            persistCompletion(organizationId, projectId, workflowId, taskId, result)
        } catch (timeout: TimeoutCancellationException) {
            persistFailure(
                organizationId, projectId, workflowId, taskId,
                "مهلت اجرای عامل به پایان رسید."
            )
        } catch (cancelled: CancellationException) {
            // Leave RUNNING persisted. Recovery reconciles it after process/work cancellation.
            throw cancelled
        } catch (error: Exception) {
            persistFailure(
                organizationId, projectId, workflowId, taskId,
                (error.message ?: error.javaClass.simpleName).take(500)
            )
        }
    }

    private suspend fun persistCompletion(
        organizationId: String,
        projectId: String?,
        workflowId: String,
        taskId: String,
        result: AiWorkflowTaskResult
    ): AiWorkflowDispatchResult = persistenceMutex.withLock {
        val latest = store.load(organizationId, projectId, workflowId)
            ?: return@withLock AiWorkflowDispatchResult.WorkflowMissing
        val active = latest.tasks.firstOrNull { it.definition.id == taskId }
        if (active?.status != AiWorkflowTaskStatus.RUNNING) {
            return@withLock AiWorkflowDispatchResult.Failed(latest, taskId, "نتیجه دیرهنگام بود و وضعیت وظیفه تغییر کرده است.")
        }
        val updated = try {
            AiWorkflowEngine.complete(latest, taskId, result)
        } catch (error: Exception) {
            val reason = (error.message ?: "خروجی عامل نامعتبر بود.").take(500)
            val failed = AiWorkflowEngine.fail(latest, taskId, reason, retryable = true)
            store.save(organizationId, projectId, failed)
            return@withLock if (failed.tasks.first { it.definition.id == taskId }.status == AiWorkflowTaskStatus.PENDING) {
                AiWorkflowDispatchResult.RetryScheduled(failed, taskId)
            } else {
                AiWorkflowDispatchResult.Failed(failed, taskId, reason)
            }
        }
        store.save(organizationId, projectId, updated)
        AiWorkflowDispatchResult.Completed(updated, taskId)
    }

    private suspend fun persistFailure(
        organizationId: String,
        projectId: String?,
        workflowId: String,
        taskId: String,
        reason: String
    ): AiWorkflowDispatchResult = persistenceMutex.withLock {
        val latest = store.load(organizationId, projectId, workflowId)
            ?: return@withLock AiWorkflowDispatchResult.WorkflowMissing
        val active = latest.tasks.firstOrNull { it.definition.id == taskId }
        if (active?.status != AiWorkflowTaskStatus.RUNNING) {
            return@withLock AiWorkflowDispatchResult.Failed(latest, taskId, "وظیفه دیگر در وضعیت اجرا نیست؛ نتیجه دیرهنگام نادیده گرفته شد.")
        }
        val updated = AiWorkflowEngine.fail(latest, taskId, reason, retryable = true)
        store.save(organizationId, projectId, updated)
        if (updated.tasks.first { it.definition.id == taskId }.status == AiWorkflowTaskStatus.PENDING) {
            AiWorkflowDispatchResult.RetryScheduled(updated, taskId)
        } else {
            AiWorkflowDispatchResult.Failed(updated, taskId, reason)
        }
    }
}
