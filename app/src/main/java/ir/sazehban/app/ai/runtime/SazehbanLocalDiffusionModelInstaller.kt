package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class InstalledLocalDiffusionModel(
    val file: File,
    val originalName: String,
    val sha256: String,
    val sizeBytes: Long
)

/**
 * Imports user-provided Stable Diffusion weights into private app storage.
 * Only non-executable tensor containers are accepted; importing does not mean
 * that the native runtime has validated model compatibility.
 */
class SazehbanLocalDiffusionModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, "local-diffusion-models")
    private val preferences = appContext.getSharedPreferences("sazehban_local_diffusion", Context.MODE_PRIVATE)

    fun installedModel(): InstalledLocalDiffusionModel? {
        val storedName = preferences.getString("stored_name", null) ?: return null
        val originalName = preferences.getString("original_name", null) ?: return null
        val digest = preferences.getString("sha256", null).orEmpty()
        val size = preferences.getLong("size_bytes", -1L)
        val file = File(directory, storedName)
        if (!file.isFile || size <= 0L || file.length() != size || digest.length != 64) return null
        return InstalledLocalDiffusionModel(file, originalName, digest, size)
    }

    suspend fun importModel(uri: Uri): InstalledLocalDiffusionModel = withContext(Dispatchers.IO) {
        val metadata = appContext.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                (if (nameIndex >= 0) cursor.getString(nameIndex) else null) to
                    (if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L)
            } else null
        } ?: throw IllegalArgumentException("مشخصات فایل مدل خوانده نشد.")

        val originalName = metadata.first.orEmpty()
        val extension = originalName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        // GGUF is a language-model container, not a supported Stable Diffusion
        // checkpoint for StableDiffusionBridge.initModel.
        require(extension == "safetensors") {
            "در مسیر فعلی Stable Diffusion فقط checkpoint با قالب safetensors پشتیبانی می‌شود."
        }
        require(originalName.length in 1..180 && !originalName.contains('/') && !originalName.contains('\\')) {
            "نام فایل مدل معتبر نیست."
        }
        val declaredSize = metadata.second
        require(declaredSize <= MAX_MODEL_BYTES) { "حجم مدل از سقف مجاز ۱۲ گیگابایت بیشتر است." }
        if (declaredSize > 0L) {
            require(StatFs(appContext.filesDir.absolutePath).availableBytes >= declaredSize + MIN_FREE_AFTER_IMPORT) {
                "پس از واردکردن مدل، فضای آزاد کافی برای اجرای امن باقی نمی‌ماند."
            }
        }

        directory.mkdirs()
        val storedName = "diffusion_${UUID.randomUUID()}.$extension"
        val temporary = File(directory, storedName + ".importing")
        val destination = File(directory, storedName)
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("خواندن فایل مدل ممکن نشد.")
            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        copied = Math.addExact(copied, count.toLong())
                        require(copied <= MAX_MODEL_BYTES) { "حجم فایل مدل از سقف مجاز بیشتر است." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(copied >= MIN_MODEL_BYTES) { "فایل انتخاب‌شده برای یک مدل مولد معتبر بیش از حد کوچک است." }
            require(copied >= MIN_MODEL_BYTES) {
                "فایل انتخاب‌شده از حداقل اندازه لازم برای checkpoint تصویر کوچک‌تر است."
            }
            require(declaredSize <= 0L || copied == declaredSize) { "اندازه فایل با مشخصات منبع یکسان نیست؛ فایل ناقص است." }
            require(StatFs(appContext.filesDir.absolutePath).availableBytes >= MIN_FREE_AFTER_IMPORT) {
                "فضای ذخیره‌سازی برای تکمیل ورود مدل کافی نیست."
            }
            require(temporary.renameTo(destination)) { "ثبت اتمیک فایل مدل ناموفق بود." }

            val hash = digest.digest().joinToString("") {
                "%02x".format(Locale.ROOT, it.toInt() and 0xff)
            }
            val oldStoredName = preferences.getString("stored_name", null)
            val committed = preferences.edit()
                .putString("stored_name", storedName)
                .putString("original_name", originalName)
                .putString("sha256", hash)
                .putLong("size_bytes", copied)
                .putLong("imported_at", System.currentTimeMillis())
                .commit()
            if (!committed) {
                destination.delete()
                throw IllegalStateException("ثبت مشخصات مدل در حافظه برنامه ناموفق بود.")
            }
            if (!oldStoredName.isNullOrBlank() && oldStoredName != storedName) {
                File(directory, oldStoredName).delete()
            }
            InstalledLocalDiffusionModel(destination, originalName, hash, copied)
        } catch (error: Exception) {
            temporary.delete()
            destination.delete()
            throw error
        }
    }

    fun statusText(): String = installedModel()?.let {
        "مدل ${it.originalName} وارد شده است؛ سازگاری آن هنوز با بارگذاری واقعی موتور بررسی نشده است."
    } ?: "مدل مولد تصویر محلی نصب نشده است."

    companion object {
        const val MAX_MODEL_BYTES = 12L * 1024L * 1024L * 1024L
        const val MIN_MODEL_BYTES = 200L * 1024L * 1024L
        const val MIN_FREE_AFTER_IMPORT = 750L * 1024L * 1024L
    }
}
