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
        descriptor.expectedSizeBytes?.let { if (file.length() != it) return null }
        descriptor.expectedSha256?.let { if (!digest.equals(it, ignoreCase = true)) return null }
        return InstalledLocalAiModel(descriptor, file, digest, file.length())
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

    /**
     * Copies the pinned model shipped inside the APK into private app storage.
     * Runtime first-run setup is fully offline; the build pipeline verifies the
     * immutable source revision, byte length and SHA-256 before packaging it.
     */
    suspend fun ensureBundledRecommendedModel(): InstalledLocalAiModel = withContext(Dispatchers.IO) {
        installedModel()?.let { return@withContext it }
        val descriptor = SazehbanLocalModelCatalog.findById("qwen3-0.6b-int4")
            ?: throw IllegalStateException("مدل پیشنهادی سازه‌بان در کاتالوگ موجود نیست.")
        val expectedHash = descriptor.expectedSha256
            ?: throw IllegalStateException("هش قطعی مدل همراه برنامه تعریف نشده است.")
        val expectedSize = descriptor.expectedSizeBytes
            ?: throw IllegalStateException("اندازه قطعی مدل همراه برنامه تعریف نشده است.")
        val assetPath = "local-ai-models/" + descriptor.fileName
        val directory = modelDirectory.apply { mkdirs() }
        val destination = File(directory, descriptor.fileName)
        val temporary = File(directory, descriptor.fileName + ".bundled")
        val backup = File(directory, descriptor.fileName + ".previous")
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            appContext.assets.open(assetPath).buffered().use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied = Math.addExact(copied, count.toLong())
                        require(copied <= expectedSize) { "فایل مدل داخل APK بزرگ‌تر از اندازه تأییدشده است." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(copied == expectedSize) { "فایل مدل داخل APK ناقص یا دارای اندازه غیرمنتظره است." }
            val actualHash = digest.digest().joinToString("") {
                "%02x".format(Locale.ROOT, it.toInt() and 0xff)
            }
            require(actualHash.equals(expectedHash, ignoreCase = true)) {
                "صحت SHA-256 مدل همراه برنامه تأیید نشد."
            }
            if (backup.exists()) require(backup.delete()) { "پاک‌سازی نسخه پشتیبان قدیمی مدل ناموفق بود." }
            var previousMoved = false
            var newInstalled = false
            try {
                if (destination.exists()) {
                    require(destination.renameTo(backup)) { "نگهداری نسخه قبلی مدل ناموفق بود." }
                    previousMoved = true
                }
                require(temporary.renameTo(destination)) { "ثبت مدل همراه برنامه در حافظه خصوصی ناموفق بود." }
                newInstalled = true
                val committed = preferences.edit()
                    .putString("model_id", descriptor.id)
                    .putString("sha256", actualHash)
                    .putLong("size_bytes", copied)
                    .putLong("installed_at", System.currentTimeMillis())
                    .commit()
                require(committed) { "ثبت مشخصات مدل همراه برنامه ناموفق بود." }
                runCatching { backup.delete() }
                InstalledLocalAiModel(descriptor, destination, actualHash, copied)
            } catch (error: Exception) {
                if (newInstalled) runCatching { destination.delete() }
                if (previousMoved && backup.exists() && !backup.renameTo(destination)) {
                    error.addSuppressed(IllegalStateException("بازیابی نسخه قبلی مدل ناموفق بود."))
                }
                throw error
            }
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            throw error
        }
    }

    /**
     * First-run, zero-touch provisioning of the curated LiteRT Qwen3 model.
     * Partial downloads resume only while the official immutable blob ETag
     * and expected length remain unchanged. The ETag must be a SHA-256 digest.
     */
    suspend fun autoInstallRecommendedModel(): InstalledLocalAiModel = withContext(Dispatchers.IO) {
        val descriptor = SazehbanLocalModelCatalog.findById("qwen3-0.6b-int4")
            ?: throw IllegalStateException("مدل پیشنهادی سازه‌بان در کاتالوگ موجود نیست.")
        val directory = File(appContext.filesDir, "local-ai-models").apply { mkdirs() }
        val partial = File(directory, descriptor.fileName + ".download")
        val partialMetadata = File(directory, descriptor.fileName + ".download.meta")
        val verifiedTemp = File(directory, descriptor.fileName + ".verified")
        val destination = File(directory, descriptor.fileName)
        val backup = File(directory, descriptor.fileName + ".previous")
        val modelUrl = java.net.URL(
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/" + requireNotNull(descriptor.repositoryRevision) + "/" + descriptor.fileName
        )

        fun openConnection(method: String): java.net.HttpURLConnection =
            (modelUrl.openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = true
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "Sazehban-Android/1.0 model-provisioner")
            }

        val head = openConnection("HEAD")
        val etag: String
        val expectedBytes: Long
        try {
            val response = head.responseCode
            require(response in 200..299) {
                "منبع رسمی مدل در دسترس نیست (HTTP $response). نصب خودکار بعداً دوباره تلاش می‌کند."
            }
            val rawEtag = head.getHeaderField("X-Linked-Etag")
                ?: head.getHeaderField("ETag")
                ?: throw IllegalStateException("منبع مدل شناسه تمامیت فایل (ETag) ارائه نکرد.")
            etag = rawEtag.trim().removePrefix("W/").trim().trim('"').removePrefix("sha256:")
            require(etag.matches(Regex("[a-fA-F0-9]{64}"))) {
                "شناسه تمامیت مدل از نوع SHA-256 معتبر نیست؛ دانلود برای جلوگیری از نصب فایل تأییدنشده متوقف شد."
            }
            expectedBytes = head.getHeaderField("X-Linked-Size")?.toLongOrNull()
                ?.takeIf { it > 0L } ?: head.contentLengthLong
            require(expectedBytes in descriptor.minFileBytes..descriptor.maxFileBytes) {
                "اندازه مدل رسمی با کاتالوگ سازه‌بان مطابقت ندارد؛ نصب متوقف شد."
            }            require(expectedBytes == descriptor.expectedSizeBytes) {
                "اندازه مدل دریافت‌شده با نسخه قطعی سازه‌بان مطابقت ندارد."
            }
            require(etag.equals(descriptor.expectedSha256, ignoreCase = true)) {
                "هش منبع مدل با نسخه قطعی تأییدشده سازه‌بان برابر نیست."
            }
        } finally {
            head.disconnect()
        }

        val currentMetadata = "$etag\n$expectedBytes"
        val savedMetadata = if (partialMetadata.isFile) partialMetadata.readText().trim() else ""
        if (savedMetadata != currentMetadata || partial.length() > expectedBytes) {
            partial.delete()
            partialMetadata.delete()
        }

        if (partial.length() != expectedBytes) {
            val remaining = expectedBytes - partial.length().coerceAtLeast(0L)
            val available = android.os.StatFs(appContext.filesDir.absolutePath).availableBytes
            require(available >= remaining + 100L * 1024L * 1024L) {
                "فضای ذخیره‌سازی برای دریافت خودکار مدل کافی نیست."
            }
            partialMetadata.writeText(currentMetadata)
            val offset = partial.length().coerceAtLeast(0L)
            val connection = openConnection("GET")
            try {
                if (offset > 0L) {
                    connection.setRequestProperty("Range", "bytes=$offset-")
                    connection.setRequestProperty("If-Range", "\"$etag\"")
                }
                val response = connection.responseCode
                val append = offset > 0L && response == 206
                if (append) {
                    val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                    require(contentRange.startsWith("bytes $offset-")) {
                        "پاسخ ادامه دانلود با نقطه توقف قبلی سازگار نیست."
                    }
                } else {
                    require(response == 200 || response == 206) {
                        "دریافت مدل از منبع رسمی ناموفق بود (HTTP $response)."
                    }
                    if (response == 206) {
                        val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                        require(contentRange.startsWith("bytes 0-")) {
                            "منبع، محدوده آغاز دانلود را نادرست پاسخ داد."
                        }
                    }
                    partial.delete()
                }
                connection.inputStream.buffered().use { input ->
                    java.io.FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            } finally {
                connection.disconnect()
            }
        }

        require(partial.isFile && partial.length() == expectedBytes) {
            "دریافت مدل کامل نشده است؛ فایل ناقص نگه داشته شد تا در اجرای بعدی ادامه یابد."
        }
        val actualHash = sha256(partial)
        require(actualHash.equals(etag, ignoreCase = true) &&
            actualHash.equals(requireNotNull(descriptor.expectedSha256), ignoreCase = true)) {
            partial.delete()
            partialMetadata.delete()
            throw IllegalStateException("SHA-256 مدل با نسخه قطعی تأییدشده سازه‌بان برابر نیست؛ فایل حذف شد.")
        }

        verifiedTemp.delete()
        require(partial.renameTo(verifiedTemp)) { "آماده‌سازی اتمیک مدل تأییدشده ناموفق بود." }
        var previousMoved = false
        var installedNew = false
        try {
            if (backup.exists()) backup.delete()
            if (destination.exists()) {
                require(destination.renameTo(backup)) { "نگهداری نسخه قبلی مدل برای جایگزینی امن ناموفق بود." }
                previousMoved = true
            }
            require(verifiedTemp.renameTo(destination)) { "ثبت مدل تأییدشده در حافظه خصوصی ناموفق بود." }
            installedNew = true
            val committed = preferences.edit()
                .putString("model_id", descriptor.id)
                .putString("sha256", actualHash)
                .putLong("size_bytes", expectedBytes)
                .putLong("installed_at", System.currentTimeMillis())
                .commit()
            require(committed) { "ثبت مشخصات مدل در حافظه خصوصی ناموفق بود." }
            runCatching { backup.delete() }
            runCatching { partialMetadata.delete() }
            InstalledLocalAiModel(descriptor, destination, actualHash, expectedBytes)
        } catch (error: Exception) {
            if (installedNew) runCatching { destination.delete() }
            if (previousMoved && backup.exists() && !backup.renameTo(destination)) {
                error.addSuppressed(IllegalStateException("بازیابی نسخه قبلی مدل ناموفق بود."))
            }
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
