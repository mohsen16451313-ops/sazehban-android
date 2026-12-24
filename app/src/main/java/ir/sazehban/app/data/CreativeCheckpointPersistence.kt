package ir.sazehban.app.data

import android.os.Looper
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import ir.sazehban.app.creative.CreativeOrchestrationCheckpoint
import ir.sazehban.app.creative.CreativeTaskOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray

/**
 * Durable, organization/project-scoped creative execution checkpoint.
 *
 * Only small metadata and an output reference are stored here. Media bytes must
 * live in managed file/object storage and are verified separately by checksum.
 */
@Entity(
    tableName = "creative_task_checkpoints",
    primaryKeys = ["organizationId", "projectId", "taskId", "idempotencyKey"],
    indices = [
        Index(value = ["organizationId", "projectId", "taskId", "status"]),
        Index(value = ["updatedAt"])
    ]
)
data class CreativeTaskCheckpointEntity(
    val organizationId: String,
    val projectId: String,
    val taskId: String,
    val idempotencyKey: String,
    val status: String,
    val outputReference: String?,
    val qualityScore: Int?,
    val metadataJson: String,
    val failureReason: String?,
    val retryable: Boolean,
    val createdAt: Long,
    val updatedAt: Long
) {
    companion object {
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val FAILURE_KEY = "__terminal_failure__"
    }
}

@Dao
interface CreativeTaskCheckpointDao {
    @Query(
        """
        SELECT * FROM creative_task_checkpoints
        WHERE organizationId = :organizationId
          AND projectId = :projectId
          AND taskId = :taskId
          AND idempotencyKey = :idempotencyKey
          AND status = 'COMPLETED'
        LIMIT 1
        """
    )
    suspend fun findCompleted(
        organizationId: String,
        projectId: String,
        taskId: String,
        idempotencyKey: String
    ): CreativeTaskCheckpointEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: CreativeTaskCheckpointEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putFailure(entity: CreativeTaskCheckpointEntity)

    @Transaction
    suspend fun saveCompleted(entity: CreativeTaskCheckpointEntity) {
        require(entity.status == CreativeTaskCheckpointEntity.STATUS_COMPLETED)
        val inserted = insertIfAbsent(entity)
        val stored = findCompleted(
            entity.organizationId, entity.projectId, entity.taskId, entity.idempotencyKey
        )
        requireNotNull(stored) { "ذخیره checkpoint رسانه‌ای تأیید نشد." }
        // Reusing a key for a different result is a contract violation, not a retry.
        require(
            stored.outputReference == entity.outputReference &&
                stored.qualityScore == entity.qualityScore &&
                stored.metadataJson == entity.metadataJson
        ) { "کلید idempotency قبلاً به خروجی متفاوتی متصل شده است." }
        // 'inserted' is intentionally observed to make the insert-vs-replay path explicit.
        check(inserted != -1L || stored.status == CreativeTaskCheckpointEntity.STATUS_COMPLETED)
    }
}

/**
 * Synchronous bridge for the current orchestrator contract. The orchestrator is
 * blocking by design, so callers must invoke it from a background thread. Room
 * work is dispatched to IO; main-thread calls are rejected instead of freezing UI.
 */
class RoomCreativeOrchestrationCheckpoint(
    private val database: SazehbanDatabase,
    private val organizationId: String
) : CreativeOrchestrationCheckpoint {
    private val dao = database.creativeTaskCheckpoints()

    init {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
    }

    override fun completed(
        projectId: String,
        taskId: String,
        idempotencyKey: String
    ): CreativeTaskOutput? {
        requireBackgroundThread()
        validateIdentity(projectId, taskId, idempotencyKey)
        return runBlocking(Dispatchers.IO) {
            dao.findCompleted(organizationId, projectId, taskId, idempotencyKey)?.let {
                CreativeTaskOutput(
                    outputReference = requireNotNull(it.outputReference),
                    qualityScore = requireNotNull(it.qualityScore),
                    metadata = decodeMetadata(it.metadataJson)
                ).also(CreativeTaskOutput::validate)
            }
        }
    }

    override fun markCompleted(
        projectId: String,
        taskId: String,
        idempotencyKey: String,
        output: CreativeTaskOutput
    ) {
        requireBackgroundThread()
        validateIdentity(projectId, taskId, idempotencyKey)
        output.validate()
        val now = System.currentTimeMillis()
        val entity = CreativeTaskCheckpointEntity(
            organizationId = organizationId,
            projectId = projectId,
            taskId = taskId,
            idempotencyKey = idempotencyKey,
                        status = CreativeTaskCheckpointEntity.STATUS_COMPLETED,
            outputReference = output.outputReference,
            qualityScore = output.qualityScore,
            metadataJson = encodeMetadata(output.metadata),
            failureReason = null,
            retryable = false,
            createdAt = now,
            updatedAt = now
        )
        runBlocking(Dispatchers.IO) { dao.saveCompleted(entity) }
    }

    override fun markFailed(
        projectId: String,
        taskId: String,
        reason: String,
        retryable: Boolean
    ) {
        requireBackgroundThread()
        require(projectId.isNotBlank() && taskId.isNotBlank())
        val now = System.currentTimeMillis()
        runBlocking(Dispatchers.IO) {
            dao.putFailure(
                CreativeTaskCheckpointEntity(
                    organizationId = organizationId,
                    projectId = projectId,
                    taskId = taskId,
                    idempotencyKey = CreativeTaskCheckpointEntity.FAILURE_KEY,
                    engineId = "provider-neutral",
                    status = CreativeTaskCheckpointEntity.STATUS_FAILED,
                    outputReference = null,
                    qualityScore = null,
                    metadataJson = "[]",
                    failureReason = reason.take(500),
                    retryable = retryable,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
    }

    private fun validateIdentity(projectId: String, taskId: String, idempotencyKey: String) {
        require(projectId.isNotBlank() && taskId.isNotBlank())
        require(idempotencyKey.matches(Regex("[A-Za-z0-9._:-]{16,128}")))
    }

    private fun requireBackgroundThread() {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "اجرای هماهنگ‌کننده و checkpoint پایدار باید خارج از نخ اصلی رابط کاربری انجام شود."
        }
    }
}

private fun encodeMetadata(metadata: Map<String, String>): String {
    val array = JSONArray()
    metadata.toSortedMap().forEach { (key, value) ->
        array.put(JSONArray().put(key).put(value))
    }
    return array.toString()
}

private fun decodeMetadata(json: String): Map<String, String> {
    val array = JSONArray(json)
    val result = linkedMapOf<String, String>()
    for (index in 0 until array.length()) {
        val pair = array.getJSONArray(index)
        require(pair.length() == 2) { "ساختار metadata checkpoint نامعتبر است." }
        result[pair.getString(0)] = pair.getString(1)
    }
    return result
}
