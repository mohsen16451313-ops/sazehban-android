package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL

data class InstalledLocalAiModel(
    val descriptor: SazehbanLocalModelDescriptor,
    val file: File,
    val sha256: String,
    val sizeBytes: Long
)

/** Imports a user-selected model into private storage; no cloud inference is used. */
class SazehbanLocalModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val modelDirectory = File(appContext.filesDir, "local-ai-models")
    private val preferences = appContext.getSharedPreferences("sazehban_local_ai_model", Context.MODE_PRIVATE)

    fun installedModel(): InstalledLocalAiModel? {
        val id = preferences.getString("model_id", null) ?: return null
        val descriptor = SazehbanLocalModelCatalog.findById(id) ?: return null
        val file = File(modelDirectory, descriptor.fileName)
        if (!file.isFile || file.length() !in descriptor.minFileBytes..descriptor.maxFileBytes) return null
        val digest = preferences.getString("sha256", null).orEmpty()
        if (digest.length != 64) return null
        return InstalledLocalAiModel(descriptor, file, digest, file.length())
    }

    /**
     * Downloads the pinned public Qwen3 model into app-private storage on first use.
     * The user never has to locate or import a model file manually.
     */
    suspend fun ensureDefaultModelDownloaded(
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): InstalledLocalAiModel = withContext(Dispatchers.IO) {
        installedModel()?.let { return@withContext it }
        val descriptor = SazehbanLocalModelCatalog.findById("qwen3-0.6b-int4")
            ?: error("مدل پیش‌فرض سازه‌بان در فهرست وجود ندارد.")
        val expectedSize = 344_686_592L
        val expectedSha256 = "96491bb0f78fa68098bf8f1d3628194c97041aff7894f8cc29303b3acdb877a9"
        val url = URL("https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/${descriptor.fileName}")
        val availableBytes = StatFs(appContext.filesDir.absolutePath).availableBytes
        require(availableBytes >= expectedSize + 120_000_000L) {
            "برای دریافت خودکار مدل حدود ۴۵۰ مگابایت فضای خالی لازم است."
        }
        modelDirectory.mkdirs()
        val destination = File(modelDirectory, descriptor.fileName)
        val partial = File(modelDirectory, descriptor.fileName + ".download")
        val offset = if (partial.isFile) partial.length().coerceAtMost(expectedSize) else 0L
        if (offset >= expectedSize) partial.delete()
        val startAt = if (offset >= expectedSize) 0L else offset
        fun openDownloadConnection(fromByte: Long): HttpURLConnection =
            (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Sazehban-Android/1.35")
                if (fromByte > 0L) setRequestProperty("Range", "bytes=$fromByte-")
            }
        var connection = openDownloadConnection(startAt)
        try {
            connection.connect()
            var code = connection.responseCode
            // Some CDN mirrors reject a stale/unsupported resume offset with HTTP 416.
            // Discard only the incomplete model download and retry once from byte zero.
            if (code == HttpURLConnection.HTTP_REQUESTED_RANGE_NOT_SATISFIABLE && startAt > 0L) {
                connection.disconnect()
                require(partial.delete() || !partial.exists()) {
                    "پاک‌سازی دریافت ناقص مدل برای شروع دوباره ناموفق بود."
                }
                connection = openDownloadConnection(0L)
                connection.connect()
                code = connection.responseCode
            }
            require(code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                "دریافت مدل از منبع رسمی ناموفق بود (HTTP $code). بعداً دوباره تلاش کنید."
            }
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                require(contentRange.startsWith("bytes $startAt-") || startAt == 0L) {
                    "پاسخ ادامه دانلود با محدوده درخواستی سازگار نیست؛ دوباره از ابتدا تلاش کنید."
                }
            }
            val append = startAt > 0L && code == HttpURLConnection.HTTP_PARTIAL
            val actualStart = if (append) startAt else 0L
            if (!append && partial.exists()) partial.delete()
            val total = expectedSize
            var downloaded = actualStart
            connection.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        require(downloaded <= expectedSize) { "حجم مدل دریافتی بیشتر از مقدار رسمی است." }
                        output.write(buffer, 0, count)
                        onProgress(downloaded, total)
                    }
                    output.fd.sync()
                }
            }
            require(partial.isFile && partial.length() == expectedSize) {
                "دریافت مدل کامل نشد؛ فایل موقت نگهداری شده و تلاش بعدی از ادامه دانلود می‌کند."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            partial.inputStream().buffered().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actualHash = digest.digest().joinToString("") {
                "%02x".format(Locale.ROOT, it.toInt() and 0xff)
            }
            require(actualHash.equals(expectedSha256, ignoreCase = true)) {
                partial.delete()
                "صحت مدل دانلودشده تأیید نشد؛ فایل ناقص یا تغییرکرده حذف شد."
            }
            val backup = File(modelDirectory, descriptor.fileName + ".previous")
            if (destination.exists()) {
                require(destination.renameTo(backup)) { "نگهداری نسخه قبلی مدل ناموفق بود." }
            }
            try {
                require(partial.renameTo(destination)) { "نصب مدل در حافظه خصوصی سازه‌بان ناموفق بود." }
                val committed = preferences.edit()
                    .putString("model_id", descriptor.id)
                    .putString("sha256", actualHash)
                    .putLong("size_bytes", expectedSize)
                    .putLong("installed_at", System.currentTimeMillis())
                    .commit()
                require(committed) { "ثبت مدل دانلودشده در سازه‌بان ناموفق بود." }
                runCatching { backup.delete() }
            } catch (error: Exception) {
                if (destination.exists()) runCatching { destination.delete() }
                if (backup.exists()) runCatching { backup.renameTo(destination) }
                throw error
            }
            InstalledLocalAiModel(descriptor, destination, actualHash, expectedSize)
        } finally {
            connection.disconnect()
        }
    }

    suspend fun importModel(uri: Uri): InstalledLocalAiModel = withContext(Dispatchers.IO) {
        val displayName = appContext.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }.orEmpty()
        val descriptor = SazehbanLocalModelCatalog.models.firstOrNull { it.fileName == displayName }
            ?: throw IllegalArgumentException("این فایل در فهرست مدل‌های رسمی پشتیبانی‌شده نیست.")

        val availableBytes = StatFs(appContext.filesDir.absolutePath).availableBytes
        require(availableBytes >= descriptor.minFileBytes + 100_000_000L) {
            "فضای خالی کافی برای واردکردن این مدل وجود ندارد."
        }
        modelDirectory.mkdirs()
        val destination = File(modelDirectory, descriptor.fileName)
        val temporary = File(modelDirectory, descriptor.fileName + ".importing")
        val backup = File(modelDirectory, descriptor.fileName + ".previous")
        // Recover an interrupted replacement before accepting a new import.
        if (backup.exists()) {
            val expectedHash = preferences.getString("sha256", null)
            val destinationMatchesMetadata = destination.isFile &&
                expectedHash?.let { sha256(destination).equals(it, ignoreCase = true) } == true
            if (!destinationMatchesMetadata) {
                if (destination.exists()) {
                    require(destination.delete()) { "پاک‌سازی مدل ناقص برای بازیابی نسخه قبلی ناموفق بود." }
                }
                require(backup.renameTo(destination)) { "بازیابی نسخه قبلی مدل زبانی ناموفق بود." }
            } else {
                backup.delete()
            }
        }
        temporary.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            appContext.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "خواندن فایل مدل ممکن نشد." }
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        require(copied <= descriptor.maxFileBytes) { "حجم فایل از اندازه مدل انتخاب‌شده بیشتر است." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(copied in descriptor.minFileBytes..descriptor.maxFileBytes) {
                "حجم فایل با مدل انتخاب‌شده سازگار نیست؛ احتمالاً فایل ناقص است."
            }

            val hash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
            var previousMoved = false
            var newDestinationInstalled = false
            var committed = false
            try {
                if (destination.exists()) {
                    require(destination.renameTo(backup)) {
                        "نگهداری نسخه قبلی مدل برای جایگزینی امن ناموفق بود."
                    }
                    previousMoved = true
                }
                require(temporary.renameTo(destination)) {
                    "انتقال مدل به حافظه خصوصی برنامه ناموفق بود."
                }
                newDestinationInstalled = true
                val metadataCommitted = preferences.edit()
                    .putString("model_id", descriptor.id)
                    .putString("sha256", hash)
                    .putLong("size_bytes", copied)
                    .putLong("installed_at", System.currentTimeMillis())
                    .commit()
                require(metadataCommitted) { "ثبت مشخصات مدل در حافظه برنامه ناموفق بود." }
                committed = true
                // The verified model and metadata are committed; old-file cleanup is best effort.
                runCatching { backup.delete() }
                InstalledLocalAiModel(descriptor, destination, hash, copied)
            } catch (error: Exception) {
                if (!committed) {
                    if (newDestinationInstalled && destination.exists()) {
                        runCatching { destination.delete() }
                    }
                    if (previousMoved && backup.exists() && !backup.renameTo(destination)) {
                        error.addSuppressed(
                            IllegalStateException("بازیابی نسخه قبلی مدل زبانی ناموفق بود.")
                        )
                    }
                }
                throw error
            }
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            throw error
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") {
            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
        }
    }

    /** Removes only the explicitly installed local model; user chat and project data are untouched. */
    fun removeInstalledModel(): Boolean {
        val descriptor = preferences.getString("model_id", null)?.let { SazehbanLocalModelCatalog.findById(it) }
        if (descriptor == null) {
            return preferences.edit()
                .remove("model_id").remove("sha256").remove("size_bytes").remove("installed_at")
                .commit()
        }
        val installedFile = File(modelDirectory, descriptor.fileName)
        val tombstone = File(modelDirectory, descriptor.fileName + ".removing")
        if (tombstone.exists() && !tombstone.delete()) return false
        if (installedFile.exists() && !installedFile.renameTo(tombstone)) return false
        val metadataCleared = preferences.edit()
            .remove("model_id").remove("sha256").remove("size_bytes").remove("installed_at")
            .commit()
        if (!metadataCleared) {
            if (tombstone.exists()) tombstone.renameTo(installedFile)
            return false
        }
        if (tombstone.exists() && !tombstone.delete()) {
            // Metadata is already cleared; the orphaned file is not loadable and can be
            // safely cleaned on the next import rather than restoring stale metadata.
        }
        return true
    }

    fun statusText(): String {
        val model = installedModel()
        return if (model != null) {
            "${model.descriptor.displayName} وارد شده است؛ سازگاری و پاسخ‌دهی واقعی باید با آزمون زنده تأیید شود."
        } else {
            "مدل زبانی مولد نصب نشده است؛ موتور قواعدی و تحلیل محلی همچنان فعال است."
        }
    }
}
