package ir.sazehban.app.creative

/**
 * Conservative, deterministic baseline for on-device task scheduling.
 *
 * GPU capacity is deliberately one logical admission token: Android CPU/RAM
 * metadata cannot prove physical GPU concurrency or available GPU memory.
 * A future concrete backend may supply a measured capability profile.
 */
object CreativeAdaptiveBudgetPolicy {
    fun forDevice(
        availableProcessors: Int,
        memoryClassMb: Int,
        lowRamDevice: Boolean
    ): CreativeResourceBudget {
        require(availableProcessors >= 1)
        require(memoryClassMb >= 128)

        val cpuUnits = (availableProcessors * 2).coerceIn(2, if (lowRamDevice) 4 else 8)
        val maxParallel = minOf(cpuUnits, if (lowRamDevice) 2 else 4)
        val ramFraction = if (lowRamDevice) 0.20 else 0.30
        val ramBudget = (memoryClassMb * ramFraction).toInt().coerceIn(192, 1_536)
        return CreativeResourceBudget(
            maxParallelTasks = maxParallel,
            cpuUnits = cpuUnits,
            ramMb = ramBudget,
            gpuUnits = 1,
            networkSlots = if (lowRamDevice) 1 else 2
        )
    }
}
