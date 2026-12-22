package ir.sazehban.app.ai.local

import ir.sazehban.app.ai.core.AiCapability
import ir.sazehban.app.ai.core.AiDataClass
import ir.sazehban.app.ai.core.AiExecutionMode
import ir.sazehban.app.ai.core.AiProviderAdapter
import ir.sazehban.app.ai.core.AiProviderDescriptor

/** Executes text tasks locally; it never uploads prompts or project records. */
class LocalGeminiNanoAdapter(
    private val engine: LocalGeminiNanoEngine
) : AiProviderAdapter {
    override val descriptor = AiProviderDescriptor(
        id = "android-gemini-nano-local",
        displayName = "Gemini Nano روی دستگاه",
        mode = AiExecutionMode.ON_DEVICE,
        capabilities = setOf(AiCapability.CHAT, AiCapability.SUMMARIZE),
        estimatedCostMicros = 0L,
        priority = 100
    )

    override suspend fun execute(prompt: String): String = engine.generate(prompt)
}
