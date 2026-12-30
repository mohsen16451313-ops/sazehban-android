package ir.sazehban.app.ai.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAiExecutionGateTest {
    private fun eligibleRequest() = AutonomyRequest(
        capability = AutonomyCapability.IMAGE_GENERATION,
        localRuntime = LocalRuntimeState.MISSING,
        networkAvailable = true,
        remoteEndpointConfigured = true,
        remoteCredentialsAvailable = true,
        remoteConsentGranted = true,
        userSelectedRemoteForThisRequest = true,
        dataClassification = DataClassification.PUBLIC_PROMPT
    )

    @Test
    fun persistedConsentMissing_blocksRemoteEvenWhenRequestClaimsConsent() {
        val decision = RemoteAiExecutionGate.decide(eligibleRequest(), false)
        assertEquals(ExecutionRoute.UNAVAILABLE, decision.route)
        assertEquals(DecisionReason.REMOTE_CONSENT_MISSING, decision.reason)
        assertFalse(decision.mayTransmitPrompt)
    }

    @Test
    fun persistedConsentAndPerRequestSelection_allowEligiblePublicPrompt() {
        val decision = RemoteAiExecutionGate.decide(eligibleRequest(), true)
        assertEquals(ExecutionRoute.REMOTE_AI, decision.route)
        assertEquals(DecisionReason.REMOTE_EXPLICITLY_AUTHORIZED, decision.reason)
        assertTrue(decision.mayTransmitPrompt)
    }

    @Test
    fun noPerRequestSelection_blocksRemoteEvenWhenConsentWasPersisted() {
        val decision = RemoteAiExecutionGate.decide(
            eligibleRequest().copy(userSelectedRemoteForThisRequest = false), true
        )
        assertEquals(ExecutionRoute.UNAVAILABLE, decision.route)
        assertEquals(DecisionReason.REMOTE_NOT_SELECTED, decision.reason)
        assertFalse(decision.mayTransmitPrompt)
    }

    @Test
    fun projectInternalData_neverLeavesDevice() {
        val decision = RemoteAiExecutionGate.decide(
            eligibleRequest().copy(dataClassification = DataClassification.PROJECT_INTERNAL), true
        )
        assertEquals(ExecutionRoute.UNAVAILABLE, decision.route)
        assertEquals(DecisionReason.REMOTE_DATA_CLASSIFICATION_BLOCKED, decision.reason)
        assertFalse(decision.mayTransmitPrompt)
    }

    @Test
    fun readyLocalEngine_winsEvenIfRemoteWasSelected() {
        val decision = RemoteAiExecutionGate.decide(
            eligibleRequest().copy(localRuntime = LocalRuntimeState.READY), true
        )
        assertEquals(ExecutionRoute.LOCAL_ENGINE, decision.route)
        assertFalse(decision.mayTransmitPrompt)
    }
}
