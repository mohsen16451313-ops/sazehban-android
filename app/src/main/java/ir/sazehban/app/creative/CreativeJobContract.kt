package ir.sazehban.app.creative

/**
 * Versioned, provider-neutral contract shared by the Android edge studio and
 * the optional Sazehban render control plane. Transport serialization belongs
 * to the API adapter; these types contain no vendor SDK dependency.
 */
enum class CreativeWorkflow {
    SCRIPT_TO_STORYBOARD,
    IMAGE_TO_VIDEO,
    TEXT_TO_VIDEO,
    CHARACTER_ANIMATION,
    AUDIO_PRODUCTION,
    FINAL_RENDER
}

enum class CreativeQualityTier { ECONOMY, BALANCED, CINEMATIC }
enum class CreativePrivacyMode { PRIVATE_ONLY, APPROVED_ASSETS_ONLY, FULL_PROJECT }

enum class CreativeJobState {
    DRAFT,
    VALIDATING,
    PLANNING,
    STORYBOARD_REVIEW,
    QUEUED,
    WAITING_FOR_MODEL,
    WAITING_FOR_NETWORK,
    ASSET_GENERATION,
    AUDIO_GENERATION,
    EDITING,
    RENDERING,
    QUALITY_CHECK,
    READY_FOR_REVIEW,
    APPROVED,
    EXPORTED,
    PAUSED,
    CANCELLING,
    CANCELLED,
    FAILED_RETRYABLE,
    FAILED_FINAL,
    NEEDS_USER_ACTION
}

enum class CreativeAssetRole {
    SOURCE, REFERENCE, STORYBOARD, VIDEO_SHOT, AUDIO, SUBTITLE,
    THUMBNAIL, MASTER_VIDEO, PROJECT_BUNDLE, QC_REPORT
}

data class CreativeRenderTarget(
    val width: Int,
    val height: Int,
    val framesPerSecond: Int,
    val durationSeconds: Double,
    val aspectRatio: String
) {
    fun validate() {
        require(width in 320..7680 && width % 2 == 0) { "عرض خروجی معتبر نیست." }
        require(height in 320..4320 && height % 2 == 0) { "ارتفاع خروجی معتبر نیست." }
        require(framesPerSecond in 1..60) { "نرخ فریم معتبر نیست." }
        require(durationSeconds.isFinite() && durationSeconds > 0.0 && durationSeconds <= 3600.0) {
            "مدت خروجی باید بیشتر از صفر و حداکثر یک ساعت باشد."
        }
        require(aspectRatio.matches(Regex("[0-9]{1,2}:[0-9]{1,2}"))) {
            "نسبت تصویر باید مانند 16:9 ثبت شود."
        }
        val ratioParts = aspectRatio.split(":").map(String::toInt)
        require(ratioParts.all { it > 0 }) { "اجزای نسبت تصویر باید مثبت باشند." }
        val declaredRatio = ratioParts[0].toDouble() / ratioParts[1].toDouble()
        val actualRatio = width.toDouble() / height.toDouble()
        require(kotlin.math.abs(declaredRatio - actualRatio) < 0.015) {
            "نسبت تصویر اعلام‌شده با ابعاد خروجی سازگار نیست."
        }
    }
}

data class CreativeAssetReference(
    val assetId: String,
    val role: CreativeAssetRole,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null
) {
    fun validate() {
        require(assetId.isNotBlank()) { "شناسه دارایی خالی است." }
        require(mimeType.contains("/") && mimeType.length <= 127) { "نوع فایل معتبر نیست." }
        require(sizeBytes >= 0L) { "اندازه فایل نمی‌تواند منفی باشد." }
        require(sha256.matches(Regex("[a-fA-F0-9]{64}"))) { "SHA-256 دارایی معتبر نیست." }
        require(durationMs == null || durationMs >= 0L)
        require(width == null || width > 0)
        require(height == null || height > 0)
    }
}

