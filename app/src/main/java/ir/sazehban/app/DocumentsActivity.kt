package ir.sazehban.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ir.sazehban.app.data.ReceiptInvoiceExtractor
import ir.sazehban.app.data.ScannedDocumentDraftEntity
import ir.sazehban.app.data.ScannedInvoiceDraftRegistrar
import ir.sazehban.app.data.ScannedReceiptDraftRegistrar
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import com.googlecode.tesseract.android.TessBaseAPI


private data class OcrModel(val code: String, val url: String, val sha256: String, val maxBytes: Long)

private val persianArabicModels = listOf(
    OcrModel(
        "fas",
        "https://huggingface.co/pisar/tessdata_fast/resolve/b0bfda0b9456a8a6862ba4915d04d9d3536b94e1/fas.traineddata",
        "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505",
        2_000_000L
    ),
    OcrModel(
        "ara",
        "https://huggingface.co/pisar/tessdata_fast/resolve/b0bfda0b9456a8a6862ba4915d04d9d3536b94e1/ara.traineddata",
        "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729",
        3_000_000L
    )
)

private fun tesseractRoot(context: Context): File =
    File(context.filesDir, "sazehban-ocr").apply { mkdirs() }

private fun tesseractModelsReady(context: Context): Boolean {
    val directory = File(tesseractRoot(context), "tessdata")
    return persianArabicModels.all { model ->
        val file = File(directory, "${model.code}.traineddata")
        file.isFile && file.length() in 1..model.maxBytes && runCatching { sha256(file) == model.sha256 }.getOrDefault(false)
    }
}

private suspend fun downloadPersianArabicModels(context: Context) = withContext(Dispatchers.IO) {
    val tessdata = File(tesseractRoot(context), "tessdata").apply { mkdirs() }
    persianArabicModels.forEach { model ->
        val target = File(tessdata, "${model.code}.traineddata")
        if (target.isFile && sha256(target) == model.sha256) return@forEach
        val temporary = File(tessdata, "${model.code}.traineddata.part")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Sazehban-Android-OCR/1.0")
            }
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "دریافت مدل ${model.code} ناموفق بود (HTTP ${connection.responseCode})."
            }
            val declaredLength = connection.contentLengthLong
            check(declaredLength == -1L || declaredLength in 1..model.maxBytes) { "اندازه مدل ${model.code} معتبر نیست." }
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= model.maxBytes) { "حجم مدل ${model.code} بیش از حد مجاز است." }
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(temporary.length() in 1..model.maxBytes && (declaredLength <= 0L || temporary.length() == declaredLength)) {
                "دریافت مدل ${model.code} ناقص است."
            }
            check(sha256(temporary) == model.sha256) { "اعتبارسنجی امنیتی مدل ${model.code} ناموفق بود." }
            check(temporary.renameTo(target)) { "ذخیره مدل ${model.code} ناموفق بود." }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }
}

private suspend fun importPersianArabicModels(context: Context, uris: List<Uri>) = withContext(Dispatchers.IO) {
    require(uris.size == 2) { "دقیقاً دو فایل fas.traineddata و ara.traineddata انتخاب کنید." }
    val supplied = linkedMapOf<String, Uri>()
    uris.forEach { uri ->
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            .orEmpty()
        require(name in setOf("fas.traineddata", "ara.traineddata")) { "نام فایل مدل پشتیبانی نمی‌شود: $name" }
        require(supplied.put(name, uri) == null) { "یک فایل مدل دوبار انتخاب شده است." }
    }
    require(supplied.keys == setOf("fas.traineddata", "ara.traineddata")) {
        "هر دو مدل فارسی و عربی باید انتخاب شوند."
    }
    val root = tesseractRoot(context)
    val staging = File(root, "tessdata.importing")
    val current = File(root, "tessdata")
    val backup = File(root, "tessdata.previous")
    // Recover a prior interrupted replacement before staging another model pair.
    if (backup.exists()) {
        if (!current.exists() || !tesseractModelsReady(context)) {
            if (current.exists()) current.deleteRecursively()
            require(backup.renameTo(current)) { "بازیابی مدل‌های قبلی OCR ناموفق بود." }
        } else {
            backup.deleteRecursively()
        }
    }
    staging.deleteRecursively()
    require(staging.mkdirs()) { "ساخت پوشه موقت مدل‌های OCR ناموفق بود." }
    try {
        persianArabicModels.forEach { model ->
            val fileName = "${model.code}.traineddata"
            val uri = requireNotNull(supplied[fileName])
            val temporary = File(staging, fileName)
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "خواندن فایل $fileName ناموفق بود." }
                FileOutputStream(temporary).use { output ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= model.maxBytes) { "حجم فایل $fileName از حد مجاز بیشتر است." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    require(total > 0L && actual == model.sha256) { "هش امنیتی $fileName معتبر نیست." }
                }
            }
        }
        var previousMoved = false
        var newCurrentInstalled = false
        var committed = false
        try {
            if (current.exists()) {
                require(current.renameTo(backup)) { "نگهداری مدل‌های قبلی OCR ناموفق بود." }
                previousMoved = true
            }
            require(staging.renameTo(current)) { "ثبت اتمی مدل‌های OCR ناموفق بود." }
            newCurrentInstalled = true
            check(tesseractModelsReady(context)) { "اعتبارسنجی نهایی مدل‌های OCR ناموفق بود." }
            committed = true
            // Cleanup is post-commit; it must not invalidate a verified model pair.
            runCatching { backup.deleteRecursively() }
        } catch (error: Exception) {
            runCatching { staging.deleteRecursively() }
            if (!committed) {
                if (newCurrentInstalled && current.exists()) {
                    runCatching { current.deleteRecursively() }
                }
                if (previousMoved && backup.exists() && !backup.renameTo(current)) {
                    error.addSuppressed(IllegalStateException("بازیابی مدل‌های قبلی OCR ناموفق بود."))
                }
            }
            throw error
        }
    } catch (error: Exception) {
        runCatching { staging.deleteRecursively() }
        throw error
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/**
 * Produces a grayscale, contrast-normalized candidate while preserving the original.
 * OCR runs against both candidates and keeps the result with the strongest engine confidence.
 */
private fun prepareOcrBitmap(source: android.graphics.Bitmap): android.graphics.Bitmap {
    val longest = maxOf(source.width, source.height)
    val scale = minOf(1.6, 2600.0 / longest.toDouble()).coerceAtLeast(1.0)
    val width = (source.width * scale).toInt().coerceAtLeast(1)
    val height = (source.height * scale).toInt().coerceAtLeast(1)
    val scaled = if (width != source.width || height != source.height) {
        android.graphics.Bitmap.createScaledBitmap(source, width, height, true)
    } else source
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    val histogram = IntArray(256)
    val luminance = IntArray(pixels.size)
    for (i in pixels.indices) {
        val color = pixels[i]
        val gray = ((Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000)
        luminance[i] = gray
        histogram[gray]++
    }
    val total = pixels.size
    val lowTarget = (total * 0.02).toInt()
    val highTarget = (total * 0.98).toInt()
    var cumulative = 0
    var low = 0
    var high = 255
    for (i in histogram.indices) {
        cumulative += histogram[i]
        if (cumulative >= lowTarget) { low = i; break }
    }
    cumulative = 0
    for (i in histogram.indices) {
        cumulative += histogram[i]
        if (cumulative >= highTarget) { high = i; break }
    }
    val range = (high - low).coerceAtLeast(32)
    for (i in pixels.indices) {
        val value = (((luminance[i] - low) * 255) / range).coerceIn(0, 255)
        pixels[i] = Color.rgb(value, value, value)
    }
    val result = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
    result.setPixels(pixels, 0, width, 0, 0, width, height)
    if (scaled !== source) scaled.recycle()
    return result
}

private fun recognizeBestTesseractCandidate(
    engine: TessBaseAPI,
    source: android.graphics.Bitmap
): String {
    val enhanced = prepareOcrBitmap(source)
    try {
        var bestText = ""
        var bestScore = Float.NEGATIVE_INFINITY
        // Single-block is often better for receipts; AUTO is retained as a fallback for mixed layouts.
        for (candidate in listOf(source, enhanced)) {
            for (pageMode in listOf(6, 3)) {
                engine.setPageSegMode(pageMode)
                engine.setImage(candidate)
                val text = engine.getUTF8Text().orEmpty().trim()
                val confidence = engine.meanConfidence().toFloat()
                val score = confidence + minOf(text.length, 2000) * 0.005f
                if (text.isNotBlank() && score > bestScore) {
                    bestScore = score
                    bestText = text
                }
            }
        }
        return bestText
    } finally {
        enhanced.recycle()
    }
}

private fun recognizePersianArabic(context: Context, imageFile: File): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "ابعاد تصویر معتبر نیست." }
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 2600) sampleSize *= 2
    val bitmap = BitmapFactory.decodeFile(
        imageFile.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
    ) ?: error("تصویر برای OCR قابل بازکردن نیست.")
    val engine = TessBaseAPI()
    try {
        check(engine.init(tesseractRoot(context).absolutePath, "fas+ara")) {
            "موتور فارسی و عربی آماده نشد؛ مدل‌های زبانی را دوباره دریافت کنید."
        }
        return recognizeBestTesseractCandidate(engine, bitmap)
    } finally {
        engine.recycle()
        bitmap.recycle()
    }
}

