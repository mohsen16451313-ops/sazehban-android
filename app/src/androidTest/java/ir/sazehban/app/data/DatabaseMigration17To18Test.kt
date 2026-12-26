package ir.sazehban.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigration17To19Test {

    @Test
    fun migrationPreservesExistingDataAndCreativeStateAcrossDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-17-19-creative-test.db"
        context.deleteDatabase(databaseName)

        val current = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            current.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO local_projects
                    (id, organizationId, name, createdAt, updatedAt, archived)
                VALUES
                    ('creative-checkpoint-project', 'creative-org', 'پروژه رسانه', 100, 200, 0)
                """.trimIndent()
            )
        } finally {
            current.close()
        }

        // Recreate a genuine version-17 state while preserving all pre-existing tables/data.
        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            raw.execSQL("DROP TABLE IF EXISTS creative_task_checkpoints")
            raw.execSQL("DROP TABLE IF EXISTS creative_engine_health")
            raw.execSQL("DROP TABLE IF EXISTS creative_media_exports")
            raw.version = 17
        } finally {
            raw.close()
        }

        val migrated = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(SazehbanDatabase.MIGRATION_17_18, SazehbanDatabase.MIGRATION_18_19, SazehbanDatabase.MIGRATION_19_20)
            .build()
        try {
            val sql = migrated.openHelper.writableDatabase
            val projectCursor = sql.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'creative-checkpoint-project'"
            )
            projectCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val tableCursor = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'creative_task_checkpoints'"
            )
            tableCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val healthTableCursor = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'creative_engine_health'"
            )
            healthTableCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            // Persist aggregate-only engine observations from a worker thread.
            withContext(Dispatchers.IO) {
                val health = ir.sazehban.app.creative.CreativeEngineHealthMonitor(
                    RoomCreativeEngineHealthStore(migrated)
                )
                health.recordFailure("provider-image", 500L)
                health.recordSuccess("provider-image", 100L, 91)
                assertEquals(2L, health.snapshot().single().attempts)
            }

            val dao = migrated.creativeTaskCheckpoints()
            val checkpoint = CreativeTaskCheckpointEntity(
                organizationId = "creative-org",
                projectId = "creative-checkpoint-project",
                taskId = "render-scene-01",
                idempotencyKey = "creative-render-key-0001",
                status = CreativeTaskCheckpointEntity.STATUS_COMPLETED,
                outputReference = "media://assets/scene-01.mp4",
                qualityScore = 92,
                metadataJson = "[[\"format\",\"mp4\"],[\"fps\",\"24\"]]",
                failureReason = null,
                retryable = false,
                createdAt = 300L,
                updatedAt = 300L
            )

            dao.saveCompleted(checkpoint)
            dao.saveCompleted(checkpoint) // Same key + same result is a safe replay.
            val stored = dao.findCompleted(
                "creative-org",
                "creative-checkpoint-project",
                "render-scene-01",
                "creative-render-key-0001"
            )
            assertNotNull(stored)
            assertEquals(checkpoint.outputReference, stored!!.outputReference)
            assertEquals(checkpoint.qualityScore, stored.qualityScore)

            var conflictingReplayRejected = false
            try {
                dao.saveCompleted(checkpoint.copy(outputReference = "media://assets/other.mp4"))
            } catch (_: IllegalArgumentException) {
                conflictingReplayRejected = true
            }
            assertTrue("یک کلید idempotency نباید به دو خروجی متفاوت متصل شود.", conflictingReplayRejected)

            // Exercise the production synchronous bridge only from a worker thread.
            val bridge = RoomCreativeOrchestrationCheckpoint(migrated, "creative-org")
            val bridgeOutput = ir.sazehban.app.creative.CreativeTaskOutput(
                outputReference = "media://assets/bridge-scene.mp4",
                qualityScore = 87,
                metadata = mapOf("language" to "fa", "format" to "mp4")
            )
            withContext(Dispatchers.IO) {
                bridge.markCompleted(
                    "creative-checkpoint-project",
                    "bridge-scene",
                    "creative-bridge-key-0002",
                    bridgeOutput
                )
                assertEquals(
                    bridgeOutput,
                    bridge.completed(
                        "creative-checkpoint-project",
                        "bridge-scene",
                        "creative-bridge-key-0002"
                    )
                )
            }
        } finally {
            migrated.close()
        }

        // Reopen the same on-disk database with a fresh Room instance. This verifies
        // checkpoint durability across database close/reopen, not merely in-memory replay.
        val reopened = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(
                SazehbanDatabase.MIGRATION_17_18,
                SazehbanDatabase.MIGRATION_18_19,
                SazehbanDatabase.MIGRATION_19_20
            ).build()
        try {
            val restoredHealth = withContext(Dispatchers.IO) {
                ir.sazehban.app.creative.CreativeEngineHealthMonitor(
                    RoomCreativeEngineHealthStore(reopened)
                ).snapshot().single()
            }
            assertEquals("provider-image", restoredHealth.engineId)
            assertEquals(2L, restoredHealth.attempts)
            assertEquals(1L, restoredHealth.successes)
            assertEquals(1L, restoredHealth.failures)
            assertEquals(420.0, restoredHealth.averageLatencyMs, 0.001)
            assertEquals(91.0, restoredHealth.averageQuality, 0.001)

            val restored = withContext(Dispatchers.IO) {
                RoomCreativeOrchestrationCheckpoint(reopened, "creative-org").completed(
                    "creative-checkpoint-project",
                    "bridge-scene",
                    "creative-bridge-key-0002"
                )
            }
            assertNotNull("checkpoint must survive database close/reopen", restored)
            assertEquals("media://assets/bridge-scene.mp4", restored!!.outputReference)
            assertEquals(87, restored.qualityScore)
            assertEquals(mapOf("format" to "mp4", "language" to "fa"), restored.metadata)
        } finally {
            reopened.close()
            context.deleteDatabase(databaseName)
        }
    }
}
