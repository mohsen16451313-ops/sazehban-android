package ir.sazehban.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigration19To20Test {
    @Test
    fun migrationCreatesMediaHistoryWithoutDroppingExistingProjectData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "migration-19-20-media-history-test.db"
        context.deleteDatabase(databaseName)

        val current = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName).build()
        try {
            current.openHelper.writableDatabase.execSQL(
                """
                INSERT INTO local_projects
                    (id, organizationId, name, createdAt, updatedAt, archived)
                VALUES
                    ('history-migration-project', 'history-org', 'پروژه حفظ داده', 100, 200, 0)
                """.trimIndent()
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
            raw.execSQL("DROP TABLE IF EXISTS creative_media_exports")
            raw.version = 19
        } finally {
            raw.close()
        }

        val migrated = Room.databaseBuilder(context, SazehbanDatabase::class.java, databaseName)
            .addMigrations(SazehbanDatabase.MIGRATION_19_20)
            .build()
        try {
            val sql = migrated.openHelper.writableDatabase
            val projectCursor = sql.query(
                "SELECT COUNT(*) FROM local_projects WHERE id = 'history-migration-project'"
            )
            projectCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val tableCursor = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'creative_media_exports'"
            )
            tableCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }

            val indexCursor = sql.query(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = 'index_creative_media_exports_organizationId_projectId_createdAt'"
            )
            indexCursor.use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        } finally {
            migrated.close()
            context.deleteDatabase(databaseName)
        }
    }
}
