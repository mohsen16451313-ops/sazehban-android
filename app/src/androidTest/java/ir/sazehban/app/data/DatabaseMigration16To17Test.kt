package ir.sazehban.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.sazehban.app.ai.core.AiWorkflowDefinition
import ir.sazehban.app.ai.core.AiWorkflowEngine
import ir.sazehban.app.ai.core.AiWorkflowTaskDefinition
import ir.sazehban.app.ai.core.AiWorkflowTaskStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigration16To17Test {

    @Test
    fun migrationPreservesExistingRecordsAndWorkflowSurvivesProcessRestart() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-16-17-test.db"
        context.deleteDatabase(databaseName)

        val current = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            current.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO local_projects
                    (id, organizationId, name, createdAt, updatedAt, archived)
                VALUES
                    ('workflow-migration-project', 'workflow-org', 'پروژه پایدار', 10, 20, 0)
                """.trimIndent()
            )
            current.aiResponseFeedback().insert(
                AiResponseFeedbackEntity(
                    id = "workflow-migration-feedback",
                    projectId = "workflow-migration-project",
                    requestText = "بازخورد قبلی",
                    responseDigest = "digest-before-17",
                    rating = "USEFUL",
                    correction = "",
                    createdAt = 30L
                )
            )
        } finally {
            current.close()
        }

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath, null, SQLiteDatabase.OPEN_READWRITE
        )
        try {
            raw.execSQL("DROP TABLE IF EXISTS ai_workflow_tasks")
            raw.execSQL("DROP TABLE IF EXISTS ai_workflow_runs")
            raw.execSQL("DROP TABLE IF EXISTS creative_task_checkpoints")
            raw.execSQL("DROP TABLE IF EXISTS creative_engine_health")
            raw.execSQL("DROP TABLE IF EXISTS creative_media_exports")
            raw.version = 16
        } finally {
            raw.close()
        }

        val migrated = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(SazehbanDatabase.MIGRATION_16_17, SazehbanDatabase.MIGRATION_17_18, SazehbanDatabase.MIGRATION_18_19, SazehbanDatabase.MIGRATION_19_20)
            .build()
        try {
            val sql = migrated.openHelper.writableDatabase
            val projectCursor = sql.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'workflow-migration-project'"
            )
            projectCursor.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }

            val feedbackCursor = sql.query(
                "SELECT COUNT(*) FROM ai_response_feedback WHERE id = 'workflow-migration-feedback'"
            )
            feedbackCursor.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }

            val tableCursor = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('ai_workflow_runs', 'ai_workflow_tasks')"
            )
            tableCursor.use { assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0)) }

            val definition = AiWorkflowDefinition(
                id = "restart-workflow",
                maxParallelism = 2,
                tasks = listOf(
                    AiWorkflowTaskDefinition(
                        id = "read-documents",
                        agentId = "document-analyst",
                        objective = "بررسی اسناد پروژه",
                        attemptLimit = 2
                    ),
                    AiWorkflowTaskDefinition(
                        id = "summarize",
                        agentId = "report-analyst",
                        objective = "تهیه جمع‌بندی مستند",
                        dependencies = setOf("read-documents"),
                        attemptLimit = 2
                    )
                )
            )
            val started = AiWorkflowEngine.start(
                AiWorkflowEngine.create(definition),
                "read-documents"
            )
            val repository = AiWorkflowRepository(migrated)
            repository.save("workflow-org", "workflow-migration-project", started)
            var staleSnapshotRejected = false
            try {
                repository.save("workflow-org", "workflow-migration-project", started)
            } catch (_: IllegalArgumentException) {
                staleSnapshotRejected = true
            }
            assertTrue("ذخیره نسخه تکراری/قدیمی باید رد شود.", staleSnapshotRejected)

            val loaded = repository.load("workflow-org", "workflow-migration-project", "restart-workflow")
            assertNotNull(loaded)
            assertEquals(AiWorkflowTaskStatus.RUNNING, loaded!!.tasks.first().status)
            assertEquals(1, loaded.tasks.first().attempts)
        } finally {
            migrated.close()
        }

        val reopened = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            val repository = AiWorkflowRepository(reopened)
            val recovered = repository.recoverInterrupted(
                "workflow-org", "workflow-migration-project", "restart-workflow"
            )
            assertNotNull(recovered)
            assertEquals(AiWorkflowTaskStatus.PENDING, recovered!!.tasks.first().status)
            assertEquals(1, recovered.tasks.first().attempts)
            assertTrue(recovered.revision > 0L)
            assertEquals("summarize", recovered.tasks.last().definition.id)
        } finally {
            reopened.close()
            context.deleteDatabase(databaseName)
        }
    }
}
