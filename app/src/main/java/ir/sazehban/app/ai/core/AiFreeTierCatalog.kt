package ir.sazehban.app.ai.core

import ir.sazehban.app.ai.AiEndpointConfig
import java.net.URL

/**
 * Strict allow-list for remote models whose official pricing currently lists
 * zero-cost inference on the provider's Free Tier. This cannot detect the
 * billing tier attached to a user's API project; the user must verify it.
 */
object AiFreeTierCatalog {
    private const val GEMINI_OPENAI_BASE = "https://generativelanguage.googleapis.com/v1beta/openai"
    private val freeGeminiModels = setOf("gemini-3.5-flash-lite")

    fun isVerifiedFreeTierConfiguration(config: AiEndpointConfig): Boolean {
        val normalized = config.baseUrl.trim().trimEnd('/')
        val model = config.model.trim().lowercase()
        if (model !in freeGeminiModels) return false
        val parsed = runCatching { URL(normalized) }.getOrNull() ?: return false
        return parsed.protocol.equals("https", ignoreCase = true) &&
            parsed.host.equals("generativelanguage.googleapis.com", ignoreCase = true) &&
            parsed.path.trimEnd('/') == URL(GEMINI_OPENAI_BASE).path
    }

    fun recommendedBaseUrl(): String = GEMINI_OPENAI_BASE
    fun recommendedModel(): String = "gemini-3.5-flash-lite"
}
