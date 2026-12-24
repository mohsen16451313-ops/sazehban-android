package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

data class InstalledPersianSpeechModel(
    val directory: File,
    val modelFile: File,
    val tokensFile: File,
    val phonemeDataDirectory: File,
    val sha256: String
)

/**
 * Imports an extracted Persian VITS model folder into app-private storage.
 * The speech engine never calls Android TextToSpeech or an external server.
 */
class SazehbanSpeechModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val target = File(appContext.filesDir, "sazehban-speech/fa_IR-amir-medium")

    fun installedModel(): InstalledPersianSpeechModel? {
        val model = File(target, "fa_IR-amir-medium.onnx")
        val tokens = File(target, "tokens.txt")
        val phonemeData = File(target, "espeak-ng-data")
        if (!model.isFile || model.length() < 10_000_000L ||
            !tokens.isFile || tokens.length() < 100L || !phonemeData.isDirectory
        ) return null
        return InstalledPersianSpeechModel(target, model, tokens, phonemeData, sha256(model))
    }

    suspend fun importModelFolder(treeUri: Uri): InstalledPersianSpeechModel = withContext(Dispatchers.IO) {
        val staging = File(target.parentFile, target.name + ".importing")
        deleteRecursively(staging)
        require(staging.mkdirs()) { "ساخت پوشه موقت مدل گفتار ناموفق بود." }
        var totalBytes = 0L
        var fileCount = 0

        fun copyDirectory(documentUri: Uri, destination: File, depth: Int) {
            require(depth <= 12) { "عمق پوشه مدل غیرمجاز است." }
            val documentId = DocumentsContract.getDocumentId(documentUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            appContext.contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val childId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2).orEmpty()
                    require(name.isNotBlank() && name != "." && name != ".." &&
                        !name.contains('/') && !name.contains('\\')) {
                        "نام فایل داخل مدل معتبر نیست."
                    }
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    val output = File(destination, name)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        require(output.mkdirs() || output.isDirectory) { "ساخت پوشه مدل ناموفق بود." }
                        copyDirectory(childUri, output, depth + 1)
                    } else {
                        fileCount++
                        require(fileCount <= 4_000) { "تعداد فایل‌های مدل بیش از حد مجاز است." }
                        appContext.contentResolver.openInputStream(childUri).use { input ->
                            requireNotNull(input) { "خواندن یکی از فایل‌های مدل ممکن نشد." }
                            FileOutputStream(output).use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    totalBytes += count
                                    require(totalBytes <= 220L * 1024L * 1024L) {
                                        "حجم مدل از سقف ۲۲۰ مگابایت بیشتر است."
                                    }
                                    out.write(buffer, 0, count)
                                }
                                out.fd.sync()
                            }
                        }
                    }
                }
            } ?: error("پوشه انتخاب‌شده قابل خواندن نیست.")
        }

        try {
            val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            copyDirectory(rootUri, staging, 0)
            val model = File(staging, "fa_IR-amir-medium.onnx")
            val tokens = File(staging, "tokens.txt")
            val phonemeData = File(staging, "espeak-ng-data")
            require(model.isFile && model.length() in 10_000_000L..180_000_000L) {
                "فایل fa_IR-amir-medium.onnx در پوشه انتخاب‌شده نیست یا اندازه آن نامعتبر است."
            }
            require(tokens.isFile && tokens.length() >= 100L && phonemeData.isDirectory) {
                "فایل tokens.txt یا پوشه espeak-ng-data پیدا نشد؛ پوشه مدل را کامل انتخاب کنید."
            }
            val old = File(target.parentFile, target.name + ".previous")
            deleteRecursively(old)
            if (target.exists()) require(target.renameTo(old)) { "نگهداری نسخه قبلی مدل ناموفق بود." }
            if (!staging.renameTo(target)) {
                if (old.exists()) old.renameTo(target)
                error("انتقال مدل به حافظه خصوصی سازه‌بان ناموفق بود.")
            }
            deleteRecursively(old)
            requireNotNull(installedModel()) { "اعتبارسنجی نهایی مدل گفتار ناموفق بود." }
        } catch (error: Exception) {
            deleteRecursively(staging)
            throw error
        }
    }

    fun statusText(): String = if (installedModel() != null) {
        "مدل گفتار فارسی داخل حافظه خصوصی سازه‌بان نصب و آماده اجراست؛ بدون اینترنت."
    } else {
        "مدل گفتار فارسی هنوز وارد نشده است؛ موتور گفتار دستگاه استفاده نمی‌شود."
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }
}

/** Persian text cleanup shared by assistant speech and media narration. */
object PersianSpeechTextNormalizer {
    fun normalize(input: String): String = buildString(input.length) {
        input.forEach { ch ->
            when (ch) {
                'ي', 'ى' -> append('ی')
                'ك' -> append('ک')
                '\u0640', '\u200e', '\u200f', '\u202a', '\u202b', '\u202c',
                '\u202d', '\u202e', '\u2066', '\u2067', '\u2068', '\u2069' -> Unit
                else -> append(ch)
            }
        }
    }.replace(Regex("[\\t ]+"), " ")
        .replace(Regex(" *([،؛؟.!:]) *"), "$1 ")
        .replace(Regex(" {2,}"), " ")
        .trim()
}

/**
 * Neural VITS inference is local. DSP post-processing is intentionally kept
 * separate from phoneme generation so it can be benchmarked and tuned safely.
 */
class SazehbanLocalSpeechRuntime {
    suspend fun synthesizeToWav(
        model: InstalledPersianSpeechModel,
        text: String,
        output: File,
        speed: Float = 1.0f,
        threads: Int = 2
    ): File = withContext(Dispatchers.IO) {
        val normalized = PersianSpeechTextNormalizer.normalize(text)
        require(normalized.isNotBlank()) { "متن گویندگی خالی است." }
        require(normalized.length <= 8_000) { "متن برای یک نوبت گویندگی بیش از حد طولانی است؛ آن را به چند بخش تقسیم کنید." }
        require(speed in 0.80f..1.20f) { "سرعت گفتار خارج از محدوده امن است." }
        require(threads in 1..4) { "تعداد رشته‌های پردازشی نامعتبر است." }
        require(model.modelFile.isFile && model.tokensFile.isFile && model.phonemeDataDirectory.isDirectory) {
            "مدل گفتار محلی کامل نیست؛ آن را دوباره وارد کنید."
        }

        output.parentFile?.mkdirs()
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = model.modelFile.absolutePath,
                    tokens = model.tokensFile.absolutePath,
                    dataDir = model.phonemeDataDirectory.absolutePath
                ),
                numThreads = threads,
                debug = false
            ),
            maxNumSentences = 1
        )
        val engine = OfflineTts(config)
        try {
            val generated = engine.generateWithConfigAndCallback(
                text = normalized,
                config = GenerationConfig(sid = 0, speed = speed, silenceScale = 0.2f),
                callback = { 1 }
            )
            check(generated.samples.isNotEmpty() && generated.sampleRate > 0) {
                "موتور گفتار خروجی صوتی معتبر تولید نکرد."
            }
            check(generated.save(output.absolutePath)) { "ذخیره فایل صوتی ناموفق بود." }
            check(output.isFile && output.length() > 1_024L) { "فایل صوتی خروجی ناقص است." }
            output
        } finally {
            engine.release()
        }
    }
}
