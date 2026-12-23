package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import ir.sazehban.app.ai.core.AiWorkflowDefinition
import ir.sazehban.app.ai.core.AiWorkflowSnapshot
import ir.sazehban.app.ai.core.AiWorkflowTaskDefinition
import ir.sazehban.app.ai.core.AiWorkflowTaskResult
import ir.sazehban.app.ai.core.AiWorkflowTaskSnapshot
import ir.sazehban.app.ai.core.AiWorkflowTaskStatus
import ir.sazehban.app.ai.core.AiWorkflowEngine
import org.json.JSONArray

@Entity(
    tableName = "ai_workflow_runs",
    indices = [
        Index(value = ["organizationId", "projectId", "updatedAt"]),
        Index(value = ["status", "updatedAt"])
    ]
)
data class AiWorkflowRunEntity(
    @androidx.room.PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String?,
    val status: String,
    val maxParallelism: Int,
    val revision: Long,
    val cancelRequested: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "ai_workflow_tasks",
    primaryKeys = ["workflowId", "taskId"],
    indices = [
        Index(value = ["organizationId", "projectId", "workflowId"]),
        Index(value = ["workflowId", "status"])
    ]
)
data class AiWorkflowTaskEntity(
    val workflowId: String,
    val taskId: String,
    val organizationId: String,
    val projectId: String?,
    val agentId: String,
    val objective: String,
    val dependenciesJson: String,
    val attemptLimit: Int,
    val requiresEvidence: Boolean,
    val status: String,
    val attempts: Int,
    val resultSummary: String?,
    val evidenceRefsJson: String,
    val confidence: Double?,
    val lastError: String?,
    val updatedAt: Long
)

@Dao
interface AiWorkflowDao {
    @Query("SELECT * FROM ai_workflow_runs WHERE id = :workflowId AND organizationId = :organizationId AND projectId IS :projectId LIMIT 1")
    suspend fun findRun(organizationId: String, projectId: String?, workflowId: String): AiWorkflowRunEntity?

    @Query("SELECT * FROM ai_workflow_tasks WHERE workflowId = :workflowId AND organizationId = :organizationId AND projectId IS :projectId ORDER BY taskId")
    suspend fun tasks(organizationId: String, projectId: String?, workflowId: String): List<AiWorkflowTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRun(run: AiWorkflowRunEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTasks(tasks: List<AiWorkflowTaskEntity>)

    @Query("DELETE FROM ai_workflow_tasks WHERE workflowId = :workflowId AND organizationId = :organizationId AND projectId IS :projectId")
    suspend fun deleteTasks(organizationId: String, projectId: String?, workflowId: String): Int

    @Query("SELECT * FROM ai_workflow_runs WHERE organizationId = :organizationId AND status IN ('PENDING', 'RUNNING', 'WAITING_APPROVAL') ORDER BY updatedAt ASC LIMIT :limit")
    suspend fun recoverableRuns(organizationId: String, limit: Int = 50): List<AiWorkflowRunEntity>

    @Transaction
    suspend fun saveAtomically(run: AiWorkflowRunEntity, tasks: List<AiWorkflowTaskEntity>) {
        val existing = findRun(run.organizationId, run.projectId, run.id)
        require(existing == null || run.revision > existing.revision) {
            "نسخه گردش‌کار قدیمی‌تر از نسخه ذخیره‌شده است."
        }
        putRun(run)
        deleteTasks(run.organizationId, run.projectId, run.id)
        if (tasks.isNotEmpty()) putTasks(tasks)
    }
}

/**
 * Persists the scheduler state after every transition. This repository stores
 * workflow metadata only; it deliberately exposes no financial or project-write API.
 */
class AiWorkflowRepository(private val database: SazehbanDatabase) : ir.sazehban.app.ai.core.AiWorkflowStore {
    private val dao = database.aiWorkflows()

