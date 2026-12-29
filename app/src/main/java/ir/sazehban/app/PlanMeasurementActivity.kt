package ir.sazehban.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ir.sazehban.app.creative.CreativeOrchestratorFactory
import ir.sazehban.app.creative.CreativeEngineRegistry
import ir.sazehban.app.creative.CreativeResourceBudget
import ir.sazehban.app.creative.CreativeTaskSpec
import java.util.UUID
import java.io.File

private data class NormalizedPlanPoint(val x: Float, val y: Float)

class PlanMeasurementActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name").orEmpty().ifBlank { "پروژه نمونه" }
        val language = SazehbanLanguage.load(this)
        setContent { SazehbanTheme {
                CompositionLocalProvider(
                    LocalSazehbanLanguage provides language,
                    androidx.compose.ui.platform.LocalLayoutDirection provides
                        if (language.isRtl) androidx.compose.ui.unit.LayoutDirection.Rtl
                        else androidx.compose.ui.unit.LayoutDirection.Ltr
                ) { PlanMeasurementScreen(project) }
            }
        }
    }
}

@Composable
private fun PlanMeasurementScreen(project: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val planPointColor = MaterialTheme.colorScheme.primary
    val planLineColor = MaterialTheme.colorScheme.tertiary
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var fileName by remember { mutableStateOf("") }
    var sourceType by remember { mutableStateOf("") }
    var firstPoint by remember { mutableStateOf<NormalizedPlanPoint?>(null) }
    var secondPoint by remember { mutableStateOf<NormalizedPlanPoint?>(null) }
    var knownDistance by remember { mutableStateOf("") }
    var metersPerPixel by remember { mutableStateOf<Double?>(null) }
    var message by remember { mutableStateOf("") }
    var savedCount by remember { mutableIntStateOf(0) }
    var dxfUri by remember { mutableStateOf<Uri?>(null) }
    var dxfBusy by remember { mutableStateOf(false) }
    var dxfStatus by remember { mutableStateOf("برای برداشت اولیه، فایل DXF با واحد مشخص انتخاب کنید.") }
    var dxfReport by remember { mutableStateOf("") }
    var dxfPreview by remember { mutableStateOf<Bitmap?>(null) }

    // Bitmap ownership follows Compose state: replaced previews and screen teardown
    // release their native pixel buffers instead of accumulating memory.
    DisposableEffect(bitmap) {
        val ownedBitmap = bitmap
        onDispose {
            if (ownedBitmap != null && !ownedBitmap.isRecycled) ownedBitmap.recycle()
        }
    }
    DisposableEffect(dxfPreview) {
        val ownedPreview = dxfPreview
        onDispose {
            if (ownedPreview != null && !ownedPreview.isRecycled) ownedPreview.recycle()
        }
    }
    var ifcUri by remember { mutableStateOf<Uri?>(null) }
    var ifcBusy by remember { mutableStateOf(false) }
    var ifcStatus by remember { mutableStateOf("برای بررسی ساختار، فایل IFC با فرمت STEP انتخاب کنید.") }
    var ifcReport by remember { mutableStateOf("") }
    val ifcPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        ifcUri = uri
        ifcReport = ""
        if (uri != null) ifcStatus = "فایل IFC انتخاب شد؛ ساختار STEP و واحدها هنگام تحلیل بررسی می‌شوند."
    }

    val dxfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        dxfUri = uri
        dxfReport = ""
        dxfPreview = null
        if (uri != null) dxfStatus = "فایل DXF انتخاب شد؛ واحد فایل هنگام تحلیل اعتبارسنجی می‌شود."
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "plan"
                val isPdf = context.contentResolver.getType(uri) == "application/pdf" || name.endsWith(".pdf", true)
                val decoded = if (isPdf) {
                    context.contentResolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                        PdfRenderer(descriptor).use { renderer ->
                            require(renderer.pageCount > 0) { "فایل PDF صفحه‌ای ندارد." }
                            renderer.openPage(0).use { page ->
                                val factor = min(2f, 2000f / maxOf(page.width, page.height).toFloat())
                                val width = (page.width * factor).toInt().coerceAtLeast(1)
                                val height = (page.height * factor).toInt().coerceAtLeast(1)
                                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                }
                            }
                        }
                    }
                } else {
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeStream(input, null, options)
                    } ?: throw IllegalArgumentException("تصویر قابل خواندن نیست.")
                }
                bitmap = decoded
                fileName = name
                sourceType = if (isPdf) "PDF • صفحه اول" else "تصویر"
                firstPoint = null
                secondPoint = null
                metersPerPixel = null
                message = "نقشه بارگذاری شد. برای کالیبراسیون، دو نقطه با فاصله معلوم را انتخاب کنید."
            }.onFailure { message = "بازکردن نقشه ناموفق بود: ${it.message ?: "فایل نامعتبر"}" }
        }
    }

    val currentDistancePx = remember(bitmap, firstPoint, secondPoint) {
        val b = bitmap
        val a = firstPoint
        val z = secondPoint
        if (b != null && a != null && z != null) {
            hypot((z.x - a.x) * b.width, (z.y - a.y) * b.height).toDouble()
        } else null
    }
    val currentDistanceMeters = currentDistancePx?.let { px -> metersPerPixel?.let { px * it } }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("اندازه‌گیری روی نقشه", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("پروژه: $project", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        Text("فایل PDF یا تصویر پلان را وارد کنید. در این نسخه صفحه اول PDF و اندازه‌گیری طول با مقیاس قابل تنظیم پشتیبانی می‌شود.")
        Button(onClick = { picker.launch(arrayOf("application/pdf", "image/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("انتخاب نقشه PDF یا تصویر")
        }
        if (bitmap != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$fileName • $sourceType", fontWeight = FontWeight.SemiBold)
                    Canvas(
                        Modifier.fillMaxWidth().height(360.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                            .pointerInput(bitmap, firstPoint, secondPoint) {
                                detectTapGestures { tap ->
                                    val bmp = bitmap ?: return@detectTapGestures
                                    val fit = min(size.width / bmp.width.toFloat(), size.height / bmp.height.toFloat())
                                    val w = bmp.width * fit
                                    val h = bmp.height * fit
                                    val ox = (size.width - w) / 2f
                                    val oy = (size.height - h) / 2f
                                    if (tap.x in ox..(ox + w) && tap.y in oy..(oy + h)) {
                                        val point = NormalizedPlanPoint((tap.x - ox) / w, (tap.y - oy) / h)
                                        if (firstPoint == null || secondPoint != null) {
                                            firstPoint = point
                                            secondPoint = null
                                        } else secondPoint = point
                                    }
                                }
                            }
                    ) {
                        val bmp = bitmap ?: return@Canvas
                        val fit = min(size.width / bmp.width.toFloat(), size.height / bmp.height.toFloat())
                        val w = (bmp.width * fit).toInt()
                        val h = (bmp.height * fit).toInt()
                        val ox = ((size.width - w) / 2f).toInt()
                        val oy = ((size.height - h) / 2f).toInt()
                        drawImage(bmp.asImageBitmap(), dstOffset = IntOffset(ox, oy), dstSize = IntSize(w, h))
                        val a = firstPoint
                        val z = secondPoint
                        if (a != null) {
                            val p1 = Offset(ox + a.x * w, oy + a.y * h)
                            drawCircle(planPointColor, 8f, p1)
                            if (z != null) {
                                val p2 = Offset(ox + z.x * w, oy + z.y * h)
                                drawLine(planLineColor, p1, p2, 5f)
                                drawCircle(Color(0xFFD97706), 8f, p2)
                            }
                        }
                    }
                    Text("روی نقشه دو نقطه را لمس کنید؛ برای اندازه‌گیری بعدی دوباره دو نقطه تازه انتخاب کنید.", style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(
                value = knownDistance,
                onValueChange = { knownDistance = SazehbanFormat.normalizeDigits(it).replace("٫", ".") },
                label = { Text("فاصله واقعی بین دو نقطه انتخابی (متر)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                enabled = currentDistancePx != null && currentDistancePx > 0 && SazehbanFormat.parseDecimal(knownDistance, 6)?.toDouble()?.let { it.isFinite() && it > 0 } == true,
                onClick = {
                    val real = SazehbanFormat.parseDecimal(knownDistance, 6)?.toDouble()?.takeIf { it.isFinite() }
                    if (real != null && currentDistancePx != null && currentDistancePx > 0) {
                        metersPerPixel = real / currentDistancePx
                        message = "مقیاس نقشه تنظیم شد. اکنون طول‌های دیگر را اندازه بگیرید."
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("تنظیم مقیاس نقشه") }
            if (currentDistancePx != null) {
                Text("طول پیکسلی انتخاب: ${"%.1f".format(currentDistancePx)} px")
                Text(
                    currentDistanceMeters?.let { "طول واقعی: ${"%.3f".format(it)} متر" } ?: "برای تبدیل پیکسل به متر، ابتدا مقیاس را تنظیم کنید.",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0E8178)
                )
            }
            OutlinedButton(
                enabled = currentDistanceMeters != null && currentDistanceMeters > 0,
                onClick = {
                    val key = "plan_measurements_project_" + android.util.Base64.encodeToString(
                        project.toByteArray(Charsets.UTF_8),
                        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                    )
                    val prefs = context.getSharedPreferences("sazehban_data", android.content.Context.MODE_PRIVATE)
                    val rows = runCatching { JSONArray(prefs.getString(key, "[]") ?: "[]") }.getOrElse { JSONArray() }
                    rows.put(
                        JSONObject().put("id", java.util.UUID.randomUUID().toString())
                            .put("project", project).put("file", fileName)
                            .put("kind", "LENGTH").put("meters", currentDistanceMeters)
                            .put("pixels", currentDistancePx).put("createdAt", System.currentTimeMillis())
                    )
                    prefs.edit().putString(key, rows.toString()).apply()
                    savedCount = rows.length()
                    message = "اندازه با موفقیت در پرونده همین پروژه ذخیره شد."
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("ثبت اندازه در پروژه") }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        Text("تعداد اندازه‌های ثبت‌شده در این نشست: $savedCount", style = MaterialTheme.typography.bodySmall)
        Text(
            "محدودیت نسخه فعلی: این ابزار جایگزین اتوکد نیست؛ فایل DWG/DXF را باز یا ویرایش نمی‌کند، مقیاس باید با یک بُعد معلوم کالیبره شود و برداشت خودکار اجزای نقشه یا مساحت چندضلعی هنوز فعال نیست.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("برداشت اولیه از فایل CAD (DXF)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("پشتیبانی فعلی: LINE، LWPOLYLINE، CIRCLE، ARC و TEXT. واحد نامشخص یا ناشناخته حدس زده نمی‌شود.")
                Button(onClick = { dxfPicker.launch(arrayOf("application/dxf", "application/octet-stream", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (dxfUri == null) "انتخاب فایل DXF" else "تغییر فایل DXF")
                }
                Button(
                    enabled = dxfUri != null && !dxfBusy,
                    onClick = {
                        val uri = dxfUri ?: return@Button
                        dxfBusy = true
                        dxfStatus = "در حال تحلیل هندسه و محاسبه برداشت اولیه..."
                        scope.launch {
                            try {
                                val identity = ProjectIdentity.fromProjectName(project)
                                val report = withContext(Dispatchers.IO) {
                                    val orchestrator = CreativeOrchestratorFactory.create(
                                        context = context,
                                        organizationId = identity.organizationId,
                                        budget = CreativeResourceBudget(1, 1, 512, 0, 0),
                                        engineRegistry = CreativeEngineRegistry()
                                    )
                                    try {
                                        val task = CreativeTaskSpec(
                                            taskId = "dxf-parse",
                                            engineId = "cad.dxf.parse.local",
                                            maxAttempts = 1,
                                            idempotencyKey = UUID.randomUUID().toString(),
                                            parameters = mapOf("sourceUri" to uri.toString())
                                        )
                                        val result = orchestrator.execute(identity.projectId, listOf(task))
                                        val output = result.outputs[task.taskId]
                                            ?: error(result.failures.joinToString { it.reason }.ifBlank { "خروجی موتور DXF دریافت نشد." })
                                        val previewFile = File(output.outputReference)
                                        val reportFile = File(output.metadata["reportPath"] ?: error("فایل برداشت DXF ثبت نشده است."))
                                        val previewBitmap = BitmapFactory.decodeFile(previewFile.absolutePath)
                                            ?: error("تصویر واقعی نقشه DXF قابل بازخوانی نیست.")
                                        Triple(previewBitmap, reportFile.readText(Charsets.UTF_8), output.metadata["sha256"].orEmpty())
                                    } finally { orchestrator.close() }
                                }
                                dxfPreview = report.first
                                dxfReport = report.second
                                dxfStatus = "نقشه واقعی رندر شد؛ برداشت اولیه آماده بررسی است. شناسه صحت تصویر: ${report.third.take(12)}"
                            } catch (error: Exception) {
                                dxfStatus = "تحلیل DXF ناموفق بود: ${error.message ?: "خطای نامشخص"}"
                            } finally { dxfBusy = false }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (dxfBusy) "در حال تحلیل..." else "تحلیل و محاسبه برداشت") }
                Text(dxfStatus, color = if (dxfStatus.startsWith("تحلیل DXF ناموفق")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                dxfPreview?.let { preview ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("پیش‌نمایش واقعی نقشه CAD", fontWeight = FontWeight.SemiBold)
                            androidx.compose.foundation.Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = "رندر واقعی نقشه DXF",
                                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                        }
                    }
                }
                if (dxfReport.isNotBlank()) Text(dxfReport, style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("بررسی ساختار مدل BIM (IFC)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("استخراج آفلاین پروژه، ساختمان، طبقات، فضاها، عناصر شناخته‌شده، روابط فضایی و فراداده واحدها. این نسخه هندسه سه‌بعدی یا متره مصالح تولید نمی‌کند.")
                Button(onClick = { ifcPicker.launch(arrayOf("application/octet-stream", "application/step", "model/ifc", "*/*")) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (ifcUri == null) "انتخاب فایل IFC" else "تغییر فایل IFC")
                }
                Button(
                    enabled = ifcUri != null && !ifcBusy,
                    onClick = {
                        val uri = ifcUri ?: return@Button
                        ifcBusy = true
                        ifcStatus = "در حال خواندن ساختار IFC و کنترل روابط..."
                        scope.launch {
                            try {
                                val identity = ProjectIdentity.fromProjectName(project)
                                val report = withContext(Dispatchers.IO) {
                                    val orchestrator = CreativeOrchestratorFactory.create(
                                        context = context,
                                        organizationId = identity.organizationId,
                                        budget = CreativeResourceBudget(1, 1, 768, 0, 0),
                                        engineRegistry = CreativeEngineRegistry()
                                    )
                                    try {
                                        val task = CreativeTaskSpec(
                                            taskId = "ifc-metadata",
                                            engineId = "bim.ifc.metadata.local",
                                            maxAttempts = 1,
                                            idempotencyKey = UUID.randomUUID().toString(),
                                            parameters = mapOf("sourceUri" to uri.toString())
                                        )
                                        val result = orchestrator.execute(identity.projectId, listOf(task))
                                        val output = result.outputs[task.taskId]
                                            ?: error(result.failures.joinToString { it.reason }.ifBlank { "خروجی موتور IFC دریافت نشد." })
                                        File(output.outputReference).readText(Charsets.UTF_8)
                                    } finally { orchestrator.close() }
                                }
                                ifcReport = report
                                ifcStatus = "ساختار IFC بررسی شد؛ گزارش فقط فراداده است و متره هندسی محسوب نمی‌شود."
                            } catch (error: Exception) {
                                ifcStatus = "تحلیل IFC ناموفق بود: ${error.message ?: "خطای نامشخص"}"
                            } finally { ifcBusy = false }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (ifcBusy) "در حال بررسی..." else "تحلیل ساختار IFC") }
                Text(ifcStatus, color = if (ifcStatus.startsWith("تحلیل IFC ناموفق")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                if (ifcReport.isNotBlank()) Text(ifcReport, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
