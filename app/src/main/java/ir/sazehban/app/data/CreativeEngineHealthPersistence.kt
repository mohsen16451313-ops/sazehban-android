package ir.sazehban.app.data

import android.os.Looper
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ir.sazehban.app.creative.CreativeEngineHealthSnapshot
import ir.sazehban.app.creative.CreativeEngineHealthStore

/**
 * Privacy-minimal aggregate telemetry. No prompts, payloads, user identifiers,
 * project identifiers, output references or media bytes are stored.
 */
@Entity(
    tableName = "creative_engine_health",
    indices = [Index(value = ["updatedAt"])]
)
data class CreativeEngineHealthEntity(
    @androidx.room.PrimaryKey val engineId: String,
    val attempts: Long,
    val successes: Long,
    val failures: Long,
    val averageLatencyMs: Double,
    val averageQuality: Double,
    val successRate: Double,
    val recommendationScore: Double,
    val updatedAt: Long
)

@Dao
interface CreativeEngineHealthDao {
    @Query("SELECT * FROM creative_engine_health ORDER BY engineId ASC")
    fun loadAll(): List<CreativeEngineHealthEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun save(entity: CreativeEngineHealthEntity)

    @Query("DELETE FROM creative_engine_health WHERE engineId = :engineId")
    fun delete(engineId: String)

    @Query("DELETE FROM creative_engine_health WHERE updatedAt < :cutoff")
    fun deleteOlderThan(cutoff: Long)
}

/**
 * Blocking Room adapter for the blocking orchestrator. Must only be used from
 * worker threads. Telemetry writes are synchronous to survive process death.
 */
class RoomCreativeEngineHealthStore(
    private val database: SazehbanDatabase
) : CreativeEngineHealthStore {
    private val dao = database.creativeEngineHealth()

    override fun load(): List<CreativeEngineHealthSnapshot> {
        requireBackgroundThread()
        // Retain aggregate health observations for at most 180 days.
        dao.deleteOlderThan(System.currentTimeMillis() - 180L * 24L * 60L * 60L * 1_000L)
        return dao.loadAll().map {
            CreativeEngineHealthSnapshot(
                engineId = it.engineId,
                attempts = it.attempts,
                successes = it.successes,
                failures = it.failures,
                averageLatencyMs = it.averageLatencyMs,
                averageQuality = it.averageQuality,
                successRate = it.successRate,
                recommendationScore = it.recommendationScore
            )
        }
    }

    override fun save(snapshot: CreativeEngineHealthSnapshot) {
        requireBackgroundThread()
        require(snapshot.engineId.isNotBlank())
        require(snapshot.attempts >= 0L && snapshot.successes >= 0L && snapshot.failures >= 0L)
        require(snapshot.successes + snapshot.failures == snapshot.attempts)
        require(snapshot.averageLatencyMs.isFinite() && snapshot.averageLatencyMs >= 0.0)
        require(snapshot.averageQuality.isFinite() && snapshot.averageQuality in 0.0..100.0)
        require(snapshot.successRate.isFinite() && snapshot.successRate in 0.0..1.0)
        require(snapshot.recommendationScore.isFinite() && snapshot.recommendationScore in 0.0..100.0)
        dao.save(
            CreativeEngineHealthEntity(
                engineId = snapshot.engineId,
                attempts = snapshot.attempts,
                successes = snapshot.successes,
                failures = snapshot.failures,
                averageLatencyMs = snapshot.averageLatencyMs,
                averageQuality = snapshot.averageQuality,
                successRate = snapshot.successRate,
                recommendationScore = snapshot.recommendationScore,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    override fun delete(engineId: String) {
        requireBackgroundThread()
        dao.delete(engineId)
    }

    private fun requireBackgroundThread() {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "خواندن و نوشتن آمار موتور باید خارج از نخ اصلی رابط کاربری انجام شود."
        }
    }
}
