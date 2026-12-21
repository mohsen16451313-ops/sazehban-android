package ir.sazehban.app

import org.junit.Assert.*
import org.junit.Test

class ProjectHealthEngineTest {
    private fun sample() = ProjectMonitorSnapshot(
        "p-1", "پروژه آزمایشی", 1_800_000_000_000L, 1_000_000L, 1_100_000L, 700_000L,
        2, 1, 1, 1, 1, 15, 1, 12, 1, 1
    )
    @Test fun detectsRisksAcrossDomains() {
        val r = ProjectHealthEngine.analyze(sample())
        assertTrue(r.findings.any { it.code == "BUDGET_COMMITMENT_OVER" })
        assertTrue(r.findings.any { it.code == "UNKNOWN_DEVICE_ACTIVE" })
        assertTrue(r.findings.any { it.code == "SYNC_CONFLICT_UNRESOLVED" })
        assertTrue(r.criticalCount >= 2)
        assertTrue(r.score in 0..100)
    }
    @Test fun cleanProjectHasPerfectScore() {
        val s = ProjectMonitorSnapshot("p-2", "پاک", 1_800_000_000_000L, 5_000_000L, 1_000_000L)
        val r = ProjectHealthEngine.analyze(s)
        assertEquals(100, r.score)
        assertTrue(r.findings.isEmpty())
    }
    @Test fun rejectsInvalidProjectIdentity() {
        try {
            ProjectHealthEngine.analyze(sample().copy(projectId = " "))
            fail("Invalid project id must be rejected")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun findingsAlwaysRequireHumanApproval() {
        assertTrue(ProjectHealthEngine.analyze(sample()).findings.all { it.requiresHumanApproval })
    }
}
