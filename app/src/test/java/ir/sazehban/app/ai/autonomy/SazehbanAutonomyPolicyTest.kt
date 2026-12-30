package ir.sazehban.app.ai.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SazehbanAutonomyPolicyTest {
    @Test
    fun readyLocalEngineAlwaysWinsOverConfiguredRemoteAi() {
        val result = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.IMAGE_GENERATION,
                localRuntime = LocalRuntimeState.READY,
                networkAvailable = true,
                remoteEndpointConfigured = true,
                remoteCredentialsAvailable = true,
                remoteConsentGranted = true,
                userSelectedRemoteForThisRequest = true,
                dataClassification = DataClassification.PUBLIC_PROMPT
            )
        )
        assertEquals(ExecutionRoute.LOCAL_ENGINE, result.route)
        assertFalse(result.mayTransmitPrompt)
    }

    @Test
    fun projectAnalysisUsesLocalRulesWithoutRemoteDisclosure() {
        val result = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.PROJECT_ANALYSIS,
                localRuntime = LocalRuntimeState.MISSING,
                localDeterministicFallbackAvailable = true,
                networkAvailable = true,
                remoteEndpointConfigured = true,
                remoteCredentialsAvailable = true,
                remoteConsentGranted = true,
                userSelectedRemoteForThisRequest = true,
                dataClassification = DataClassification.FINANCIAL
            )
        )
        assertEquals(ExecutionRoute.LOCAL_DETERMINISTIC, result.route)
        assertFalse(result.mayTransmitPrompt)
    }

    @Test
    fun remoteAiRequiresExplicitPerRequestSelectionAndConsent() {
        val base = AutonomyRequest(
            capability = AutonomyCapability.IMAGE_GENERATION,
            localRuntime = LocalRuntimeState.MISSING,
            networkAvailable = true,
            remoteEndpointConfigured = true,
            remoteCredentialsAvailable = true,
            dataClassification = DataClassification.PUBLIC_PROMPT
        )
        assertEquals(
            DecisionReason.REMOTE_NOT_SELECTED,
            SazehbanAutonomyPolicy.decide(base.copy(remoteConsentGranted = true)).reason
        )
        assertEquals(
            DecisionReason.REMOTE_CONSENT_MISSING,
            SazehbanAutonomyPolicy.decide(base.copy(userSelectedRemoteForThisRequest = true)).reason
        )
    }

    @Test
    fun remoteAiRejectsProjectFinancialAndPersonalData() {
        val result = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.TEXT_GENERATION,
                localRuntime = LocalRuntimeState.MISSING,
                networkAvailable = true,
                remoteEndpointConfigured = true,
                remoteCredentialsAvailable = true,
                remoteConsentGranted = true,
                userSelectedRemoteForThisRequest = true,
                dataClassification = DataClassification.FINANCIAL
            )
        )
        assertEquals(DecisionReason.REMOTE_DATA_CLASSIFICATION_BLOCKED, result.reason)
        assertFalse(result.mayTransmitPrompt)
    }

    @Test
    fun businessSyncUsesIranianServerOrDurableLocalOutboxOnly() {
        val offline = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.BUSINESS_DATA_SYNC,
                localRuntime = LocalRuntimeState.MISSING,
                networkAvailable = false,
                remoteEndpointConfigured = true,
                remoteCredentialsAvailable = true,
                remoteConsentGranted = true,
                userSelectedRemoteForThisRequest = true,
                dataClassification = DataClassification.FINANCIAL,
                iranianBusinessEndpointConfigured = true
            )
        )
        assertEquals(ExecutionRoute.LOCAL_OUTBOX, offline.route)
        assertFalse(offline.mayTransmitPrompt)

        val online = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.BUSINESS_DATA_SYNC,
                localRuntime = LocalRuntimeState.MISSING,
                networkAvailable = true,
                iranianBusinessEndpointConfigured = true
            )
        )
        assertEquals(ExecutionRoute.IRANIAN_BUSINESS_SYNC, online.route)
        assertFalse(online.mayTransmitPrompt)
    }

    @Test
    fun remoteAiIsUnavailableWhenEndpointOrCredentialsAreMissing() {
        val base = AutonomyRequest(
            capability = AutonomyCapability.TEXT_GENERATION,
            localRuntime = LocalRuntimeState.MISSING,
            networkAvailable = true,
            remoteConsentGranted = true,
            userSelectedRemoteForThisRequest = true,
            dataClassification = DataClassification.PUBLIC_PROMPT
        )
        assertEquals(
            DecisionReason.REMOTE_ENDPOINT_MISSING,
            SazehbanAutonomyPolicy.decide(base).reason
        )
        assertEquals(
            DecisionReason.REMOTE_CREDENTIALS_MISSING,
            SazehbanAutonomyPolicy.decide(base.copy(remoteEndpointConfigured = true)).reason
        )
    }

    @Test
    fun authorizedPublicPromptCanUseRemoteOnlyAfterAllGatesPass() {
        val result = SazehbanAutonomyPolicy.decide(
            AutonomyRequest(
                capability = AutonomyCapability.IMAGE_GENERATION,
                localRuntime = LocalRuntimeState.MISSING,
                networkAvailable = true,
                remoteEndpointConfigured = true,
                remoteCredentialsAvailable = true,
                remoteConsentGranted = true,
                userSelectedRemoteForThisRequest = true,
                dataClassification = DataClassification.PUBLIC_PROMPT
            )
        )
        assertEquals(ExecutionRoute.REMOTE_AI, result.route)
        assertTrue(result.mayTransmitPrompt)
    }
}
