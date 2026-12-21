package ir.sazehban.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceApprovalPolicyTest {
    private fun approval(stage: String, decision: String, actor: String = "user-1") =
        FinanceApprovalEntity(
            id = "$stage-$actor", organizationId = "org-a", projectId = "project-a",
            recordType = "EXPENSE", recordId = "expense-a", stage = stage,
            decision = decision, actorId = actor, actorRole = stage,
            comment = "", createdAt = 1L
        )

    @Test
    fun accountantCanReviewSubmittedExpenseOnce() {
        assertTrue(canAdvanceExpenseApproval("SUBMITTED", "APPROVE", "ACCOUNTANT", emptyList()))
        assertFalse(canAdvanceExpenseApproval("SUBMITTED", "APPROVE", "ACCOUNTANT", listOf(approval("ACCOUNTANT", "APPROVE"))))
    }

    @Test
    fun managerRequiresAccountantApproval() {
        assertFalse(canAdvanceExpenseApproval("ACCOUNTANT_APPROVED", "APPROVE", "MANAGER", emptyList()))
        assertTrue(canAdvanceExpenseApproval("ACCOUNTANT_APPROVED", "APPROVE", "MANAGER", listOf(approval("ACCOUNTANT", "APPROVE"))))
    }

    @Test
    fun accountantCannotSkipToManagerStage() {
        assertFalse(canAdvanceExpenseApproval("SUBMITTED", "APPROVE", "MANAGER", emptyList()))
    }

    @Test
    fun invalidDecisionsAreRejected() {
        assertFalse(canAdvanceExpenseApproval("SUBMITTED", "DELETE", "ACCOUNTANT", emptyList()))
    }
}
