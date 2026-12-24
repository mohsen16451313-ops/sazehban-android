package ir.sazehban.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyProjectIndexMigrationInstrumentedTest {
    private lateinit var context: Context
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var database: SazehbanDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = context.getSharedPreferences("legacy_project_index_migration_test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, SazehbanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        preferences.edit().clear().commit()
    }

    @Test
    fun importsLegacyProjectsOnceAndRetainsOriginalPreferences() = runBlocking {
        val legacyJson = """["پروژه الف","پروژه ب"," پروژه الف "]"""
        preferences.edit()
            .putString("projects_list", legacyJson)
            .putString("project_name", "پروژه فعال")
            .commit()

        val inserted = LegacyProjectIndexMigration.migrateOnce(preferences, database, now = 1234L)
        val rows = database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID)

        assertEquals(3, inserted)
        assertEquals(setOf("پروژه الف", "پروژه ب", "پروژه فعال"), rows.map { it.name }.toSet())
        assertEquals(legacyJson, preferences.getString("projects_list", null))
        assertEquals("پروژه فعال", preferences.getString("project_name", null))
        assertTrue(preferences.getBoolean(LegacyProjectIndexMigration.COMPLETED_MARKER, false))

        assertEquals(0, LegacyProjectIndexMigration.migrateOnce(preferences, database, now = 5678L))
        assertEquals(3, database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID).size)
    }

    @Test
    fun malformedLegacyIndexDoesNotWriteCompletionMarkerOrPartialRows() = runBlocking {
        preferences.edit()
            .putString("projects_list", "[malformed")
            .putString("project_name", "پروژه سالم")
            .commit()

        val failure = runCatching {
            LegacyProjectIndexMigration.migrateOnce(preferences, database, now = 1234L)
        }.exceptionOrNull()

        assertTrue(failure is org.json.JSONException)
        assertFalse(preferences.getBoolean(LegacyProjectIndexMigration.COMPLETED_MARKER, false))
        assertTrue(database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID).isEmpty())
        assertEquals("[malformed", preferences.getString("projects_list", null))
    }

    @Test
    fun archivingProjectRemovesItFromActiveIndexButPreservesItsRecord() = runBlocking {
        val name = "پروژه بایگانی"
        val id = LegacyProjectIndexMigration.stableProjectId(name)
        database.projects().insert(
            LocalProjectEntity(
                id = id,
                organizationId = LegacyProjectIndexMigration.ORGANIZATION_ID,
                name = name,
                createdAt = 10L,
                updatedAt = 10L
            )
        )

        val changed = database.projects().archiveByNameForOrganization(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            name,
            99L
        )
        val active = database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID)
        val retained = database.projects().findByIdForOrganization(
            id,
            LegacyProjectIndexMigration.ORGANIZATION_ID
        )

        assertEquals(1, changed)
        assertTrue(active.none { it.id == id })
        assertEquals(name, retained?.name)
        assertTrue(retained?.archived == true)
        assertEquals(99L, retained?.updatedAt)
    }

    @Test
    fun existingArchivedProjectIsReactivatedWithoutDuplicate() = runBlocking {
        val name = "پروژه قدیمی"
        val id = LegacyProjectIndexMigration.stableProjectId(name)
        database.projects().insert(
            LocalProjectEntity(
                id = id,
                organizationId = LegacyProjectIndexMigration.ORGANIZATION_ID,
                name = name,
                createdAt = 10L,
                updatedAt = 10L,
                archived = true
            )
        )
        preferences.edit().putString("projects_list", """["$name"]""").commit()

        val inserted = LegacyProjectIndexMigration.migrateOnce(preferences, database, now = 99L)
        val rows = database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID)

        assertEquals(0, inserted)
        assertEquals(1, rows.size)
        assertEquals(name, rows.single().name)
        assertEquals(99L, rows.single().updatedAt)
    }
}
