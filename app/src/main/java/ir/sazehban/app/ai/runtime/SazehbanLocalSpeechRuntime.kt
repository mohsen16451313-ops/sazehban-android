package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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

data class PersianSpeechVoice(
    val id: String,
    val displayName: String,
    val modelFileName: String
)

object PersianSpeechVoices {
    const val DEFAULT_ID = "amir"
    val all = listOf(
        PersianSpeechVoice("amir", "امیر", "fa_IR-amir-medium.onnx"),
        PersianSpeechVoice("ganji", "گنجی", "fa_IR-ganji-medium.onnx"),
        PersianSpeechVoice("ganji_adabi", "گنجی ادبی", "fa_IR-ganji_adabi-medium.onnx"),
        PersianSpeechVoice("gyro", "ژیرو", "fa_IR-gyro-medium.onnx"),
        PersianSpeechVoice("reza_ibrahim", "رضا ابراهیم", "fa_IR-reza_ibrahim-medium.onnx")
    )
    fun find(id: String): PersianSpeechVoice =
        all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT_ID }
}

data class InstalledPersianSpeechModel(
    val voiceId: String,
    val voiceName: String,
    val directory: File,
    val modelFile: File,
    val tokensFile: File,
    val phonemeDataDirectory: File,
    val sha256: String
)

class SazehbanSpeechModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "sazehban-speech")

    private fun directoryFor(voice: PersianSpeechVoice) =
        File(root, voice.modelFileName.removeSuffix(".onnx"))

    private data class SpeechAssets(
        val model: File,
        val tokens: File,
        val phonemeData: File
    )

    /**
     * Resolve a complete voice bundle whether the user selected the model
     * directory itself or a release archive wrapper containing that directory.
     * Ambiguous duplicate model files are rejected rather than guessed.
     */
    private fun resolveAssets(base: File, voice: PersianSpeechVoice): SpeechAssets? {
        if (!base.isDirectory) return null
        val matches = mutableListOf<File>()
        fun visit(directory: File, depth: Int) {
            if (depth > 12 || matches.size > 1) return
            directory.listFiles()?.forEach { child ->
                if (child.isDirectory) visit(child, depth + 1)
                else if (child.isFile && child.name == voice.modelFileName) matches += child
            }
        }
        visit(base, 0)
        val model = matches.singleOrNull() ?: return null
        val directory = model.parentFile ?: return null
        val tokens = File(directory, "tokens.txt")
        val phonemeData = File(directory, "espeak-ng-data")
        if (!model.isFile || model.length() !in 10_000_000L..180_000_000L ||
            !tokens.isFile || tokens.length() < 100L || !phonemeData.isDirectory
        ) return null
        return SpeechAssets(model, tokens, phonemeData)
    }

    /** Fast structural check for UI state; deliberately does not hash large model files. */
    fun hasInstalledModel(voiceId: String = PersianSpeechVoices.DEFAULT_ID): Boolean {
        val voice = PersianSpeechVoices.find(voiceId)
        return resolveAssets(directoryFor(voice), voice) != null
    }

    /** Full model fingerprint is calculated only when a worker prepares inference. */
    fun installedModel(voiceId: String = PersianSpeechVoices.DEFAULT_ID): InstalledPersianSpeechModel? {
        val voice = PersianSpeechVoices.find(voiceId)
        val assets = resolveAssets(directoryFor(voice), voice) ?: return null
        return InstalledPersianSpeechModel(
            voice.id, voice.displayName, assets.model.parentFile ?: directoryFor(voice),
            assets.model, assets.tokens, assets.phonemeData, sha256(assets.model)
        )
    }

    fun installedVoiceIds(): Set<String> =
        PersianSpeechVoices.all.filter { hasInstalledModel(it.id) }.mapTo(linkedSetOf()) { it.id }

    fun installedModels(): List<InstalledPersianSpeechModel> =
        PersianSpeechVoices.all.mapNotNull { installedModel(it.id) }

    suspend fun importModelFolder(
        treeUri: Uri,
        voiceId: String = PersianSpeechVoices.DEFAULT_ID
    ): InstalledPersianSpeechModel = withContext(Dispatchers.IO) {
        val voice = PersianSpeechVoices.find(voiceId)
        val target = directoryFor(voice)
        require(root.mkdirs() || root.isDirectory) { "ساخت پوشه مدل‌های گفتار ناموفق بود." }
        val staging = File(root, target.name + ".importing")
        val old = File(root, target.name + ".previous")
        // Recover an interrupted prior import before starting another transaction.
        if (old.exists()) {
            if (!target.exists() || installedModel(voice.id) == null) {
                if (target.exists()) deleteRecursively(target)
                require(old.renameTo(target)) { "بازیابی نسخه قبلی صدای فارسی ناموفق بود." }
            } else {
                deleteRecursively(old)
            }
        }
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
            require(resolveAssets(staging, voice) != null) {
                "مدل ${voice.modelFileName}، فایل tokens.txt و پوشه espeak-ng-data در یک پوشه معتبر پیدا نشدند؛ پوشه کامل مدل را انتخاب کنید."
            }
            var previousMoved = false
            var newTargetInstalled = false
            var committed = false
            try {
                if (target.exists()) {
                    require(target.renameTo(old)) { "نگهداری نسخه قبلی صدا ناموفق بود." }
                    previousMoved = true
                }
                require(staging.renameTo(target)) {
                    "انتقال مدل صدا به حافظه خصوصی سازه‌بان ناموفق بود."
                }
                newTargetInstalled = true
                val installed = requireNotNull(installedModel(voice.id)) {
                    "اعتبارسنجی نهایی صدای انتخاب‌شده ناموفق بود."
                }
                committed = true
                // Cleanup is post-commit and must never invalidate a verified new model.
                runCatching { deleteRecursively(old) }
                installed
            } catch (error: Exception) {
                runCatching { deleteRecursively(staging) }
                if (!committed) {
                    if (newTargetInstalled && target.exists()) {
                        runCatching { deleteRecursively(target) }
                    }
                    if (previousMoved && old.exists() && !old.renameTo(target)) {
                        error.addSuppressed(
                            IllegalStateException("بازیابی نسخه قبلی صدای فارسی ناموفق بود.")
                        )
                    }
                }
                throw error
            }
        } catch (error: Exception) {
            runCatching { deleteRecursively(staging) }
            throw error
        }
    }

    fun statusText(voiceId: String = PersianSpeechVoices.DEFAULT_ID): String {
        val voice = PersianSpeechVoices.find(voiceId)
        return if (hasInstalledModel(voice.id)) {
            "مدل صدای ${voice.displayName} وارد شده است؛ سازگاری و اجرای واقعی آن باید با آزمون زنده تأیید شود."
        } else {
            "مدل صدای ${voice.displayName} هنوز وارد نشده است؛ موتور گفتار دستگاه استفاده نمی‌شود."
        }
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

class SazehbanLocalSpeechRuntime {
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
        return digest.digest().joinToString("") {
            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
        }
    }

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
        require(model.modelFile.isFile && model.tokensFile.isFile &&
            model.tokensFile.length() >= 100L && model.phonemeDataDirectory.isDirectory
        ) {
            "مدل گفتار محلی کامل نیست؛ آن را دوباره وارد کنید."
        }
        require(sha256(model.modelFile).equals(model.sha256, ignoreCase = true)) {
            "هش فایل مدل گفتار تغییر کرده است؛ مدل را دوباره وارد کنید."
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
        val engine = OfflineTts(config = config)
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
