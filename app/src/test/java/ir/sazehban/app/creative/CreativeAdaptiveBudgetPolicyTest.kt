package ir.sazehban.app.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeAdaptiveBudgetPolicyTest {
    @Test
    fun lowRamDeviceUsesConservativeParallelAndMemoryBudget() {
        val budget = CreativeAdaptiveBudgetPolicy.forDevice(
            availableProcessors = 8,
            memoryClassMb = 256,
            lowRamDevice = true
        )
        assertEquals(2, budget.maxParallelTasks)
        assertEquals(4, budget.cpuUnits)
        assertEquals(192, budget.ramMb)
        assertEquals(1, budget.gpuUnits)
        assertEquals(1, budget.networkSlots)
    }

    @Test
    fun regularDeviceBudgetIsBoundedAndScalesWithReportedResources() {
        val budget = CreativeAdaptiveBudgetPolicy.forDevice(
            availableProcessors = 8,
            memoryClassMb = 512,
            lowRamDevice = false
        )
        assertEquals(4, budget.maxParallelTasks)
        assertEquals(8, budget.cpuUnits)
        assertEquals(192, budget.ramMb)
        assertEquals(1, budget.gpuUnits)
        assertEquals(2, budget.networkSlots)
        assertTrue(budget.ramMb <= 1_536)
    }

    @Test
    fun invalidDeviceProfilesAreRejected() {
        try {
            CreativeAdaptiveBudgetPolicy.forDevice(0, 512, false)
            throw AssertionError("zero processors must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            CreativeAdaptiveBudgetPolicy.forDevice(4, 127, false)
            throw AssertionError("invalid memory class must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
