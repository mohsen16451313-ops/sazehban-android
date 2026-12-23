package ir.sazehban.app.ai.research

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ir.sazehban.app.data.AiResearchSourceEntity
import ir.sazehban.app.data.SazehbanDatabase
import java.net.InetAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

object AiResearchScheduler {
    fun schedulePeriodic(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AiResearchWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            AiResearchWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<AiResearchWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            AiResearchWorker.WORK_NAME + "_manual",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    suspend fun addSource(context: Context, rawUrl: String, label: String, domain: String): String {
        val uri = URI(rawUrl.trim())
        require(uri.scheme.equals("https", true)) { "فقط نشانی امن HTTPS پذیرفته می‌شود." }
        require(uri.port == -1 || uri.port == 443) { "برای دریافت امن فقط پورت استاندارد HTTPS مجاز است." }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null) { "نشانی منبع معتبر نیست." }
        require(uri.query.isNullOrBlank() && uri.fragment.isNullOrBlank()) {
            "برای حفظ حریم خصوصی، نشانی دارای پارامتر یا fragment پذیرفته نمی‌شود."
        }
        require(!isPrivateHost(uri.host)) { "نشانی محلی یا شبکه خصوصی مجاز نیست." }
        require(label.trim().length in 2..100) { "عنوان منبع باید بین ۲ تا ۱۰۰ نویسه باشد." }
        require(domain.trim().length in 2..60) { "حوزه منبع نامعتبر است." }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        SazehbanDatabase.get(context.applicationContext).aiKnowledge().addSource(
            AiResearchSourceEntity(
                id = id,
                url = uri.toASCIIString(),
                label = label.trim(),
                domain = domain.trim().lowercase(),
                enabled = true,
                trustLevel = "UNVERIFIED",
                nextFetchAt = 0L,
                createdAt = now,
                updatedAt = now
            )
        )
        return id
    }

    private fun isPrivateHost(host: String): Boolean {
        val value = host.lowercase().trimEnd('.')
        if (value == "localhost" || !value.contains('.')) return true
        return runCatching {
            InetAddress.getAllByName(value).any {
                it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress ||
                    it.isSiteLocalAddress || it.isMulticastAddress
            }
        }.getOrDefault(true)
    }
}
