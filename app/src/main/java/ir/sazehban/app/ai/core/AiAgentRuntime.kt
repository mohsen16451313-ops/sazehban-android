package ir.sazehban.app.ai.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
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
 * Executes one ready task per call. State is durably marked RUNNING before invoking
 * an adapter, and the result/failure is persisted before returning. The caller must
 * serialize calls per workflow; database revision checks reject stale concurrent saves.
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

    suspend fun dispatchNext(
        organizationId: String,
        projectId: String?,
        workflowId: String
    ): AiWorkflowDispatchResult {
        require(organizationId.isNotBlank() && workflowId.isNotBlank()) {
            "شناسه سازمان و گردش‌کار الزامی است."
        }
        val snapshot = store.load(organizationId, projectId, workflowId)
            ?: return AiWorkflowDispatchResult.WorkflowMissing
        val taskId = AiWorkflowEngine.readyTaskIds(snapshot).firstOrNull()
            ?: return AiWorkflowDispatchResult.NoReadyTask
        val task = snapshot.tasks.first { it.definition.id == taskId }
        val adapter = registry.find(task.definition.agentId)
            ?: return AiWorkflowDispatchResult.AgentUnavailable(task.definition.agentId)

        if (!policy.authorize(organizationId, projectId, adapter.id, adapter.capabilities)) {
            return AiWorkflowDispatchResult.PermissionDenied(adapter.id)
        }

        val started = AiWorkflowEngine.start(snapshot, taskId)
        // Persist before model/tool execution so process death is recoverable.
        store.save(organizationId, projectId, started)
        val dependencyResults = started.tasks
            .filter { it.definition.id in task.definition.dependencies }
            .mapNotNull { item -> item.result?.let { item.definition.id to it } }
            .toMap()
        val request = AiAgentExecutionRequest(
            workflowId = workflowId,
            taskId = taskId,
            organizationId = organizationId,
            projectId = projectId,
            objective = task.definition.objective,
            dependencyResults = dependencyResults,
            deadlineAt = System.currentTimeMillis() + timeoutMs
        )

        return try {
            val result = withTimeout(timeoutMs) { adapter.execute(request) }
            val completed = AiWorkflowEngine.complete(started, taskId, result)
            store.save(organizationId, projectId, completed)
            AiWorkflowDispatchResult.Completed(completed, taskId)
        } catch (timeout: TimeoutCancellationException) {
            val updated = AiWorkflowEngine.fail(
                started, taskId, "مهلت اجرای عامل به پایان رسید.", retryable = true
            )
            store.save(organizationId, projectId, updated)
            if (updated.tasks.first { it.definition.id == taskId }.status == AiWorkflowTaskStatus.PENDING) {
                AiWorkflowDispatchResult.RetryScheduled(updated, taskId)
            } else {
                AiWorkflowDispatchResult.Failed(updated, taskId, "مهلت اجرای عامل به پایان رسید.")
            }
        } catch (cancelled: CancellationException) {
            // Leave RUNNING persisted. Recovery reconciles it after process/work cancellation.
            throw cancelled
        } catch (error: Exception) {
            val reason = (error.message ?: error.javaClass.simpleName).take(500)
            val updated = AiWorkflowEngine.fail(started, taskId, reason, retryable = true)
            store.save(organizationId, projectId, updated)
            if (updated.tasks.first { it.definition.id == taskId }.status == AiWorkflowTaskStatus.PENDING) {
                AiWorkflowDispatchResult.RetryScheduled(updated, taskId)
            } else {
                AiWorkflowDispatchResult.Failed(updated, taskId, reason)
            }
        }
    }
}