private fun recognizePersianArabicPdf(context: Context, pdfFile: File): String {
    val descriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(descriptor)
    val engine = TessBaseAPI()
    try {
        require(renderer.pageCount in 1..30) { "تعداد صفحات PDF باید بین ۱ تا ۳۰ باشد؛ فایل را به بخش‌های کوچک‌تر تقسیم کنید." }
        check(engine.init(tesseractRoot(context).absolutePath, "fas+ara")) {
            "موتور فارسی و عربی آماده نشد؛ مدل‌های زبانی را دریافت کنید."
        }
        val output = StringBuilder()
        for (index in 0 until renderer.pageCount) {
            val page = renderer.openPage(index)
            try {
                val scale = minOf(1.5, 2600.0 / maxOf(page.width, page.height).toDouble())
                val width = (page.width * scale).toInt().coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = android.graphics.Bitmap.createBitmap(
                    width, height, android.graphics.Bitmap.Config.ARGB_8888
                )
                try {
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val pageText = recognizeBestTesseractCandidate(engine, bitmap)
                    if (pageText.isNotBlank()) {
                        output.append("\n--- صفحه ").append(index + 1).append(" ---\n").append(pageText)
                    }
                    check(output.length <= 60_000) {
                        "متن استخراج‌شده بیش از حد مجاز است؛ PDF را به بخش‌های کوچک‌تر تقسیم کنید."
                    }
                } finally {
                    bitmap.recycle()
                }
            } finally {
                page.close()
            }
        }
        return output.toString().trim()
    } finally {
        engine.recycle()
        renderer.close()
        descriptor.close()
    }
}

private data class ProjectDocument(
    val id: String, val name: String, val uri: String, val mimeType: String,
    val category: String, val addedAt: Long, val storedPath: String = "", val extractedText: String = ""
)



/** Reads every page locally. OCR output is only a review aid and never proves payment. */
private suspend fun recognizeDocumentText(
    context: Context,
    file: File,
    mimeType: String,
    persianArabicReady: Boolean
): String = withContext(Dispatchers.IO) {
    if (mimeType == "application/pdf" && persianArabicReady) return@withContext recognizePersianArabicPdf(context, file)
    if (mimeType.startsWith("image/") && persianArabicReady) return@withContext recognizePersianArabic(context, file)
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        suspend fun recognize(image: InputImage): String =
            kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                recognizer.process(image)
                    .addOnSuccessListener { value -> if (continuation.isActive) continuation.resume(value.text.trim()) }
                    .addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWith(Result.failure(error)) }
            }
        if (mimeType.startsWith("image/")) return@withContext recognize(InputImage.fromFilePath(context, providerUri(context, file)))
        require(mimeType == "application/pdf") { "قالب فایل برای OCR پشتیبانی نمی‌شود." }
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            require(renderer.pageCount in 1..30) { "تعداد صفحات PDF باید بین ۱ تا ۳۰ باشد." }
            val output = StringBuilder()
            for (index in 0 until renderer.pageCount) {
                val page = renderer.openPage(index)
                try {
                    val scale = minOf(1.0, 2200.0 / maxOf(page.width, page.height).toDouble())
                    val bitmap = android.graphics.Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1),
                        android.graphics.Bitmap.Config.ARGB_8888
                    )
                    try {
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pageText = recognize(InputImage.fromBitmap(bitmap, 0))
                        if (pageText.isNotBlank()) output.append("\n--- صفحه ").append(index + 1).append(" ---\n").append(pageText)
                        check(output.length <= 60_000) { "متن استخراج‌شده بیش از حد مجاز است." }
                    } finally { bitmap.recycle() }
                } finally { page.close() }
            }
            output.toString().trim()
        } finally { renderer.close(); descriptor.close() }
    } finally { recognizer.close() }
}



