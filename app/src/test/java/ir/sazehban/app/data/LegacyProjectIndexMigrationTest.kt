package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyProjectIndexMigrationTest {
    @Test
    fun parsesAndTrimsProjectNamesAndAddsActiveProject() {
        val names = LegacyProjectIndexMigration.parseLegacyProjectNames(
            """["  پروژه الف  ","پروژه ب","پروژه الف",""]""",
            " پروژه ج "
        )
        assertEquals(listOf("پروژه الف", "پروژه ب", "پروژه ج"), names)
    }

    @Test
    fun deduplicatesNamesWithoutCaseSensitivity() {
        val names = LegacyProjectIndexMigration.parseLegacyProjectNames(
            """["Alpha"," alpha ","Beta"]""",
            "ALPHA"
        )
        assertEquals(listOf("Alpha", "Beta"), names)
    }

    @Test
    fun suppliesDefaultOnlyWhenLegacyIndexAndActiveNameAreEmpty() {
        assertEquals(
            listOf("پروژه نمونه"),
            LegacyProjectIndexMigration.parseLegacyProjectNames("[]", " ")
        )
    }

    @Test
    fun rejectsMalformedLegacyJsonInsteadOfMarkingMigrationComplete() {
        assertThrows(org.json.JSONException::class.java) {
            LegacyProjectIndexMigration.parseLegacyProjectNames("[broken", "پروژه")
        }
    }

    @Test
    fun projectIdIsStableAndMatchesExistingSixteenByteSha256Convention() {
        val first = LegacyProjectIndexMigration.stableProjectId(" پروژه الف ")
        val second = LegacyProjectIndexMigration.stableProjectId("پروژه الف")
        val different = LegacyProjectIndexMigration.stableProjectId("پروژه ب")
        assertEquals(32, first.length)
        assertEquals(first, second)
        assertNotEquals(first, different)
        assertTrue(first.all { it in "0123456789abcdef" })
    }
}
