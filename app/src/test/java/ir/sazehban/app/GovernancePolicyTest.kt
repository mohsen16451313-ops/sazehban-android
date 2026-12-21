package ir.sazehban.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GovernancePolicyTest {
    private val request = GovernanceRequest(
        action = GovernanceAction.EXECUTE_PAYMENT,
        organizationId = "org-1",
        projectId = "project-1",
        resourceId = "payment-1",
        requestDigest = "digest-1",
        nowEpochMillis = 1_000L
    )

    private fun principal(
        ai: Boolean = false,
        mfa: Boolean = true,
        permissions: Set<GovernancePermission> = setOf(GovernancePermission.PAYMENT_EXECUTE)
    ) = GovernancePrincipal(
        userId = "requester",
        organizationId = "org-1",
        projectIds = setOf("project-1"),
        roles = setOf(GovernanceRole.OWNER),
        permissions = permissions,
        authenticated = true,
        active = true,
        mfaVerified = mfa,
        isAiAgent = ai
    )

    private val validVerifier = ApprovalVerifier { evidence, req ->
        evidence.signedProof == "server-signed" && evidence.requestDigest == req.requestDigest
    }

    private fun approval(user: String, role: GovernanceRole) = ApprovalEvidence(
        approvalId = "approval-$user",
        approverUserId = user,
        approverRoles = setOf(role),
        requestDigest = "digest-1",
        approvedAtEpochMillis = 900L,
        expiresAtEpochMillis = 2_000L,
        signedProof = "server-signed"
    )

    @Test fun unauthenticatedPrincipalIsDenied() {
        val result = GovernancePolicy.evaluate(principal().copy(authenticated = false), request)
        assertFalse(result.allowed)
        assertEquals(GovernanceDecisionCode.UNAUTHENTICATED, result.code)
    }

    @Test fun aiCannotExecutePaymentEvenWithPermission() {
        val result = GovernancePolicy.evaluate(principal(ai = true), request)
        assertFalse(result.allowed)
        assertEquals(GovernanceDecisionCode.AI_EXECUTION_FORBIDDEN, result.code)
    }

    @Test fun projectScopeIsEnforced() {
        val result = GovernancePolicy.evaluate(principal().copy(projectIds = emptySet()), request)
        assertEquals(GovernanceDecisionCode.PROJECT_SCOPE_MISMATCH, result.code)
    }

    @Test fun paymentNeedsMfa() {
        val result = GovernancePolicy.evaluate(principal(mfa = false), request)
        assertEquals(GovernanceDecisionCode.MFA_REQUIRED, result.code)
    }

    @Test fun paymentNeedsTwoIndependentlySignedApprovals() {
        val noApprovals = GovernancePolicy.evaluate(principal(), request)
        assertEquals(GovernanceDecisionCode.APPROVALS_REQUIRED, noApprovals.code)

        val sameApprover = listOf(
            approval("accountant-1", GovernanceRole.ACCOUNTANT),
            approval("accountant-1", GovernanceRole.OWNER)
        )
        val notIndependent = GovernancePolicy.evaluate(principal(), request, sameApprover, validVerifier)
        assertEquals(GovernanceDecisionCode.APPROVER_NOT_INDEPENDENT, notIndependent.code)

        val valid = listOf(
            approval("accountant-1", GovernanceRole.ACCOUNTANT),
            approval("owner-2", GovernanceRole.OWNER)
        )
        val allowed = GovernancePolicy.evaluate(principal(), request, valid, validVerifier)
        assertTrue(allowed.allowed)
        assertEquals(GovernanceDecisionCode.ALLOW, allowed.code)
    }

    @Test fun defaultVerifierRejectsClientSuppliedApprovalProofs() {
        val approvals = listOf(
            approval("accountant-1", GovernanceRole.ACCOUNTANT),
            approval("owner-2", GovernanceRole.OWNER)
        )
        val result = GovernancePolicy.evaluate(principal(), request, approvals)
        assertFalse(result.allowed)
        assertEquals(GovernanceDecisionCode.APPROVAL_INVALID, result.code)
    }
}
