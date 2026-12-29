package ir.sazehban.app.ai.runtime

/**
 * Product acceptance rule: all assistant inference and media generation must
 * remain on-device. A configured remote connection must never enable a silent
 * cloud fallback. Remote sync/administrative APIs are separate capabilities.
 */
object SazehbanLocalOnlyPolicy {
    const val REMOTE_GENERATION_ALLOWED: Boolean = false

    fun shouldUseRemoteGeneration(remoteConnectionConfigured: Boolean): Boolean =
        REMOTE_GENERATION_ALLOWED && remoteConnectionConfigured
}
