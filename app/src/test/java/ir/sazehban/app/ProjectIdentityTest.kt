package ir.sazehban.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest
import java.util.Locale

class ProjectIdentityTest {
    @Test fun projectIdMatchesLegacySha256First16BytesAlgorithm() {
        val identity = ProjectIdentity.fromProjectName("  پروژه نمونه  ")
        val expected = MessageDigest.getInstance("SHA-256")
            .digest("پروژه نمونه".lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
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

    @Test fun blankProjectNamesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectIdentity.fromProjectName("  ")
        }
    }

    @Test fun projectNameIsPreservedForDisplay() {
        assertEquals("پروژه نمونه", ProjectIdentity.fromProjectName("  پروژه نمونه ").projectName)
    }
}
