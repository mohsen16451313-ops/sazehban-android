package ir.sazehban.app.ai.core

/**
 * Policy-first capability routing shared by on-device and remote AI adapters.
 * This module deliberately does not contain credentials, network clients, or provider SDKs.
 */
enum class AiCapability {
    CHAT, SUMMARIZE, OCR, SPEECH_TO_TEXT, TEXT_TO_SPEECH,
    IMAGE_GENERATION, VIDEO_GENERATION, AUDIO_GENERATION,
    DOCUMENT_SEARCH, CODE_REVIEW, ESTIMATION
}

enum class AiExecutionMode { ON_DEVICE, REMOTE }
enum class AiDataClass { PUBLIC, PROJECT_INTERNAL, FINANCIAL, PERSONAL, CONFIDENTIAL }

data class AiTaskRequest(
    val taskId: String,
    val capability: AiCapability,
    val dataClass: AiDataClass,
    val requiresOffline: Boolean = false,
    val remoteDataConsent: Boolean = false,
    val maxEstimatedCostMicros: Long? = null,
    val requiresHumanApproval: Boolean = false,
    val humanApproved: Boolean = false,
    val preferredProviderId: String? = null
) {
    init {
        require(taskId.isNotBlank()) { "شناسه درخواست هوش مصنوعی خالی است." }
        require(maxEstimatedCostMicros == null || maxEstimatedCostMicros >= 0L) {
            "سقف هزینه نمی‌تواند منفی باشد."
        }
    }
}

data class AiProviderDescriptor(
    val id: String,
    val displayName: String,
    val mode: AiExecutionMode,
    val capabilities: Set<AiCapability>,
    val enabled: Boolean = true,
    val estimatedCostMicros: Long? = null,
    val priority: Int = 0
) {
    init {
        require(id.isNotBlank()) { "شناسه ارائه‌دهنده خالی است." }
        require(displayName.isNotBlank()) { "نام ارائه‌دهنده خالی است." }
        require(estimatedCostMicros == null || estimatedCostMicros >= 0L) { "هزینه تخمینی نمی‌تواند منفی باشد." }
    }
}

sealed interface AiRouteDecision {
    data class Allowed(
        val provider: AiProviderDescriptor,
        val explanation: String
    ) : AiRouteDecision

    data class Rejected(val reasons: List<String>) : AiRouteDecision
}

/**
 * Deterministic routing: offline and data-protection constraints are hard gates,
 * not preferences that can be overridden by provider ranking.
 */
object AiProviderRouter {
    fun choose(
        request: AiTaskRequest,
        providers: List<AiProviderDescriptor>
    ): AiRouteDecision {
        val eligible = providers.filter { provider ->
            provider.enabled &&
                request.capability in provider.capabilities &&
                (!request.requiresOffline || provider.mode == AiExecutionMode.ON_DEVICE) &&
                (provider.mode != AiExecutionMode.REMOTE || request.remoteDataConsent) &&
                (provider.mode != AiExecutionMode.REMOTE ||
                    request.dataClass !in setOf(AiDataClass.FINANCIAL, AiDataClass.PERSONAL, AiDataClass.CONFIDENTIAL) ||
                    request.humanApproved) &&
                (!request.requiresHumanApproval || request.humanApproved) &&
                (request.maxEstimatedCostMicros == null ||
                    (provider.estimatedCostMicros != null && provider.estimatedCostMicros <= request.maxEstimatedCostMicros))
        }

        if (eligible.isEmpty()) {
            val reasons = buildList {
                if (providers.none { it.enabled && request.capability in it.capabilities }) {
                    add("هیچ موتور فعالی این قابلیت را پشتیبانی نمی‌کند.")
                }
                if (request.requiresOffline && providers.none {
                        it.enabled && request.capability in it.capabilities &&
                            it.mode == AiExecutionMode.ON_DEVICE
                    }) add("برای این درخواست موتور محلی آفلاین موجود نیست.")
                if (!request.remoteDataConsent && providers.any {
                        it.enabled && request.capability in it.capabilities &&
                            it.mode == AiExecutionMode.REMOTE
                    }) add("ارسال داده به سرویس بیرونی بدون رضایت صریح مجاز نیست.")
                if (request.dataClass in setOf(AiDataClass.FINANCIAL, AiDataClass.PERSONAL, AiDataClass.CONFIDENTIAL) &&
                    !request.humanApproved && providers.any {
                        it.enabled && request.capability in it.capabilities &&
                            it.mode == AiExecutionMode.REMOTE
                    }) add("ارسال داده حساس به سرویس بیرونی به تأیید انسانی جداگانه نیاز دارد.")
                if (request.requiresHumanApproval && !request.humanApproved) {
                    add("این عملیات تا ثبت تأیید انسانی قابل اجرا نیست.")
                }
                val maximumCost = request.maxEstimatedCostMicros
                if (maximumCost != null && providers.any { provider ->
                        val estimated = provider.estimatedCostMicros
                        provider.enabled && request.capability in provider.capabilities &&
                            (estimated == null || estimated > maximumCost)
                    }) add("هزینه تخمینی موتورهای سازگار از سقف بیشتر است یا برآورد معتبر هزینه برای کنترل سقف موجود نیست.")
            }.ifEmpty { listOf("هیچ ارائه‌دهنده‌ای با سیاست درخواست سازگار نیست.") }
            return AiRouteDecision.Rejected(reasons.distinct())
        }

        val selected = eligible.sortedWith(
            compareBy<AiProviderDescriptor> { if (it.id == request.preferredProviderId) 0 else 1 }
                .thenBy { if (it.mode == AiExecutionMode.ON_DEVICE) 0 else 1 }
                .thenByDescending { it.priority }
                .thenBy { it.estimatedCostMicros ?: Long.MAX_VALUE }
                .thenBy { it.id }
        ).first()

        val reason = when {
            selected.id == request.preferredProviderId -> "ارائه‌دهنده ترجیحی کاربر با تمام محدودیت‌ها سازگار است."
            selected.mode == AiExecutionMode.ON_DEVICE -> "موتور محلی سازگار انتخاب شد؛ داده از دستگاه خارج نمی‌شود."
            else -> "موتور بیرونی پس از بررسی قابلیت، رضایت ارسال داده و سقف هزینه انتخاب شد."
        }
        return AiRouteDecision.Allowed(selected, reason)
    }
}

/** A registry rejects duplicate IDs so routing never silently replaces an adapter. */
class AiProviderRegistry {
    private val providers = linkedMapOf<String, AiProviderDescriptor>()

    @Synchronized
    fun register(descriptor: AiProviderDescriptor) {
        require(!providers.containsKey(descriptor.id)) {
            "شناسه ارائه‌دهنده قبلاً ثبت شده است: ${descriptor.id}"
        }
        providers[descriptor.id] = descriptor
    }

    @Synchronized
    fun setEnabled(providerId: String, enabled: Boolean) {
        val current = providers[providerId] ?: throw IllegalArgumentException("ارائه‌دهنده پیدا نشد.")
        providers[providerId] = current.copy(enabled = enabled)
    }

    @Synchronized
    fun snapshot(): List<AiProviderDescriptor> = providers.values.toList()
}