private fun accountingProjectKeyForDocuments(project: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        .take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun scanExtractionPayload(rawText: String, documentType: String): String {
    val draft = ReceiptInvoiceExtractor.extract(rawText)
    fun field(value: Any?, confidence: Float, source: String?): JSONObject =
        JSONObject().put("value", value ?: JSONObject.NULL)
            .put("confidence", confidence)
            .put("sourceText", source ?: JSONObject.NULL)
    val lineArray = JSONArray()
    draft.lines.forEach { line ->
        lineArray.put(JSONObject()
            .put("description", field(line.description.value, line.description.confidence, line.description.sourceText))
            .put("quantity", field(line.quantity.value, line.quantity.confidence, line.quantity.sourceText))
            .put("unitPriceMinor", field(line.unitPriceMinor.value, line.unitPriceMinor.confidence, line.unitPriceMinor.sourceText))
            .put("lineTotalMinor", field(line.lineTotalMinor.value, line.lineTotalMinor.confidence, line.lineTotalMinor.sourceText)))
    }
    return JSONObject()
        .put("documentType", documentType)
        .put("vendorName", field(draft.vendorName.value, draft.vendorName.confidence, draft.vendorName.sourceText))
        .put("invoiceNumber", field(draft.invoiceNumber.value, draft.invoiceNumber.confidence, draft.invoiceNumber.sourceText))
        .put("issueDateText", field(draft.issueDateText.value, draft.issueDateText.confidence, draft.issueDateText.sourceText))
        .put("subtotalMinor", field(draft.subtotalMinor.value, draft.subtotalMinor.confidence, draft.subtotalMinor.sourceText))
        .put("discountMinor", field(draft.discountMinor.value, draft.discountMinor.confidence, draft.discountMinor.sourceText))
        .put("taxMinor", field(draft.taxMinor.value, draft.taxMinor.confidence, draft.taxMinor.sourceText))
        .put("totalMinor", field(draft.totalMinor.value, draft.totalMinor.confidence, draft.totalMinor.sourceText))
        .put("currency", field(draft.currency.value, draft.currency.confidence, draft.currency.sourceText))
        .put("lines", lineArray)
        .put("warnings", JSONArray(draft.warnings))
        .put("requiresHumanReview", true)
        .toString()
}

private fun documentStoreKey(project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "project_documents_$encoded"
}
private fun readProjectDocuments(context: Context, project: String): MutableList<ProjectDocument> {
    val raw = context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
        .getString(documentStoreKey(project), "[]") ?: "[]"
    return try {
        val array = JSONArray(raw)
        MutableList(array.length()) { i ->
            val item = array.getJSONObject(i)
            ProjectDocument(item.getString("id"), item.getString("name"), item.optString("uri", ""),
                item.optString("mimeType", "application/octet-stream"), item.optString("category", "سایر"),
                item.optLong("addedAt"), item.optString("storedPath", ""), item.optString("extractedText", ""))
        }
    } catch (_: Exception) { mutableListOf() }
}
private fun saveProjectDocuments(context: Context, project: String, documents: List<ProjectDocument>) {
    val array = JSONArray()
    documents.forEach { doc ->
        array.put(JSONObject().put("id", doc.id).put("name", doc.name).put("uri", doc.uri)
            .put("mimeType", doc.mimeType).put("category", doc.category)
            .put("addedAt", doc.addedAt).put("storedPath", doc.storedPath).put("extractedText", doc.extractedText))
    }
    context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).edit()
        .putString(documentStoreKey(project), array.toString()).apply()
}
private fun safeFileName(name: String): String =
    name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").replace(Regex("\\s+"), "_")
        .take(100).trim('_').ifBlank { "سند" }
private fun projectFolder(context: Context, project: String): File {
    val key = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return File(context.filesDir, "project-documents/$key").apply { mkdirs() }
}
private fun copyIntoProject(context: Context, project: String, source: Uri, displayName: String): File {
    val folder = projectFolder(context, project)
    val uniqueName = "${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_${safeFileName(displayName)}"
    val target = File(folder, uniqueName)
    val temporary = File(folder, "$uniqueName.part")
    try {
        context.contentResolver.openInputStream(source).use { input ->
            requireNotNull(input) { "امکان خواندن فایل انتخاب‌شده وجود ندارد." }
            temporary.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        check(temporary.length() > 0L) { "فایل انتخاب‌شده خالی است." }
        check(temporary.renameTo(target)) { "ذخیره نهایی فایل انجام نشد." }
        return target
    } catch (error: Exception) {
        temporary.delete()
        target.delete()
        throw error
    }
}
private fun providerUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
private fun documentDisplayUri(context: Context, doc: ProjectDocument): Uri? {
    if (doc.storedPath.isNotBlank()) {
        val file = File(context.filesDir, doc.storedPath)
        if (!file.exists()) return null
        return providerUri(context, file)
    }
    return doc.uri.takeIf { it.isNotBlank() }?.let(Uri::parse)
}

class DocumentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name")?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("project_name", "پروژه نمونه") ?: "پروژه نمونه"
        setContent { SazehbanTheme { ProjectDocumentsScreen(project) } }
    }
}

