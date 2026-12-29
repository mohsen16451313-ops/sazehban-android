package ir.sazehban.app.creative

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/** Decodes selected local document URIs, bounds memory, then writes a verified GIF privately. */
class AndroidLocalGifRenderer(context: Context) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, "media_gifs")

    data class SavedGif(val file: File, val width: Int, val height: Int, val frameCount: Int, val sha256: String)

    fun render(uris: List<Uri>, frameDelayMs: Int = 600, maxDimension: Int = 480): SavedGif {
        require(uris.size in 2..24) { "برای GIF بین ۲ تا ۲۴ تصویر انتخاب کنید." }
        require(maxDimension in 64..720)
        val frames = ArrayList<GifArgbFrame>(uris.size)
        var width = 0
        var height = 0
        uris.forEach { uri ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                ?: error("فایل تصویر قابل خواندن نیست.")
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            var sample = 1
            while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimension * 2) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val decoded = appContext.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: error("رمزگشایی تصویر ناموفق بود.")
            val scaled = if (maxOf(decoded.width, decoded.height) > maxDimension) {
                val factor = maxDimension.toFloat() / maxOf(decoded.width, decoded.height)
                Bitmap.createScaledBitmap(decoded, (decoded.width * factor).toInt().coerceAtLeast(1),
                    (decoded.height * factor).toInt().coerceAtLeast(1), true).also { if (it !== decoded) decoded.recycle() }
            } else decoded
            try {
                if (width == 0) {
                    width = scaled.width; height = scaled.height
                }
                val normalized = if (scaled.width == width && scaled.height == height) scaled else
                    Bitmap.createScaledBitmap(scaled, width, height, true)
                try {
                    val pixels = IntArray(width * height)
                    normalized.getPixels(pixels, 0, width, 0, 0, width, height)
                    frames += GifArgbFrame(width, height, pixels)
                } finally {
                    if (normalized !== scaled) normalized.recycle()
                }
            } finally {
                scaled.recycle()
            }
        }
        directory.mkdirs()
        val destination = File(directory, "sazehban_${System.nanoTime()}.gif")
        val temporary = File(directory, destination.name + ".part")
        try {
            FileOutputStream(temporary).use { stream ->
                LocalGifEncoder.encode(frames, stream, frameDelayMs, true)
                stream.fd.sync()
            }
            require(temporary.length() > 64L)
            val signature = ByteArray(6)
            temporary.inputStream().use { require(it.read(signature) == 6) }
            require(String(signature, Charsets.US_ASCII) == "GIF89a")
            require(temporary.renameTo(destination)) { "ثبت فایل GIF ناموفق بود." }
            return SavedGif(destination, width, height, frames.size, digest(destination))
        } finally {
            temporary.delete()
        }
    }

    private fun digest(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; sha.update(buffer, 0, n) }
        }
        return sha.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}

/** Creative DAG adapter: parameters contain newline-separated content URIs selected by the user. */
class LocalGifTaskEngine(context: Context) : CreativeTaskEngine {
    private val renderer = AndroidLocalGifRenderer(context)
    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val raw = input.task.parameters["frameUris"] ?: error("فهرست فریم‌های GIF موجود نیست.")
        val uris = raw.lineSequence().filter { it.isNotBlank() }.map(Uri::parse).toList()
        val delay = input.task.parameters["frameDelayMs"]?.toIntOrNull() ?: 600
        val result = renderer.render(uris, delay)
        return CreativeTaskOutput(
            outputReference = result.file.absolutePath,
            qualityScore = 80,
            metadata = mapOf("format" to "image/gif", "width" to result.width.toString(),
                "height" to result.height.toString(), "frames" to result.frameCount.toString(),
                "sha256" to result.sha256, "execution" to "local")
        ).also(CreativeTaskOutput::validate)
    }

    companion object { const val ENGINE_ID = "media.gif.local" }
}
