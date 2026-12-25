package ir.sazehban.app.ai.runtime

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.llamatik.core.platform.StableDiffusionBridge
import kotlinx.coroutines.Dispatchers
import kotlin.concurrent.withLock
import java.security.SecureRandom
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class LocalImageGenerationResult(
    val file: File,
    val width: Int,
    val height: Int,
    val seed: Long,
    val elapsedMs: Long,
    val sha256: String
)

/**
 * Real on-device diffusion adapter. It never uses HTTP or a backend.
 * Model import and native model validation are separate acceptance stages.
 */
class SazehbanLocalDiffusionRuntime(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val nativeLock = java.util.concurrent.locks.ReentrantLock()
    private var loadedPath: String? = null

    suspend fun generate(
        model: InstalledLocalDiffusionModel,
        prompt: String,
        negativePrompt: String = "blurry, low quality, distorted geometry, watermark, text artifacts",
        width: Int = 512,
        height: Int = 512,
        steps: Int = 8,
        cfgScale: Float = 7.0f,
        seed: Long = -1L,
        onProgress: (Int) -> Unit = {}
    ): LocalImageGenerationResult = withContext(Dispatchers.IO) {
        require(prompt.isNotBlank()) { "شرح تصویر خالی است." }
        require(prompt.length <= 8_000) { "شرح تصویر بیش از حد طولانی است." }
        require(width in 256..768 && height in 256..768 && width % 64 == 0 && height % 64 == 0) {
            "ابعاد تصویر باید مضرب ۶۴ و بین ۲۵۶ تا ۷۶۸ پیکسل باشد."
        }
        require(steps in 4..40) { "تعداد مراحل تولید خارج از محدوده مجاز است." }
        require(cfgScale.isFinite() && cfgScale in 0.5f..15f)
        require(model.file.isFile && model.file.length() == model.sizeBytes) {
            "فایل مدل واردشده معتبر یا کامل نیست."
        }
        require(sha256(model.file).equals(model.sha256, ignoreCase = true)) {
            "صحت فایل مدل پس از ورود تأیید نشد؛ آن را دوباره وارد کنید."
        }

        nativeLock.withLock {
            checkDeviceMemory()
            if (loadedPath != model.file.absolutePath) {
                if (loadedPath != null) runCatching { StableDiffusionBridge.release() }
                loadedPath = null
                val initialized = try {
                    StableDiffusionBridge.initModel(
                        modelPath = model.file.absolutePath,
                        threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                    )
                } catch (error: Throwable) {
                    throw IllegalStateException(
                        "بارگذاری موتور بومی تصویر یا مدل ناموفق بود؛ احتمال ناسازگاری مدل یا کتابخانه دستگاه وجود دارد.",
                        error
                    )
                }
                require(initialized) { "موتور بومی نتوانست مدل تصویر را بارگذاری کند." }
                loadedPath = model.file.absolutePath
            }

            val effectiveSeed = if (seed < 0L) SecureRandom().nextLong().ushr(1) else seed
            val started = android.os.SystemClock.elapsedRealtime()
            val rgba = try {
                StableDiffusionBridge.setProgressListener { progress ->
                    progress.fraction?.let { fraction ->
                        onProgress((fraction * 100f).toInt().coerceIn(0, 100))
                    }
                }
                try {
                    StableDiffusionBridge.txt2img(
                        prompt = prompt,
                        negativePrompt = negativePrompt,
                        width = width,
                        height = height,
                        steps = steps,
                        cfgScale = cfgScale,
                        seed = effectiveSeed
                    )
                } finally {
                    StableDiffusionBridge.setProgressListener(null)
                }
            } catch (error: Throwable) {
                throw IllegalStateException("تولید تصویر با موتور محلی ناموفق بود.", error)
            }
            val expectedBytes = Math.multiplyExact(Math.multiplyExact(width, height), 4)
            require(rgba.size == expectedBytes) {
                "موتور تصویر خروجی RGBA معتبر نداد؛ اندازه مورد انتظار $expectedBytes بایت بود."
            }

            val pixels = IntArray(width * height)
            var offset = 0
            for (index in pixels.indices) {
                val red = rgba[offset++].toInt() and 0xff
                val green = rgba[offset++].toInt() and 0xff
                val blue = rgba[offset++].toInt() and 0xff
                val alpha = rgba[offset++].toInt() and 0xff
                pixels[index] = Color.argb(alpha, red, green, blue)
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val directory = File(appContext.filesDir, "media_exports").apply { mkdirs() }
            val output = File(directory, "local_image_${UUID.randomUUID()}.png")
            val temporary = File(directory, output.name + ".partial")
            try {
                bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
                FileOutputStream(temporary).use { stream ->
                    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        "رمزگذاری PNG ناموفق بود."
                    }
                    stream.fd.sync()
                }
                require(temporary.isFile && temporary.length() > 4_096L) { "فایل PNG خروجی ناقص است." }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temporary.absolutePath, bounds)
                require(bounds.outWidth == width && bounds.outHeight == height &&
                    bounds.outMimeType.equals("image/png", ignoreCase = true)) {
                    "اعتبارسنجی PNG خروجی ناموفق بود."
                }
                require(temporary.renameTo(output)) { "ثبت اتمیک تصویر نهایی ناموفق بود." }
                LocalImageGenerationResult(
                    file = output,
                    width = width,
                    height = height,
                    seed = effectiveSeed,
                    elapsedMs = android.os.SystemClock.elapsedRealtime() - started,
                    sha256 = sha256(output)
                )
            } catch (error: Exception) {
                temporary.delete()
                output.delete()
                throw error
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun checkDeviceMemory() {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val gib = 1024L * 1024L * 1024L
        require(memory.totalMem >= 6L * gib) {
            "برای تولید تصویر مولد، دستگاه باید دست‌کم ۶ گیگابایت RAM داشته باشد."
        }
        require(!memory.lowMemory && memory.availMem >= 3L * gib) {
            "برای جلوگیری از توقف برنامه، دست‌کم ۳ گیگابایت حافظه آزاد لازم است."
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
        return digest.digest().joinToString("") {
            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
        }
    }

    override fun close() {
        nativeLock.withLock {
            if (loadedPath != null) runCatching { StableDiffusionBridge.release() }
            loadedPath = null
        }
    }
}
