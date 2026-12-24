package ir.sazehban.app

import android.content.Intent
import java.security.MessageDigest
import java.util.Locale

/**
 * Canonical identity for the currently supported local organization.
 *
 * Project IDs intentionally preserve the exact SHA-256/first-16-byte scheme
 * already used by the project and finance tables. Do not change this algorithm
 * without a database migration for every project-scoped table.
 */
data class ProjectIdentity(
    val organizationId: String,
    val projectId: String,
    val projectName: String
) {
    init {
        require(organizationId.isNotBlank())
        require(projectId.matches(Regex("[a-f0-9]{32}")))
        require(projectName.isNotBlank())
    }

    fun attachTo(intent: Intent): Intent = intent
        .putExtra(EXTRA_ORGANIZATION_ID, organizationId)
        .putExtra(EXTRA_PROJECT_ID, projectId)
        .putExtra(EXTRA_PROJECT_NAME, projectName)

    companion object {
        const val LOCAL_ORGANIZATION_ID = "local-default-organization"
        const val EXTRA_ORGANIZATION_ID = "sazehban.organization_id"
        const val EXTRA_PROJECT_ID = "sazehban.project_id"
        const val EXTRA_PROJECT_NAME = "project_name"

        fun fromProjectName(name: String): ProjectIdentity {
            val normalizedName = name.trim().lowercase(Locale.ROOT)
            require(normalizedName.isNotBlank()) { "نام پروژه برای ساخت شناسه الزامی است." }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(normalizedName.toByteArray(Charsets.UTF_8))
                .take(16)
                .joinToString("") { "%02x".format(it) }
            return ProjectIdentity(LOCAL_ORGANIZATION_ID, digest, name.trim())
        }

        /**
         * Accepts legacy intents carrying only project_name, but validates any
         * supplied identity against the canonical deterministic project key.
         */
        fun fromIntent(intent: Intent): ProjectIdentity {
            val name = intent.getStringExtra(EXTRA_PROJECT_NAME).orEmpty()
            val canonical = fromProjectName(name)
            val suppliedOrganization = intent.getStringExtra(EXTRA_ORGANIZATION_ID)
            val suppliedProject = intent.getStringExtra(EXTRA_PROJECT_ID)
            require(suppliedOrganization == null || suppliedOrganization == canonical.organizationId) {
                "سازمان پروژه با فضای کاری محلی سازگار نیست."
            }
            require(suppliedProject == null || suppliedProject == canonical.projectId) {
                "شناسه پروژه با نام پروژه مطابقت ندارد."
            }
            return canonical
        }
    }
}
