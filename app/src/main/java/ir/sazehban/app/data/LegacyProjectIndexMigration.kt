package ir.sazehban.app.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import org.json.JSONArray
import java.security.MessageDigest
import java.util.Locale

/**
 * One-time, idempotent import of the legacy project index into Room.
 *
 * The old SharedPreferences values are intentionally retained as a recovery
 * source until every consumer has been migrated and verified.
 */
internal object LegacyProjectIndexMigration {
    const val ORGANIZATION_ID = "local-default-organization"
    const val COMPLETED_MARKER = "room_project_index_import_v1"
    private const val PROJECTS_KEY = "projects_list"
    private const val ACTIVE_PROJECT_KEY = "project_name"
    private const val DEFAULT_PROJECT = "پروژه نمونه"

    fun parseLegacyProjectNames(projectsJson: String?, activeProjectName: String?): List<String> {
        val names = LinkedHashMap<String, String>()
        if (!projectsJson.isNullOrBlank()) {
            val array = JSONArray(projectsJson)
            for (index in 0 until array.length()) {
                val name = array.optString(index).trim()
                if (name.isNotBlank()) names.putIfAbsent(name.lowercase(Locale.ROOT), name)
            }
        }
        activeProjectName.orEmpty().trim().takeIf(String::isNotBlank)?.let { name ->
            names.putIfAbsent(name.lowercase(Locale.ROOT), name)
        }
        if (names.isEmpty()) names[DEFAULT_PROJECT] = DEFAULT_PROJECT
        return names.values.toList()
    }

    /** Must stay byte-for-byte compatible with MainActivity's existing project-key algorithm. */
    fun stableProjectId(name: String): String {
        require(name.isNotBlank()) { "نام پروژه الزامی است." }
        return MessageDigest.getInstance("SHA-256")
            .digest(name.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Imports the active project names in one Room transaction.
     * The marker is committed only after Room succeeds; a crash between the
     * Room commit and marker write is safe because every insert is idempotent.
     * Legacy preferences are never deleted or rewritten by this migration.
     */
    suspend fun migrateOnce(
        preferences: SharedPreferences,
        database: SazehbanDatabase,
        now: Long = System.currentTimeMillis()
    ): Int {
        if (preferences.getBoolean(COMPLETED_MARKER, false)) return 0

        val names = parseLegacyProjectNames(
            preferences.getString(PROJECTS_KEY, null),
            preferences.getString(ACTIVE_PROJECT_KEY, null)
        )
        var insertedCount = 0

        database.withTransaction {
            val dao = database.projects()
            names.forEach { name ->
                val existing = dao.findByNameForOrganization(ORGANIZATION_ID, name)
                if (existing != null) {
                    if (existing.archived) {
                        check(dao.restoreByNameForOrganization(ORGANIZATION_ID, name, now) == 1) {
                            "بازیابی پروژه قدیمی در پایگاه داده انجام نشد: $name"
                        }
                    }
                } else {
                    val id = stableProjectId(name)
                    val inserted = dao.insertIfAbsent(
                        LocalProjectEntity(
                            id = id,
                            organizationId = ORGANIZATION_ID,
                            name = name,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                    if (inserted == -1L) {
                        // A concurrent/previous attempt may have inserted the same name.
                        // Accept only if the expected organization/name now exists.
                        check(dao.findByNameForOrganization(ORGANIZATION_ID, name) != null) {
                            "تعارض شناسه پروژه مانع انتقال امن داده شد: $name"
                        }
                    } else {
                        insertedCount++
                    }
                }
            }
        }

        check(preferences.edit().putBoolean(COMPLETED_MARKER, true).commit()) {
            "ثبت نشانگر پایان انتقال پروژه‌ها انجام نشد؛ اجرای دوباره امن است."
        }
        return insertedCount
    }
}
