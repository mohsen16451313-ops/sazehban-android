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
    fun importsLegacyExpensesIntoRoomIdempotentlyAndPreservesUnknownStatuses() = runBlocking {
        val projectName = "پروژه هزینه"
        val encoded = android.util.Base64.encodeToString(
            projectName.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val legacyJson = """[
            {"title":"خرید سیمان","amount":1250000,"project":"پروژه هزینه","recordedBy":"علی"},
            {"title":"خرید سیمان","amount":1250000,"project":"پروژه هزینه","recordedBy":"علی"}
        ]"""
        preferences.edit().putString("expenses_project_$encoded", legacyJson).commit()

        val inserted = LegacyExpenseMigration.migrateProjectOnce(
            preferences, database, LegacyProjectIndexMigration.ORGANIZATION_ID, projectName
        )
        val rows = database.finance().expenses(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            LegacyExpenseMigration.projectId(projectName)
        )

        assertEquals(2, inserted)
        assertEquals(2, rows.size)
        assertEquals(setOf("LEGACY_IMPORTED"), rows.map { it.approvalState }.toSet())
        assertEquals(setOf("UNVERIFIED"), rows.map { it.paymentStatus }.toSet())
        assertTrue(rows.all { it.createdAt == 0L && it.paidAmount == 0L })
        assertEquals(0, LegacyExpenseMigration.migrateProjectOnce(
            preferences, database, LegacyProjectIndexMigration.ORGANIZATION_ID, projectName
        ))
        assertEquals(2, database.finance().expenses(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            LegacyExpenseMigration.projectId(projectName)
        ).size)
        assertEquals(legacyJson, preferences.getString("expenses_project_$encoded", null))
    }

    @Test
    fun restoringBackupExpensesCreatesProjectAndNeverOverwritesExistingRows() = runBlocking {
        val projectName = "پروژه بازیابی"
        val existing = LegacyExpenseMigration.saveNewExpense(
            database,
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            projectName,
            "هزینه موجود",
            1000L,
            "ثبت‌کننده"
        )
        val records = listOf(
            LegacyExpenseRecord("هزینه پشتیبان", 2000L, projectName, "کاربر پشتیبان")
        )

        val first = LegacyExpenseMigration.importRestoredExpenses(
            database,
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            projectName,
            records,
            backupFingerprint = "backup-fingerprint-1"
        )
        val second = LegacyExpenseMigration.importRestoredExpenses(
            database,
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            projectName,
            records,
            backupFingerprint = "backup-fingerprint-1"
        )
        val rows = database.finance().expenses(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            LegacyExpenseMigration.projectId(projectName)
        )
        val project = database.projects().findByNameForOrganization(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            projectName
        )

        assertEquals(1, first)
        assertEquals(0, second)
        assertEquals(2, rows.size)
        assertTrue(rows.any { it.id == existing.id && it.amount == 1000L })
        assertTrue(rows.any { it.title == "هزینه پشتیبان" && it.approvalState == "RESTORED_UNVERIFIED" })
        assertEquals(projectName, project?.name)
    }

    @Test
    fun globalLegacyExpenseListIsImportedOnlyOnceAcrossProjects() = runBlocking {
        preferences.edit().putString(
            "expenses",
            """[{"title":"هزینه قدیمی","amount":9000,"project":"پروژه اول","recordedBy":"ثبت‌کننده"}]"""
        ).commit()

        LegacyExpenseMigration.migrateProjectOnce(
            preferences, database, LegacyProjectIndexMigration.ORGANIZATION_ID, "پروژه اول"
        )
        LegacyExpenseMigration.migrateProjectOnce(
            preferences, database, LegacyProjectIndexMigration.ORGANIZATION_ID, "پروژه دوم"
        )

        val first = database.finance().expenses(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            LegacyExpenseMigration.projectId("پروژه اول")
        )
        val second = database.finance().expenses(
            LegacyProjectIndexMigration.ORGANIZATION_ID,
            LegacyExpenseMigration.projectId("پروژه دوم")
        )
        assertEquals(1, first.size)
        assertTrue(second.isEmpty())
        assertTrue(preferences.getBoolean("legacy_global_expenses_room_v1", false))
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
