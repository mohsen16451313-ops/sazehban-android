package ir.sazehban.app.creative

enum class CreativeEngineLocation { ON_DEVICE, IRAN_RENDER_SERVER }
enum class CreativeEngineTask {
    TEXT_TO_VIDEO, IMAGE_TO_VIDEO, IMAGE_GENERATION, TEXT_TO_SPEECH,
    AUDIO_MIXING, UPSCALE, QUALITY_CONTROL
}
enum class CreativeThermalState { NORMAL, MODERATE, SEVERE, CRITICAL }

data class CreativeDeviceRuntimeProfile(
    val availableRamMb: Int,
    val availableStorageMb: Long,
    val thermalState: CreativeThermalState,
    val batteryPercent: Int,
    val charging: Boolean,
    val networkAvailable: Boolean
) {
    fun validate() {
        require(availableRamMb >= 0 && availableStorageMb >= 0L)
        require(batteryPercent in 0..100)
    }
}

data class CreativeEngineDescriptor(
    val engineId: String,
    val location: CreativeEngineLocation,
    val task: CreativeEngineTask,
    val installed: Boolean,
    val ready: Boolean,
    val licenseApproved: Boolean,
    val requiredRamMb: Int,
    val requiredStorageMb: Long,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxDurationSeconds: Int,
    val supportedLocales: Set<String> = emptySet(),
    val qualityScore: Int,
    val estimatedCostMicrosPerSecond: Long = 0L
) {
    fun validate() {
        require(engineId.isNotBlank())
        require(requiredRamMb >= 0 && requiredStorageMb >= 0L)
        require(maxWidth >= 0 && maxHeight >= 0 && maxDurationSeconds >= 0)
        require(qualityScore in 0..100)
        require(estimatedCostMicrosPerSecond >= 0L)
    }
}

data class CreativeEngineRequest(
    val task: CreativeEngineTask,
    val width: Int,
    val height: Int,
    val durationSeconds: Int,
    val locale: String,
    val privacyMode: CreativePrivacyMode,
    val serverProcessingApproved: Boolean,
    val allowNetwork: Boolean,
    val preferHighestQuality: Boolean = false
) {
    fun validate() {
        require(width in 320..7680 && width % 2 == 0)
        require(height in 320..4320 && height % 2 == 0)
        require(durationSeconds in 1..3600)
        require(locale.matches(Regex("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*")))
    }
}

data class CreativeEngineSelection(
    val selected: CreativeEngineDescriptor?,
    val orderedFallbacks: List<CreativeEngineDescriptor>,
    val rejectionReasons: Map<String, String>,
    val explanation: String
) {
    val available: Boolean get() = selected != null
}

/**
 * Local-first router. It never treats a network connection as mandatory and
 * never sends PRIVATE_ONLY work to a remote engine.
 */
object CreativeEngineRouter {
    fun select(
        request: CreativeEngineRequest,
        device: CreativeDeviceRuntimeProfile,
        engines: List<CreativeEngineDescriptor>
    ): CreativeEngineSelection {
        request.validate()
        device.validate()
        engines.forEach(CreativeEngineDescriptor::validate)

        val rejected = linkedMapOf<String, String>()
        val eligible = engines.filter { engine ->
            val reason = rejectionReason(request, device, engine)
            if (reason != null) rejected[engine.engineId] = reason
            reason == null
        }
        val ordered = eligible.sortedWith(
            compareByDescending<CreativeEngineDescriptor> { if (request.preferHighestQuality) it.qualityScore else 0 }
                .thenBy { if (it.location == CreativeEngineLocation.ON_DEVICE) 0 else 1 }
                .thenByDescending { it.qualityScore }
                .thenBy { it.estimatedCostMicrosPerSecond }
        )
        val selected = ordered.firstOrNull()
        val explanation = when {
            selected == null -> "هیچ موتور سازگار و مجازی برای این کار آماده نیست؛ پروژه روی دستگاه باقی می‌ماند."
            selected.location == CreativeEngineLocation.ON_DEVICE -> "پردازش روی گوشی انجام می‌شود؛ وابستگی به اینترنت وجود ندارد."
            else -> "موتور سرور انتخاب شد؛ رضایت ارسال و پردازش سروری قبلاً بررسی شده است."
        }
        return CreativeEngineSelection(selected, ordered.drop(1), rejected, explanation)
    }

    private fun rejectionReason(
        request: CreativeEngineRequest,
        device: CreativeDeviceRuntimeProfile,
        engine: CreativeEngineDescriptor
    ): String? {
        if (engine.task != request.task) return "نوع وظیفه پشتیبانی نمی‌شود."
        if (!engine.ready) return "موتور آماده یا سالم نیست."
        if (!engine.licenseApproved) return "مجوز استفاده از مدل تأیید نشده است."
        if (request.width > engine.maxWidth || request.height > engine.maxHeight) return "ابعاد خروجی از سقف موتور بیشتر است."
        if (request.durationSeconds > engine.maxDurationSeconds) return "مدت خروجی از سقف موتور بیشتر است."
        val language = request.locale.substringBefore("-")
        if (engine.supportedLocales.isNotEmpty() &&
            request.locale !in engine.supportedLocales && language !in engine.supportedLocales
        ) return "زبان در این موتور پشتیبانی نمی‌شود."
        if (engine.location == CreativeEngineLocation.ON_DEVICE) {
            if (!engine.installed) return "مدل محلی نصب نشده است."
            if (device.availableRamMb < engine.requiredRamMb) return "حافظه RAM آزاد دستگاه کافی نیست."
            if (device.availableStorageMb < engine.requiredStorageMb) return "فضای ذخیره‌سازی دستگاه کافی نیست."
            if (device.batteryPercent <= 10 && !device.charging && engine.requiredRamMb >= 1024) {
                return "شارژ باتری برای اجرای این مدل سنگین کافی نیست."
            }
            if (device.thermalState == CreativeThermalState.CRITICAL) return "دمای دستگاه برای اجرای امن مدل مناسب نیست."
            if (device.thermalState == CreativeThermalState.SEVERE && engine.requiredRamMb > 1024) return "بار محاسباتی در وضعیت حرارتی فعلی بیش از حد است."
        } else {
            if (request.privacyMode == CreativePrivacyMode.PRIVATE_ONLY) return "پروژه محرمانه فقط روی دستگاه پردازش می‌شود."
            if (!request.allowNetwork || !device.networkAvailable) return "اتصال شبکه در دسترس نیست."
            if (!request.serverProcessingApproved) return "رضایت روشن برای پردازش سروری ثبت نشده است."
        }
        return null
    }
}
