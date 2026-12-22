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
        val decision = AiProviderRouter.choose(request, adaptersById.values.map { it.descriptor })
        val selected = when (decision) {
            is AiRouteDecision.Allowed -> decision.provider
            is AiRouteDecision.Rejected -> throw IllegalStateException(decision.reasons.joinToString("\n"))
        }
        val adapter = adaptersById[selected.id]
            ?: throw IllegalStateException("موتور انتخاب‌شده به اجراکننده متصل نیست.")
        return adapter.execute(prompt)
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
        estimatedCostMicros = 0L,
        priority = 10
    )
) : AiProviderAdapter {
    override suspend fun execute(prompt: String): String =
        OpenAiCompatibleClient.ask(config, apiKey, prompt)
}
