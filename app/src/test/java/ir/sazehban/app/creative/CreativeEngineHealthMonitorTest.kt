package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeEngineHealthMonitorTest {
    @Test fun aggregatesOutcomesWithoutRecordingPayloads() {
        val monitor = CreativeEngineHealthMonitor()
        monitor.recordSuccess("local-image", 120, 92)
        monitor.recordSuccess("local-image", 180, 88)
        monitor.recordFailure("local-image", 500)

        val stats = monitor.snapshot().single()
        assertEquals("local-image", stats.engineId)
        assertEquals(3L, stats.attempts)
        assertEquals(2L, stats.successes)
        assertEquals(1L, stats.failures)
        assertTrue(stats.successRate > 0.66 && stats.successRate < 0.67)
        assertTrue(stats.averageLatencyMs > 0.0)
        assertTrue(stats.averageQuality in 0.0..100.0)
        assertTrue(stats.recommendationScore in 0.0..100.0)
    }

    @Test fun recommendationsAreDeterministicAndResetIsScoped() {
        val monitor = CreativeEngineHealthMonitor()
        monitor.recordSuccess("fast-good", 80, 95)
        monitor.recordFailure("slow-unreliable", 4_000)
        monitor.recordFailure("slow-unreliable", 4_000)

        assertEquals("fast-good", monitor.snapshot().first().engineId)
        assertTrue(monitor.reset("slow-unreliable"))
        assertFalse(monitor.reset("slow-unreliable"))
        assertEquals(listOf("fast-good"), monitor.snapshot().map { it.engineId })
    }

    @Test fun latencyAverageIncludesFailuresBeforeSuccess() {
        val monitor = CreativeEngineHealthMonitor()
        monitor.recordFailure("provider", 500)
        monitor.recordSuccess("provider", 100, 90)

        val stats = monitor.snapshot().single()
        assertEquals(2L, stats.attempts)
        assertEquals(1L, stats.failures)
        assertEquals(1L, stats.successes)
        assertEquals(420.0, stats.averageLatencyMs, 0.001)
        assertEquals(90.0, stats.averageQuality, 0.001)
    }

    @Test fun rejectsInvalidMeasurements() {
        val monitor = CreativeEngineHealthMonitor()
        try {
            monitor.recordSuccess("image", -1, 90)
            fail("negative latency must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            monitor.recordSuccess("image", 1, 101)
            fail("quality above 100 must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertTrue(monitor.snapshot().isEmpty())
    }
}
