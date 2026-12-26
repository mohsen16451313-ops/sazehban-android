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
class DatabaseMigration15To16Test {

    @Test
    fun migrationAddsEncryptedChatTablesAndPreservesExistingData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-15-16-test.db"
        context.deleteDatabase(databaseName)

        val currentDatabase = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            currentDatabase.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO local_projects
                    (id, organizationId, name, createdAt, updatedAt, archived)
                VALUES
                    ('chat-migration-project', 'migration-org', 'پروژه حفظ‌شده', 100, 200, 0)
                """.trimIndent()
            )
            currentDatabase.aiResponseFeedback().insert(
                AiResponseFeedbackEntity(
                    id = "feedback-before-chat-migration",
                    projectId = "chat-migration-project",
                    requestText = "بازخورد قبلی",
                    responseDigest = "digest",
                    rating = "USEFUL",
                    correction = "",
                    createdAt = 250L
                )
            )
        } finally {
            currentDatabase.close()
        }

        val rawDatabase = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath, null, SQLiteDatabase.OPEN_READWRITE
        )
        try {
            rawDatabase.execSQL("DROP TABLE IF EXISTS ai_chat_messages")
            rawDatabase.execSQL("DROP TABLE IF EXISTS ai_chat_sessions")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_task_checkpoints")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_engine_health")
            rawDatabase.execSQL("DROP TABLE IF EXISTS creative_media_exports")
            rawDatabase.version = 15
        } finally {
            rawDatabase.close()
        }

        val migratedDatabase = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(
                SazehbanDatabase.MIGRATION_15_16,
                SazehbanDatabase.MIGRATION_16_17,
                SazehbanDatabase.MIGRATION_17_18,
                SazehbanDatabase.MIGRATION_18_19,
                SazehbanDatabase.MIGRATION_19_20
            )
            .build()

        try {
            val database = migratedDatabase.openHelper.writableDatabase
            val projectCursor = database.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'chat-migration-project' AND organizationId = 'migration-org'"
            )
            projectCursor.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }

            val feedbackCursor = database.query("SELECT COUNT(*) FROM ai_response_feedback")
            feedbackCursor.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }

            val tableCursor = database.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name IN ('ai_chat_sessions', 'ai_chat_messages')"
            )
            tableCursor.use { assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0)) }

            val sessionIndexes = database.query("PRAGMA index_list('ai_chat_sessions')")
            sessionIndexes.use {
                var count = 0
                while (it.moveToNext()) {
                    val indexName = it.getString(it.getColumnIndexOrThrow("name"))
                    if (!indexName.startsWith("sqlite_autoindex_")) count++
                }
                assertEquals(1, count)
            }

            val messageIndexes = database.query("PRAGMA index_list('ai_chat_messages')")
            messageIndexes.use {
                var count = 0
                while (it.moveToNext()) {
                    val indexName = it.getString(it.getColumnIndexOrThrow("name"))
                    if (!indexName.startsWith("sqlite_autoindex_")) count++
                }
                assertEquals(2, count)
            }

            val repository = AiChatHistoryRepository(migratedDatabase)
            val organizationId = AiChatHistoryScope.LOCAL_ORGANIZATION_ID
            val projectKey = AiChatHistoryScope.projectKey("پروژه حفظ‌شده")
            val sessionId = repository.createSession(organizationId, projectKey, "تحلیل هزینه‌های پروژه")
            repository.appendMessage(sessionId, organizationId, projectKey, "USER", "هزینه‌های پروژه را بررسی کن")
            repository.appendMessage(sessionId, organizationId, projectKey, "ASSISTANT", "گزارش بر اساس سوابق ثبت‌شده آماده شد.")

            val messages = repository.loadMessages(sessionId, organizationId, projectKey)
            assertEquals(2, messages.size)
            assertEquals(listOf("USER", "ASSISTANT"), messages.map { it.role })
            assertEquals("هزینه‌های پروژه را بررسی کن", messages[0].content)
            assertEquals("گزارش بر اساس سوابق ثبت‌شده آماده شد.", messages[1].content)
            assertTrue(messages.all { it.readable })

            val storedCursor = database.query("SELECT contentCiphertext, contentIv FROM ai_chat_messages LIMIT 1")
            storedCursor.use {
                assertTrue(it.moveToFirst())
                assertTrue(it.getString(0).isNotBlank())
                assertTrue(it.getString(1).isNotBlank())
                assertTrue(it.getString(0) != "هزینه‌های پروژه را بررسی کن")
            }
        } finally {
            migratedDatabase.close()
            context.deleteDatabase(databaseName)
        }
    }
}
