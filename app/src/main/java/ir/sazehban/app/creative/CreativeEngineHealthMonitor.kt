package ir.sazehban.app.creative

/**
 * In-process, privacy-preserving execution telemetry.
 *
 * Only aggregate counters, durations and quality scores are retained; task
 * payloads, prompts, output references and user content are never recorded.
 * The monitor recommends candidates but never mutates registry state.
 */
data class CreativeEngineHealthSnapshot(
    val engineId: String,
    val attempts: Long,
    val successes: Long,
    val failures: Long,
    val averageLatencyMs: Double,
    val averageQuality: Double,
    val successRate: Double,
    val recommendationScore: Double
)

class CreativeEngineHealthMonitor {
    private data class MutableStats(
        var attempts: Long = 0,
        var successes: Long = 0,
        var failures: Long = 0,
        var averageLatencyMs: Double = 0.0,
        var averageQuality: Double = 0.0
    )

    private val lock = Any()
    private val stats = linkedMapOf<String, MutableStats>()

    fun recordSuccess(engineId: String, latencyMs: Long, qualityScore: Int) {
        require(engineId.isNotBlank())
        require(latencyMs >= 0L)
        require(qualityScore in 0..100)
        synchronized(lock) {
            val value = stats.getOrPut(engineId) { MutableStats() }
            value.attempts++
            value.successes++
            value.averageLatencyMs = ewma(value.averageLatencyMs, latencyMs.toDouble(), value.successes)
            value.averageQuality = ewma(value.averageQuality, qualityScore.toDouble(), value.successes)
        }
    }

    fun recordFailure(engineId: String, latencyMs: Long) {
        require(engineId.isNotBlank())
        require(latencyMs >= 0L)
        synchronized(lock) {
            val value = stats.getOrPut(engineId) { MutableStats() }
            value.attempts++
            value.failures++
            // Failures contribute to latency, but never fabricate a quality score.
            value.averageLatencyMs = ewma(value.averageLatencyMs, latencyMs.toDouble(), value.attempts)
        }
    }

    fun snapshot(): List<CreativeEngineHealthSnapshot> = synchronized(lock) {
        stats.map { (id, value) ->
            val rate = if (value.attempts == 0L) 0.0 else value.successes.toDouble() / value.attempts
            val score = (rate * 70.0) +
                ((value.averageQuality / 100.0) * 25.0) +
                (5_000.0 / (5_000.0 + value.averageLatencyMs.coerceAtLeast(0.0)))
            CreativeEngineHealthSnapshot(
                engineId = id,
                attempts = value.attempts,
                successes = value.successes,
                failures = value.failures,
                averageLatencyMs = value.averageLatencyMs,
                averageQuality = value.averageQuality,
                successRate = rate,
                recommendationScore = score
            )
        }.sortedWith(compareByDescending<CreativeEngineHealthSnapshot> { it.recommendationScore }
            .thenBy { it.engineId })
    }

    fun reset(engineId: String): Boolean = synchronized(lock) { stats.remove(engineId) != null }

    private fun ewma(previous: Double, sample: Double, sampleCount: Long): Double =
        if (sampleCount <= 1L) sample else previous * 0.8 + sample * 0.2
}
