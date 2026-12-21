package ir.sazehban.app

import android.content.Context
import android.graphics.BitmapFactory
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
