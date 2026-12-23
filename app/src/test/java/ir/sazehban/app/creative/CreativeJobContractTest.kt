package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeJobContractTest {
    private fun request(
        privacy: CreativePrivacyMode = CreativePrivacyMode.APPROVED_ASSETS_ONLY,
        approved: Boolean = true
    ) = CreativeJobRequest(
        projectId = "project-1",
        workflow = CreativeWorkflow.TEXT_TO_VIDEO,
        qualityTier = CreativeQualityTier.BALANCED,
        privacyMode = privacy,
        locale = "fa-IR",
        target = CreativeRenderTarget(1280, 720, 24, 12.0, "16:9"),
        inputs = emptyList(),
        prompt = "یک نمای سینمایی از طلوع",
        userApprovedServerProcessing = approved,
        idempotencyKey = "idempotency-key-0001"
    )

    @Test
    fun acceptsValidServerJobRequest() {
        request().validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsServerSubmissionWithoutExplicitConsent() {
        request(approved = false).validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun privateOnlyCannotBeSubmittedToServerEvenWithoutConsent() {
        request(privacy = CreativePrivacyMode.PRIVATE_ONLY, approved = false).validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun privateOnlyCannotBeSubmittedToServerEvenIfConsentFlagIsSet() {
        request(privacy = CreativePrivacyMode.PRIVATE_ONLY, approved = true).validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOddVideoDimensions() {
        request().copy(target = CreativeRenderTarget(1279, 720, 24, 12.0, "16:9"))
            .validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAspectRatioThatDoesNotMatchDimensions() {
        request().copy(target = CreativeRenderTarget(1280, 720, 24, 12.0, "4:3"))
            .validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTextToVideoWithoutRenderTarget() {
        request().copy(target = null).validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeIdempotencyKeyCharacters() {
        request().copy(idempotencyKey = "invalid key with spaces").validateForSubmission()
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateInputAssetIds() {
        val asset = CreativeAssetReference(
            "same", CreativeAssetRole.REFERENCE, "image/png", 100, "a".repeat(64)
        )
        request().copy(inputs = listOf(asset, asset)).validateForSubmission()
    }

    @Test
    fun stateMachineRequiresQualityCheckBeforeReview() {
        assertTrue(CreativeJobStateMachine.canTransition(
            CreativeJobState.RENDERING, CreativeJobState.QUALITY_CHECK
        ))
        assertFalse(CreativeJobStateMachine.canTransition(
            CreativeJobState.RENDERING, CreativeJobState.EXPORTED
        ))
        assertFalse(CreativeJobStateMachine.canTransition(
            CreativeJobState.DRAFT, CreativeJobState.EXPORTED
        ))
    }

    @Test
    fun exportedAndCancelledAreTerminal() {
        assertTrue(CreativeJobStateMachine.isTerminal(CreativeJobState.EXPORTED))
        assertTrue(CreativeJobStateMachine.isTerminal(CreativeJobState.CANCELLED))
        assertFalse(CreativeJobStateMachine.isTerminal(CreativeJobState.PAUSED))
    }
}
