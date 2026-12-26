package ir.sazehban.app.creative

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/** Offline DXF parser and traceable first-pass quantity report. It never guesses drawing units. */
class LocalDxfTaskEngine(context: Context) : CreativeTaskEngine {
    private val app = context.applicationContext
    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val uri = Uri.parse(input.task.parameters["sourceUri"] ?: error("sourceUri الزامی است."))
        val source = app.contentResolver.openInputStream(uri)?.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 10 * 1024 * 1024) { "حجم DXF از ۱۰ مگابایت بیشتر است." }
                output.write(buffer, 0, n)
            }
            output.toByteArray().toString(Charsets.UTF_8)
        } ?: error("خواندن فایل DXF ممکن نیست.")
        val drawing = DxfDrawingParser.parse(source)
        val m = drawing.measurement
        val report = buildString {
            appendLine("گزارش برداشت اولیه DXF")
            appendLine("شناسه پروژه: ${input.projectId}")
            appendLine("تعداد عناصر پشتیبانی‌شده: ${m.entityCount}")
            appendLine("واحد نقشه: ${m.unitName} | ضریب تبدیل به متر: ${m.scaleToMetres}")
            appendLine("طول خطوط: ${"%.4f".format(Locale.ROOT, m.lineLengthM)} متر")
            appendLine("طول چندخطی‌ها: ${"%.4f".format(Locale.ROOT, m.polylineLengthM)} متر")
            appendLine("مساحت چندضلعی‌های بسته: ${"%.4f".format(Locale.ROOT, m.closedPolylineAreaM2)} مترمربع")
            appendLine("محیط دایره‌ها: ${"%.4f".format(Locale.ROOT, m.circleCircumferenceM)} متر")
            appendLine("مساحت دایره‌ها: ${"%.4f".format(Locale.ROOT, m.circleAreaM2)} مترمربع")
            appendLine("طول کمان‌ها: ${"%.4f".format(Locale.ROOT, m.arcLengthM)} متر")
            appendLine("تعداد متن‌ها: ${m.textCount}")
            m.bounds?.let { appendLine("محدوده: X=${it.minX}..${it.maxX} متر، Y=${it.minY}..${it.maxY} متر") }
            appendLine()
            appendLine("محدودیت: این گزارش برداشت هندسی اولیه است؛ بلوک‌ها، XREF، هاشورها، SPLINE، ابعاد annotative و عناصر سه‌بعدی هنوز تفسیر نمی‌شوند.")
            appendLine("تأیید مهندس برای استفاده در متره قطعی الزامی است.")
        }
        val dir = File(app.filesDir, "dxf_reports")
        require(dir.mkdirs() || dir.isDirectory)
        val target = File(dir, "dxf_${System.currentTimeMillis()}.txt")
        val temp = File(dir, target.name + ".part")
        try {
            FileOutputStream(temp).use { out ->
                out.write(report.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            check(temp.length() > 0 && temp.renameTo(target)) { "ذخیره گزارش DXF ناموفق بود." }
        } finally { if (temp.exists()) temp.delete() }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        val reportHash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        // Produce a usable visual drawing artifact, not only a textual takeoff report.
        val preview = DxfDrawingPngRenderer.render(drawing, File(app.filesDir, "dxf_renders"))
        return CreativeTaskOutput(
            outputReference = preview.file.absolutePath,
            qualityScore = 82,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "image/png",
                "reportPath" to target.absolutePath,
                "entityCount" to m.entityCount.toString(),
                "unit" to m.unitName,
                "lineLengthM" to m.lineLengthM.toString(),
                "polylineAreaM2" to m.closedPolylineAreaM2.toString(),
                "width" to preview.width.toString(),
                "height" to preview.height.toString(),
                "sha256" to preview.sha256,
                "reportSha256" to reportHash,
                "offline" to "true"
            )
        ).also(CreativeTaskOutput::validate)
    }

    companion object { const val ENGINE_ID = "cad.dxf.parse.local" }
}
