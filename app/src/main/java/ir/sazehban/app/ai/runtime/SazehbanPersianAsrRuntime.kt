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
        val backup = File(root, name + ".previous")
        var head: HttpURLConnection? = null
        try {
            head = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 30_000
                readTimeout = 45_000
                instanceFollowRedirects = true
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "Sazehban-Android-ASR/1.1")
            }
            val headCode = head.responseCode
            check(headCode in 200..299) { "بررسی سرور مدل گفتار ناموفق بود: HTTP " + headCode }
            // Hugging Face may expose the immutable blob digest as "sha256:<hex>".
            val rawEtag = (head.getHeaderField("X-Linked-Etag") ?: head.getHeaderField("ETag"))
                ?.trim()?.removePrefix("W/")?.trim()?.trim('"')
            val sha = rawEtag?.removePrefix("sha256:")?.takeIf {
                it.matches(Regex("[0-9a-fA-F]{64}"))
            } ?: error("سرور برای " + name + " شناسه SHA-256 معتبر ارائه نکرد؛ دریافت امن متوقف شد.")
            val expected = (head.getHeaderField("X-Linked-Size")?.toLongOrNull()
                ?: head.contentLengthLong).takeIf { it > 0L }
                ?: error("اندازه رسمی " + name + " مشخص نیست.")
            require(expected in 1..maxBytes) { "اندازه فایل مدل گفتار خارج از محدوده مجاز است." }
            head.disconnect()
            head = null

            if (target.isFile && target.length() == expected &&
                sha256(target).equals(sha, ignoreCase = true)) {
                onProgress("مدل " + name + " از قبل نصب و صحت‌سنجی شده است.")
                return
            }

            val expectedMeta = rawEtag + "|" + expected
            var offset = if (part.isFile && meta.isFile &&
                meta.readText() == expectedMeta && part.length() <= expected) part.length() else 0L
            if (offset == 0L) {
                part.delete()
                meta.writeText(expectedMeta)
            } else {
                onProgress("ادامه دریافت " + name + " از " + (offset * 100L / expected).coerceIn(0L, 99L) + "٪")
            }

            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 120_000
                instanceFollowRedirects = true
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "Sazehban-Android-ASR/1.1")
                if (offset > 0L) {
                    setRequestProperty("Range", "bytes=" + offset + "-")
                    setRequestProperty("If-Range", rawEtag)
                }
            }
            try {
                val code = connection.responseCode
                val append = offset > 0L && code == HttpURLConnection.HTTP_PARTIAL
                if (append) {
                    val contentRange = connection.getHeaderField("Content-Range").orEmpty()
                    check(contentRange.startsWith("bytes " + offset + "-") &&
                        contentRange.substringAfterLast('/').toLongOrNull() == expected) {
                        "پاسخ ادامه دانلود با اندازه و نقطه توقف قبلی مطابقت ندارد."
                    }
                } else {
                    check(code == HttpURLConnection.HTTP_OK) {
                        "دریافت مدل گفتار ناموفق بود: HTTP " + code
                    }
                    // A server may ignore Range and return the complete file.
                    // Restart cleanly instead of appending duplicate bytes.
                    offset = 0L
                    part.delete()
                    meta.writeText(expectedMeta)
                }

                val contentLength = connection.getHeaderField("Content-Length")?.toLongOrNull()
                if (contentLength != null) {
                    check(offset + contentLength <= expected) {
                        "حجم پاسخ سرور از اندازه رسمی مدل بیشتر است."
                    }
                }
                onProgress("دریافت " + name + ": " + (offset * 100L / expected).coerceIn(0L, 99L) + "٪")
                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var total = offset
                        var lastPercent = (total * 100L / expected).toInt()
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= expected && total <= maxBytes) {
                                "حجم دریافتی مدل گفتار از مقدار رسمی بیشتر شد."
                            }
                            output.write(buffer, 0, count)
                            val percent = (total * 100L / expected).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress("دریافت " + name + ": " + percent.coerceAtMost(99) + "٪")
                            }
                        }
                        output.fd.sync()
                    }
                }
            } finally {
                connection.disconnect()
            }

            check(part.isFile && part.length() == expected) {
                "دریافت " + name + " ناقص است؛ فایل موقت نگهداری شد تا در اجرای بعدی ادامه یابد."
            }
            check(sha256(part).equals(sha, ignoreCase = true)) {
                part.delete()
                meta.delete()
                "اعتبار SHA-256 مدل گفتار تأیید نشد؛ فایل ناقص یا تغییرکرده حذف شد."
            }

            // Replace atomically and retain the previous verified model until commit succeeds.
            if (backup.exists()) backup.delete()
            var previousMoved = false
            var newInstalled = false
            try {
                if (target.exists()) {
                    check(target.renameTo(backup)) { "نگهداری مدل قبلی برای جایگزینی امن ناموفق بود." }
                    previousMoved = true
                }
                check(part.renameTo(target)) { "نصب فایل " + name + " ناموفق بود." }
                newInstalled = true
                check(target.length() == expected && sha256(target).equals(sha, ignoreCase = true)) {
                    "اعتبارسنجی نهایی فایل نصب‌شده " + name + " ناموفق بود."
                }
                runCatching { backup.delete() }
                meta.delete()
                onProgress("فایل " + name + " با SHA-256 تأیید و نصب شد.")
            } catch (error: Exception) {
                if (newInstalled) runCatching { target.delete() }
                if (previousMoved && backup.exists() && !backup.renameTo(target)) {
                    error.addSuppressed(IllegalStateException("بازیابی مدل قبلی " + name + " ناموفق بود."))
                }
                throw error
            }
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

    suspend fun transcribeWav(file: File): String = withContext(Dispatchers.IO) {
        require(file.isFile && file.length() in 44..(25L * 1024L * 1024L)) { "فایل WAV خالی یا بزرگ‌تر از ۲۵ مگابایت است." }
        val bytes = file.readBytes()
        fun u16(pos: Int): Int = (bytes[pos].toInt() and 0xff) or ((bytes[pos + 1].toInt() and 0xff) shl 8)
        fun u32(pos: Int): Long = (u16(pos).toLong() or (u16(pos + 2).toLong() shl 16))
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "فعلاً فقط فایل WAV استاندارد برای تشخیص گفتار پشتیبانی می‌شود." }
        var cursor = 12
        var format = -1
        var channels = 0
        var sampleRate = 0
        var bits = 0
        var dataOffset = -1
        var dataLength = 0
        while (cursor + 8 <= bytes.size) {
            val id = String(bytes, cursor, 4, Charsets.US_ASCII)
            val length = u32(cursor + 4)
            require(length <= Int.MAX_VALUE && cursor + 8L + length <= bytes.size) { "ساختار WAV ناقص است." }
            val start = cursor + 8
            if (id == "fmt " && length >= 16) {
                format = u16(start)
                channels = u16(start + 2)
                sampleRate = u32(start + 4).toInt()
                bits = u16(start + 14)
            } else if (id == "data") {
                dataOffset = start
                dataLength = length.toInt()
            }
            cursor = start + length.toInt() + (length.toInt() and 1)
        }
        require(format == 1 && bits == 16 && channels in 1..2 && sampleRate in 8_000..48_000 &&
            dataOffset >= 0 && dataLength >= 2 && dataLength % (2 * channels) == 0) {
            "WAV باید PCM شانزده‌بیتی، تک‌کاناله یا دوکاناله و با نرخ ۸ تا ۴۸ کیلوهرتز باشد."
        }
        val frames = dataLength / (2 * channels)
        require(frames <= sampleRate * 180) { "مدت فایل صوتی از ۳ دقیقه بیشتر است." }
        val mono = FloatArray(frames)
        var p = dataOffset
        for (i in 0 until frames) {
            var sum = 0
            repeat(channels) {
                sum += ((bytes[p + 1].toInt() shl 8) or (bytes[p].toInt() and 0xff)).toShort().toInt()
                p += 2
            }
            mono[i] = sum.toFloat() / channels / 32768.0f
        }
        val resampled = if (sampleRate == 16_000) mono else {
            val outSize = (frames.toLong() * 16_000L / sampleRate).toInt().coerceAtLeast(1)
            FloatArray(outSize) { index ->
                val source = index.toDouble() * sampleRate / 16_000.0
                val left = source.toInt().coerceIn(0, frames - 1)
                val right = (left + 1).coerceAtMost(frames - 1)
                val fraction = (source - left).toFloat()
                mono[left] * (1f - fraction) + mono[right] * fraction
            }
        }
        transcribePcm16kMono(resampled)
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
