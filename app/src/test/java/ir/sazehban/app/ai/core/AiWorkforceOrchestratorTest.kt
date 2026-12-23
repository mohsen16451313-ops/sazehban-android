package ir.sazehban.app.ai.core

import org.junit.Assert.*
import org.junit.Test

class AiWorkforceOrchestratorTest {
    private fun request(text: String, dataClass: AiDataClass = AiDataClass.PROJECT_INTERNAL) =
        AiWorkRequest("test-request", text, "org-1", "project-1", "manager-1", dataClass)

    @Test
    fun invoiceScanIsAssignedToDocumentAndAccountingEmployees() {
        val plan = AiWorkforceOrchestrator.plan(request("اسکن فاکتور خرید و آماده‌سازی سند حسابداری"))
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.DOCUMENTS })
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.ACCOUNTING })
        assertTrue(plan.requiresHumanApproval)
        assertTrue(plan.assignments.all { it.sequence > 0 })
    }

    @Test
    fun bankReceiptNeverAuthorizesPaymentOrSettlement() {
        val plan = AiWorkforceOrchestrator.plan(request("خواندن فیش واریز و بررسی تسویه", AiDataClass.FINANCIAL))
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.DOCUMENTS })
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.FINANCE })
        assertFalse(plan.proposedActions.contains(AiProposedAction.ISSUE_PAYMENT))
        assertFalse(plan.proposedActions.contains(AiProposedAction.APPROVE_RECORD))
        assertTrue(plan.requiresHumanApproval)
    }

    @Test
    fun multiDomainRequestIsDecomposedIntoSpecialists() {
        val plan = AiWorkforceOrchestrator.plan(request("گزارش پیشرفت پروژه، خرید مصالح، موجودی انبار و بررسی قرارداد"))
        assertTrue(plan.assignments.size >= 4)
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.PROJECT })
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.PROCUREMENT })
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.INVENTORY })
        assertTrue(plan.assignments.any { it.domain == AiWorkDomain.CONTRACTS })
    }

    @Test
    fun highImpactActionIsDeniedUntilHumanApproval() {
        val denied = AiWorkforceOrchestrator.authorizeAction(AiProposedAction.ISSUE_PAYMENT, false, true)
        assertFalse(denied.allowed)
        assertTrue(denied.requiresHumanApproval)
        val allowed = AiWorkforceOrchestrator.authorizeAction(AiProposedAction.ISSUE_PAYMENT, true, true)
        assertTrue(allowed.allowed)
    }

    @Test
    fun permissionDenialCannotBeBypassedByHumanApproval() {
        val result = AiWorkforceOrchestrator.authorizeAction(AiProposedAction.CHANGE_CONTRACT, true, false)
        assertFalse(result.allowed)
    }

    @Test
    fun readOnlyAnalysisDoesNotNeedApproval() {
        val result = AiWorkforceOrchestrator.authorizeAction(AiProposedAction.READ_ONLY_ANALYSIS, false, false)
        assertTrue(result.allowed)
        assertFalse(result.requiresHumanApproval)
    }
}