@Composable
private fun ProjectDocumentsScreen(project: String) {
    val context = LocalContext.current
    val language = remember { SazehbanLanguage.load(context) }
    val documents = remember(project) {
        mutableStateListOf<ProjectDocument>().apply { addAll(readProjectDocuments(context, project)) }
    }
    var category by remember { mutableStateOf("سایر") }
    var search by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var documentName by remember { mutableStateOf("") }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var ocrBusyId by remember { mutableStateOf<String?>(null) }
    var ocrModelsReady by remember { mutableStateOf(tesseractModelsReady(context)) }
    var ocrModelBusy by remember { mutableStateOf(false) }
    val documentScope = rememberCoroutineScope()
    val ocrModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            ocrModelBusy = true
            notice = "در حال واردکردن و اعتبارسنجی محلی مدل‌های OCR…"
            documentScope.launch {
                val result = runCatching { importPersianArabicModels(context, uris) }
                ocrModelsReady = result.isSuccess && tesseractModelsReady(context)
                ocrModelBusy = false
                notice = if (ocrModelsReady) "مدل‌های فارسی و عربی از فایل‌های انتخابی وارد شدند؛ OCR اکنون آفلاین است."
                else "ورود مدل‌های OCR ناموفق بود: ${result.exceptionOrNull()?.message ?: "اعتبارسنجی ناموفق"}"
            }
        }
    }
    val ocrQueueMutex = remember { Mutex() }
    var reviewDocument by remember { mutableStateOf<ProjectDocument?>(null) }
    var reviewedText by remember { mutableStateOf("") }
    var reviewedName by remember { mutableStateOf("") }
    var reviewedCategory by remember { mutableStateOf("") }
    var pendingExportText by remember { mutableStateOf("") }
    var pendingExportName by remember { mutableStateOf("document") }
    var pendingScannedDrafts by remember { mutableStateOf<List<ScannedDocumentDraftEntity>>(emptyList()) }
    var invoiceReviewDraft by remember { mutableStateOf<ScannedDocumentDraftEntity?>(null) }
    var invoiceVendor by remember { mutableStateOf("") }
    var invoiceNumber by remember { mutableStateOf("") }
    var invoiceDate by remember { mutableStateOf("") }
    var invoiceSubtotal by remember { mutableStateOf("") }
    var invoiceDiscount by remember { mutableStateOf("") }
    var invoiceTax by remember { mutableStateOf("") }
    var invoiceTotal by remember { mutableStateOf("") }
    var invoiceCurrency by remember { mutableStateOf("") }
    var invoiceSaving by remember { mutableStateOf(false) }
    var receiptReviewDraft by remember { mutableStateOf<ScannedDocumentDraftEntity?>(null) }
    var receiptVendor by remember { mutableStateOf("") }
    var receiptAmount by remember { mutableStateOf("") }
    var receiptDate by remember { mutableStateOf("") }
    var receiptDescription by remember { mutableStateOf("") }
    var receiptSaving by remember { mutableStateOf(false) }

    fun addStoredFile(file: File, mime: String, displayName: String, selectedCategory: String = category) {
        val relative = file.relativeTo(context.filesDir).path
        val document = ProjectDocument(java.util.UUID.randomUUID().toString(), displayName, "",
            mime, selectedCategory.trim().ifBlank { "سایر" }, System.currentTimeMillis(), relative)
        documents.add(0, document)
        saveProjectDocuments(context, project, documents)
        if (mime == "application/pdf" || mime.startsWith("image/")) {
            documentScope.launch {
                ocrQueueMutex.withLock {
                    ocrBusyId = document.id
                    val result = runCatching { recognizeDocumentText(context, file, mime, ocrModelsReady) }
                    ocrBusyId = null
                    val raw = result.getOrNull().orEmpty()
                    val index = documents.indexOfFirst { it.id == document.id }
                    if (result.isSuccess && raw.isNotBlank() && index >= 0) {
                        val detected = ReceiptInvoiceExtractor.classifyDocument(raw)
                        documents[index] = documents[index].copy(
                            category = detected ?: documents[index].category,
                            extractedText = raw
                        )
                        saveProjectDocuments(context, project, documents)
                        val documentType = detected ?: "UNKNOWN"
                        val accountingDraft = ScannedDocumentDraftEntity(
                            id = document.id,
                            organizationId = "local-default-organization",
                            projectId = accountingProjectKeyForDocuments(project),
                            documentId = document.id,
                            documentName = displayName,
                            documentType = documentType,
                            fileSha256 = sha256(file),
                            mimeType = mime,
                            attachmentPath = relative,
                            ocrText = raw,
                            extractionJson = scanExtractionPayload(raw, documentType),
                            status = "REVIEW_REQUIRED",
                            createdAt = document.addedAt,
                            updatedAt = System.currentTimeMillis()
                        )
                        val draftDao = SazehbanDatabase.get(context).scannedDocumentDrafts()
                        val inserted = draftDao.insert(accountingDraft)
                        pendingScannedDrafts = draftDao.pendingReview(accountingDraft.organizationId, accountingDraft.projectId)
                        notice = if (inserted == -1L) {
                            "این فایل قبلاً برای همین پروژه ثبت شده است؛ از ثبت تکراری جلوگیری شد."
                        } else {
                            "سند «" + displayName + "» ذخیره شد؛ همه صفحات خوانده و پیش‌نویس بازبینی در دفتر اسناد مالی ثبت شد."
                        }
                    } else if (result.isFailure) {
                        notice = "سند ذخیره شد، اما خواندن خودکار کامل نشد. فایل اصلی محفوظ است؛ " + result.exceptionOrNull()?.message.orEmpty()
                    } else {
                        notice = "سند ذخیره شد؛ متن قابل خواندن پیدا نشد. فایل اصلی محفوظ است."
                    }
                }
            }
        }
    }
    fun chosenName(extension: String): String {
        val base = safeFileName(documentName.ifBlank { "سند_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}" })
        return if (base.endsWith(extension, true)) base else "$base$extension"
    }



    // Existing scans from older app versions are also queued once on opening this project.
    LaunchedEffect(project) {
        pendingScannedDrafts = SazehbanDatabase.get(context).scannedDocumentDrafts().pendingReview(
            "local-default-organization", accountingProjectKeyForDocuments(project)
        )
        val pending = documents.filter {
            it.extractedText.isBlank() && it.storedPath.isNotBlank() &&
                (it.mimeType == "application/pdf" || it.mimeType.startsWith("image/"))
        }
        pending.forEach { document ->
            val file = File(context.filesDir, document.storedPath)
            if (file.exists()) {
                ocrQueueMutex.withLock {
                    ocrBusyId = document.id
                    val result = runCatching { recognizeDocumentText(context, file, document.mimeType, ocrModelsReady) }
                    ocrBusyId = null
                    val raw = result.getOrNull().orEmpty()
                    val index = documents.indexOfFirst { it.id == document.id }
                    if (result.isSuccess && raw.isNotBlank() && index >= 0) {
                        val detected = ReceiptInvoiceExtractor.classifyDocument(raw)
                        val updated = documents[index].copy(
                            category = detected ?: documents[index].category,
                            extractedText = raw
                        )
                        documents[index] = updated
                        saveProjectDocuments(context, project, documents)
                        val documentType = detected ?: "UNKNOWN"
                        val draft = ScannedDocumentDraftEntity(
                            id = document.id,
                            organizationId = "local-default-organization",
                            projectId = accountingProjectKeyForDocuments(project),
                            documentId = document.id,
                            documentName = document.name,
                            documentType = documentType,
                            fileSha256 = sha256(file),
                            mimeType = document.mimeType,
                            attachmentPath = document.storedPath,
                            ocrText = raw,
                            extractionJson = scanExtractionPayload(raw, documentType),
                            status = "REVIEW_REQUIRED",
                            createdAt = document.addedAt,
                            updatedAt = System.currentTimeMillis()
                        )
                        val draftDao = SazehbanDatabase.get(context).scannedDocumentDrafts()
                        val inserted = draftDao.insert(draft)
                        pendingScannedDrafts = draftDao.pendingReview(draft.organizationId, draft.projectId)
                        notice = if (inserted == -1L) "سند قبلی از قبل در صف بازبینی وجود دارد."
                            else "خواندن خودکار سند قدیمی «" + document.name + "» تکمیل شد."
                    } else if (result.isFailure) {
                        notice = "خواندن خودکار «" + document.name + "» ناموفق بود؛ فایل اصلی محفوظ است."
                    }
                }
            }
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(pendingExportText) }
                    ?: error("امکان نوشتن فایل خروجی وجود ندارد.")
            }.onSuccess { notice = "نسخه متنی سند ذخیره شد." }
                .onFailure { notice = "ساخت خروجی متنی ناموفق بود: ${it.message}" }
        }
    }
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching {
                val rows = pendingExportText.lineSequence().mapIndexed { index, line ->
                    "${index + 1},\"${line.replace("\"", "\"\"")}\""
                }.joinToString("\n", "row,text\n")
                context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write("\uFEFF"); it.write(rows) }
                    ?: error("امکان نوشتن فایل خروجی وجود ندارد.")
            }.onSuccess { notice = "نسخه CSV سند ذخیره شد." }
                .onFailure { notice = "ساخت خروجی CSV ناموفق بود: ${it.message}" }
        }
    }

    val scannerOptions = remember {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF, GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .build()
    }
    val scanner = remember { GmsDocumentScanning.getClient(scannerOptions) }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            var saved = 0
            scan?.pdf?.let { pdf ->
                runCatching {
                    val file = copyIntoProject(context, project, pdf.uri, chosenName(".pdf"))
                    addStoredFile(file, "application/pdf", chosenName(".pdf"), "اسکن")
                    saved++
                }.onFailure { notice = "ذخیره PDF ناموفق بود: ${it.message}" }
            }
            // وقتی PDF چندصفحه‌ای موجود است، آن را سند اصلی نگه می‌داریم؛
            // ثبت دوباره تک‌تک تصاویر باعث چندپارگی و تکرار یک سند در فهرست می‌شود.
            if (scan?.pdf == null) {
                scan?.pages?.forEachIndexed { index, page ->
                    runCatching {
                        val name = chosenName("_${index + 1}.jpg")
                        val file = copyIntoProject(context, project, page.imageUri, name)
                        addStoredFile(file, "image/jpeg", name, "اسکن")
                        saved++
                    }.onFailure { notice = "ذخیره تصویر صفحه ${index + 1} ناموفق بود: ${it.message}" }
                }
            }
            documentName = ""
            if (saved > 0) notice = "اسکن واقعی انجام شد؛ $saved فایل با نام و در پرونده «$project» ذخیره شد."
            else if (notice.isBlank()) notice = "اسکن فایلی برنگرداند."
        } else {
            notice = "فرآیند اسکن لغو شد."
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null && file.exists() && file.length() > 0L) {
            val targetName = chosenName(".jpg")
            val named = File(file.parentFile, "${System.currentTimeMillis()}_$targetName")
            if (file.renameTo(named)) addStoredFile(named, "image/jpeg", targetName, category)
            else addStoredFile(file, "image/jpeg", file.name, category)
            documentName = ""
            notice = "عکس در پرونده پروژه ذخیره شد؛ برای اسکن چندصفحه‌ای از گزینه «اسکن هوشمند سند» استفاده کنید."
        } else {
            file?.delete()
            notice = "عکس‌برداری لغو شد یا انجام نشد."
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                val original = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }?.takeIf { it.isNotBlank() } ?: "document_${System.currentTimeMillis()}"
                val chosen = documentName.takeIf { it.isNotBlank() }?.let { safeFileName(it) + original.substringAfterLast('.', "").let { ext -> if (ext.isBlank()) "" else ".$ext" } } ?: original
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val copied = copyIntoProject(context, project, uri, chosen)
                addStoredFile(copied, mime, chosen)
                documentName = ""
                notice = "فایل با نام «$chosen» در پرونده «$project» ثبت شد."
            } catch (e: Exception) {
                notice = "ثبت فایل ناموفق بود: ${e.message ?: "خطای دسترسی"}"
            }
        }
    }

    invoiceReviewDraft?.let { scanned ->
        AlertDialog(
            onDismissRequest = { if (!invoiceSaving) invoiceReviewDraft = null },
            title = { Text("بازبینی فاکتور اسکن‌شده") },
            text = {
                Column(
                    Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("اطلاعات استخراج‌شده را با تصویر اصل فاکتور تطبیق دهید. فقط پس از تأیید شما یک پیش‌نویس خرید ایجاد می‌شود؛ پرداخت یا تسویه ثبت نخواهد شد.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(invoiceVendor, { invoiceVendor = it }, label = { Text("نام فروشنده") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceNumber, { invoiceNumber = it }, label = { Text("شماره فاکتور") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceDate, { invoiceDate = it }, label = { Text("تاریخ YYYY/MM/DD (شمسی یا میلادی)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceSubtotal, { invoiceSubtotal = it }, label = { Text("جمع جزء") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceDiscount, { invoiceDiscount = it }, label = { Text("تخفیف") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceTax, { invoiceTax = it }, label = { Text("مالیات") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceTotal, { invoiceTotal = it }, label = { Text("جمع کل") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(invoiceCurrency, { invoiceCurrency = it.trim().uppercase(Locale.ROOT) }, label = { Text("واحد پول: IRR یا USD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("مبالغ تومان و درهم بدون تبدیل خودکار پذیرفته نمی‌شوند. واحد پول و همه ارقام را از روی اصل سند کنترل کنید.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !invoiceSaving, onClick = {
                    invoiceSaving = true
                    documentScope.launch {
                        val result = runCatching {
                            ScannedInvoiceDraftRegistrar.registerReviewedInvoice(
                                SazehbanDatabase.get(context), scanned,
                                invoiceVendor, invoiceNumber, invoiceDate,
                                invoiceSubtotal, invoiceDiscount, invoiceTax, invoiceTotal,
                                invoiceCurrency, "LOCAL_REVIEW"
                            )
                        }
                        invoiceSaving = false
                        result.onSuccess { registered ->
                            pendingScannedDrafts = SazehbanDatabase.get(context).scannedDocumentDrafts().pendingReview(
                                scanned.organizationId, scanned.projectId
                            )
                            invoiceReviewDraft = null
                            notice = "پیش‌نویس فاکتور ایجاد شد. ${registered.insertedLines} ردیف منتقل شد؛ هیچ پرداختی ثبت نشده است." +
                                if (registered.warnings.isNotEmpty()) " " + registered.warnings.joinToString(" ") else ""
                        }.onFailure { error ->
                            notice = "ثبت پیش‌نویس انجام نشد: ${error.message ?: "اطلاعات نیازمند بازبینی است."}"
                        }
                    }
                }) { Text(if (invoiceSaving) "در حال ثبت…" else "تأیید و ایجاد پیش‌نویس") }
            },
            dismissButton = { TextButton(enabled = !invoiceSaving, onClick = { invoiceReviewDraft = null }) { Text("انصراف") } }
        )
    }

    receiptReviewDraft?.let { scanned ->
        AlertDialog(
            onDismissRequest = { if (!receiptSaving) receiptReviewDraft = null },
            title = { Text("تطبیق فیش بانکی با طرف حساب") },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("اطلاعات را با اصل فیش تطبیق دهید. این عملیات فقط رسید پیش‌نویس می‌سازد و پرداخت یا تسویه ثبت نمی‌کند.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(receiptVendor, { receiptVendor = it }, modifier = Modifier.fillMaxWidth(), label = { Text("نام دقیق فروشنده / دریافت‌کننده") })
                    OutlinedTextField(receiptAmount, { receiptAmount = it }, modifier = Modifier.fillMaxWidth(), label = { Text("مبلغ به ریال") })
                    OutlinedTextField(receiptDate, { receiptDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("تاریخ فیش (شمسی یا میلادی)") })
                    OutlinedTextField(receiptDescription, { receiptDescription = it }, modifier = Modifier.fillMaxWidth(), label = { Text("شرح") })
                }
            },
            confirmButton = {
                TextButton(enabled = !receiptSaving, onClick = {
                    receiptSaving = true
                    documentScope.launch {
                        val result = runCatching { ScannedReceiptDraftRegistrar.registerReviewedReceipt(SazehbanDatabase.get(context), scanned, receiptVendor, receiptAmount, receiptDate, receiptDescription, "LOCAL_REVIEW") }
                        receiptSaving = false
                        result.onSuccess {
                            SazehbanDatabase.get(context).scannedDocumentDrafts().updateStatus(scanned.id, scanned.organizationId, scanned.projectId, "RECEIPT_DRAFT_CREATED", System.currentTimeMillis())
                            pendingScannedDrafts = SazehbanDatabase.get(context).scannedDocumentDrafts().pendingReview(scanned.organizationId, scanned.projectId)
                            receiptReviewDraft = null
                            notice = "رسید پیش‌نویس به پرونده طرف حساب متصل شد؛ پرداخت قطعی یا تسویه انجام نشد."
                        }.onFailure { error -> notice = "ثبت پیش‌نویس فیش انجام نشد: " + (error.message ?: "اطلاعات را بررسی کنید.") }
                    }
                }) { Text(if (receiptSaving) "در حال ثبت…" else "تأیید و ثبت پیش‌نویس") }
            },
            dismissButton = { TextButton(enabled = !receiptSaving, onClick = { receiptReviewDraft = null }) { Text("انصراف") } }
        )
    }
    reviewDocument?.let { doc ->
        AlertDialog(
            onDismissRequest = { reviewDocument = null },
            title = { Text("بررسی متن سند") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("اطلاعات را بررسی کنید؛ فقط پس از تأیید شما در پرونده همین پروژه ذخیره می‌شود.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = reviewedName, onValueChange = { reviewedName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("نام سند") })
                    OutlinedTextField(value = reviewedCategory, onValueChange = { reviewedCategory = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("دسته‌بندی سند") })
                    OutlinedTextField(value = reviewedText, onValueChange = { reviewedText = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text("متن خوانده‌شده") })
                    Text("تشخیص فعلی برای خط لاتین مناسب‌تر است؛ متن فارسی و عربی ممکن است ناقص باشد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val updated = doc.copy(
                        name = reviewedName.trim().ifBlank { doc.name },
                        category = reviewedCategory.trim().ifBlank { doc.category },
                        extractedText = reviewedText.trim()
                    )
                    val index = documents.indexOfFirst { it.id == doc.id }
                    if (index >= 0) documents[index] = updated
                    saveProjectDocuments(context, project, documents)
                    documentScope.launch {
                        val dao = SazehbanDatabase.get(context).scannedDocumentDrafts()
                        dao.updateStatus(doc.id, "local-default-organization", accountingProjectKeyForDocuments(project),
                            "REVIEWED_NO_LEDGER_ENTRY", System.currentTimeMillis())
                        pendingScannedDrafts = dao.pendingReview("local-default-organization", accountingProjectKeyForDocuments(project))
                    }
                    reviewDocument = null
                    notice = "متن و دسته‌بندی ذخیره شد؛ بازبینی سند پایان یافت و هیچ پرداختی ثبت نشد."
                }) { Text("تأیید و ذخیره") }
            },
            dismissButton = { TextButton(onClick = { reviewDocument = null }) { Text("انصراف") } }
        )
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("مرکز اسناد پروژه", style = MaterialTheme.typography.headlineSmall)
            Text("پروژه فعال: $project", style = MaterialTheme.typography.titleMedium)
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("ثبت سند با نام و دسته‌بندی", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = documentName, onValueChange = { documentName = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("نام سند (مثلاً قرارداد اسکلت، فاکتور سیمان)") },
                        placeholder = { Text("اگر خالی باشد نام پیش‌فرض با تاریخ ثبت می‌شود") })
                    OutlinedTextField(value = category, onValueChange = { category = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("دسته‌بندی: قرارداد، فاکتور، نقشه، رسید...") })
                    Button(onClick = {
                        try {
                            scanner.getStartScanIntent(context as android.app.Activity)
                                .addOnSuccessListener { intentSender ->
                                    scanLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                                }
                                .addOnFailureListener { error ->
                                    notice = "راه‌اندازی اسکنر هوشمند ناموفق بود: ${error.localizedMessage ?: "سرویس اسکن در دسترس نیست"}"
                                }
                        } catch (e: Exception) {
                            notice = "اسکنر در این دستگاه در دسترس نیست: ${e.message}"
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("📄 اسکن هوشمند سند (برش و اصلاح خودکار)")
                    }
                    OutlinedButton(onClick = {
                        try {
                            val file = File(projectFolder(context, project), "camera_${System.currentTimeMillis()}.jpg")
                            pendingCameraFile = file
                            camera.launch(providerUri(context, file))
                        } catch (e: Exception) { notice = "آماده‌سازی دوربین ناموفق بود: ${e.message}" }
                    }, modifier = Modifier.fillMaxWidth()) { Text("📷 عکس معمولی با دوربین") }
                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth()) { Text("＋ انتخاب فایل در قالب‌های مختلف") }
                    Text("اسکن هوشمند، لبه‌های صفحه را تشخیص می‌دهد و خروجی PDF چندصفحه‌ای یا تصویر اصلاح‌شده می‌سازد. فایل‌ها در فضای خصوصی برنامه و پوشه همین پروژه ذخیره می‌شوند؛ پشتیبان‌گیری منظم ضروری است.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("جست‌وجو در نام، دسته و متن سند") },
                trailingIcon = { if (search.isNotBlank()) TextButton(onClick = { search = "" }) { Text("پاک") } })
if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
            Text("تعداد اسناد: ${documents.size}", style = MaterialTheme.typography.titleMedium)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (ocrModelsReady) "موتور آفلاین فارسی و عربی آماده است."
                        else "برای OCR فارسی و عربی، دو فایل مدل معتبر را وارد کنید یا در صورت دسترسی اینترنتی آن‌ها را دریافت کنید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (!ocrModelsReady) {
                        OutlinedButton(
                            enabled = !ocrModelBusy,
                            onClick = { ocrModelPicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("واردکردن دو فایل مدل OCR از حافظه دستگاه") }
                        Button(
                            enabled = !ocrModelBusy,
                            onClick = {
                                ocrModelBusy = true
                                notice = "در حال دریافت و اعتبارسنجی مدل‌های OCR…"
                                documentScope.launch {
                                    val result = runCatching { downloadPersianArabicModels(context) }
                                    ocrModelsReady = result.isSuccess && tesseractModelsReady(context)
                                    ocrModelBusy = false
                                    notice = if (ocrModelsReady) "مدل‌های فارسی و عربی با موفقیت نصب شدند؛ از این پس OCR آن‌ها آفلاین است."
                                    else "دریافت مدل‌ها کامل نشد: ${result.exceptionOrNull()?.message ?: "خطای اعتبارسنجی"}"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (ocrModelBusy) "در حال دریافت مدل‌ها…" else "آماده‌سازی OCR فارسی و عربی") }
                    }
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    if (ocrModelsReady)
                        "OCR فارسی و عربی با موتور آفلاین روی گوشی انجام می‌شود. نتیجه ممکن است خطا داشته باشد؛ پیش از ثبت، متن را بازبینی کنید. فایل اصلی بدون تغییر می‌ماند."
                    else
                        "در حالت فعلی فقط OCR لاتین فعال است. برای خواندن فارسی و عربی، مدل‌های آفلاین را با دکمه بالا دریافت کنید. متن استخراج‌شده باید بازبینی شود؛ فایل اصلی محفوظ می‌ماند.",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("صف بازبینی هوشمند اسناد مالی • ${pendingScannedDrafts.size}", style = MaterialTheme.typography.titleMedium)
                    Text("اسناد پس از OCR ابتدا اینجا بررسی می‌شوند. فیش بانکی، رسید و قبض به‌تنهایی مجوز ثبت پرداخت یا تسویه نیستند.", style = MaterialTheme.typography.bodySmall)
                    pendingScannedDrafts.forEach { scanned ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(scanned.documentName, style = MaterialTheme.typography.bodyMedium)
                                Text(scanned.documentType, style = MaterialTheme.typography.labelSmall)
                            }
                            if (scanned.documentType == "فاکتور خرید") {
                                TextButton(onClick = {
                                    val json = JSONObject(scanned.extractionJson)
                                    fun value(key: String): String = json.optJSONObject(key)?.opt("value")
                                        ?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
                                    invoiceVendor = value("vendorName")
                                    invoiceNumber = value("invoiceNumber")
                                    invoiceDate = value("issueDateText")
                                    val detectedCurrency = value("currency").takeIf { it in setOf("IRR", "USD") }.orEmpty()
                                    invoiceCurrency = detectedCurrency
                                    fun amountForEdit(key: String): String {
                                        val raw = value(key)
                                        if (raw.isBlank()) return raw
                                        if (detectedCurrency !in setOf("IRR", "USD")) return ""
                                        if (detectedCurrency == "IRR") return raw
                                        return runCatching {
                                            java.math.BigDecimal(raw).movePointLeft(2).stripTrailingZeros().toPlainString()
                                        }.getOrDefault("")
                                    }
                                    invoiceSubtotal = amountForEdit("subtotalMinor")
                                    invoiceDiscount = amountForEdit("discountMinor")
                                    invoiceTax = amountForEdit("taxMinor")
                                    invoiceTotal = amountForEdit("totalMinor")
                                    invoiceReviewDraft = scanned
                                }) { Text("بازبینی و ثبت پیش‌نویس") }
                            } else if (scanned.documentType == "فیش بانکی") {
                                Column(horizontalAlignment = Alignment.End) {
                                    TextButton(onClick = {
                                        val json = JSONObject(scanned.extractionJson)
                                        fun value(key: String): String = json.optJSONObject(key)?.opt("value")
                                            ?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
                                        receiptVendor = value("vendorName")
                                        receiptAmount = value("totalMinor")
                                        receiptDate = value("issueDateText")
                                        receiptDescription = "فیش بانکی: " + scanned.documentName
                                        receiptReviewDraft = scanned
                                    }) { Text("تطبیق و ثبت پیش‌نویس فیش") }
                                    TextButton(onClick = {
                                        val doc = documents.firstOrNull { it.id == scanned.documentId }
                                        if (doc != null) {
                                            reviewedText = doc.extractedText
                                            reviewedName = doc.name
                                            reviewedCategory = doc.category
                                            reviewDocument = doc
                                        } else notice = "فایل سند در فهرست پروژه پیدا نشد؛ اصل سند حذف نشده است."
                                    }) { Text("مشاهده متن") }
                                }
                            } else {
                                TextButton(onClick = {
                                    val doc = documents.firstOrNull { it.id == scanned.documentId }
                                    if (doc != null) {
                                        reviewedText = doc.extractedText
                                        reviewedName = doc.name
                                        reviewedCategory = doc.category
                                        reviewDocument = doc
                                    } else {
                                        notice = "فایل سند در فهرست پروژه پیدا نشد؛ اصل سند حذف نشده است."
                                    }
                                }) { Text("بازبینی متن") }
                            }
                        }
                    }
                }
            }
            val filtered = documents.filter { SazehbanSearch.matchesAny(search, it.name, it.category, it.mimeType, it.extractedText) }
            if (filtered.isEmpty()) Text("سندی مطابق جست‌وجو پیدا نشد.")
            filtered.forEach { doc ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall)
                        Text("دسته: ${doc.category}", style = MaterialTheme.typography.bodySmall)
                        Text("نوع: ${doc.mimeType}", style = MaterialTheme.typography.bodySmall)
                        if (doc.extractedText.isNotBlank()) Text("متن استخراج‌شده ذخیره شده • ${doc.extractedText.length} نویسه", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Text(SazehbanFormat.formatEpochMillisJalaliDateTime(doc.addedAt),
                            style = MaterialTheme.typography.labelSmall)
                        if (doc.extractedText.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(onClick = {
                                    pendingExportText = doc.extractedText
                                    pendingExportName = safeFileName(doc.name.substringBeforeLast('.', doc.name))
                                    exportTxtLauncher.launch("${pendingExportName}.txt")
                                }, modifier = Modifier.weight(1f)) { Text("خروجی TXT") }
                                OutlinedButton(onClick = {
                                    pendingExportText = doc.extractedText
                                    pendingExportName = safeFileName(doc.name.substringBeforeLast('.', doc.name))
                                    exportCsvLauncher.launch("${pendingExportName}.csv")
                                }, modifier = Modifier.weight(1f)) { Text("خروجی CSV") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if ((doc.mimeType.startsWith("image/") || doc.mimeType == "application/pdf") && doc.storedPath.isNotBlank()) {
                                OutlinedButton(enabled = ocrBusyId == null, onClick = {
                                    if (doc.extractedText.isNotBlank()) {
                                        reviewedText = doc.extractedText
                                        reviewedName = doc.name
                                        reviewedCategory = doc.category
                                        reviewDocument = doc
                                    } else {
                                        val file = File(context.filesDir, doc.storedPath)
                                        if (!file.exists()) notice = "فایل سند در حافظه پروژه پیدا نشد."
                                        else documentScope.launch {
                                            ocrQueueMutex.withLock {
                                                ocrBusyId = doc.id
                                                val result = runCatching {
                                                    recognizeDocumentText(context, file, doc.mimeType, ocrModelsReady)
                                                }
                                                ocrBusyId = null
                                                val raw = result.getOrNull().orEmpty()
                                                if (result.isFailure) {
                                                    notice = "خواندن متن ناموفق بود؛ فایل اصلی محفوظ است. " + result.exceptionOrNull()?.message.orEmpty()
                                                } else if (raw.isBlank()) {
                                                    notice = "متنی از سند خوانده نشد؛ وضوح و جهت صفحات را بررسی کنید."
                                                } else {
                                                    val updated = doc.copy(
                                                        category = ReceiptInvoiceExtractor.classifyDocument(raw) ?: doc.category,
                                                        extractedText = raw
                                                    )
                                                    val index = documents.indexOfFirst { it.id == doc.id }
                                                    if (index >= 0) documents[index] = updated
                                                    saveProjectDocuments(context, project, documents)
                                                    reviewedText = raw
                                                    reviewedName = updated.name
                                                    reviewedCategory = updated.category
                                                    reviewDocument = updated
                                                    notice = "همه صفحات خوانده شد؛ متن و نوع سند را بازبینی کنید."
                                                }
                                            }
                                        }
                                    }
                                }) { Text(if (ocrBusyId == doc.id) "در حال خواندن…" else if (doc.extractedText.isBlank()) "خواندن متن" else "بازبینی متن") }
                            }
                            Button(onClick = {
                                try {
                                    val uri = documentDisplayUri(context, doc)
                                    requireNotNull(uri) { "فایل در حافظه برنامه پیدا نشد." }
                                    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, doc.mimeType)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    })
                                } catch (e: Exception) { notice = "بازکردن فایل ممکن نشد: ${e.message}" }
                            }) { Text("نمایش") }
                            OutlinedButton(onClick = {
                                doc.storedPath.takeIf { it.isNotBlank() }?.let { File(context.filesDir, it).delete() }
                                documents.removeAll { it.id == doc.id }
                                saveProjectDocuments(context, project, documents)
                                notice = "سند از پرونده این پروژه برداشته شد."
                            }) { Text("حذف از پروژه") }
                        }
                    }
                }
            }
        }
}
