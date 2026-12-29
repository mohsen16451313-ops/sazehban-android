package ir.sazehban.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigration14To15Test {

    @Test
    fun migrationAddsFeedbackTableAndPreservesExistingProjectData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-14-15-test.db"
        context.deleteDatabase(databaseName)

        // Start from a Room-created database so every pre-existing table matches
        // the current schema, then rewind only the version and remove the new table.
        val currentDatabase = Room.databaseBuilder(
            context,
            SazehbanDatabase::class.java,
            databaseName
        ).build()

        try {
            currentDatabase.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO local_projects
                    (id, organizationId, name, createdAt, updatedAt, archived)
                VALUES
                    ('migration-project', 'migration-org', 'پروژه آزمایشی', 100, 200, 0)
                """.trimIndent()
            )
        } finally {
            currentDatabase.close()
        }

        val rawDatabase = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            rawDatabase.execSQL("DROP TABLE IF EXISTS ai_response_feedback")
            rawDatabase.execSQL("DROP TABLE IF EXISTS ai_chat_messages")
            rawDatabase.execSQL("DROP TABLE IF EXISTS ai_chat_sessions")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_task_checkpoints")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_engine_health")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_media_exports")
            rawDatabase.version = 14
        } finally {
            rawDatabase.close()
        }

        val migratedDatabase = Room.databaseBuilder(
            context,
            SazehbanDatabase::class.java,
            databaseName
        ).addMigrations(
                SazehbanDatabase.MIGRATION_14_15,
                SazehbanDatabase.MIGRATION_15_16,
                SazehbanDatabase.MIGRATION_16_17,
                SazehbanDatabase.MIGRATION_17_18,
                SazehbanDatabase.MIGRATION_18_19,
                SazehbanDatabase.MIGRATION_19_20
            ).build()

        try {
            val database = migratedDatabase.openHelper.writableDatabase
            val projectCursor = database.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'migration-project' AND organizationId = 'migration-org'"
            )
            projectCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val tableCursor = database.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'ai_response_feedback'"
            )
            tableCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val indexCursor = database.query("PRAGMA index_list('ai_response_feedback')")
            indexCursor.use {
                var indexCount = 0
                while (it.moveToNext()) {
                    val indexName = it.getString(it.getColumnIndexOrThrow("name"))
                    if (!indexName.startsWith("sqlite_autoindex_")) indexCount++
                }
                assertEquals(2, indexCount)
            }

            runBlocking {
                migratedDatabase.aiResponseFeedback().insert(
                    AiResponseFeedbackEntity(
                        id = "feedback-migration-test",
                        projectId = "migration-project",
                        requestText = "آزمون مهاجرت",
                        responseDigest = "test-digest",
                        rating = "HELPFUL",
                        correction = "",
                        createdAt = 300L
                    )
                )
                assertEquals(1, migratedDatabase.aiResponseFeedback().countAll())
            }
        } finally {
            migratedDatabase.close()
            context.deleteDatabase(databaseName)
        }
    }
}