data class CreativeJobRequest(
    val schemaVersion: Int = 1,
    val projectId: String,
    val workflow: CreativeWorkflow,
    val qualityTier: CreativeQualityTier,
    val privacyMode: CreativePrivacyMode,
    val locale: String,
    val target: CreativeRenderTarget?,
    val inputs: List<CreativeAssetReference>,
    val prompt: String? = null,
    val storyBibleVersion: String? = null,
    val continuityAssetIds: List<String> = emptyList(),
    val userApprovedServerProcessing: Boolean = false,
    val idempotencyKey: String
) {
    fun validateForSubmission() {
        require(schemaVersion == 1) { "نسخه قرارداد پشتیبانی نمی‌شود." }
        require(projectId.isNotBlank()) { "شناسه پروژه خالی است." }
        require(locale.matches(Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*"))) {
            "کد زبان معتبر نیست."
        }
        require(idempotencyKey.matches(Regex("[A-Za-z0-9._:-]{16,128}"))) {
            "کلید جلوگیری از job تکراری معتبر نیست."
        }
        require(prompt == null || prompt.length <= 30_000)
        require(inputs.size <= 100) { "حداکثر ۱۰۰ دارایی ورودی برای هر job مجاز است." }
        target?.validate()
        inputs.forEach(CreativeAssetReference::validate)
        require(inputs.map { it.assetId }.distinct().size == inputs.size) {
            "شناسه دارایی ورودی تکراری است."
        }
        require(continuityAssetIds.all { id -> id.isNotBlank() })
        require(continuityAssetIds.distinct().size == continuityAssetIds.size) {
            "شناسه دارایی‌های پیوستگی نباید تکراری باشد."
        }
        require(privacyMode != CreativePrivacyMode.PRIVATE_ONLY) {
            "پروژه Private-only فقط باید روی دستگاه پردازش شود و نباید job سروری بسازد."
        }
        require(userApprovedServerProcessing) {
            "ارسال به سرور بدون تأیید روشن کاربر مجاز نیست."
        }
        when (workflow) {
            CreativeWorkflow.SCRIPT_TO_STORYBOARD -> require(!prompt.isNullOrBlank()) {
                "برای ساخت استوری‌بورد، متن سناریو لازم است."
            }
            CreativeWorkflow.TEXT_TO_VIDEO -> {
                require(!prompt.isNullOrBlank()) { "برای تولید ویدئو از متن، سناریو لازم است." }
                require(target != null) { "ابعاد و مدت خروجی ویدئویی باید مشخص باشد." }
            }
            CreativeWorkflow.IMAGE_TO_VIDEO,
            CreativeWorkflow.CHARACTER_ANIMATION -> {
                require(inputs.any {
                    it.role == CreativeAssetRole.REFERENCE || it.role == CreativeAssetRole.SOURCE
                }) { "برای این گردش‌کار تصویر یا دارایی مرجع لازم است." }
                require(target != null) { "ابعاد و مدت خروجی ویدئویی باید مشخص باشد." }
            }
            CreativeWorkflow.AUDIO_PRODUCTION -> require(
                prompt?.isNotBlank() == true || inputs.any { it.role == CreativeAssetRole.AUDIO }
            ) { "برای تولید صوت، متن یا ورودی صوتی لازم است." }
            CreativeWorkflow.FINAL_RENDER -> {
                require(inputs.isNotEmpty()) { "برای رندر نهایی، دست‌کم یک دارایی لازم است." }
                require(target != null) { "هدف خروجی رندر نهایی باید مشخص باشد." }
            }
        }
    }
}

data class CreativeJobProgress(
    val completedUnits: Int,
    val totalUnits: Int,
    val unit: String
) {
    fun validate() {
        require(completedUnits >= 0 && totalUnits >= 0)
        require(totalUnits == 0 || completedUnits <= totalUnits)
        require(unit.isNotBlank())
    }
}

data class CreativeJobSnapshot(
    val jobId: String,
    val projectId: String,
    val state: CreativeJobState,
    val stage: String,
    val progress: CreativeJobProgress,
    val eventsCursor: String,
    val selectedEngineId: String? = null,
    val modelVersion: String? = null,
    val recoverable: Boolean = false,
    val errorCode: String? = null
) {
    fun validate() {
        require(jobId.isNotBlank() && projectId.isNotBlank())
        require(stage.isNotBlank() && eventsCursor.isNotBlank())
        progress.validate()
        if (state == CreativeJobState.FAILED_RETRYABLE || state == CreativeJobState.FAILED_FINAL) {
            require(!errorCode.isNullOrBlank()) { "برای وضعیت خطا، کد خطای قابل ردیابی لازم است." }
        }
    }
}

data class CreativeEngineCapability(
    val engineId: String,
    val engineVersion: String,
    val modelVersion: String?,
    val capabilities: Set<String>,
    val readiness: EngineReadiness,
    val requiredVramMb: Int,
    val supportedLocales: Set<String>,
    val maxDurationSeconds: Int,
    val maxWidth: Int,
    val maxHeight: Int,
    val licenseId: String
) {
    fun validate() {
        require(engineId.isNotBlank() && engineVersion.isNotBlank())
        require(capabilities.isNotEmpty())
        require(requiredVramMb >= 0 && maxDurationSeconds >= 0)
        require(maxWidth >= 0 && maxHeight >= 0)
        require(licenseId.isNotBlank())
    }
}

enum class EngineReadiness { READY, BUSY, DEGRADED, OFFLINE, DISABLED }

/**
 * Explicit state machine. Unknown transitions fail closed; retry and resume
 * are separate commands in the orchestrator and cannot silently skip QC.
 */
object CreativeJobStateMachine {
    private val transitions: Map<CreativeJobState, Set<CreativeJobState>> = mapOf(
        CreativeJobState.DRAFT to setOf(CreativeJobState.VALIDATING, CreativeJobState.CANCELLED),
        CreativeJobState.VALIDATING to setOf(CreativeJobState.PLANNING, CreativeJobState.QUEUED,
            CreativeJobState.NEEDS_USER_ACTION, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL,
            CreativeJobState.CANCELLED),
        CreativeJobState.PLANNING to setOf(CreativeJobState.STORYBOARD_REVIEW, CreativeJobState.QUEUED,
            CreativeJobState.NEEDS_USER_ACTION, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL,
            CreativeJobState.CANCELLED),
        CreativeJobState.STORYBOARD_REVIEW to setOf(CreativeJobState.QUEUED, CreativeJobState.PLANNING,
            CreativeJobState.CANCELLED),
        CreativeJobState.QUEUED to setOf(CreativeJobState.WAITING_FOR_MODEL, CreativeJobState.WAITING_FOR_NETWORK,
            CreativeJobState.ASSET_GENERATION, CreativeJobState.AUDIO_GENERATION, CreativeJobState.EDITING,
            CreativeJobState.RENDERING, CreativeJobState.PAUSED, CreativeJobState.CANCELLING,
            CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL),
        CreativeJobState.WAITING_FOR_MODEL to setOf(CreativeJobState.QUEUED, CreativeJobState.PAUSED,
            CreativeJobState.CANCELLING, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL),
        CreativeJobState.WAITING_FOR_NETWORK to setOf(CreativeJobState.QUEUED, CreativeJobState.PAUSED,
            CreativeJobState.CANCELLING, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL),
        CreativeJobState.ASSET_GENERATION to setOf(CreativeJobState.AUDIO_GENERATION, CreativeJobState.EDITING,
            CreativeJobState.WAITING_FOR_MODEL, CreativeJobState.PAUSED, CreativeJobState.CANCELLING,
            CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL, CreativeJobState.NEEDS_USER_ACTION),
        CreativeJobState.AUDIO_GENERATION to setOf(CreativeJobState.EDITING, CreativeJobState.WAITING_FOR_MODEL,
            CreativeJobState.PAUSED, CreativeJobState.CANCELLING, CreativeJobState.FAILED_RETRYABLE,
            CreativeJobState.FAILED_FINAL, CreativeJobState.NEEDS_USER_ACTION),
        CreativeJobState.EDITING to setOf(CreativeJobState.RENDERING, CreativeJobState.PAUSED,
            CreativeJobState.CANCELLING, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL),
        CreativeJobState.RENDERING to setOf(CreativeJobState.QUALITY_CHECK, CreativeJobState.PAUSED,
            CreativeJobState.CANCELLING, CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL),
        CreativeJobState.QUALITY_CHECK to setOf(CreativeJobState.READY_FOR_REVIEW, CreativeJobState.EDITING,
            CreativeJobState.FAILED_RETRYABLE, CreativeJobState.FAILED_FINAL, CreativeJobState.NEEDS_USER_ACTION),
        CreativeJobState.READY_FOR_REVIEW to setOf(CreativeJobState.APPROVED, CreativeJobState.EDITING,
            CreativeJobState.CANCELLED),
        CreativeJobState.APPROVED to setOf(CreativeJobState.EXPORTED),
        CreativeJobState.PAUSED to setOf(CreativeJobState.QUEUED, CreativeJobState.CANCELLED),
        CreativeJobState.CANCELLING to setOf(CreativeJobState.CANCELLED, CreativeJobState.FAILED_FINAL),
        CreativeJobState.FAILED_RETRYABLE to setOf(CreativeJobState.QUEUED, CreativeJobState.CANCELLED),
        CreativeJobState.NEEDS_USER_ACTION to setOf(CreativeJobState.QUEUED, CreativeJobState.PLANNING,
            CreativeJobState.CANCELLED)
    )

    fun canTransition(from: CreativeJobState, to: CreativeJobState): Boolean =
        to in transitions[from].orEmpty()

    fun requireTransition(from: CreativeJobState, to: CreativeJobState) {
        require(canTransition(from, to)) {
            "تغییر وضعیت job از $from به $to مجاز نیست."
        }
    }

    fun isTerminal(state: CreativeJobState): Boolean =
        state in setOf(CreativeJobState.EXPORTED, CreativeJobState.CANCELLED, CreativeJobState.FAILED_FINAL)
}
