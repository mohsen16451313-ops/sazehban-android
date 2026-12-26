package ir.sazehban.app.ai.runtime

/**
 * Runtime truth gate for the final server-independent product.
 *
 * This policy deliberately has no remote-provider input: a capability can be
 * READY here only when its on-device implementation and real output test pass.
 * Merely having a screen, class, model file, or backend endpoint is insufficient.
 */
enum class SazehbanLocalCapability {
    CHAT_GENERATION,
    PROJECT_KNOWLEDGE,
    SPEECH_RECOGNITION,
    SPEECH_SYNTHESIS,
    OCR,
    IMAGE_GENERATION,
    GIF_CREATION,
    VIDEO_EDITING,
    VIDEO_GENERATION,
    ARCHITECTURAL_RENDERING
}

enum class LocalCapabilityState {
    NOT_IMPLEMENTED,
    RUNTIME_MISSING,
    MODEL_REQUIRED,
    DEVICE_UNSUPPORTED,
    PERMISSION_REQUIRED,
    INTEGRATION_PENDING,
    OUTPUT_NOT_VERIFIED,
    READY
}

data class LocalCapabilityEvidence(
    val implementationPresent: Boolean,
    val runtimeAvailable: Boolean,
    val modelRequired: Boolean = false,
    val modelInstalledAndVerified: Boolean = false,
    val deviceSupported: Boolean,
    val permissionRequired: Boolean = false,
    val permissionGranted: Boolean = true,
    val integrationTestPassed: Boolean,
    val realOutputVerified: Boolean
)

data class LocalCapabilityReport(
    val capability: SazehbanLocalCapability,
    val state: LocalCapabilityState,
    /** Local capability reports never depend on a server. */
    val serverRequired: Boolean = false
) {
    val ready: Boolean get() = state == LocalCapabilityState.READY && !serverRequired
}

object SazehbanLocalCapabilityPolicy {
    fun evaluate(
        capability: SazehbanLocalCapability,
        evidence: LocalCapabilityEvidence
    ): LocalCapabilityReport {
        val state = when {
            !evidence.implementationPresent -> LocalCapabilityState.NOT_IMPLEMENTED
            !evidence.runtimeAvailable -> LocalCapabilityState.RUNTIME_MISSING
            evidence.modelRequired && !evidence.modelInstalledAndVerified ->
                LocalCapabilityState.MODEL_REQUIRED
            !evidence.deviceSupported -> LocalCapabilityState.DEVICE_UNSUPPORTED
            evidence.permissionRequired && !evidence.permissionGranted ->
                LocalCapabilityState.PERMISSION_REQUIRED
            !evidence.integrationTestPassed -> LocalCapabilityState.INTEGRATION_PENDING
            !evidence.realOutputVerified -> LocalCapabilityState.OUTPUT_NOT_VERIFIED
            else -> LocalCapabilityState.READY
        }
        return LocalCapabilityReport(capability = capability, state = state)
    }
}
