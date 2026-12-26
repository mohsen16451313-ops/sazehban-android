package ir.sazehban.app.creative

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Converts parsed DXF entities into a real, scaled, viewable PNG drawing. */
object DxfDrawingPngRenderer {
    data class Result(val file: File, val width: Int, val height: Int, val sha256: String)

    fun render(drawing: DxfDrawing, directory: File, width: Int = 1600, height: Int = 1200): Result {
        require(width in 320..4096 && height in 240..4096)
        val bounds = drawing.measurement.bounds ?: error("محدوده ترسیم DXF خالی است.")
        val spanX = max(bounds.width, 1e-6)
        val spanY = max(bounds.height, 1e-6)
        val margin = min(width, height) * 0.06f
        val scale = min((width - 2f * margin) / spanX.toFloat(), (height - 2f * margin) / spanY.toFloat())
        require(scale.isFinite() && scale > 0f) { "مقیاس ترسیم DXF معتبر نیست." }
        val usedW = spanX * scale
        val usedH = spanY * scale
        val left = (width - usedW) / 2f
        val top = (height - usedH) / 2f
        fun x(value: Double): Float = (left + ((value * drawing.measurement.scaleToMetres) - bounds.minX).toFloat() * scale).toFloat()
        fun y(value: Double): Float = (top + (bounds.maxY - value * drawing.measurement.scaleToMetres).toFloat() * scale).toFloat()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(32, 54, 75)
                style = Paint.Style.STROKE
                strokeWidth = max(1.5f, min(width, height) / 700f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            drawing.entities.forEach { entity ->
                when (entity) {
                    is DxfEntity.Line -> canvas.drawLine(x(entity.x1), y(entity.y1), x(entity.x2), y(entity.y2), paint)
                    is DxfEntity.Polyline -> {
                        val path = Path()
                        entity.points.forEachIndexed { index, point ->
                            if (index == 0) path.moveTo(x(point.first), y(point.second))
                            else path.lineTo(x(point.first), y(point.second))
                        }
                        if (entity.closed) path.close()
                        canvas.drawPath(path, paint)
                    }
                    is DxfEntity.Circle -> canvas.drawCircle(x(entity.x), y(entity.y), (entity.radius * drawing.measurement.scaleToMetres * scale).toFloat(), paint)
                    is DxfEntity.Arc -> {
                        var sweep = (entity.endDegrees - entity.startDegrees) % 360.0
                        if (sweep < 0) sweep += 360.0
                        val path = Path()
                        val steps = max(8, (sweep / 5.0).toInt())
                        for (step in 0..steps) {
                            val angle = Math.toRadians(entity.startDegrees + sweep * step / steps)
                            val px = entity.x + entity.radius * cos(angle)
                            val py = entity.y + entity.radius * sin(angle)
                            if (step == 0) path.moveTo(x(px), y(py)) else path.lineTo(x(px), y(py))
                        }
                        canvas.drawPath(path, paint)
                    }
                    is DxfEntity.Text -> {
                        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.rgb(166, 76, 35)
                            textSize = max(10f, (entity.height * drawing.measurement.scaleToMetres * scale).toFloat())
                            style = Paint.Style.FILL
                        }
                        if (entity.value.isNotBlank()) canvas.drawText(entity.value.take(160), x(entity.x), y(entity.y), textPaint)
                    }
                }
            }
            require(directory.mkdirs() || directory.isDirectory)
            val target = File(directory, "dxf_${System.currentTimeMillis()}_${System.nanoTime()}.png")
            val temporary = File(directory, target.name + ".part")
            try {
                FileOutputStream(temporary).use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "تولید PNG نقشه DXF ناموفق بود." }
                    stream.flush()
                    stream.fd.sync()
                }
                check(temporary.length() > 128L && temporary.renameTo(target)) { "ذخیره اتمیک تصویر DXF ناموفق بود." }
            } finally { if (temporary.exists()) temporary.delete() }
            val digest = MessageDigest.getInstance("SHA-256")
            target.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
            return Result(target, width, height, hash)
        } finally {
            bitmap.recycle()
        }
    }
}
