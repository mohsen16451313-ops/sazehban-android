package ir.sazehban.app.ai.runtime

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Local Persian speech recognition using Shenava Koochik sherpa-onnx NeMo CTC.
 * The model expects 16 kHz mono audio and its ONNX metadata disables per-feature normalization.
 */
class SazehbanPersianAsrRuntime(context: Context) {
    private val root = File(context.applicationContext.filesDir, "sazehban-asr/shenava-koochik-v1")
    private val modelUrl = "https://huggingface.co/Reza2kn/Shenava-Koochik-v1.0-sherpa-onnx/resolve/main/model.onnx"
    private val tokensUrl = "https://huggingface.co/Reza2kn/Shenava-Koochik-v1.0-sherpa-onnx/resolve/main/tokens.txt"
    private val maxModelBytes = 500L * 1024L * 1024L

    suspend fun ensureInstalled(onProgress: (String) -> Unit = {}): Pair<File, File> =
        withContext(Dispatchers.IO) {
            require(root.mkdirs() || root.isDirectory) { "ساخت پوشه موتور گفتار فارسی ناموفق بود." }
            downloadVerified("model.onnx", modelUrl, maxModelBytes, onProgress)
            downloadVerified("tokens.txt", tokensUrl, 2L * 1024L * 1024L, onProgress)
            val model = File(root, "model.onnx")
            val tokens = File(root, "tokens.txt")
            require(model.isFile && model.length() > 10_000_000L && tokens.isFile && tokens.length() > 100L) {
                "بسته مدل گفتار فارسی ناقص است."
            }
            model to tokens
        }

    private fun downloadVerified(name: String, url: String, maxBytes: Long, onProgress: (String) -> Unit) {
        val target = File(root, name)
        val part = File(root, name + ".part")
        val meta = File(root, name + ".part.meta")
        var head: HttpURLConnection? = null
        try {
            head = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Sazehban-Android-ASR/1.0")
            }
            check(head.responseCode in 200..299) { "بررسی سرور مدل گفتار ناموفق بود." }
            val etag = (head.getHeaderField("X-Linked-Etag") ?: head.getHeaderField("ETag"))?.trim()?.trim('"')
            val sha = etag?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
                ?: error("سرور برای " + name + " شناسه SHA-256 معتبر ارائه نکرد؛ دریافت امن متوقف شد.")
            val expected = (head.getHeaderField("X-Linked-Size") ?: head.getHeaderField("Content-Length"))?.toLongOrNull()
                ?: error("اندازه رسمی " + name + " مشخص نیست.")
            require(expected in 1..maxBytes) { "اندازه فایل مدل گفتار خارج از محدوده مجاز است." }
            head.disconnect()
            head = null

            var offset = if (part.isFile && meta.isFile && meta.readText() == etag + "|" + expected && part.length() <= expected) part.length() else 0L
            if (offset == 0L) {
                part.delete()
                meta.writeText(etag + "|" + expected)
            }
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 120_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Sazehban-Android-ASR/1.0")
                if (offset > 0L) {
                    setRequestProperty("Range", "bytes=" + offset + "-")
                    setRequestProperty("If-Range", etag)
                }
            }
            try {
                val code = connection.responseCode
                if (offset > 0L && code != HttpURLConnection.HTTP_PARTIAL) {
                    part.delete()
                    meta.writeText(etag + "|" + expected)
                    error("سرور ادامه دریافت را نپذیرفت؛ فایل ناقص حذف شد و دریافت باید دوباره آغاز شود.")
                }
                check(code == if (offset > 0L) HttpURLConnection.HTTP_PARTIAL else HttpURLConnection.HTTP_OK) {
                    "دریافت مدل گفتار ناموفق بود: HTTP " + code
                }
                if (offset > 0L) check(connection.getHeaderField("Content-Range").orEmpty().startsWith("bytes " + offset + "-")) {
                    "پاسخ Range با بخش دریافت‌شده مطابقت ندارد."
                }
                connection.inputStream.use { input ->
                    FileOutputStream(part, offset > 0L).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var total = offset
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= expected && total <= maxBytes) { "حجم دریافتی مدل گفتار از مقدار رسمی بیشتر شد." }
                            output.write(buffer, 0, count)
                            if (total % (8L * 1024L * 1024L) < count) {
                                onProgress("دریافت " + name + ": " + (total / (1024L * 1024L)) + " مگابایت")
                            }
                        }
                        output.fd.sync()
                    }
                }
            } finally {
                connection.disconnect()
            }
            check(part.length() == expected) { "دریافت " + name + " ناقص است؛ فایل موقت برای ادامه نگهداری شد." }
            check(sha256(part).equals(sha, ignoreCase = true)) {
                part.delete()
                meta.delete()
                "اعتبار SHA-256 مدل گفتار تأیید نشد."
            }
            if (target.exists()) target.delete()
            check(part.renameTo(target)) { "نصب فایل " + name + " ناموفق بود." }
            meta.delete()
            onProgress("فایل " + name + " با SHA-256 تأیید و نصب شد.")
        } finally {
            head?.disconnect()
        }
    }

    suspend fun transcribePcm16kMono(samples: FloatArray, threads: Int = 2): String =
        withContext(Dispatchers.Default) {
            require(samples.isNotEmpty()) { "صدای ضبط‌شده خالی است." }
            require(samples.size <= 16_000 * 180) { "مدت صدا از ۳ دقیقه بیشتر است." }
            require(threads in 1..4) { "تعداد رشته‌های پردازشی نامعتبر است." }
            val (modelFile, tokensFile) = ensureInstalled()
            val modelConfig = OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = modelFile.absolutePath),
                tokens = tokensFile.absolutePath,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80, dither = 0.0f),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search",
                maxActivePaths = 4
            )
            val recognizer = OfflineRecognizer(config = config)
            try {
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(samples, 16_000)
                    recognizer.decode(stream)
                    PersianSpeechTextNormalizer.normalize(recognizer.getResult(stream).text)
                } finally {
                    stream.release()
                }
            } finally {
                recognizer.release()
            }
        }

    suspend fun transcribePcm16kMono(bytes: ByteArray): String {
        require(bytes.isNotEmpty() && bytes.size % 2 == 0) { "داده صوتی PCM16 معتبر نیست." }
        val samples = FloatArray(bytes.size / 2)
        var offset = 0
        for (i in samples.indices) {
            val value = ((bytes[offset + 1].toInt() shl 8) or (bytes[offset].toInt() and 0xff)).toShort()
            samples[i] = value / 32768.0f
            offset += 2
        }
        return transcribePcm16kMono(samples)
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
}
