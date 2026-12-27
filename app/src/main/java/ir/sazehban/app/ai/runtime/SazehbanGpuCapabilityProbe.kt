package ir.sazehban.app.ai.runtime

import android.content.Context
import android.os.Build

/**
 * Reports GPU-related hardware capabilities exposed by Android.
 *
 * This is a hardware probe only. It deliberately does not claim that a model
 * is executing on the GPU. The currently integrated StableDiffusionBridge API
 * exposes CPU thread count but no backend/device selector, so GPU inference
 * remains unverified until a Vulkan-enabled native build is integrated and
 * a real inference run reports the selected backend.
 */
data class SazehbanGpuCapabilityReport(
    val manufacturer: String,
    val hardware: String,
    val supportedAbis: List<String>,
    val vulkanHardwareLevel: Int?,
    val vulkanHardwareVersion: Int?
) {
    val vulkanAvailable: Boolean
        get() = vulkanHardwareLevel != null && vulkanHardwareVersion != null

    val inferenceBackendVerified: Boolean = false

    val summary: String
        get() = if (vulkanAvailable) {
            "پشتیبانی Vulkan در مشخصات اندروید دستگاه گزارش شده؛ اجرای مدل روی GPU هنوز تأیید نشده است."
        } else {
            "اندروید پشتیبانی Vulkan سخت‌افزاری را گزارش نکرده است؛ اجرای GPU برای این دستگاه تأیید نشده است."
        }

    val detail: String
        get() = buildString {
            appendLine("سازنده: $manufacturer")
            appendLine("شناسه سخت‌افزار: $hardware")
            appendLine("معماری‌های پردازنده: ${supportedAbis.joinToString().ifBlank { "نامشخص" }}")
            appendLine("Vulkan: ${if (vulkanAvailable) "شناسایی‌شده" else "شناسایی‌نشده"}")
            appendLine("سطح Vulkan: ${vulkanHardwareLevel?.toString() ?: "نامشخص"}")
            appendLine("نسخه Vulkan: ${vulkanHardwareVersion?.toString() ?: "نامشخص"}")
            appendLine()
            append("شتاب‌دهی GPU در موتور فعلی تصویر هنوز فعال یا اثبات نشده است؛ API فعلی پل بومی فقط تعداد رشته‌های CPU را می‌پذیرد. این گزارش صرفاً سخت‌افزار را شناسایی می‌کند و ادعای اجرای GPU ندارد.")
        }
}

object SazehbanGpuCapabilityProbe {
    private const val VULKAN_LEVEL_FEATURE = "android.hardware.vulkan.level"
    private const val VULKAN_VERSION_FEATURE = "android.hardware.vulkan.version"

    fun inspect(context: Context): SazehbanGpuCapabilityReport {
        val features = context.packageManager.systemAvailableFeatures.orEmpty()
        val level = features.firstOrNull { it.name == VULKAN_LEVEL_FEATURE }?.version
        val version = features.firstOrNull { it.name == VULKAN_VERSION_FEATURE }?.version
        return SazehbanGpuCapabilityReport(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            vulkanHardwareLevel = level,
            vulkanHardwareVersion = version
        )
    }
}
