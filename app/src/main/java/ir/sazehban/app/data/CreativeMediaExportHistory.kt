package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Durable, UI-queryable lifecycle for generated media files.
 *
 * Binary media remains in app-private file storage. This table stores only
 * ownership scope, state, a managed file reference and verified metadata.
 */
@Entity(
    tableName = "creative_media_exports",
    indices = [
        Index(value = ["organizationId", "projectId", "createdAt"]),
        Index(value = ["status", "updatedAt"])
    ]
)
data class CreativeMediaExportEntity(
    @PrimaryKey val requestId: String,
    val organizationId: String,
    val projectId: String,
    val status: String,
    val outputReference: String?,
    val mimeType: String?,
    val durationMs: Long?,
    val byteCount: Long?,
    val sha256: String?,
    val failureReason: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
    val lastAccessedAt: Long?
) {
    companion object {
        const val ENQUEUED = "ENQUEUED"
        const val RUNNING = "RUNNING"
        const val COMPLETED = "COMPLETED"
        const val FAILED = "FAILED"
        const val CANCELLED = "CANCELLED"
    }
}

@Dao
interface CreativeMediaExportDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(item: CreativeMediaExportEntity): Long

    @Query("SELECT * FROM creative_media_exports WHERE requestId = :requestId AND organizationId = :organizationId AND projectId = :projectId LIMIT 1")
    suspend fun find(requestId: String, organizationId: String, projectId: String): CreativeMediaExportEntity?

    @Query("SELECT * FROM creative_media_exports WHERE organizationId = :organizationId AND projectId = :projectId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(organizationId: String, projectId: String, limit: Int = 100): List<CreativeMediaExportEntity>

    @Query("SELECT * FROM creative_media_exports WHERE organizationId = :organizationId AND projectId = :projectId ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(organizationId: String, projectId: String, limit: Int = 100): Flow<List<CreativeMediaExportEntity>>

    @Query("""
        UPDATE creative_media_exports
        SET status = 'RUNNING', updatedAt = :now, failureReason = NULL
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status IN ('ENQUEUED', 'RUNNING', 'FAILED')
    """)
    suspend fun markRunning(requestId: String, organizationId: String, projectId: String, now: Long): Int

    @Query("""
        UPDATE creative_media_exports
        SET status = 'COMPLETED', outputReference = :outputReference,
            mimeType = :mimeType, durationMs = :durationMs, byteCount = :byteCount,
            sha256 = :sha256, failureReason = NULL, updatedAt = :now,
            completedAt = :now
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status IN ('ENQUEUED', 'RUNNING', 'FAILED')
    """)
    suspend fun markCompleted(
        requestId: String, organizationId: String, projectId: String,
        outputReference: String, mimeType: String, durationMs: Long,
        byteCount: Long, sha256: String, now: Long
    ): Int

    @Query("""
        UPDATE creative_media_exports
        SET status = 'FAILED', failureReason = :reason, updatedAt = :now
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status IN ('ENQUEUED', 'RUNNING', 'FAILED')
    """)
    suspend fun markFailed(requestId: String, organizationId: String, projectId: String, reason: String, now: Long): Int

    @Query("""
        UPDATE creative_media_exports
        SET status = 'CANCELLED', failureReason = :reason, updatedAt = :now
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status IN ('ENQUEUED', 'RUNNING')
    """)
    suspend fun markCancelled(requestId: String, organizationId: String, projectId: String, reason: String, now: Long): Int

    @Query("""
        UPDATE creative_media_exports SET lastAccessedAt = :now
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status = 'COMPLETED'
    """)
    suspend fun markAccessed(requestId: String, organizationId: String, projectId: String, now: Long): Int

    @Query("""
        DELETE FROM creative_media_exports
        WHERE requestId = :requestId AND organizationId = :organizationId
          AND projectId = :projectId AND status = 'COMPLETED'
    """)
    suspend fun deleteCompleted(requestId: String, organizationId: String, projectId: String): Int

    // Prune metadata only for old terminal rows that never published an output.
    // This operation never deletes a media file or a recoverable output reference.
    @Query("""
        DELETE FROM creative_media_exports
        WHERE status IN ('FAILED', 'CANCELLED')
          AND outputReference IS NULL AND updatedAt < :olderThan
    """)
    suspend fun pruneUnrecoverable(olderThan: Long): Int
}

/** Domain boundary for idempotent, organization/project-scoped export history. */
class CreativeMediaExportHistoryRepository(database: SazehbanDatabase) {
    private val dao = database.creativeMediaExports()

    suspend fun enqueue(requestId: String, organizationId: String, projectId: String, now: Long) {
        require(requestId.matches(Regex("[a-f0-9]{32}")))
        require(organizationId.isNotBlank() && organizationId.length <= 256)
        require(projectId.isNotBlank() && projectId.length <= 256)
        dao.insertIfAbsent(
            CreativeMediaExportEntity(
                requestId = requestId,
                organizationId = organizationId,
                projectId = projectId,
                status = CreativeMediaExportEntity.ENQUEUED,
                outputReference = null,
                mimeType = null,
                durationMs = null,
                byteCount = null,
                sha256 = null,
                failureReason = null,
                createdAt = now,
                updatedAt = now,
                completedAt = null,
                lastAccessedAt = null
            )
        )
        val stored = requireNotNull(dao.find(requestId, organizationId, projectId)) {
            "شناسه درخواست رسانه قبلاً به سازمان یا پروژه دیگری تعلق گرفته است."
        }
        require(stored.organizationId == organizationId && stored.projectId == projectId) {
            "شناسه درخواست رسانه با محدوده سازمان/پروژه سازگار نیست."
        }
    }

    suspend fun markRunning(requestId: String, organizationId: String, projectId: String, now: Long) {
        val changed = dao.markRunning(requestId, organizationId, projectId, now)
        val current = dao.find(requestId, organizationId, projectId)
        check(changed == 1 || current?.status == CreativeMediaExportEntity.COMPLETED) {
            "وضعیت درخواست رسانه برای شروع اجرا معتبر نیست."
        }
    }

    suspend fun markCompleted(
        requestId: String, organizationId: String, projectId: String,
        outputReference: String, mimeType: String, durationMs: Long,
        byteCount: Long, sha256: String, now: Long
    ) {
        require(outputReference.isNotBlank() && outputReference.length <= 2048)
        require(mimeType == "video/mp4")
        require(durationMs > 0L && byteCount > 0L)
        require(sha256.matches(Regex("[a-f0-9]{64}")))
        val existing = dao.find(requestId, organizationId, projectId)
        if (existing?.status == CreativeMediaExportEntity.COMPLETED) {
            require(
                existing.outputReference == outputReference &&
                    existing.byteCount == byteCount &&
                    existing.sha256 == sha256
            ) { "درخواست تکمیل‌شده نمی‌تواند به خروجی متفاوتی متصل شود." }
            return
        }
        check(dao.markCompleted(
            requestId, organizationId, projectId, outputReference, mimeType,
            durationMs, byteCount, sha256, now
        ) == 1) { "ثبت خروجی نهایی رسانه انجام نشد." }
    }

    suspend fun markFailed(requestId: String, organizationId: String, projectId: String, reason: String, now: Long) {
        dao.markFailed(requestId, organizationId, projectId, reason.take(1_000), now)
    }

    suspend fun markCancelled(requestId: String, organizationId: String, projectId: String, reason: String, now: Long) {
        dao.markCancelled(requestId, organizationId, projectId, reason.take(1_000), now)
    }

    suspend fun recent(organizationId: String, projectId: String, limit: Int = 100) =
        dao.recent(organizationId, projectId, limit.coerceIn(1, 500))

    fun observeRecent(organizationId: String, projectId: String, limit: Int = 100): Flow<List<CreativeMediaExportEntity>> =
        dao.observeRecent(organizationId, projectId, limit.coerceIn(1, 500))

    suspend fun markAccessed(requestId: String, organizationId: String, projectId: String, now: Long) =
        dao.markAccessed(requestId, organizationId, projectId, now)

    suspend fun deleteCompleted(requestId: String, organizationId: String, projectId: String): Boolean =
        dao.deleteCompleted(requestId, organizationId, projectId) == 1

    suspend fun pruneUnrecoverable(olderThan: Long) = dao.pruneUnrecoverable(olderThan)
}
