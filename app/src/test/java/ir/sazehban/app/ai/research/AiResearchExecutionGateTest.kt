package ir.sazehban.app.ai.research

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AiResearchExecutionGateTest {
    @Test
    fun serializesOverlappingRefreshRequests() = runBlocking {
        var active = 0
        var maximumActive = 0
        coroutineScope {
            List(2) {
                async {
                    AiResearchExecutionGate.runExclusive {
                        active += 1
                        maximumActive = maxOf(maximumActive, active)
                        delay(25)
                        active -= 1
                    }
                }
            }.forEach { it.await() }
        }
        assertEquals(1, maximumActive)
    }
}
