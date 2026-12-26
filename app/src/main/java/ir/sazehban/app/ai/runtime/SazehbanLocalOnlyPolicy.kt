package ir.sazehban.app.ai.runtime

/**
 * Product invariant: inference and creative generation must run on-device.
 * Remote services may be used only by separately reviewed, non-essential
 * features (for example an explicitly requested online research action), never
 * as a fallback for chat, image, audio, GIF or video generation.
 */
object SazehbanLocalOnlyPolicy {
    const val REMOTE_GENERATION_ALLOWED: Boolean = false

    fun shouldUseRemoteGeneration(remoteConnectionConfigured: Boolean): Boolean =
        REMOTE_GENERATION_ALLOWED && remoteConnectionConfigured
}
