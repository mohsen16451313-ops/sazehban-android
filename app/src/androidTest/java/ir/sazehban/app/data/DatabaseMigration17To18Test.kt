package ir.sazehban.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigration17To18Test {

    @Test
    fun migrationAddsOrganizationScopedCreativeDraftStorageAndPreservesProjects() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-17-18-creative-drafts.db"
        context.deleteDatabase(databaseName)

        val current = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            current.projects().insert(
                LocalProjectEntity(
                    id = "creative-project-a",
                    organizationId = "organization-a",
                    name = "پروژه رسانه‌ای الف",
                    createdAt = 10L,
                    updatedAt = 20L
                )
            )
            current.projects().insert(
                LocalProjectEntity(
                    id = "creative-project-b",
                    organizationId = "organization-b",
                    name = "پروژه رسانه‌ای ب",
                    createdAt = 11L,
                    updatedAt = 21L
                )
            )
        } finally {
            current.close()
        }

        val raw = SQLiteDatabase.openDatabase(
            context.getDatabasePath(databaseName).absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        try {
            raw.execSQL("DROP TABLE IF EXISTS creative_project_drafts")
            raw.version = 17
        } finally {
            raw.close()
        }

        val migrated = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(SazehbanDatabase.MIGRATION_17_18)
            .build()
        try {
            val sql = migrated.openHelper.writableDatabase
            val table = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'creative_project_drafts'"
            )
            table.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }

            val dao = migrated.creativeProjectDrafts()
            val draft = CreativeProjectDraftEntity(
                id = "draft-a",
                organizationId = "organization-a",
                projectId = "creative-project-a",
                projectName = "پروژه رسانه‌ای الف",
                payloadJson = """{"schemaVersion":3,"projectId":"creative-project-a","scenario":"سناریوی آزمایشی"}""",
                schemaVersion = 3,
                updatedAt = 30L
            )
            dao.saveForProject(draft)

            assertEquals(draft, dao.findForProject("organization-a", "creative-project-a"))
            assertNull(dao.findForProject("organization-b", "creative-project-a"))

            var crossOrganizationWriteRejected = false
            try {
                dao.saveForProject(draft.copy(id = "draft-cross-org", organizationId = "organization-b"))
            } catch (_: IllegalArgumentException) {
                crossOrganizationWriteRejected = true
            }
            assertTrue("ذخیره پیش‌نویس برای پروژه سازمان دیگر باید رد شود.", crossOrganizationWriteRejected)

            val preserved = sql.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'creative-project-a' AND organizationId = 'organization-a'"
            )
            preserved.use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
        } finally {
            migrated.close()
        }

        val reopened = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            assertEquals(
                "سناریوی آزمایشی",
                reopened.creativeProjectDrafts()
                    .findForProject("organization-a", "creative-project-a")
                    ?.payloadJson?.let { org.json.JSONObject(it).optString("scenario") }
            )
        } finally {
            reopened.close()
            context.deleteDatabase(databaseName)
        }
    }
}
