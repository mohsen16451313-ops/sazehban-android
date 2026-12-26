package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SazehbanLocalCapabilityPolicyTest {
    private fun evidence(
        implementation: Boolean = true,
        runtime: Boolean = true,
        modelRequired: Boolean = false,
        modelInstalled: Boolean = false,
        deviceSupported: Boolean = true,
        permissionRequired: Boolean = false,
        permissionGranted: Boolean = true,
        integrationPassed: Boolean = true,
        outputVerified: Boolean = true
    ) = LocalCapabilityEvidence(
        implementationPresent = implementation,
        runtimeAvailable = runtime,
        modelRequired = modelRequired,
        modelInstalledAndVerified = modelInstalled,
        deviceSupported = deviceSupported,
        permissionRequired = permissionRequired,
        permissionGranted = permissionGranted,
        integrationTestPassed = integrationPassed,
        realOutputVerified = outputVerified
    )

    @Test
    fun readyRequiresARealVerifiedLocalOutput() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.IMAGE_GENERATION,
            evidence(modelRequired = true, modelInstalled = true)
        )
        assertEquals(LocalCapabilityState.READY, report.state)
        assertTrue(report.ready)
        assertFalse(report.serverRequired)
    }

    @Test
    fun aBackendEndpointOrScreenCannotReplaceLocalImplementation() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.VIDEO_GENERATION,
            evidence(implementation = false)
        )
        assertEquals(LocalCapabilityState.NOT_IMPLEMENTED, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun modelMustBeInstalledAndVerified() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.CHAT_GENERATION,
            evidence(modelRequired = true, modelInstalled = false)
        )
        assertEquals(LocalCapabilityState.MODEL_REQUIRED, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun unsupportedDeviceNeverReportsReady() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.IMAGE_GENERATION,
            evidence(modelRequired = true, modelInstalled = true, deviceSupported = false)
        )
        assertEquals(LocalCapabilityState.DEVICE_UNSUPPORTED, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun permissionMustBeGrantedWhenRequired() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.SPEECH_RECOGNITION,
            evidence(permissionRequired = true, permissionGranted = false)
        )
        assertEquals(LocalCapabilityState.PERMISSION_REQUIRED, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun integrationMustPassBeforeOutputVerification() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.GIF_CREATION,
            evidence(integrationPassed = false, outputVerified = false)
        )
        assertEquals(LocalCapabilityState.INTEGRATION_PENDING, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun missingRealArtifactNeverReportsReady() {
        val report = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.VIDEO_EDITING,
            evidence(outputVerified = false)
        )
        assertEquals(LocalCapabilityState.OUTPUT_NOT_VERIFIED, report.state)
        assertFalse(report.ready)
    }

    @Test
    fun missingRuntimeAndImplementationHaveDistinctStates() {
        val noRuntime = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.OCR,
            evidence(runtime = false)
        )
        val noImplementation = SazehbanLocalCapabilityPolicy.evaluate(
            SazehbanLocalCapability.OCR,
            evidence(implementation = false)
        )
        assertEquals(LocalCapabilityState.RUNTIME_MISSING, noRuntime.state)
        assertEquals(LocalCapabilityState.NOT_IMPLEMENTED, noImplementation.state)
    }
}