    override suspend fun save(
        organizationId: String,
        projectId: String?,
        snapshot: AiWorkflowSnapshot
    ) {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        require(projectId == null || projectId.isNotBlank()) { "شناسه پروژه نامعتبر است." }
        require(snapshot.workflowId.isNotBlank() && snapshot.revision >= 0L) { "شناسه یا نسخه گردش‌کار نامعتبر است." }
        val definition = AiWorkflowDefinition(
            id = snapshot.workflowId,
            tasks = snapshot.tasks.map { it.definition },
            maxParallelism = snapshot.maxParallelism
        )
        AiWorkflowEngine.validate(definition)
        validateSnapshot(snapshot)
        val now = System.currentTimeMillis()
        val previous = dao.findRun(organizationId, projectId, snapshot.workflowId)
        val run = AiWorkflowRunEntity(
            id = snapshot.workflowId,
            organizationId = organizationId,
            projectId = projectId,
            status = aggregateStatus(snapshot),
            maxParallelism = snapshot.maxParallelism,
            revision = snapshot.revision,
            cancelRequested = snapshot.cancelRequested,
            createdAt = previous?.createdAt ?: now,
            updatedAt = now
        )
        val tasks = snapshot.tasks.map { task ->
            AiWorkflowTaskEntity(
                workflowId = snapshot.workflowId,
                taskId = task.definition.id,
                organizationId = organizationId,
                projectId = projectId,
                agentId = task.definition.agentId,
                objective = task.definition.objective.take(2_000),
                dependenciesJson = JSONArray(task.definition.dependencies.sorted()).toString(),
                attemptLimit = task.definition.attemptLimit,
                requiresEvidence = task.definition.requiresEvidence,
                status = task.status.name,
                attempts = task.attempts,
                resultSummary = task.result?.summary?.take(4_000),
                evidenceRefsJson = JSONArray(task.result?.evidenceRefs.orEmpty()).toString(),
                confidence = task.result?.confidence,
                lastError = task.lastError?.take(500),
                updatedAt = now
            )
        }
        dao.saveAtomically(run, tasks)
    }

    override suspend fun load(
        organizationId: String,
        projectId: String?,
        workflowId: String
    ): AiWorkflowSnapshot? {
        require(organizationId.isNotBlank() && workflowId.isNotBlank()) { "شناسه سازمان و گردش‌کار الزامی است." }
        val run = dao.findRun(organizationId, projectId, workflowId) ?: return null
        val tasks = dao.tasks(organizationId, projectId, workflowId).map { entity ->
            val dependencies = parseStringArray(entity.dependenciesJson)
            val refs = parseStringArrayList(entity.evidenceRefsJson)
            val status = runCatching { AiWorkflowTaskStatus.valueOf(entity.status) }
                .getOrElse { AiWorkflowTaskStatus.FAILED }
            val result = if (status == AiWorkflowTaskStatus.SUCCEEDED) {
                entity.resultSummary?.takeIf { it.isNotBlank() }?.let {
                    AiWorkflowTaskResult(it, refs, entity.confidence)
                }
            } else null
            AiWorkflowTaskSnapshot(
                definition = AiWorkflowTaskDefinition(
                    id = entity.taskId,
                    agentId = entity.agentId,
                    objective = entity.objective,
                    dependencies = dependencies,
                    attemptLimit = entity.attemptLimit,
                    requiresEvidence = entity.requiresEvidence
                ),
                status = status,
                attempts = entity.attempts,
                result = result,
                lastError = entity.lastError
            )
        }
        val snapshot = AiWorkflowSnapshot(
            workflowId = run.id,
            maxParallelism = run.maxParallelism,
            tasks = tasks,
            revision = run.revision,
            cancelRequested = run.cancelRequested
        )
        AiWorkflowEngine.validate(
            AiWorkflowDefinition(snapshot.workflowId, snapshot.tasks.map { it.definition }, snapshot.maxParallelism)
        )
        validateSnapshot(snapshot)
        return snapshot
    }

