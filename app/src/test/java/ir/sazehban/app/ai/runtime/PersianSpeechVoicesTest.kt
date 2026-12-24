package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersianSpeechVoicesTest {
    @Test fun exposesFiveDistinctPersianVoiceModels() {
        assertEquals(5, PersianSpeechVoices.all.size)
        assertEquals(5, PersianSpeechVoices.all.map { it.id }.toSet().size)
        assertEquals(5, PersianSpeechVoices.all.map { it.modelFileName }.toSet().size)
    }

    @Test fun defaultsToAmirAndFallsBackForUnknownVoice() {
        assertEquals("amir", PersianSpeechVoices.find(PersianSpeechVoices.DEFAULT_ID).id)
        assertEquals("amir", PersianSpeechVoices.find("unknown").id)
    }

    @Test fun everyModelUsesExpectedPersianVitsFilename() {
        assertTrue(PersianSpeechVoices.all.all {
            it.modelFileName.startsWith("fa_IR-") && it.modelFileName.endsWith("-medium.onnx")
        })
        assertNotEquals(
            PersianSpeechVoices.find("amir").modelFileName,
            PersianSpeechVoices.find("ganji").modelFileName
        )
    }
}
