package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersianSpeechTextNormalizerTest {
    @Test fun normalizesArabicLettersAndRemovesDirectionalControls() {
        val result = PersianSpeechTextNormalizer.normalize("كِتاب يَكی\u200f است")
        assertEquals("کِتاب یَکی است", result)
    }

    @Test fun normalizesSpacingAroundPersianPunctuation() {
        val result = PersianSpeechTextNormalizer.normalize("سلام   ،   خوبی ؟  ")
        assertEquals("سلام، خوبی؟", result)
    }

    @Test fun keepsPersianZeroWidthNonJoiner() {
        val result = PersianSpeechTextNormalizer.normalize("می‌روم")
        assertEquals("می‌روم", result)
    }

    @Test fun rejectsEmptySpeechTextAtRuntimeBoundary() {
        assertTrue(PersianSpeechTextNormalizer.normalize("   ").isEmpty())
    }
}
