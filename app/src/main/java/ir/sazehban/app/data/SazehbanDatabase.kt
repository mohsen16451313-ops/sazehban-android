package ir.sazehban.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Durable local data foundation for the offline-first client.
 * Sensitive business operations must still be authorized and validated by the server.
 */
@Entity(tableName = "local_projects", indices = [Index(value = ["organizationId", "name"], unique = true)])
data class LocalProjectEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["state", "createdAt"]),
        Index(value = ["organizationId", "projectId"]),
        Index(value = ["idempotencyKey"], unique = true)
    ]
)
data class SyncOutboxEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String?,
    val entityType: String,
    val entityId: String,
    val operation: String,
    val payloadJson: String,
    val baseVersion: Long?,
    val idempotencyKey: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val state: String = STATE_PENDING,
    val lastError: String? = null
) {
    companion object {
        const val STATE_PENDING = "PENDING"
        const val STATE_SENDING = "SENDING"
        const val STATE_SYNCED = "SYNCED"
        const val STATE_CONFLICT = "CONFLICT"
        const val STATE_FAILED = "FAILED"
    }
}

@Dao
interface LocalProjectDao {
    @Query("SELECT * FROM local_projects WHERE organizationId = :organizationId AND archived = 0 ORDER BY updatedAt DESC")
    suspend fun activeProjects(organizationId: String): List<LocalProjectEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(project: LocalProjectEntity)

    @Query("SELECT * FROM local_projects WHERE id = :projectId AND organizationId = :organizationId LIMIT 1")
    suspend fun findByIdForOrganization(projectId: String, organizationId: String): LocalProjectEntity?

    @Query("UPDATE local_projects SET name = :name, updatedAt = :updatedAt WHERE id = :projectId AND organizationId = :organizationId AND archived = 0")
    suspend fun renameForOrganization(projectId: String, organizationId: String, name: String, updatedAt: Long): Int
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_outbox WHERE organizationId = :organizationId AND state = 'PENDING' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pendingForOrganization(organizationId: String, limit: Int = 100): List<SyncOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(item: SyncOutboxEntity): Long

    @Query("SELECT * FROM sync_outbox WHERE idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): SyncOutboxEntity?

    @Query("""
        UPDATE sync_outbox
        SET state = :state, attempts = attempts + :attemptDelta, lastError = :error
        WHERE id = :id AND organizationId = :organizationId AND (
            (state = 'PENDING' AND :state IN ('SENDING', 'FAILED', 'CONFLICT')) OR
            (state = 'SENDING' AND :state IN ('PENDING', 'SYNCED', 'FAILED', 'CONFLICT')) OR
            (state = 'FAILED' AND :state = 'PENDING') OR
            (state = 'CONFLICT' AND :state = 'PENDING')
        )
    """)
    suspend fun updateStateForOrganization(id: String, organizationId: String, state: String, attemptDelta: Int = 0, error: String? = null): Int

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE organizationId = :organizationId AND state IN ('PENDING', 'SENDING', 'FAILED', 'CONFLICT')")
    suspend fun outstandingCount(organizationId: String): Int
}

@Database(
    entities = [LocalProjectEntity::class, SyncOutboxEntity::class],
    version = 1,
    exportSchema = true
)
abstract class SazehbanDatabase : RoomDatabase() {
    abstract fun projects(): LocalProjectDao
    abstract fun outbox(): SyncOutboxDao

    companion object {
        @Volatile private var INSTANCE: SazehbanDatabase? = null

        fun get(context: Context): SazehbanDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SazehbanDatabase::class.java,
                    "sazehban-local.db"
                ).build().also { INSTANCE = it }
            }
    }
}


/** A retry is idempotent only when the key is bound to the exact same logical request. */
internal fun isSameIdempotentRequest(existing: SyncOutboxEntity, incoming: SyncOutboxEntity): Boolean =
    existing.organizationId == incoming.organizationId &&
        existing.projectId == incoming.projectId &&
        existing.entityType == incoming.entityType &&
        existing.entityId == incoming.entityId &&
        existing.operation == incoming.operation &&
        existing.payloadJson == incoming.payloadJson &&
        existing.baseVersion == incoming.baseVersion

