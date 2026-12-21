package ir.sazehban.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fully on-device receipt OCR. Original images and OCR text never leave the device.
 * Language models are fetched once from the official, version-pinned tessdata_fast
 * repository and cached in app-private storage for subsequent offline use.
 */
internal object ProjectReceiptOcr {
    private const val MODEL_REVISION = "4.0.0"
    private val languages = listOf("fas", "ara", "eng")

    suspend fun recognize(context: Context, imageFile: File): String = withContext(Dispatchers.IO) {
        require(imageFile.isFile && imageFile.length() > 0L) { "تصویر سند پیدا نشد یا خالی است." }
        val root = File(context.filesDir, "sazehban-ocr")
        val tessdata = File(root, "tessdata")
        if (!tessdata.exists() && !tessdata.mkdirs()) {
            error("فضای خصوصی برنامه برای آماده‌سازی OCR در دسترس نیست.")
        }
        languages.forEach { language -> ensureModel(tessdata, language) }

        val bitmap = BitmapFactory.decodeFile(imageFile.absolutePath)
            ?: error("فایل انتخاب‌شده تصویر قابل‌خواندن نیست.")
        val engine = TessBaseAPI()
        try {
            check(engine.init(root.absolutePath, languages.joinToString("+"))) {
                "موتور OCR نتوانست مدل‌های فارسی، عربی و انگلیسی را بارگذاری کند."
            }
            engine.setImage(bitmap)
            engine.getUTF8Text().orEmpty().trim()
        } finally {
            engine.recycle()
            bitmap.recycle()
        }.also { recognized ->
            require(recognized.isNotBlank()) { "متنی از تصویر تشخیص داده نشد؛ تصویر واضح‌تر یا مستقیم‌تر تهیه کنید." }
        }
    }


    suspend fun recognizePdf(context: Context, pdfFile: File): String = withContext(Dispatchers.IO) {
        require(pdfFile.isFile && pdfFile.length() > 0L) { "فایل PDF پیدا نشد یا خالی است." }
        val root = File(context.filesDir, "sazehban-ocr")
        val tessdata = File(root, "tessdata")
        if (!tessdata.exists() && !tessdata.mkdirs()) error("فضای خصوصی برنامه برای آماده‌سازی OCR در دسترس نیست.")
        languages.forEach { language -> ensureModel(tessdata, language) }

        val descriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        val engine = TessBaseAPI()
        try {
            check(renderer.pageCount in 1..40) { "تعداد صفحات PDF باید بین ۱ تا ۴۰ صفحه باشد." }
            check(engine.init(root.absolutePath, languages.joinToString("+"))) {
                "موتور OCR نتوانست مدل‌های فارسی، عربی و انگلیسی را بارگذاری کند."
            }
            val pages = ArrayList<String>(renderer.pageCount)
            for (index in 0 until renderer.pageCount) {
                val page = renderer.openPage(index)
                try {
                    val scale = minOf(2.0, 2600.0 / maxOf(page.width, page.height).toDouble())
                    val width = (page.width * scale).toInt().coerceAtLeast(1)
                    val height = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        engine.setImage(bitmap)
                        val text = engine.getUTF8Text().orEmpty().trim()
                        pages += "----- صفحه ${index + 1} -----\\n$text"
                    } finally {
                        bitmap.recycle()
                    }
                } finally {
                    page.close()
                }
            }
            pages.joinToString("\\n\\n").trim().also {
                require(it.isNotBlank()) { "متنی از PDF استخراج نشد." }
            }
        } finally {
            engine.recycle()
            renderer.close()
            descriptor.close()
        }
    }

    private fun ensureModel(directory: File, language: String) {
        val target = File(directory, "$language.traineddata")
        if (target.isFile && target.length() > 100_000L) return

        val temporary = File(directory, "$language.traineddata.download")
        val url = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$MODEL_REVISION/$language.traineddata")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Sazehban-Android-OCR")
        }
        try {
            connection.connect()
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "دریافت مدل OCR زبان $language ممکن نشد (HTTP ${connection.responseCode})."
            }
            connection.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            check(temporary.length() > 100_000L) { "فایل مدل OCR زبان $language ناقص است." }
            if (target.exists()) target.delete()
            check(temporary.renameTo(target)) { "ذخیره مدل OCR زبان $language ناموفق بود." }
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }
}
