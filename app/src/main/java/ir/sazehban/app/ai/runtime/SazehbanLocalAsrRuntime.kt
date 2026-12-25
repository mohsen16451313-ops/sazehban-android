package ir.sazehban.app.ai.runtime

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import ir.sazehban.app.creative.CreativeTaskEngine
import ir.sazehban.app.creative.CreativeTaskInput
import ir.sazehban.app.creative.CreativeTaskOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

data class InstalledWhisperModel(
    val directory: File,
    val encoder: File,
    val decoder: File,
    val tokens: File,
    val sha256: String
)

class SazehbanWhisperModelInstaller(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "sazehban-asr/whisper-fa")

    private fun resolveModelAssets(): Triple<File, File, File>? {
        if (!root.isDirectory) return null
        fun findUnique(predicate: (File) -> Boolean): File? {
            val matches = mutableListOf<File>()
            fun visit(directory: File, depth: Int) {
                if (depth > 8 || matches.size > 1) return
                directory.listFiles()?.forEach { child ->
                    if (child.isDirectory) visit(child, depth + 1)
                    else if (child.isFile && predicate(child)) matches += child
                }
            }
            visit(root, 0)
            return matches.singleOrNull()
        }
        // Model bundles are often wrapped in release-name directories.
        // Resolve assets recursively and reject ambiguous duplicates.
        val encoder = findUnique { it.name.contains("encoder", true) && it.extension.equals("onnx", true) }
            ?: return null
        val decoder = findUnique { it.name.contains("decoder", true) && it.extension.equals("onnx", true) }
            ?: return null
        val tokens = findUnique { it.name.equals("tokens.txt", true) } ?: return null
        if (tokens.length() < 100L || encoder.length() < 1_000_000L || decoder.length() < 1_000_000L) return null
        return Triple(encoder, decoder, tokens)
    }

    /** Fast UI readiness check; does not read or hash gigabytes of model data. */
    fun hasInstalledModel(): Boolean = resolveModelAssets() != null

    /** Full fingerprints are calculated only for background import/inference work. */
    fun installedModel(): InstalledWhisperModel? {
        val assets = resolveModelAssets() ?: return null
        val encoder = assets.first
        val decoder = assets.second
        val tokens = assets.third
        return InstalledWhisperModel(root, encoder, decoder, tokens, sha256(encoder, decoder, tokens))
    }

    suspend fun importFolder(tree: Uri): InstalledWhisperModel = withContext(Dispatchers.IO) {
        val parent = root.parentFile ?: error("مسیر ذخیره مدل نامعتبر است.")
        require(parent.mkdirs() || parent.isDirectory)
        val staging = File(parent, "whisper-fa.importing")
        val backup = File(parent, "whisper-fa.previous")
        // Recover an interrupted previous import before touching its backup.
        // A valid current model means the prior replacement committed and only
        // best-effort backup cleanup was interrupted.
        if (backup.exists()) {
            if (installedModel() == null) {
                if (root.exists()) deleteTree(root)
                require(backup.renameTo(root)) {
                    "بازیابی مدل قبلی Whisper پس از توقف ناگهانی ناموفق بود."
                }
            } else {
                runCatching { deleteTree(backup) }
            }
        }
        deleteTree(staging)
        require(staging.mkdirs())
        var bytes = 0L
        var count = 0
        fun copyFolder(documentUri: Uri, target: File, depth: Int) {
            require(depth <= 8) { "ساختار پوشه مدل بیش از حد عمیق است." }
            val id = DocumentsContract.getDocumentId(documentUri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
            app.contentResolver.query(children, cols, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val childId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2).orEmpty()
                    require(name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\'))
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, childId)
                    val out = File(target, name)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        require(out.mkdirs() || out.isDirectory)
                        copyFolder(uri, out, depth + 1)
                    } else {
                        count++
                        require(count <= 100) { "تعداد فایل‌های مدل غیرعادی است." }
                        app.contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input)
                            FileOutputStream(out).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    bytes += n
                                    require(bytes <= 1_500L * 1024L * 1024L) { "حجم مدل از ۱٫۵ گیگابایت بیشتر است." }
                                    output.write(buffer, 0, n)
                                }
                                output.fd.sync()
                            }
                        }
                    }
                }
            } ?: error("خواندن پوشه مدل ممکن نیست.")
        }
        var previousMoved = false
        var newRootInstalled = false
        try {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            copyFolder(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), staging, 0)
            fun findUniqueAsset(base: File, predicate: (File) -> Boolean): File? {
                val matches = mutableListOf<File>()
                fun visit(directory: File, depth: Int) {
                    require(depth <= 8) { "ساختار پوشه مدل بیش از حد عمیق است." }
                    directory.listFiles()?.forEach { child ->
                        if (child.isDirectory) visit(child, depth + 1)
                        else if (child.isFile && predicate(child)) matches += child
                        require(matches.size <= 1) { "چند فایل هم‌نام یا مبهم برای اجزای مدل پیدا شد." }
                    }
                }
                visit(base, 0)
                return matches.singleOrNull()
            }
            val encoder = findUniqueAsset(staging) {
                it.name.contains("encoder", true) && it.extension.equals("onnx", true) && it.length() >= 1_000_000L
            }
            val decoder = findUniqueAsset(staging) {
                it.name.contains("decoder", true) && it.extension.equals("onnx", true) && it.length() >= 1_000_000L
            }
            val tokens = findUniqueAsset(staging) { it.name.equals("tokens.txt", true) && it.length() >= 100L }
            require(encoder != null && decoder != null && tokens != null) {
                "پوشه مدل باید شامل encoder*.onnx، decoder*.onnx و tokens.txt معتبر باشد؛ فایل‌های تکراری پذیرفته نمی‌شوند."
            }
            deleteTree(backup)
            if (root.exists()) {
                require(root.renameTo(backup)) { "نگهداری مدل قبلی ناموفق بود." }
                previousMoved = true
            }
            require(staging.renameTo(root)) { "انتقال مدل به حافظه خصوصی ناموفق بود." }
            newRootInstalled = true
            val validated = installedModel()
                ?: error("اعتبارسنجی نهایی مدل Whisper ناموفق بود.")
            // Commit the validated replacement before best-effort backup cleanup.
            previousMoved = false
            runCatching { deleteTree(backup) }
            validated
        } catch (e: Exception) {
            runCatching { deleteTree(staging) }
            // Roll back every failure after the previous model has been moved,
            // including exceptions thrown during post-install validation.
            if (newRootInstalled && root.exists()) runCatching { deleteTree(root) }
            if (previousMoved && backup.exists() && !backup.renameTo(root)) {
                e.addSuppressed(IllegalStateException("بازیابی مدل قبلی Whisper ناموفق بود."))
            }
            throw e
        }
    }

    private fun sha256(vararg files: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        files.forEach { file -> file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        } }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
    private fun deleteTree(file: File) { if (file.isDirectory) file.listFiles()?.forEach(::deleteTree); file.delete() }
}

