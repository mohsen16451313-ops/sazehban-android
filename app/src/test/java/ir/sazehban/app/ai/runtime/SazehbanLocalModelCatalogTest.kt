package ir.sazehban.app.ai.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SazehbanLocalModelCatalogTest {
    @Test
    fun acceptsTheCuratedSmallAndMediumModelsOnly() {
        val small = SazehbanLocalModelCatalog.findCandidate(
            "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", 328_000_000L
        )
        val medium = SazehbanLocalModelCatalog.findCandidate(
            "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", 932_000_000L
        )
        assertNotNull(small)
        assertNotNull(medium)
        assertEquals("qwen3-0.6b-int4", small?.id)
        assertEquals("qwen3-1.7b-int4", medium?.id)
    }

    @Test
    fun rejectsUnknownFilesAndIncorrectSizes() {
        assertFalse(SazehbanLocalModelCatalog.findCandidate("unknown.litertlm", 328_000_000L) != null)
        assertFalse(
            SazehbanLocalModelCatalog.findCandidate(
                "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", 12_000L
            ) != null
        )
    }

    @Test
    fun largerModelRequiresMoreMemory() {
        val small = SazehbanLocalModelCatalog.models[0]
        val medium = SazehbanLocalModelCatalog.models[1]
        assertTrue(medium.minRecommendedRamBytes > small.minRecommendedRamBytes)
        assertTrue(medium.minAvailableRamBytes > small.minAvailableRamBytes)
    }

    @Test
    fun modelCardsUseTheOfficialHubAndOpenLicense() {
        assertTrue(SazehbanLocalModelCatalog.models.all { it.modelCardUrl.startsWith("https://huggingface.co/") })
        assertTrue(SazehbanLocalModelCatalog.models.all { it.license == "Apache-2.0" })
    }
}
