package ir.sazehban.app.ai.runtime

/**
 * Remote inference is permitted only after an explicit, authenticated,
 * user-enabled organization connection. There is no silent cloud fallback.
 */
object SazehbanLocalOnlyPolicy {
    const val REMOTE_GENERATION_ALLOWED: Boolean = true

    fun shouldUseRemoteGeneration(remoteConnectionConfigured: Boolean): Boolean =
        REMOTE_GENERATION_ALLOWED && remoteConnectionConfigured
}
