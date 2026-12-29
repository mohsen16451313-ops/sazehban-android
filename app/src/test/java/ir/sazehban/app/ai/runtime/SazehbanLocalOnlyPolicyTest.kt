package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertFalse
import org.junit.Test

class SazehbanLocalOnlyPolicyTest {
    @Test
    fun remoteInferenceRemainsDisabledEvenWhenRemoteConnectionIsConfigured() {
        assertFalse(SazehbanLocalOnlyPolicy.shouldUseRemoteGeneration(remoteConnectionConfigured = true))
    }

    @Test
    fun remoteInferenceIsDisabledWhenNoConnectionExists() {
        assertFalse(SazehbanLocalOnlyPolicy.shouldUseRemoteGeneration(remoteConnectionConfigured = false))
    }
}
