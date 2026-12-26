package ir.sazehban.app.creative

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/** Android PNG adapter for the metric CPU geometry renderer. */
class AndroidGeometryPngRenderer(context: Context) {
    private val outputDirectory = File(context.applicationContext.filesDir, "geometry_renders")

    data class SavedGeometryRender(
        val file: File,
        val width: Int,
        val height: Int,
        val visibleTriangles: Int,
        val sha256: String
    )

    fun renderRoom(
        widthM: Double,
        depthM: Double,
        heightM: Double,
        pixelWidth: Int = 1280,
        pixelHeight: Int = 720
    ): SavedGeometryRender {
        val scene = ArchitecturalGeometry.room(widthM, depthM, heightM)
        val frame = GeometrySceneRenderer.render(scene, pixelWidth, pixelHeight)
        check(frame.visibleTriangleCount > 0) { "هندسه در قاب دوربین دیده نشد." }
        outputDirectory.mkdirs()
        val finalFile = File(outputDirectory, "${scene.id.replace('.', '_')}_${System.nanoTime()}.png")
        val tempFile = File(outputDirectory, finalFile.name + ".part")
        val bitmap = Bitmap.createBitmap(frame.argbPixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(tempFile).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "کدگذاری PNG ناموفق بود." }
                stream.fd.sync()
            }
            check(tempFile.isFile && tempFile.length() > 128L)
            val signature = ByteArray(8)
            tempFile.inputStream().use { check(it.read(signature) == 8) }
            check(signature.contentEquals(byteArrayOf(137.toByte(),80,78,71,13,10,26,10))) {
                "امضای فایل PNG معتبر نیست."
            }
            check(tempFile.renameTo(finalFile)) { "ثبت اتمیک فایل رندر ناموفق بود." }
            return SavedGeometryRender(finalFile, frame.width, frame.height, frame.visibleTriangleCount, sha256(finalFile))
        } finally {
            bitmap.recycle()
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}


/** Registered adapter used by the durable creative DAG orchestrator. */
class ArchitecturalGeometryTaskEngine(context: Context) : CreativeTaskEngine {
    private val renderer = AndroidGeometryPngRenderer(context)
    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val parameters = input.task.parameters
        fun requiredDouble(key: String): Double =
            parameters[key]?.toDoubleOrNull()?.takeIf { it.isFinite() }
                ?: throw IllegalArgumentException("پارامتر هندسی $key معتبر یا موجود نیست.")
        fun optionalInt(key: String, default: Int): Int =
            parameters[key]?.toIntOrNull() ?: default

        val result = renderer.renderRoom(
            widthM = requiredDouble("widthM"),
            depthM = requiredDouble("depthM"),
            heightM = requiredDouble("heightM"),
            pixelWidth = optionalInt("pixelWidth", 1280),
            pixelHeight = optionalInt("pixelHeight", 720)
        )
        return CreativeTaskOutput(
            outputReference = result.file.absolutePath,
            qualityScore = 70,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "image/png",
                "width" to result.width.toString(),
                "height" to result.height.toString(),
                "visibleTriangles" to result.visibleTriangles.toString(),
                "sha256" to result.sha256,
                "units" to "metres"
            )
        ).also(CreativeTaskOutput::validate)
    }

    companion object {
        const val ENGINE_ID = "architecture.geometry.render"
    }
}
