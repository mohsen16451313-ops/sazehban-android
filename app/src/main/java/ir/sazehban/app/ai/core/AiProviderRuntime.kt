package ir.sazehban.app.ai.core

import ir.sazehban.app.ai.AiEndpointConfig
import ir.sazehban.app.ai.OpenAiCompatibleClient

/**
 * Runtime bridge between policy routing and executable provider adapters.
 * Descriptors are never treated as executable providers by themselves.
 */
interface AiProviderAdapter {
    val descriptor: AiProviderDescriptor
    suspend fun execute(prompt: String): String
}

class AiProviderRuntime(adapters: List<AiProviderAdapter>) {
    private val adaptersById: Map<String, AiProviderAdapter>

    init {
        require(adapters.map { it.descriptor.id }.distinct().size == adapters.size) {
            "شناسه موتورهای هوش مصنوعی باید یکتا باشد."
        }
        adaptersById = adapters.associateBy { it.descriptor.id }
    }

    suspend fun execute(request: AiTaskRequest, prompt: String): String {
        require(prompt.isNotBlank()) { "متن درخواست خالی است." }
        val remaining = adaptersById.values.toMutableList()
        val failures = mutableListOf<String>()
        while (remaining.isNotEmpty()) {
            val decision = AiProviderRouter.choose(request, remaining.map { it.descriptor })
            val selected = when (decision) {
                is AiRouteDecision.Allowed -> decision.provider
                is AiRouteDecision.Rejected -> {
                    val detail = (failures + decision.reasons).distinct().joinToString("\n")
                    throw IllegalStateException(detail)
                }
            }
            val adapter = remaining.firstOrNull { it.descriptor.id == selected.id }
                ?: throw IllegalStateException("موتور انتخاب‌شده به اجراکننده متصل نیست.")
            try {
                val result = adapter.execute(prompt).trim()
                check(result.isNotBlank()) { "موتور ${selected.displayName} پاسخ خالی برگرداند." }
                return result
            } catch (error: Exception) {
                failures += "${selected.displayName}: ${error.message ?: "خطای نامشخص"}"
                remaining.removeAll { it.descriptor.id == selected.id }
            }
        }
        throw IllegalStateException(
            failures.ifEmpty { listOf("هیچ موتور سازگاری برای این درخواست فعال نیست.") }.joinToString("\n")
        )
    }
}

/** Real OpenAI-compatible chat adapter; API credentials remain outside source control. */
class OpenAiCompatibleChatAdapter(
    private val config: AiEndpointConfig,
    private val apiKey: String,
    override val descriptor: AiProviderDescriptor = AiProviderDescriptor(
        id = "openai-compatible-chat",
        displayName = "سرویس گفت‌وگوی سازگار با OpenAI",
        mode = AiExecutionMode.REMOTE,
        capabilities = setOf(AiCapability.CHAT),
        estimatedCostMicros = null,
        priority = 10
    )
) : AiProviderAdapter {
    override suspend fun execute(prompt: String): String =
        OpenAiCompatibleClient.ask(config, apiKey, prompt)
}
