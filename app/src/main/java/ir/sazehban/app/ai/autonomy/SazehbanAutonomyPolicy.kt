package ir.sazehban.app.ai.autonomy

/**
 * Deterministic execution policy for an offline-first Sazehban installation.
 *
 * Local execution always wins when a local engine is ready. Remote AI is never
 * selected as an automatic fallback: it requires an explicit per-request user
 * choice, stored consent, connectivity, a configured endpoint and credentials.
 * Only public prompt content may leave the device through this policy.
 */
enum class AutonomyCapability {
    PROJECT_ANALYSIS,
    TEXT_GENERATION,
    IMAGE_GENERATION,
    VIDEO_RENDER,
    SPEECH_SYNTHESIS,
    BUSINESS_DATA_SYNC
}

enum class LocalRuntimeState { READY, DEGRADED, MISSING, INCOMPATIBLE, FAILED }

enum class DataClassification { PUBLIC_PROMPT, PROJECT_INTERNAL, FINANCIAL, PERSONAL }

enum class ExecutionRoute {
    LOCAL_ENGINE,
    LOCAL_DETERMINISTIC,
    LOCAL_OUTBOX,
    REMOTE_AI,
    IRANIAN_BUSINESS_SYNC,
    UNAVAILABLE
}

enum class DecisionReason {
    LOCAL_ENGINE_READY,
    LOCAL_RULES_FALLBACK,
    LOCAL_SYNC_QUEUED,
    IRANIAN_SYNC_READY,
    REMOTE_EXPLICITLY_AUTHORIZED,
    REMOTE_NOT_SELECTED,
    REMOTE_CONSENT_MISSING,
    REMOTE_NETWORK_UNAVAILABLE,
    REMOTE_ENDPOINT_MISSING,
    REMOTE_CREDENTIALS_MISSING,
    REMOTE_DATA_CLASSIFICATION_BLOCKED,
    REMOTE_CAPABILITY_NOT_ALLOWED,
    NO_COMPATIBLE_ENGINE
}

data class AutonomyRequest(
    val capability: AutonomyCapability,
    val localRuntime: LocalRuntimeState,
    val localDeterministicFallbackAvailable: Boolean = false,
    val networkAvailable: Boolean = false,
    val remoteEndpointConfigured: Boolean = false,
    val remoteCredentialsAvailable: Boolean = false,
    val remoteConsentGranted: Boolean = false,
    val userSelectedRemoteForThisRequest: Boolean = false,
    val dataClassification: DataClassification = DataClassification.PROJECT_INTERNAL,
    val iranianBusinessEndpointConfigured: Boolean = false
)

data class AutonomyDecision(
    val route: ExecutionRoute,
    val reason: DecisionReason,
    /** False means the caller must not serialize or transmit request content. */
    val mayTransmitPrompt: Boolean = false
)

object SazehbanAutonomyPolicy {
    private val remoteAiCapabilities = setOf(
        AutonomyCapability.TEXT_GENERATION,
        AutonomyCapability.IMAGE_GENERATION,
        AutonomyCapability.VIDEO_RENDER,
        AutonomyCapability.SPEECH_SYNTHESIS
    )

    fun decide(request: AutonomyRequest): AutonomyDecision {
        // Business data has a separate Iranian sync route; it is never sent to
        // the foreign AI server, regardless of remote-AI consent.
        if (request.capability == AutonomyCapability.BUSINESS_DATA_SYNC) {
            return if (request.networkAvailable && request.iranianBusinessEndpointConfigured) {
                AutonomyDecision(ExecutionRoute.IRANIAN_BUSINESS_SYNC, DecisionReason.IRANIAN_SYNC_READY)
            } else {
                AutonomyDecision(ExecutionRoute.LOCAL_OUTBOX, DecisionReason.LOCAL_SYNC_QUEUED)
            }
        }

        // A ready on-device engine is always preferred over any remote provider.
        if (request.localRuntime == LocalRuntimeState.READY) {
            return AutonomyDecision(ExecutionRoute.LOCAL_ENGINE, DecisionReason.LOCAL_ENGINE_READY)
        }

        // Project analysis must remain available locally and must never leak
        // project/financial records to a remote generative provider.
        if (request.capability == AutonomyCapability.PROJECT_ANALYSIS &&
            request.localDeterministicFallbackAvailable
        ) {
            return AutonomyDecision(ExecutionRoute.LOCAL_DETERMINISTIC, DecisionReason.LOCAL_RULES_FALLBACK)
        }

        if (request.capability !in remoteAiCapabilities) {
            return unavailable(DecisionReason.REMOTE_CAPABILITY_NOT_ALLOWED)
        }
        if (!request.userSelectedRemoteForThisRequest) {
            return unavailable(DecisionReason.REMOTE_NOT_SELECTED)
        }
        if (!request.remoteConsentGranted) {
            return unavailable(DecisionReason.REMOTE_CONSENT_MISSING)
        }
        if (request.dataClassification != DataClassification.PUBLIC_PROMPT) {
            return unavailable(DecisionReason.REMOTE_DATA_CLASSIFICATION_BLOCKED)
        }
        if (!request.networkAvailable) {
            return unavailable(DecisionReason.REMOTE_NETWORK_UNAVAILABLE)
        }
        if (!request.remoteEndpointConfigured) {
            return unavailable(DecisionReason.REMOTE_ENDPOINT_MISSING)
        }
        if (!request.remoteCredentialsAvailable) {
            return unavailable(DecisionReason.REMOTE_CREDENTIALS_MISSING)
        }

        return AutonomyDecision(
            route = ExecutionRoute.REMOTE_AI,
            reason = DecisionReason.REMOTE_EXPLICITLY_AUTHORIZED,
            mayTransmitPrompt = true
        )
    }

    private fun unavailable(reason: DecisionReason) =
        AutonomyDecision(ExecutionRoute.UNAVAILABLE, reason, mayTransmitPrompt = false)
}
