package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SazehbanLocalModelCatalogTest {
    @Test
    fun acceptsOnlyTheCuratedModelArtifactAndExpectedSizeRange() {
        assertTrue(
            SazehbanLocalModelCatalog.isCandidate(
                SazehbanLocalModelCatalog.FILE_NAME,
                328_000_000L
            )
        )
        assertFalse(
            SazehbanLocalModelCatalog.isCandidate(
                "unknown.litertlm",
                328_000_000L
            )
        )
        assertFalse(
            SazehbanLocalModelCatalog.isCandidate(
                SazehbanLocalModelCatalog.FILE_NAME,
                12_000L
            )
        )
    }

    @Test
    fun modelIsNotBundledAndHasAnOpenLicense() {
        assertTrue(SazehbanLocalModelCatalog.MODEL_CARD_URL.startsWith("https://huggingface.co/"))
        assertTrue(SazehbanLocalModelCatalog.LICENSE == "Apache-2.0")
        assertTrue(SazehbanLocalModelCatalog.MAX_FILE_BYTES < 500_000_000L)
    }
}
