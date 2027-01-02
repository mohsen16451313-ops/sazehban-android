package ir.sazehban.app.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CreativeMediaExportHistoryTest {
    private val organizationId = "history-test-org"
    private val projectId = "history-test-project"
    private val requestId = "0123456789abcdef0123456789abcdef"
    private val checksum = "a".repeat(64)

    @Test
    fun retryAndCompletionAreIdempotentAndTerminalStatesAreProtected() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context, SazehbanDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repository = CreativeMediaExportHistoryRepository(database)
            repository.enqueue(requestId, organizationId, projectId, 100L)
            repository.enqueue(requestId, organizationId, projectId, 200L)
            assertEquals(1, repository.recent(organizationId, projectId).size)

            repository.markRunning(requestId, organizationId, projectId, 300L)
            repository.markFailed(requestId, organizationId, projectId, "temporary", 400L)
            repository.markRunning(requestId, organizationId, projectId, 500L)
            repository.markCompleted(
                requestId, organizationId, projectId,
                "file:///private/media_exports/result.mp4", "video/mp4",
                2_000L, 8_192L, checksum, 600L
            )
            // A WorkManager retry that replays the same completed result must be harmless.
            repository.markCompleted(
                requestId, organizationId, projectId,
                "file:///private/media_exports/result.mp4", "video/mp4",
                2_000L, 8_192L, checksum, 700L
            )
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.markCompleted(
                        requestId, organizationId, projectId,
                        "file:///private/media_exports/other.mp4", "video/mp4",
                        2_000L, 8_192L, "b".repeat(64), 800L
                    )
                }
            }

            val completed = repository.recent(organizationId, projectId).single()
            assertEquals(CreativeMediaExportEntity.COMPLETED, completed.status)
            assertEquals(checksum, completed.sha256)
            assertEquals(600L, completed.completedAt)
            assertTrue(repository.markAccessed(requestId, organizationId, projectId, 900L) == 1)
            assertEquals(900L, repository.recent(organizationId, projectId).single().lastAccessedAt)

            repository.enqueue("abcdef0123456789abcdef0123456789", organizationId, projectId, 1_000L)
            repository.markCancelled(
                "abcdef0123456789abcdef0123456789",
                organizationId, projectId, "cancelled", 1_100L
            )
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    repository.markRunning(
                        "abcdef0123456789abcdef0123456789",
                        organizationId, projectId, 1_200L
                    )
                }
            }
            assertEquals(
                CreativeMediaExportEntity.CANCELLED,
                repository.recent(organizationId, projectId).first { it.requestId.startsWith("abcdef") }.status
            )
            assertNull(repository.recent("another-org", projectId).firstOrNull())
        } finally {
            database.close()
        }
    }

    @Test
    fun correctionFeedbackQueryIsProjectScopedBeforeApplyingLimit() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context, SazehbanDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val dao = database.aiResponseFeedback()
            dao.insert(
                AiResponseFeedbackEntity(
                    id = "older-target-project",
                    projectId = "target-project",
                    requestText = "گزارش هزینه پروژه",
                    responseDigest = "a".repeat(64),
                    rating = "NEEDS_IMPROVEMENT",
                    correction = "اصلاح معتبر پروژه هدف",
                    createdAt = 1L
                )
            )
            repeat(120) { index ->
                dao.insert(
                    AiResponseFeedbackEntity(
                        id = "other-project-$index",
                        projectId = "other-project",
                        requestText = "گزارش هزینه پروژه",
                        responseDigest = "b".repeat(64),
                        rating = "NEEDS_IMPROVEMENT",
                        correction = "بازخورد پروژه دیگر",
                        createdAt = (index + 2).toLong()
                    )
                )
            }

            val scoped = dao.recentForProject("target-project", 500)
            assertEquals(1, scoped.size)
            assertEquals("older-target-project", scoped.single().id)
        } finally {
            database.close()
        }
    }

    @Test
    fun completedOutputCanBeDeletedOnlyWithinItsProjectScope() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(
            context, SazehbanDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repository = CreativeMediaExportHistoryRepository(database)
            repository.enqueue(requestId, organizationId, projectId, 100L)
            repository.markRunning(requestId, organizationId, projectId, 200L)
            repository.markCompleted(
                requestId, organizationId, projectId,
                "file:///private/media_exports/delete-test.mp4", "video/mp4",
                1_000L, 8_192L, checksum, 300L
            )

            assertEquals(false, repository.deleteCompleted(requestId, organizationId, "another-project"))
            assertEquals(1, repository.recent(organizationId, projectId).size)
            assertEquals(true, repository.deleteCompleted(requestId, organizationId, projectId))
            assertTrue(repository.recent(organizationId, projectId).isEmpty())
            assertEquals(false, repository.deleteCompleted(requestId, organizationId, projectId))
        } finally {
            database.close()
        }
    }

    @Test
    fun completedHistorySurvivesDatabaseCloseAndReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "creative-media-history-reopen-test.db"
        context.deleteDatabase(name)
        try {
            val first = Room.databaseBuilder(context, SazehbanDatabase::class.java, name)
                .allowMainThreadQueries().build()
            try {
                CreativeMediaExportHistoryRepository(first).apply {
                    enqueue(requestId, organizationId, projectId, 100L)
                    markRunning(requestId, organizationId, projectId, 200L)
                    markCompleted(
                        requestId, organizationId, projectId,
                        "file:///private/media_exports/durable.mp4", "video/mp4",
                        3_000L, 12_288L, checksum, 300L
                    )
                }
            } finally {
                first.close()
            }

            val reopened = Room.databaseBuilder(context, SazehbanDatabase::class.java, name)
                .allowMainThreadQueries().build()
            try {
                val restored = CreativeMediaExportHistoryRepository(reopened)
                    .recent(organizationId, projectId).single()
                assertEquals(requestId, restored.requestId)
                assertEquals(CreativeMediaExportEntity.COMPLETED, restored.status)
                assertEquals("file:///private/media_exports/durable.mp4", restored.outputReference)
                assertEquals(checksum, restored.sha256)
                assertEquals(12_288L, restored.byteCount)
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
