package ir.sazehban.app.ai.core

import org.junit.Assert.*
import org.junit.Test

class AiProviderRouterTest {
    private val local = AiProviderDescriptor(
        id = "local-chat", displayName = "مدل محلی",
        mode = AiExecutionMode.ON_DEVICE,
        capabilities = setOf(AiCapability.CHAT, AiCapability.SUMMARIZE),
        priority = 1
    )
    private val remote = AiProviderDescriptor(
        id = "cloud-chat", displayName = "مدل ابری",
        mode = AiExecutionMode.REMOTE,
        capabilities = setOf(AiCapability.CHAT, AiCapability.VIDEO_GENERATION),
        estimatedCostMicros = 250,
        priority = 10
    )

    @Test fun offlineRequestNeverRoutesToRemote() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t1", AiCapability.CHAT, AiDataClass.PROJECT_INTERNAL, requiresOffline = true,
                remoteDataConsent = true),
            listOf(remote, local)
        )
        assertTrue(result is AiRouteDecision.Allowed)
        assertEquals("local-chat", (result as AiRouteDecision.Allowed).provider.id)
    }

    @Test fun remoteDataRequiresExplicitConsent() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t2", AiCapability.VIDEO_GENERATION, AiDataClass.CONFIDENTIAL),
            listOf(remote)
        )
        assertTrue(result is AiRouteDecision.Rejected)
        assertTrue((result as AiRouteDecision.Rejected).reasons.any { it.contains("رضایت") })
    }

    @Test fun sensitiveDataNeedsSeparateHumanApprovalForRemote() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t-sensitive", AiCapability.CHAT, AiDataClass.FINANCIAL,
                remoteDataConsent = true, humanApproved = false),
            listOf(remote.copy(capabilities = setOf(AiCapability.CHAT)))
        )
        assertTrue(result is AiRouteDecision.Rejected)
        assertTrue((result as AiRouteDecision.Rejected).reasons.any { it.contains("تأیید انسانی") })
    }

    @Test fun requiredApprovalBlocksExecutionUntilApproved() {
        val request = AiTaskRequest("t-approval", AiCapability.CHAT, AiDataClass.PUBLIC,
            requiresHumanApproval = true, humanApproved = false)
        assertTrue(AiProviderRouter.choose(request, listOf(local)) is AiRouteDecision.Rejected)
        assertTrue(AiProviderRouter.choose(request.copy(humanApproved = true), listOf(local)) is AiRouteDecision.Allowed)
    }

    @Test fun remoteProviderMustFitCostCeiling() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t3", AiCapability.VIDEO_GENERATION, AiDataClass.PUBLIC,
                remoteDataConsent = true, maxEstimatedCostMicros = 100),
            listOf(remote)
        )
        assertTrue(result is AiRouteDecision.Rejected)
    }

    @Test fun unknownProviderCostCannotBypassExplicitBudgetCeiling() {
        val unknownCostProvider = local.copy(
            id = "unknown-cost",
            mode = AiExecutionMode.REMOTE,
            estimatedCostMicros = null
        )
        val result = AiProviderRouter.choose(
            AiTaskRequest(
                "t-budget-unknown", AiCapability.CHAT, AiDataClass.PUBLIC,
                remoteDataConsent = true, maxEstimatedCostMicros = 0
            ),
            listOf(unknownCostProvider)
        )
        assertTrue(result is AiRouteDecision.Rejected)
        assertTrue((result as AiRouteDecision.Rejected).reasons.any { it.contains("برآورد معتبر هزینه") })
    }

    @Test fun unknownProviderCostIsAllowedOnlyWhenNoBudgetCeilingWasRequested() {
        val unknownCostProvider = local.copy(
            id = "unknown-cost",
            mode = AiExecutionMode.REMOTE,
            estimatedCostMicros = null
        )
        val result = AiProviderRouter.choose(
            AiTaskRequest(
                "t-budget-unspecified", AiCapability.CHAT, AiDataClass.PUBLIC,
                remoteDataConsent = true
            ),
            listOf(unknownCostProvider)
        )
        assertTrue(result is AiRouteDecision.Allowed)
    }

    @Test fun preferredProviderWinsOnlyWhenEligible() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t4", AiCapability.CHAT, AiDataClass.PUBLIC,
                remoteDataConsent = true, preferredProviderId = "cloud-chat"),
            listOf(local, remote)
        )
        assertEquals("cloud-chat", (result as AiRouteDecision.Allowed).provider.id)
    }

    @Test fun disabledProviderIsNeverSelected() {
        val result = AiProviderRouter.choose(
            AiTaskRequest("t5", AiCapability.CHAT, AiDataClass.PUBLIC),
            listOf(local.copy(enabled = false))
        )
        assertTrue(result is AiRouteDecision.Rejected)
    }

    @Test fun registryRejectsDuplicateIdsAndSupportsDisable() {
        val registry = AiProviderRegistry()
        registry.register(local)
        try {
            registry.register(local)
            fail("duplicate provider id must fail")
        } catch (_: IllegalArgumentException) { }
        registry.setEnabled("local-chat", false)
        assertFalse(registry.snapshot().single().enabled)
    }
}
