package ir.sazehban.app.ai.local

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs

/**
 * Conservative, runtime-only capability probe for local AI.
 *
 * This reports device resources; it does not claim that a particular model,
 * GPU delegate, NPU backend, or video-generation pipeline is available.
 */
data class OnDeviceAiProfile(
    val deviceName: String,
    val androidApi: Int,
    val is64Bit: Boolean,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val appMemoryClassMb: Int,
    val maxHeapBytes: Long,
    val internalFreeBytes: Long,
    val hasVulkanFeature: Boolean,
    val tier: Tier,
    val recommendedTextModelClass: String,
    val warnings: List<String>
) {
    enum class Tier { ENTRY, STANDARD, HIGH_MEMORY }

    companion object {
        fun inspect(context: Context): OnDeviceAiProfile {
            val app = context.applicationContext
            val activityManager =
                app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
            val stat = StatFs(app.filesDir.absolutePath)
            val is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
            val memoryClass = activityManager.memoryClass
            val maxHeap = Runtime.getRuntime().maxMemory()
            val totalRam = memory.totalMem
            val freeStorage = stat.availableBytes
            val hasVulkan = app.packageManager.hasSystemFeature(
                PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
            )

            val tier = when {
                !is64Bit || totalRam < 4L * GIB -> Tier.ENTRY
                totalRam >= 8L * GIB && memoryClass >= 256 -> Tier.HIGH_MEMORY
                else -> Tier.STANDARD
            }
            val modelClass = when (tier) {
                Tier.ENTRY -> "مدل زبانی کوچک و کم‌حجم؛ اجرای CPU با زمینه کوتاه"
                Tier.STANDARD -> "مدل زبانی کمّی‌شده کوچک تا متوسط؛ ابتدا آزمون RAM"
                Tier.HIGH_MEMORY -> "مدل زبانی کمّی‌شده متوسط؛ آزمون GPU و پایداری الزامی"
            }
            val warnings = buildList {
                if (!is64Bit) add("دستگاه ABI شصت‌وچهاربیتی گزارش نکرده است.")
                if (availableRamBytes < 1L * GIB) add("حافظه آزاد فعلی کمتر از ۱ گیگابایت است.")
                if (freeStorage < 2L * GIB) add("فضای آزاد داخلی برای دریافت مدل‌های حجیم محدود است.")
                if (!hasVulkan) add("قابلیت Vulkan گزارش نشده؛ شتاب‌دهی GPU تضمین نیست.")
                add("وجود NPU و پشتیبانی مدل باید با backend واقعی جداگانه بررسی شود.")
                add("تولید ویدئوی مولد روی این دستگاه از این اطلاعات قابل تأیید نیست.")
            }

            return OnDeviceAiProfile(
                deviceName = listOf(Build.MANUFACTURER, Build.MODEL)
                    .filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android" },
                androidApi = Build.VERSION.SDK_INT,
                is64Bit = is64Bit,
                totalRamBytes = totalRam,
                availableRamBytes = memory.availMem,
                appMemoryClassMb = memoryClass,
                maxHeapBytes = maxHeap,
                internalFreeBytes = freeStorage,
                hasVulkanFeature = hasVulkan,
                tier = tier,
                recommendedTextModelClass = modelClass,
                warnings = warnings
            )
        }

        private const val GIB = 1024L * 1024L * 1024L
    }
}
