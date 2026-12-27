package ir.sazehban.app.ai.runtime

import android.content.Context
import android.os.Build

/**
 * Reports Vulkan hardware capabilities exposed by Android.
 *
 * This probe does not prove model execution. The language-model runtime now
 * explicitly requests LiteRT-LM's GPU/OpenCL backend with no CPU fallback;
 * actual inference still requires a successful live model test. Image
 * generation separately requires the Vulkan-enabled native build and a
 * physical-device render test.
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
            "Vulkan در مشخصات اندروید شناسایی شده؛ پشتیبانی OpenCL و اجرای واقعی مدل روی GPU باید جداگانه آزموده شود."
        } else {
            "اندروید Vulkan را گزارش نکرده است؛ این موضوع به‌تنهایی پشتیبانی GPU/OpenCL موتور مکالمه را رد نمی‌کند؛ آزمون زنده لازم است."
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
            append("این گزارش فقط قابلیت Vulkan را شناسایی می‌کند. موتور مکالمه صریحاً GPU/OpenCL را درخواست می‌کند و در صورت نبود آن به CPU سوییچ نمی‌کند؛ موفقیت اجرای مدل باید با آزمون زنده تأیید شود. موتور تصویر نیز تا ساخت و آزمون کتابخانه بومی Vulkan آماده تأیید نیست.")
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
