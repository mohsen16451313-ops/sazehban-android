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
