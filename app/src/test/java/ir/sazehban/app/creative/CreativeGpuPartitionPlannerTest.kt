package ir.sazehban.app.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeGpuPartitionPlannerTest {
    @Test
    fun neverAllocatesMoreThanLogicalBudgetAndHonorsMinimums() {
        val plan = CreativeGpuPartitionPlanner.plan(
            totalUnits = 12,
            requests = listOf(
                CreativeGpuPartitionRequest("image", minimumUnits = 2, preferredUnits = 8, weight = 2),
                CreativeGpuPartitionRequest("upscale", minimumUnits = 1, preferredUnits = 8, weight = 1),
                CreativeGpuPartitionRequest("vision", minimumUnits = 1, preferredUnits = 4, weight = 1)
            )
        )
        assertTrue(plan.allocatedUnits <= 12)
        assertEquals(12, plan.allocatedUnits)
        assertTrue(plan.partitions.all { it.grantedUnits >= 1 })
    }

    @Test
    fun higherPriorityTierIsFilledBeforeLowerPriorityTier() {
        val plan = CreativeGpuPartitionPlanner.plan(
            totalUnits = 5,
            requests = listOf(
                CreativeGpuPartitionRequest("low", minimumUnits = 0, preferredUnits = 5, priority = 20),
                CreativeGpuPartitionRequest("high", minimumUnits = 0, preferredUnits = 3, priority = 10)
            )
        )
        val grants = plan.partitions.associate { it.engineId to it.grantedUnits }
        assertEquals(3, grants["high"])
        assertEquals(2, grants["low"])
    }

    @Test
    fun rejectsImpossibleMinimumAndDuplicateEngineIds() {
        try {
            CreativeGpuPartitionPlanner.plan(
                2,
                listOf(
                    CreativeGpuPartitionRequest("a", minimumUnits = 2, preferredUnits = 2),
                    CreativeGpuPartitionRequest("b", minimumUnits = 1, preferredUnits = 2)
                )
            )
            throw AssertionError("impossible budget should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        try {
            CreativeGpuPartitionPlanner.plan(
                2,
                listOf(
                    CreativeGpuPartitionRequest("same", preferredUnits = 1),
                    CreativeGpuPartitionRequest("same", preferredUnits = 1)
                )
            )
            throw AssertionError("duplicate engines should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun unusedBudgetRemainsUnusedWhenAllEnginesReachTheirCaps() {
        val plan = CreativeGpuPartitionPlanner.plan(
            10,
            listOf(CreativeGpuPartitionRequest("small", preferredUnits = 2))
        )
        assertEquals(2, plan.allocatedUnits)
        assertEquals(8, plan.unusedUnits)
    }
}
