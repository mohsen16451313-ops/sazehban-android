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
    val file: File,
    val sha256: String,
    val sizeBytes: Long
)

/**
 * Imports a user-selected, explicitly licensed model into app-private storage.
 * It never downloads a model or sends project data to a remote inference service.
 */
class SazehbanLocalModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val modelDirectory = File(appContext.filesDir, "local-ai-models")
    private val modelFile = File(modelDirectory, SazehbanLocalModelCatalog.FILE_NAME)
    private val preferences = appContext.getSharedPreferences("sazehban_local_ai_model", Context.MODE_PRIVATE)

    fun installedModel(): InstalledLocalAiModel? {
        if (!modelFile.isFile) return null
        val size = modelFile.length()
        if (size !in SazehbanLocalModelCatalog.MIN_FILE_BYTES..SazehbanLocalModelCatalog.MAX_FILE_BYTES) return null
        val digest = preferences.getString("sha256", null).orEmpty()
        if (digest.length != 64) return null
        return InstalledLocalAiModel(modelFile, digest, size)
    }

    suspend fun importModel(uri: Uri): InstalledLocalAiModel = withContext(Dispatchers.IO) {
        val displayName = appContext.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }.orEmpty()
        require(displayName == SazehbanLocalModelCatalog.FILE_NAME) {
            "فایل انتخاب‌شده مدل رسمی پشتیبانی‌شده نیست. نام مورد انتظار: ${SazehbanLocalModelCatalog.FILE_NAME}"
        }

        val availableBytes = StatFs(appContext.filesDir.absolutePath).availableBytes
        require(availableBytes >= 600_000_000L) {
            "فضای خالی کافی نیست؛ دست‌کم ۶۰۰ مگابایت فضای آزاد لازم است."
        }
        modelDirectory.mkdirs()
        val temporary = File(modelDirectory, SazehbanLocalModelCatalog.FILE_NAME + ".importing")
        if (temporary.exists()) temporary.delete()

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
                        require(copied <= SazehbanLocalModelCatalog.MAX_FILE_BYTES) {
                            "حجم فایل از اندازه مدل پشتیبانی‌شده بیشتر است."
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(copied in SazehbanLocalModelCatalog.MIN_FILE_BYTES..SazehbanLocalModelCatalog.MAX_FILE_BYTES) {
                "حجم فایل با مدل Qwen3 0.6B سازگار نیست؛ فایل ناقص یا اشتباه است."
            }

            val hash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
            if (modelFile.exists()) require(modelFile.delete()) { "جایگزینی مدل قبلی ممکن نشد." }
            require(temporary.renameTo(modelFile)) { "انتقال امن مدل به حافظه داخلی برنامه ناموفق بود." }
            preferences.edit()
                .putString("model_id", SazehbanLocalModelCatalog.MODEL_ID)
                .putString("sha256", hash)
                .putLong("size_bytes", copied)
                .putLong("installed_at", System.currentTimeMillis())
                .apply()
            InstalledLocalAiModel(modelFile, hash, copied)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    fun statusText(): String = if (installedModel() != null) {
        "مدل زبانی محلی نصب است؛ پردازش مولد روی همین دستگاه انجام می‌شود."
    } else {
        "مدل زبانی مولد هنوز نصب نشده است؛ موتور قواعدی و تحلیل محلی همچنان فعال است."
    }
}