    /**
     * Reconciles RUNNING tasks after process death. A task with retry budget returns
     * to PENDING; exhausted tasks fail and their pending descendants become BLOCKED.
     * If cancellation was already requested, no in-flight task is replayed.
     */
    suspend fun recoverInterrupted(
        organizationId: String,
        projectId: String?,
        workflowId: String
    ): AiWorkflowSnapshot? {
        val current = load(organizationId, projectId, workflowId) ?: return null
        var changed = false
        var tasks = current.tasks.map { task ->
            if (task.status != AiWorkflowTaskStatus.RUNNING) task
            else {
                changed = true
                when {
                    current.cancelRequested -> task.copy(
                        status = AiWorkflowTaskStatus.CANCELLED,
                        lastError = "اجرای فعال هنگام بسته‌شدن فرایند متوقف شد."
                    )
                    task.attempts < task.definition.attemptLimit -> task.copy(
                        status = AiWorkflowTaskStatus.PENDING,
                        lastError = "اجرای قبلی با توقف فرایند قطع شد؛ تلاش مجدد مجاز است."
                    )
                    else -> task.copy(
                        status = AiWorkflowTaskStatus.FAILED,
                        lastError = "سقف تلاش پیش از توقف فرایند مصرف شده بود."
                    )
                }
            }
        }
        val failedIds = tasks.filter { it.status == AiWorkflowTaskStatus.FAILED }
            .map { it.definition.id }.toMutableSet()
        var frontier = failedIds.toSet()
        while (frontier.isNotEmpty()) {
            val descendants = tasks.filter { task ->
                task.status == AiWorkflowTaskStatus.PENDING &&
                    task.definition.dependencies.any { it in frontier }
            }.map { it.definition.id }.toSet()
            if (descendants.isEmpty()) break
            tasks = tasks.map { task ->
                if (task.definition.id in descendants) {
                    task.copy(
                        status = AiWorkflowTaskStatus.BLOCKED,
                        lastError = "یکی از وظایف پیش‌نیاز با شکست مواجه شد."
                    )
                } else task
            }
            failedIds += descendants
            frontier = descendants
            changed = true
        }
        if (!changed) return current
        val recovered = current.copy(tasks = tasks, revision = current.revision + 1)
        save(organizationId, projectId, recovered)
        return recovered
    }

    suspend fun recoverable(
        organizationId: String,
        limit: Int = 50
    ): List<AiWorkflowRunEntity> {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        require(limit in 1..200) { "محدوده بازیابی نامعتبر است." }
        return dao.recoverableRuns(organizationId, limit)
    }

    private fun validateSnapshot(snapshot: AiWorkflowSnapshot) {
        snapshot.tasks.forEach { task ->
            require(task.attempts in 0..task.definition.attemptLimit) {
                "تعداد تلاش یکی از وظایف خارج از محدوده مجاز است."
            }
            when (task.status) {
                AiWorkflowTaskStatus.RUNNING -> require(task.attempts > 0 && task.result == null) {
                    "وضعیت اجرای وظیفه با تعداد تلاش یا نتیجه آن سازگار نیست."
                }
                AiWorkflowTaskStatus.SUCCEEDED -> {
                    val result = requireNotNull(task.result) { "وظیفه موفق باید نتیجه داشته باشد." }
                    require(result.summary.isNotBlank() && result.summary.length <= 4_000) {
                        "خلاصه نتیجه وظیفه نامعتبر است."
                    }
                    require(result.confidence == null || result.confidence in 0.0..1.0) { "سطح اطمینان نتیجه نامعتبر است." }
                    require(result.evidenceRefs.size <= 32 &&
                        result.evidenceRefs.all { it.isNotBlank() && it.length <= 512 }) {
                        "ارجاع شواهد نتیجه نامعتبر است."
                    }
                    require(!task.definition.requiresEvidence || result.evidenceRefs.isNotEmpty()) {
                        "وظیفه نیازمند شواهد بدون ارجاع قابل ذخیره نیست."
                    }
                }
                else -> require(task.result == null) {
                    "وظیفه غیرموفق نباید نتیجه قطعی داشته باشد."
                }
            }
        }
    }

    private fun aggregateStatus(snapshot: AiWorkflowSnapshot): String = when {
        snapshot.cancelRequested && snapshot.tasks.all {
            it.status in setOf(AiWorkflowTaskStatus.CANCELLED, AiWorkflowTaskStatus.SUCCEEDED,
                AiWorkflowTaskStatus.FAILED, AiWorkflowTaskStatus.BLOCKED)
        } -> "CANCELLED"
        snapshot.tasks.all { it.status == AiWorkflowTaskStatus.SUCCEEDED } -> "SUCCEEDED"
        snapshot.tasks.any { it.status == AiWorkflowTaskStatus.RUNNING } -> "RUNNING"
        snapshot.tasks.any { it.status == AiWorkflowTaskStatus.PENDING } -> "PENDING"
        snapshot.tasks.any { it.status == AiWorkflowTaskStatus.FAILED } -> "FAILED"
        snapshot.tasks.any { it.status == AiWorkflowTaskStatus.BLOCKED } -> "BLOCKED"
        else -> "CANCELLED"
    }

    private fun parseStringArray(json: String): Set<String> {
        val array = JSONArray(json)
        return buildSet {
            for (index in 0 until array.length()) {
                val value = array.optString(index).takeIf { it.isNotBlank() } ?: continue
                add(value)
            }
        }
    }

    private fun parseStringArrayList(json: String): List<String> = parseStringArray(json).toList()
}