/** Strict PCM WAV reader: little-endian PCM16 mono/stereo only; rejects compressed/ambiguous inputs. */
object SazehbanPcmWav {
    data class Audio(val samples: FloatArray, val sampleRate: Int, val channels: Int)

    fun read(bytes: ByteArray, maxDurationSeconds: Int = 1_800): Audio {
        require(bytes.size >= 44 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE") { "فایل WAV معتبر نیست." }
        val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var format = -1
        var channels = 0
        var rate = 0
        var bits = 0
        var dataOffset = -1
        var dataLength = 0
        while (offset + 8 <= bytes.size) {
            val id = ascii(bytes, offset, 4)
            val length = view.getInt(offset + 4).toLong() and 0xffffffffL
            val start = offset + 8
            require(length <= Int.MAX_VALUE && start.toLong() + length <= bytes.size) { "ساختار chunk فایل WAV ناقص است." }
            when (id) {
                "fmt " -> {
                    require(length >= 16)
                    format = view.getShort(start).toInt() and 0xffff
                    channels = view.getShort(start + 2).toInt() and 0xffff
                    rate = view.getInt(start + 4)
                    bits = view.getShort(start + 14).toInt() and 0xffff
                }
                "data" -> { dataOffset = start; dataLength = length.toInt() }
            }
            offset = start + length.toInt() + (length.toInt() and 1)
        }
        require(format == 1 && bits == 16 && channels in 1..2) { "فقط WAV از نوع PCM شانزده‌بیتی mono/stereo پشتیبانی می‌شود." }
        require(rate in 8_000..96_000 && dataOffset >= 0 && dataLength > 0 && dataLength % (2 * channels) == 0) { "مشخصات یا داده صوتی WAV معتبر نیست." }
        val frames = dataLength / (2 * channels)
        require(frames.toLong() <= rate.toLong() * maxDurationSeconds) { "مدت فایل صوتی از سقف ۳۰ دقیقه بیشتر است." }
        val samples = FloatArray(frames * channels)
        for (i in samples.indices) samples[i] = view.getShort(dataOffset + i * 2) / 32768f
        return Audio(samples, rate, channels)
    }

    fun mono16k(audio: Audio): FloatArray {
        val frames = audio.samples.size / audio.channels
        val mono = FloatArray(frames) { frame ->
            if (audio.channels == 1) audio.samples[frame]
            else (audio.samples[frame * 2] + audio.samples[frame * 2 + 1]) * 0.5f
        }
        if (audio.sampleRate == 16_000) return mono
        val outputFrames = (frames.toLong() * 16_000L / audio.sampleRate).coerceAtLeast(1L).toInt()
        return FloatArray(outputFrames) { index ->
            val position = index.toDouble() * audio.sampleRate / 16_000.0
            val left = position.toInt().coerceIn(0, frames - 1)
            val right = (left + 1).coerceAtMost(frames - 1)
            val fraction = (position - left).toFloat()
            mono[left] + (mono[right] - mono[left]) * fraction
        }
    }

    private fun ascii(bytes: ByteArray, start: Int, count: Int) = buildString { repeat(count) { append(bytes[start + it].toInt().toChar()) } }
}

class SazehbanLocalAsrRuntime {
    suspend fun transcribe(model: InstalledWhisperModel, wav: ByteArray, language: String = "fa"): String = withContext(Dispatchers.Default) {
        require(language in setOf("fa", "en", "ar", "ru", "tr")) { "زبان تشخیص گفتار پشتیبانی نمی‌شود." }
        val audio = SazehbanPcmWav.mono16k(SazehbanPcmWav.read(wav))
        require(audio.isNotEmpty())
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = model.encoder.absolutePath,
                    decoder = model.decoder.absolutePath,
                    language = language,
                    task = "transcribe"
                ),
                tokens = model.tokens.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
                modelType = "whisper"
            )
        )
        val recognizer = OfflineRecognizer(config = config)
        try {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(audio, 16_000)
                recognizer.decode(stream)
                val result = recognizer.getResult(stream).text.trim()
                require(result.isNotBlank()) { "مدل گفتار خروجی متنی تولید نکرد." }
                PersianSpeechTextNormalizer.normalize(result)
            } finally { stream.release() }
        } finally { recognizer.release() }
    }
}

