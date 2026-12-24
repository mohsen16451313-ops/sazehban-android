package ir.sazehban.app

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectIdentityTest {
    @Test fun projectIdMatchesLegacySha256First16BytesAlgorithm() {
        val identity = ProjectIdentity.fromProjectName("  پروژه نمونه  ")
        val expected = java.security.MessageDigest.getInstance("SHA-256")
            .digest("پروژه نمونه".lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        assertEquals(ProjectIdentity.LOCAL_ORGANIZATION_ID, identity.organizationId)
        assertEquals(expected, identity.projectId)
        assertEquals(32, identity.projectId.length)
    }

    @Test fun namesAreTrimmedAndCaseNormalizedForIdentity() {
        assertEquals(
            ProjectIdentity.fromProjectName(" Alpha ").projectId,
            ProjectIdentity.fromProjectName("alpha").projectId
        )
        assertNotEquals(
            ProjectIdentity.fromProjectName("alpha").projectId,
            ProjectIdentity.fromProjectName("beta").projectId
        )
    }

    @Test fun intentRoundTripPreservesCanonicalIdentity() {
        val original = ProjectIdentity.fromProjectName("پروژه آزمایشی")
        val restored = ProjectIdentity.fromIntent(original.attachTo(Intent("test")))
        assertEquals(original, restored)
    }

    @Test fun legacyIntentWithoutExplicitIdsRemainsCompatible() {
        val restored = ProjectIdentity.fromIntent(Intent("test").putExtra("project_name", "پروژه قدیمی"))
        assertEquals(ProjectIdentity.fromProjectName("پروژه قدیمی"), restored)
    }

    @Test fun mismatchedProjectIdIsRejected() {
        val intent = ProjectIdentity.fromProjectName("پروژه الف")
            .attachTo(Intent("test"))
            .putExtra(ProjectIdentity.EXTRA_PROJECT_ID, "0".repeat(32))
        assertThrows(IllegalArgumentException::class.java) {
            ProjectIdentity.fromIntent(intent)
        }
    }
}
