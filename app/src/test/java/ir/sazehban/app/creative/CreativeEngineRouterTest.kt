package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeEngineRouterTest {
    private val device = CreativeDeviceRuntimeProfile(
        availableRamMb = 4096,
        availableStorageMb = 20_000,
        thermalState = CreativeThermalState.NORMAL,
        batteryPercent = 80,
        charging = false,
        networkAvailable = true
    )
    private val local = CreativeEngineDescriptor(
        engineId = "local-lite", location = CreativeEngineLocation.ON_DEVICE,
        task = CreativeEngineTask.TEXT_TO_VIDEO, installed = true, ready = true,
        licenseApproved = true, requiredRamMb = 2048, requiredStorageMb = 1000,
        maxWidth = 1280, maxHeight = 720, maxDurationSeconds = 10,
        supportedLocales = setOf("fa-IR"), qualityScore = 55
    )
    private val server = CreativeEngineDescriptor(
        engineId = "iran-gpu", location = CreativeEngineLocation.IRAN_RENDER_SERVER,
        task = CreativeEngineTask.TEXT_TO_VIDEO, installed = true, ready = true,
        licenseApproved = true, requiredRamMb = 0, requiredStorageMb = 0,
        maxWidth = 1920, maxHeight = 1080, maxDurationSeconds = 120,
        supportedLocales = setOf("fa-IR", "en-US"), qualityScore = 92
    )
    private fun request(
        privacy: CreativePrivacyMode = CreativePrivacyMode.APPROVED_ASSETS_ONLY,
        approved: Boolean = true,
        network: Boolean = true,
        best: Boolean = false
    ) = CreativeEngineRequest(
        task = CreativeEngineTask.TEXT_TO_VIDEO, width = 1280, height = 720,
        durationSeconds = 8, locale = "fa-IR", privacyMode = privacy,
        serverProcessingApproved = approved, allowNetwork = network,
        preferHighestQuality = best
    )

    @Test fun privateOnlyNeverRoutesToServer() {
        val result = CreativeEngineRouter.select(
            request(privacy = CreativePrivacyMode.PRIVATE_ONLY), device, listOf(local, server)
        )
        assertEquals("local-lite", result.selected?.engineId)
        assertTrue(result.rejectionReasons["iran-gpu"]!!.contains("محرمانه"))
    }

    @Test fun serverRequiresExplicitConsent() {
        val result = CreativeEngineRouter.select(request(approved = false), device, listOf(local, server))
        assertEquals("local-lite", result.selected?.engineId)
        assertTrue(result.rejectionReasons.containsKey("iran-gpu"))
    }

    @Test fun offlineDeviceStillUsesInstalledLocalEngine() {
        val result = CreativeEngineRouter.select(request(network = false), device.copy(networkAvailable = false), listOf(local, server))
        assertEquals("local-lite", result.selected?.engineId)
    }

    @Test fun qualityPreferenceCanSelectApprovedServerEngine() {
        val result = CreativeEngineRouter.select(request(best = true), device, listOf(local, server))
        assertEquals("iran-gpu", result.selected?.engineId)
        assertEquals("local-lite", result.orderedFallbacks.first().engineId)
    }

    @Test fun insufficientRamRejectsLocalModelAndFallsBackToServerOnlyWithConsent() {
        val lowMemory = device.copy(availableRamMb = 512)
        val result = CreativeEngineRouter.select(request(), lowMemory, listOf(local, server))
        assertEquals("iran-gpu", result.selected?.engineId)
        assertTrue(result.rejectionReasons["local-lite"]!!.contains("RAM"))
    }

    @Test fun criticalThermalStateBlocksOnDeviceGeneration() {
        val hot = device.copy(thermalState = CreativeThermalState.CRITICAL)
        val result = CreativeEngineRouter.select(request(), hot, listOf(local, server))
        assertEquals("iran-gpu", result.selected?.engineId)
        assertTrue(result.rejectionReasons.containsKey("local-lite"))
    }

    @Test fun lowBatteryDefersHeavyLocalModel() {
        val lowBattery = device.copy(batteryPercent = 8, charging = false)
        val result = CreativeEngineRouter.select(request(), lowBattery, listOf(local, server))
        assertEquals("iran-gpu", result.selected?.engineId)
        assertTrue(result.rejectionReasons["local-lite"]!!.contains("باتری"))
    }

    @Test fun genericLanguageCapabilityMatchesRegionalLocale() {
        val genericPersian = local.copy(supportedLocales = setOf("fa"))
        val result = CreativeEngineRouter.select(request(), device, listOf(genericPersian))
        assertEquals("local-lite", result.selected?.engineId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOddRenderDimensionsBeforeEngineSelection() {
        CreativeEngineRouter.select(request().copy(width = 1279), device, listOf(local, server))
    }


}
