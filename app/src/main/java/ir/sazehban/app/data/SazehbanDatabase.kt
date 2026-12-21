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

    @Query("UPDATE local_projects SET name = :name, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun rename(projectId: String, name: String, updatedAt: Long): Int
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_outbox WHERE state = 'PENDING' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pending(limit: Int = 100): List<SyncOutboxEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun enqueue(item: SyncOutboxEntity)

    @Query("UPDATE sync_outbox SET state = :state, attempts = attempts + :attemptDelta, lastError = :error WHERE id = :id")
    suspend fun updateState(id: String, state: String, attemptDelta: Int = 0, error: String? = null): Int

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE state IN ('PENDING', 'SENDING', 'FAILED', 'CONFLICT')")
    suspend fun outstandingCount(): Int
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
