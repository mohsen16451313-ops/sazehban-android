package ir.sazehban.app.ai.runtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.googlecode.tesseract.android.TessBaseAPI
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ProcessedAssistantAttachment(
    val displayName: String,
    val mimeType: String,
    val localFile: File,
    val extractedText: String,
    val processingLabel: String
)

/**
 * Local, bounded attachment ingestion. This class deliberately implements OCR/text extraction,
 * not semantic vision, video understanding, or speech recognition.
 */
class SazehbanAssistantAttachmentProcessor(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.cacheDir, "assistant-attachments")
    private val ocrRoot = File(app.filesDir, "sazehban-ocr")
    private val persianAsr = SazehbanPersianAsrRuntime(app)
    private val maxBytes = 25L * 1024L * 1024L
    private val maxExtractedChars = 24_000

    private data class OcrModel(val code: String, val url: String, val sha: String, val max: Long)
    private val models = listOf(
        OcrModel("fas", "https://huggingface.co/pisar/tessdata_fast/resolve/b0bfda0b9456a8a6862ba4915d04d9d3536b94e1/fas.traineddata", "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505", 2_000_000L),
        OcrModel("ara", "https://huggingface.co/pisar/tessdata_fast/resolve/b0bfda0b9456a8a6862ba4915d04d9d3536b94e1/ara.traineddata", "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729", 3_000_000L)
    )

    suspend fun process(uri: Uri): ProcessedAssistantAttachment = withContext(Dispatchers.IO) {
        require(root.mkdirs() || root.isDirectory) { "ساخت فضای موقت پیوست‌ها ناموفق بود." }
        val name = queryName(uri)
        val declaredMime = app.contentResolver.getType(uri) ?: "application/octet-stream"
        val target = File(root, "${System.nanoTime()}-${safeName(name)}")
        try {
            var total = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            app.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "خواندن فایل «$name» ممکن نشد." }
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= maxBytes) { "فایل «$name» از سقف ۲۵ مگابایت بیشتر است." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            require(total > 0L) { "فایل «$name» خالی است." }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val mime = detectMime(target, declaredMime)
            val (text, label) = when {
                mime == "text/plain" || mime == "text/csv" -> {
                    val extracted = target.readText(Charsets.UTF_8)
                    require(extracted.length <= maxExtractedChars) { "متن فایل بیش از حد مجاز است." }
                    extracted to "متن فایل استخراج شد"
                }
                mime.startsWith("image/") -> {
                    ensureOcrModels()
                    val ocrText = recognizeImage(target)
                    val labels = labelImage(target)
                    val result = buildString {
                        append("برچسب‌های دیداری احتمالی (مدل طبقه‌بندی عمومی، نه پاسخ قطعی): ")
                        append(labels.ifEmpty { "برچسب قابل اتکایی شناسایی نشد." })
                        append("\\nمتن OCR فارسی/عربی:\\n")
                        append(ocrText)
                    }
                    result to "طبقه‌بندی دیداری محلی و OCR فارسی/عربی انجام شد؛ مدل، تصویر را مانند انسان توصیف یا درباره جزئیات آن استدلال نمی‌کند."
                }
                mime == "application/pdf" -> {
                    ensureOcrModels()
                    recognizePdf(target) to "OCR فارسی/عربی صفحات PDF انجام شد؛ این نتیجه نیازمند بازبینی است"
                }
                mime.startsWith("video/") -> {
                    val frames = inspectVideoFrames(target)
                    frames to "حداکثر ۶ فریم نمونه‌برداری‌شده با طبقه‌بندی دیداری محلی بررسی شدند؛ این قابلیت خلاصه‌ساز کامل ویدئو یا تشخیص گفتار نیست."
                }
                mime.startsWith("audio/") -> {
                    val transcript = persianAsr.transcribeWav(target)
                    require(transcript.isNotBlank()) { "از فایل صوتی متن قابل تشخیصی به دست نیامد." }
                    transcript to "گفتار فارسی فایل WAV با موتور محلی Shenava/Sherpa-ONNX تبدیل به متن شد؛ متن خروجی نیازمند بازبینی است."
                }
                else -> error("نوع فایل «$mime» برای استخراج متن پشتیبانی نمی‌شود.")
            }
            ProcessedAssistantAttachment(name, mime, target, text.take(maxExtractedChars), "$label؛ SHA-256: $hash")
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    private suspend fun labelImage(file: File): String =
        labelBitmap(BitmapFactory.decodeFile(file.absolutePath) ?: error("تصویر برای طبقه‌بندی باز نشد."))

    private suspend fun labelBitmap(bitmap: Bitmap): String {
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
        return try {
            val input = InputImage.fromBitmap(bitmap, 0)
            val labels = suspendCancellableCoroutine<List<String>> { continuation ->
                labeler.process(input)
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(
                            result.asSequence().filter { it.confidence >= 0.55f }
                                .sortedByDescending { it.confidence }.take(8)
                                .map { "${it.text} (${(it.confidence * 100).toInt()}٪)" }.toList()
                        )
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
            }
            labels.joinToString("، ")
        } finally {
            labeler.close()
        }
    }

    private suspend fun inspectVideoFrames(file: File): String {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: error("مدت ویدئو قابل تشخیص نیست.")
            require(durationMs in 1..120_000) { "فعلاً فقط ویدئوهای حداکثر ۲ دقیقه‌ای پشتیبانی می‌شوند." }
            val frameCount = minOf(6, ((durationMs + 9_999) / 10_000).toInt().coerceAtLeast(1))
            val output = StringBuilder()
            for (index in 0 until frameCount) {
                val timeMs = if (frameCount == 1) 0L else (index * durationMs / frameCount)
                val bitmap = retriever.getFrameAtTime(timeMs * 1_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: continue
                try {
                    val labels = labelBitmap(bitmap)
                    output.append("فریم حدود ").append(timeMs / 1000).append(" ثانیه: ")
                        .append(labels.ifBlank { "برچسبی با اطمینان کافی پیدا نشد." }).append("\\n")
                } finally {
                    bitmap.recycle()
                }
            }
            return output.toString().take(maxExtractedChars).ifBlank { "فریمی برای تحلیل استخراج نشد." }
        } finally {
            retriever.release()
        }
    }

    private fun queryName(uri: Uri): String {
        var result = "attachment"
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) result = it.getString(0)?.take(160)?.ifBlank { result } ?: result
        }
        return result
    }

    private fun safeName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "attachment" }

    private fun detectMime(file: File, declared: String): String {
        val header = ByteArray(16)
        file.inputStream().use { it.read(header) }
        return when {
            header.size >= 8 && header.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) -> "image/png"
            header.size >= 3 && header[0] == 0xff.toByte() && header[1] == 0xd8.toByte() && header[2] == 0xff.toByte() -> "image/jpeg"
            header.size >= 6 && String(header, 0, 6, Charsets.US_ASCII).startsWith("GIF8") -> "image/gif"
            header.size >= 12 && String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            header.size >= 5 && String(header, 0, 5, Charsets.US_ASCII) == "%PDF-" -> "application/pdf"
            declared.startsWith("image/") && isDecodableImage(file) -> declared
            declared == "text/plain" || declared == "text/csv" -> declared
            declared.startsWith("video/") -> declared
            declared.startsWith("audio/") -> declared
            else -> "application/octet-stream"
        }
    }

    private fun isDecodableImage(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return bounds.outWidth in 1..12_000 && bounds.outHeight in 1..12_000
    }

    private suspend fun ensureOcrModels() = withContext(Dispatchers.IO) {
        val directory = File(ocrRoot, "tessdata")
        require(directory.mkdirs() || directory.isDirectory) { "ساخت پوشه مدل OCR ناموفق بود." }
        models.forEach { model ->
            val target = File(directory, "${model.code}.traineddata")
            if (target.isFile && target.length() in 1..model.max && sha256(target) == model.sha) return@forEach
            val part = File(directory, "${model.code}.traineddata.part")
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Sazehban-Android-OCR/1.0")
                }
                check(connection.responseCode == HttpURLConnection.HTTP_OK) { "دریافت مدل OCR فارسی/عربی ناموفق بود." }
                connection.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var countTotal = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            countTotal += count
                            check(countTotal <= model.max) { "حجم مدل OCR نامعتبر است." }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
                check(part.length() in 1..model.max && sha256(part) == model.sha) { "اعتبارسنجی مدل OCR ناموفق بود." }
                check(part.renameTo(target)) { "ذخیره مدل OCR ناموفق بود." }
            } catch (error: Exception) {
                part.delete()
                throw error
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun recognizeImage(file: File): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "تصویر قابل رمزگشایی نیست." }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error("بازکردن تصویر برای OCR ناموفق بود.")
        return try { recognize(bitmap) } finally { bitmap.recycle() }
    }

    private fun recognizePdf(file: File): String {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        val engine = newOcrEngine()
        try {
            require(renderer.pageCount in 1..20) { "PDF باید بین ۱ تا ۲۰ صفحه داشته باشد." }
            val output = StringBuilder()
            for (index in 0 until renderer.pageCount) {
                val page = renderer.openPage(index)
                try {
                    val scale = minOf(1.5, 2400.0 / maxOf(page.width, page.height).toDouble())
                    val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    try {
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val text = recognizeWithEngine(engine, bitmap)
                        if (text.isNotBlank()) output.append("\n--- صفحه ").append(index + 1).append(" ---\n").append(text)
                        require(output.length <= maxExtractedChars) { "متن استخراج‌شده PDF بیش از حد مجاز است." }
                    } finally { bitmap.recycle() }
                } finally { page.close() }
            }
            return output.toString().trim()
        } finally {
            engine.recycle()
            renderer.close()
            descriptor.close()
        }
    }

    private fun recognize(bitmap: Bitmap): String {
        val engine = newOcrEngine()
        return try { recognizeWithEngine(engine, bitmap) } finally { engine.recycle() }
    }

    private fun newOcrEngine(): TessBaseAPI {
        val engine = TessBaseAPI()
        check(engine.init(ocrRoot.absolutePath, "fas+ara")) { "موتور OCR فارسی/عربی آماده نشد." }
        return engine
    }

    private fun recognizeWithEngine(engine: TessBaseAPI, bitmap: Bitmap): String {
        engine.setPageSegMode(6)
        engine.setImage(bitmap)
        val text = engine.getUTF8Text().orEmpty().trim()
        require(text.length <= maxExtractedChars) { "متن OCR بیش از حد مجاز است." }
        return text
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
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