/** Adapter for orchestrated, offline transcription tasks. */
class LocalWhisperAsrTaskEngine(private val context: Context) : CreativeTaskEngine {
    override val engineId: String = ENGINE_ID
    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val uri = Uri.parse(input.task.parameters["audioUri"] ?: error("audioUri الزامی است."))
        val language = input.task.parameters["language"] ?: "fa"
        val installer = SazehbanWhisperModelInstaller(context)
        val model = installer.installedModel() ?: error("ابتدا مدل Whisper سازگار را وارد کنید.")
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= 160 * 1024 * 1024) { "فایل صوتی از سقف ۱۶۰ مگابایت بیشتر است." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("خواندن فایل صوتی انتخاب‌شده ناموفق بود.")
        val text = kotlinx.coroutines.runBlocking { SazehbanLocalAsrRuntime().transcribe(model, bytes, language) }
        val directory = File(context.filesDir, "asr_transcripts").apply { mkdirs() }
        val output = File(directory, "transcript_${System.currentTimeMillis()}.txt")
        val temp = File(directory, output.name + ".part")
        FileOutputStream(temp).use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        require(temp.renameTo(output)) { "ذخیره متن پیاده‌سازی‌شده ناموفق بود." }
        val digest = MessageDigest.getInstance("SHA-256").digest(output.readBytes())
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        return CreativeTaskOutput(output.absolutePath, 90, mapOf(
            "format" to "text/plain", "language" to language, "sha256" to digest,
            "model" to "sherpa-onnx-whisper-local", "offline" to "true"
        )).also { it.validate() }
    }

    companion object { const val ENGINE_ID = "speech.asr.whisper.local" }
}
