package ir.sazehban.app.ai.research

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes periodic and manual research refreshes in the app's default process.
 * WorkManager workers use the same process unless an explicit remote process is configured.
 */
internal object AiResearchExecutionGate {
    private val mutex = Mutex()

    suspend fun <T> runExclusive(block: suspend () -> T): T = mutex.withLock { block() }
}
