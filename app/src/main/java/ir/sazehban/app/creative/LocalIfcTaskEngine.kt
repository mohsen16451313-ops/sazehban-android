package ir.sazehban.app.creative

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/** Offline IFC-SPF metadata extraction. Geometry and quantities are intentionally not inferred. */
class LocalIfcTaskEngine(context: Context) : CreativeTaskEngine {
    private val app = context.applicationContext
    override val engineId: String = ENGINE_ID

    override fun execute(input: CreativeTaskInput): CreativeTaskOutput {
        val uri = Uri.parse(input.task.parameters["sourceUri"] ?: error("sourceUri الزامی است."))
        val source = app.contentResolver.openInputStream(uri)?.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= 30 * 1024 * 1024) { "حجم IFC از ۳۰ مگابایت بیشتر است." }
                output.write(buffer, 0, count)
            }
            output.toByteArray().toString(Charsets.UTF_8)
        } ?: error("خواندن فایل IFC ممکن نیست.")

        val summary = IfcStepMetadataParser.parse(source)
        val report = buildString {
            appendLine("گزارش ساختار IFC")
            appendLine("شناسه پروژه: ${input.projectId}")
            appendLine("استاندارد: ${summary.schema ?: "در سرآیند مشخص نشده"}")
            appendLine("تعداد رکوردها: ${summary.entityCount}")
            appendLine("پروژه‌ها: ${summary.projectCount}")
            appendLine("سایت‌ها: ${summary.siteCount}")
            appendLine("ساختمان‌ها: ${summary.buildingCount}")
            appendLine("طبقات: ${summary.storeyCount}")
            appendLine("فضاها: ${summary.spaceCount}")
            appendLine("عناصر ساختمانی شناخته‌شده: ${summary.elementCount}")
            appendLine("رابطه‌های تجمیع: ${summary.aggregateRelationshipCount}")
            appendLine("رابطه‌های جانمایی فضایی: ${summary.containmentRelationshipCount}")
            appendLine()
            appendLine("واحدهای تعریف‌شده:")
            if (summary.units.isEmpty()) appendLine("- واحد قابل استخراجی پیدا نشد.")
            summary.units.forEach { unit ->
                appendLine("- ${unit.unitType}: ${unit.prefix ?: ""} ${unit.name}" +
                    (unit.scaleToSi?.let { " | ضریب SI: $it" } ?: " | ضریب تبدیل تأیید نشده"))
            }
            appendLine()
            appendLine("ساختار فضایی:")
            summary.spatialNodes.forEach { node ->
                appendLine("- #${node.id} ${node.type} | ${node.name ?: "بدون نام"}" +
                    " | والد: ${node.parentId?.let { "#$it" } ?: "نامشخص"}" +
                    " | فرزندان تجمیعی: ${node.childIds.size}")
            }
            appendLine()
            appendLine("تعداد انواع رکورد:")
            summary.typeCounts.forEach { (type, count) -> appendLine("- $type: $count") }
            appendLine()
            appendLine("محدودیت: این موتور فقط ساختار STEP، روابط فضایی و فراداده واحدها را می‌خواند.")
            appendLine("هندسه سه‌بعدی، متره مصالح، حجم و مساحت از این گزارش قابل استنتاج نیست.")
            appendLine("برای متره قطعی باید هندسه IFC با هندلینگ کامل واحدها، تبدیل مختصات و کنترل مدل پیاده‌سازی و اعتبارسنجی شود.")
        }

        val directory = File(app.filesDir, "ifc_reports")
        require(directory.mkdirs() || directory.isDirectory)
        val target = File(directory, "ifc_${System.currentTimeMillis()}.txt")
        val temporary = File(directory, target.name + ".part")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(report.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            check(temporary.length() > 0L && temporary.renameTo(target)) {
                "ذخیره گزارش IFC ناموفق بود."
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        val digest = MessageDigest.getInstance("SHA-256")
        target.inputStream().buffered().use { stream ->
            val buffer = ByteArray(8_192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") {
            "%02x".format(Locale.ROOT, it.toInt() and 0xff)
        }
        return CreativeTaskOutput(
            outputReference = target.absolutePath,
            qualityScore = 60,
            metadata = mapOf(
                "engine" to engineId,
                "format" to "text/plain",
                "entityCount" to summary.entityCount.toString(),
                "storeyCount" to summary.storeyCount.toString(),
                "spaceCount" to summary.spaceCount.toString(),
                "elementCount" to summary.elementCount.toString(),
                "sha256" to hash,
                "geometryDecoded" to "false",
                "quantityTakeoff" to "false"
            )
        ).also(CreativeTaskOutput::validate)
    }

    companion object { const val ENGINE_ID = "bim.ifc.metadata.local" }
}
