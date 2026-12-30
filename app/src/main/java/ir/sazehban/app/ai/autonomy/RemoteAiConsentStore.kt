package ir.sazehban.app.ai.autonomy

import android.content.Context

/** Persistent, default-deny consent for eligible public prompts sent to remote AI. */
class RemoteAiConsentStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    fun isGranted(): Boolean = preferences.getBoolean(KEY_GRANTED, false)

    /** Returns false if Android could not persist the user's choice. */
    fun setGranted(granted: Boolean): Boolean =
        preferences.edit().putBoolean(KEY_GRANTED, granted).commit()

    companion object {
        private const val PREFERENCES_NAME = "sazehban_remote_ai_consent"
        private const val KEY_GRANTED = "remote_ai_consent_granted"
    }
}

/**
 * The supported authorization entry point for future remote-AI callers.
 * Persisted consent is checked independently from per-request selection.
 */
object RemoteAiExecutionGate {
    fun decide(
        request: AutonomyRequest,
        persistedConsentGranted: Boolean
    ): AutonomyDecision = SazehbanAutonomyPolicy.decide(
        request.copy(
            remoteConsentGranted = request.remoteConsentGranted && persistedConsentGranted
        )
    )
}
