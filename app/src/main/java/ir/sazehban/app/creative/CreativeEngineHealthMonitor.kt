package ir.sazehban.app.creative

import kotlin.math.sqrt

/**
 * Aggregate-only persistence contract. Implementations must never store prompts,
 * user payloads, generated media bytes or output references.
 */
interface CreativeEngineHealthStore {
    fun load(): List<CreativeEngineHealthSnapshot>
    fun save(snapshot: CreativeEngineHealthSnapshot)
    fun delete(engineId: String)
}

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

/**
 * Thread-safe health telemetry. Durable storage is best-effort so a telemetry
 * outage can never turn a successful media generation into an engine failure.
 * Only aggregate counters, durations and quality scores are retained.
 */
class CreativeEngineHealthMonitor(
    private val store: CreativeEngineHealthStore? = null
) {
    private data class MutableStats(
        var attempts: Long = 0,
        var successes: Long = 0,
        var failures: Long = 0,
        var averageLatencyMs: Double = 0.0,
        var averageQuality: Double = 0.0
    )

    private val lock = Any()
    private val stats = linkedMapOf<String, MutableStats>()

    init {
        // Store implementations used here must be initialized off the Android
        // main thread. The orchestrator itself is a blocking background worker.
        runCatching { store?.load().orEmpty() }.getOrDefault(emptyList()).forEach { saved ->
            if (saved.engineId.isNotBlank() && saved.attempts >= 0L &&
                saved.successes >= 0L && saved.failures >= 0L &&
                saved.successes + saved.failures == saved.attempts &&
                saved.averageLatencyMs.isFinite() && saved.averageLatencyMs >= 0.0 &&
                saved.averageQuality.isFinite() && saved.averageQuality in 0.0..100.0
            ) {
                stats[saved.engineId] = MutableStats(
                    attempts = saved.attempts,
                    successes = saved.successes,
                    failures = saved.failures,
                    averageLatencyMs = saved.averageLatencyMs,
                    averageQuality = saved.averageQuality
                )
            }
        }
    }

    fun recordSuccess(engineId: String, latencyMs: Long, qualityScore: Int) {
        require(engineId.isNotBlank() && engineId.length <= 128)
        require(latencyMs >= 0L)
        require(qualityScore in 0..100)
        synchronized(lock) {
            val value = stats.getOrPut(engineId) { MutableStats() }
            value.attempts++
            value.successes++
            value.averageLatencyMs = ewma(value.averageLatencyMs, latencyMs.toDouble(), value.attempts)
            value.averageQuality = ewma(value.averageQuality, qualityScore.toDouble(), value.successes)
            persistBestEffort(engineId, value)
        }
    }

    fun recordFailure(engineId: String, latencyMs: Long) {
        require(engineId.isNotBlank())
        require(latencyMs >= 0L)
        synchronized(lock) {
            val value = stats.getOrPut(engineId) { MutableStats() }
            value.attempts++
            value.failures++
            value.averageLatencyMs = ewma(value.averageLatencyMs, latencyMs.toDouble(), value.attempts)
            persistBestEffort(engineId, value)
        }
    }

    fun snapshot(): List<CreativeEngineHealthSnapshot> = synchronized(lock) {
        stats.map { (id, value) -> toSnapshot(id, value) }
            .sortedWith(compareByDescending<CreativeEngineHealthSnapshot> { it.recommendationScore }
                .thenBy { it.engineId })
    }

    fun reset(engineId: String): Boolean = synchronized(lock) {
        val removed = stats.remove(engineId) != null
        if (removed) runCatching { store?.delete(engineId) }
        removed
    }

    private fun persistBestEffort(engineId: String, value: MutableStats) {
        runCatching { store?.save(toSnapshot(engineId, value)) }
    }

    private fun toSnapshot(id: String, value: MutableStats): CreativeEngineHealthSnapshot {
        val rate = if (value.attempts == 0L) 0.0 else value.successes.toDouble() / value.attempts
        // Wilson lower confidence bound avoids over-ranking engines with only
        // one or two lucky successes. Raw successRate remains available for display.
        val n = value.attempts.toDouble()
        val z = 1.96
        val zSquared = z * z
        val wilsonLower = if (n <= 0.0) 0.0 else {
            val p = rate
            val denominator = 1.0 + zSquared / n
            val center = p + zSquared / (2.0 * n)
            val margin = z * sqrt((p * (1.0 - p) / n) + (zSquared / (4.0 * n * n)))
            ((center - margin) / denominator).coerceIn(0.0, 1.0)
        }
        val score = (wilsonLower * 70.0) +
            ((value.averageQuality / 100.0) * 25.0) +
            (5_000.0 / (5_000.0 + value.averageLatencyMs.coerceAtLeast(0.0)))
        return CreativeEngineHealthSnapshot(
            engineId = id,
            attempts = value.attempts,
            successes = value.successes,
            failures = value.failures,
            averageLatencyMs = value.averageLatencyMs,
            averageQuality = value.averageQuality,
            successRate = rate,
            recommendationScore = score
        )
    }

    private fun ewma(previous: Double, sample: Double, sampleCount: Long): Double =
        if (sampleCount <= 1L) sample else previous * 0.8 + sample * 0.2
}
