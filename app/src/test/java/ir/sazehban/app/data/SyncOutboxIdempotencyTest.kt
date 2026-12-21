package ir.sazehban.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncOutboxIdempotencyTest {
    private fun item(
        organizationId: String = "org-a",
        projectId: String? = "project-1",
        entityType: String = "expense",
        entityId: String = "expense-1",
        operation: String = "CREATE",
        payloadJson: String = """{"amount":1200}""",
        baseVersion: Long? = null,
        idempotencyKey: String = "request-1"
    ) = SyncOutboxEntity(
        id = "row-1",
        organizationId = organizationId,
        projectId = projectId,
        entityType = entityType,
        entityId = entityId,
        operation = operation,
        payloadJson = payloadJson,
        baseVersion = baseVersion,
        idempotencyKey = idempotencyKey,
        createdAt = 100L
    )

    @Test
    fun exactRetryIsAcceptedAsSameLogicalRequest() {
        assertTrue(isSameIdempotentRequest(item(), item().copy(id = "row-2", createdAt = 200L)))
    }

    @Test
    fun reusedKeyWithDifferentPayloadIsRejected() {
        assertFalse(isSameIdempotentRequest(item(), item(payloadJson = """{"amount":9999}""")))
    }

    @Test
    fun reusedKeyAcrossOrganizationsIsRejected() {
        assertFalse(isSameIdempotentRequest(item(), item(organizationId = "org-b")))
    }

    @Test
    fun reusedKeyAcrossProjectsIsRejected() {
        assertFalse(isSameIdempotentRequest(item(), item(projectId = "project-2")))
    }
}