/** Organization-scoped local persistence boundary; server authorization remains mandatory. */
class SazehbanLocalRepository(private val database: SazehbanDatabase) {
    suspend fun activeProjects(organizationId: String): List<LocalProjectEntity> {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        return database.projects().activeProjects(organizationId)
    }

    suspend fun createProject(organizationId: String, projectId: String, name: String) {
        require(organizationId.isNotBlank() && projectId.isNotBlank() && name.isNotBlank()) {
            "شناسه سازمان، شناسه پروژه و نام پروژه الزامی است."
        }
        val now = System.currentTimeMillis()
        database.projects().insert(LocalProjectEntity(projectId, organizationId, name.trim(), now, now))
    }

    suspend fun renameProject(organizationId: String, projectId: String, newName: String): Boolean {
        require(organizationId.isNotBlank() && projectId.isNotBlank() && newName.isNotBlank()) {
            "شناسه سازمان، پروژه و نام جدید الزامی است."
        }
        return database.projects().renameForOrganization(
            projectId, organizationId, newName.trim(), System.currentTimeMillis()
        ) == 1
    }

    suspend fun enqueueChange(
        organizationId: String,
        projectId: String?,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String,
        baseVersion: Long? = null,
        idempotencyKey: String = java.util.UUID.randomUUID().toString()
    ): Boolean {
        require(organizationId.isNotBlank() && (projectId == null || projectId.isNotBlank())) {
            "شناسه سازمان یا پروژه نامعتبر است."
        }
        if (projectId != null) {
            val ownedProject = database.projects().findByIdForOrganization(projectId, organizationId)
            require(ownedProject != null && !ownedProject.archived) {
                "پروژه وجود ندارد، بایگانی شده یا متعلق به این سازمان نیست."
            }
        }
        require(entityType.isNotBlank() && entityId.isNotBlank() && payloadJson.isNotBlank()) {
            "اطلاعات تغییر ناقص است."
        }
        require(operation in setOf("CREATE", "UPDATE", "DELETE")) { "عملیات نامعتبر است." }
        require(idempotencyKey.isNotBlank()) { "کلید جلوگیری از ثبت تکراری الزامی است." }
        val item = SyncOutboxEntity(
            id = java.util.UUID.randomUUID().toString(),
            organizationId = organizationId,
            projectId = projectId,
            entityType = entityType,
            entityId = entityId,
            operation = operation,
            payloadJson = payloadJson,
            baseVersion = baseVersion,
            idempotencyKey = idempotencyKey,
            createdAt = System.currentTimeMillis()
        )
        val insertedRowId = database.outbox().enqueue(item)
        if (insertedRowId != -1L) return true

        // IGNORE means the unique key already exists. Accept only an exact retry;
        // never silently treat a reused key with different data as successful.
        val existing = database.outbox().findByIdempotencyKey(idempotencyKey)
        return existing != null && isSameIdempotentRequest(existing, item)
    }

    suspend fun pendingChanges(organizationId: String, limit: Int = 100): List<SyncOutboxEntity> {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        require(limit in 1..500) { "محدوده تعداد نامعتبر است." }
        return database.outbox().pendingForOrganization(organizationId, limit)
    }

    suspend fun markChange(
        organizationId: String,
        changeId: String,
        state: String,
        attemptDelta: Int = 0,
        error: String? = null
    ): Boolean {
        require(organizationId.isNotBlank() && changeId.isNotBlank()) { "شناسه‌ها الزامی است." }
        require(state in setOf(
            SyncOutboxEntity.STATE_PENDING, SyncOutboxEntity.STATE_SENDING,
            SyncOutboxEntity.STATE_SYNCED, SyncOutboxEntity.STATE_CONFLICT,
            SyncOutboxEntity.STATE_FAILED
        )) { "وضعیت همگام‌سازی نامعتبر است." }
        require(attemptDelta >= 0) { "تعداد تلاش نامعتبر است." }
        return database.outbox().updateStateForOrganization(
            changeId, organizationId, state, attemptDelta, error
        ) == 1
    }

    suspend fun outstandingChanges(organizationId: String): Int {
        require(organizationId.isNotBlank()) { "شناسه سازمان الزامی است." }
        return database.outbox().outstandingCount(organizationId)
    }
}
