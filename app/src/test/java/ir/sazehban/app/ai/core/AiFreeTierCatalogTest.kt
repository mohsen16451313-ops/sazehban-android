package ir.sazehban.app.ai.core

import ir.sazehban.app.ai.AiEndpointConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiFreeTierCatalogTest {
    @Test fun allowsOnlyOfficialGeminiFreeTierEndpointAndModel() {
        assertTrue(
            AiFreeTierCatalog.isVerifiedFreeTierConfiguration(
                AiEndpointConfig(
                    "https://generativelanguage.googleapis.com/v1beta/openai",
                    "gemini-3.5-flash-lite"
                )
            )
        )
    }

    @Test fun rejectsPaidOrUnknownModels() {
        assertFalse(
            AiFreeTierCatalog.isVerifiedFreeTierConfiguration(
                AiEndpointConfig(
                    "https://generativelanguage.googleapis.com/v1beta/openai",
                    "gemini-4-carbon"
                )
            )
        )
    }

    @Test fun rejectsUntrustedHostsEvenWhenModelNameMatches() {
        assertFalse(
            AiFreeTierCatalog.isVerifiedFreeTierConfiguration(
                AiEndpointConfig(
                    "https://example.com/v1beta/openai",
                    "gemini-3.5-flash-lite"
                )
            )
        )
    }

    @Test fun rejectsLookalikePaths() {
        assertFalse(
            AiFreeTierCatalog.isVerifiedFreeTierConfiguration(
                AiEndpointConfig(
                    "https://generativelanguage.googleapis.com/v1beta/openai-proxy",
                    "gemini-3.5-flash-lite"
                )
            )
        )
    }
}
