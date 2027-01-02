package ir.sazehban.app.creative

/**
 * Deterministic logical GPU-budget partitioning for cooperating engine adapters.
 *
 * Units are scheduler tokens, NOT measured GPU cores, memory, or guaranteed
 * hardware concurrency. A device/backend adapter must translate a granted
 * partition into supported API work and may serialize kernels on a single queue.
 */
data class CreativeGpuPartitionRequest(
    val engineId: String,
    val minimumUnits: Int = 1,
    val preferredUnits: Int,
    val weight: Int = 1,
    val priority: Int = 100
) {
    fun validate(totalUnits: Int) {
        require(engineId.matches(Regex("[A-Za-z0-9._:-]{1,128}")))
        require(minimumUnits >= 0 && preferredUnits >= minimumUnits)
        require(preferredUnits <= totalUnits)
        require(weight in 1..10_000)
        require(priority in 0..10_000)
    }
}

data class CreativeGpuPartition(
    val engineId: String,
    val grantedUnits: Int,
    val preferredUnits: Int,
    val weight: Int,
    val priority: Int
)

data class CreativeGpuPartitionPlan(
    val totalUnits: Int,
    val partitions: List<CreativeGpuPartition>
) {
    val allocatedUnits: Int get() = partitions.sumOf { it.grantedUnits }
    val unusedUnits: Int get() = totalUnits - allocatedUnits
}

/**
 * Allocates a finite logical GPU budget with minimum guarantees and weighted
 * progressive filling. Higher-priority requests receive the first remainder;
 * within a priority tier, each round distributes one unit per weight quantum
 * until preferred capacity or the global budget is exhausted.
 */
object CreativeGpuPartitionPlanner {
    fun plan(totalUnits: Int, requests: List<CreativeGpuPartitionRequest>): CreativeGpuPartitionPlan {
        require(totalUnits in 0..1_000_000)
        require(requests.size <= 256)
        require(requests.map { it.engineId }.distinct().size == requests.size) {
            "شناسه موتور در تقسیم بودجه GPU تکراری است."
        }
        requests.forEach { it.validate(totalUnits) }
        val minimumTotal = requests.sumOf { it.minimumUnits.toLong() }
        require(minimumTotal <= totalUnits.toLong()) {
            "حداقل بودجه درخواستی موتورها از ظرفیت منطقی GPU بیشتر است."
        }

        val grants = requests.associate { it.engineId to it.minimumUnits }.toMutableMap()
        var remaining = totalUnits - minimumTotal.toInt()
        val tiers = requests.groupBy { it.priority }.toSortedMap()
        for ((_, tier) in tiers) {
            while (remaining > 0) {
                val eligible = tier.filter { grants.getValue(it.engineId) < it.preferredUnits }
                if (eligible.isEmpty()) break
                val totalWeight = eligible.sumOf { it.weight.toLong() }
                val roundBudget = remaining
                val shares = eligible.map { request ->
                    val numerator = roundBudget.toLong() * request.weight
                    val base = (numerator / totalWeight).toInt()
                    val remainder = numerator % totalWeight
                    Triple(request, base, remainder)
                }.sortedWith(
                    compareByDescending<Triple<CreativeGpuPartitionRequest, Int, Long>> { it.third }
                        .thenBy { it.first.engineId }
                )
                var progressed = false
                for ((request, baseShare, _) in shares) {
                    if (remaining == 0) break
                    val add = minOf(
                        remaining,
                        request.preferredUnits - grants.getValue(request.engineId),
                        baseShare
                    )
                    if (add > 0) {
                        grants[request.engineId] = grants.getValue(request.engineId) + add
                        remaining -= add
                        progressed = true
                    }
                }
                // Distribute rounding leftovers one unit at a time by largest
                // fractional remainder, while respecting each preferred cap.
                if (remaining > 0) {
                    for ((request, _, _) in shares) {
                        if (remaining == 0) break
                        if (grants.getValue(request.engineId) < request.preferredUnits) {
                            grants[request.engineId] = grants.getValue(request.engineId) + 1
                            remaining--
                            progressed = true
                        }
                    }
                }
                if (!progressed) break
            }
        }
        return CreativeGpuPartitionPlan(
            totalUnits = totalUnits,
            partitions = requests.sortedBy { it.engineId }.map {
                CreativeGpuPartition(
                    engineId = it.engineId,
                    grantedUnits = grants.getValue(it.engineId),
                    preferredUnits = it.preferredUnits,
                    weight = it.weight,
                    priority = it.priority
                )
            }
        )
    }
}
