package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.sazehban.app.ai.runtime.SazehbanLocalModelInstaller
import ir.sazehban.app.ai.runtime.SazehbanLocalModelCatalog
import ir.sazehban.app.ai.runtime.SazehbanGpuCapabilityProbe

class UnifiedAiStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = ProjectIdentity.fromIntent(intent).projectName
        setContent {
            SazehbanTheme {
                UnifiedAiStudioScreen(
                    projectName = project,
                    localModelStatus = "",
                    onOpenAssistant = { initialPrompt ->
                        startActivity(
                            Intent(this, AiAssistantActivity::class.java)
                                .putExtra("project_name", project)
                                .putExtra("initial_prompt", initialPrompt)
                        )
                    },
                    onOpenMedia = {
                        startActivity(
                            Intent(this, MediaStudioActivity::class.java)
                                .putExtra("project_name", project)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun UnifiedAiStudioScreen(
    projectName: String,
    localModelStatus: String,
    onOpenAssistant: (String) -> Unit,
    onOpenMedia: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modelInstaller = remember(context) { SazehbanLocalModelInstaller(context.applicationContext) }
    val gpuReport = remember(context) { SazehbanGpuCapabilityProbe.inspect(context.applicationContext) }
    var liveModelStatus by remember { mutableStateOf(modelInstaller.statusText()) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            liveModelStatus = "در حال بررسی فایل مدل…"
            runCatching { modelInstaller.importModel(uri) }
                .onSuccess { liveModelStatus = modelInstaller.statusText() }
                .onFailure { liveModelStatus = it.message ?: "ورود مدل ناموفق بود." }
        }
    }
    var selectedPanel by remember { mutableStateOf<String?>(null) }
    var showThemeGallery by remember { mutableStateOf(false) }
    var unifiedPrompt by remember { mutableStateOf("") }
    val appearancePrefs = remember(context) { context.getSharedPreferences("sazehban_appearance", android.content.Context.MODE_PRIVATE) }
    var selectedThemeId by remember { mutableStateOf(appearancePrefs.getString("theme_id", "royal_purple") ?: "royal_purple") }
    Column(
        Modifier.fillMaxSize().background(colors.background).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("هوش مصنوعی و استودیو", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (projectName.isBlank()) "ابزارهای هوشمند سازه‌بان" else "پروژه فعال: $projectName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Surface(color = colors.primaryContainer, shape = RoundedCornerShape(16.dp)) {
                    Text("AI", modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp), color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { showThemeGallery = true }) { Text("🎨 انتخاب تم") }
            }
        }

        // One clear entry point for the most common task.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = colors.primary),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(Color(0xFF145B62), Color(0xFF1E7477)))
                ).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.fillMaxWidth().height(38.dp)) {
                    PersianGeometryMark(Modifier.align(Alignment.TopEnd).size(38.dp))
                    Text("چه کاری انجام دهیم؟", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(
                    "درخواستت را یک‌بار بنویس؛ سازه‌بان آن را برای گفتگو، طراحی، تصویر یا ساخت رسانه به مسیر مناسب می‌فرستد.",
                    color = Color(0xFFE2F1EF),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = unifiedPrompt,
                    onValueChange = { unifiedPrompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                    shape = RoundedCornerShape(16.dp),
                    placeholder = { Text("مثلاً: یک پوستر معماری ایرانی طراحی کن یا یک ویدئوی معرفی پروژه بساز…") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.55f),
                        focusedPlaceholderColor = Color.White.copy(alpha = 0.75f),
                        unfocusedPlaceholderColor = Color.White.copy(alpha = 0.75f),
                        cursorColor = Color.White
                    )
                )
                Button(
                    onClick = { onOpenAssistant(unifiedPrompt.trim()) },
                    enabled = unifiedPrompt.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF145B62))
                ) {
                    Text("اجرای درخواست در محیط هوش مصنوعی", fontWeight = FontWeight.Bold)
                }
            }
        }

        Text("وضعیت واقعی موتورهای هوشمند", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                EngineStatusRow(
                    title = "موتور تحلیل محلی",
                    status = "متصل درون‌برنامه‌ای",
                    detail = "قواعد فارسی، تقسیم درخواست و بازیابی شواهد محلی؛ بدون مدل زبانی مولد عمومی.",
                    onSettings = { selectedPanel = "local" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "مدل زبانی مولد محلی",
                    status = if (liveModelStatus.contains("نصب است")) "مدل ثبت شده" else "مدل مولد نصب نیست",
                    detail = liveModelStatus + "؛ برای مدیریت، پنل همین ردیف را باز کنید.",
                    onSettings = { selectedPanel = "model" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "شتاب‌دهنده GPU دستگاه",
                    status = if (gpuReport.vulkanAvailable) "Vulkan در سخت‌افزار موجود" else "Vulkan شناسایی نشد",
                    detail = gpuReport.summary,
                    onSettings = { selectedPanel = "gpu" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "حافظه تجربه اصلاحی",
                    status = "متصل به تحلیل محلی",
                    detail = "اصلاحات صریح کاربر را در محدوده همان پروژه بازیابی می‌کند؛ بازخورد تأییدنشده به‌عنوان حقیقت قطعی استفاده نمی‌شود.",
                    onSettings = { selectedPanel = "memory" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "موتور تدوین رسانه",
                    status = "مسیر محلی موجود",
                    detail = "تبدیل تصویر و صدای انتخابی به MP4 با Media3؛ تولید مولد ویدئو نیست.",
                    onSettings = { selectedPanel = "media" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "مدل‌های مولد بیرونی",
                    status = "هنوز متصل نشده",
                    detail = "تصویر، ویدئو و صدای مولد به ارائه‌دهنده، کلید معتبر و آزمون اتصال نیاز دارند.",
                    onSettings = { selectedPanel = "external" }
                )
                HorizontalDivider(color = colors.outlineVariant)
                EngineStatusRow(
                    title = "تخصص‌های اجرایی مستقل",
                    status = "در حال توسعه",
                    detail = "تقسیم کار و مسیریابی نقش‌ها وجود دارد؛ هر تخصص تا اتصال adapter و آزمون، موتور اجرایی محسوب نمی‌شود.",
                    onSettings = { selectedPanel = "specialists" }
                )
                Text(
                    "وضعیت‌ها بر اساس قابلیت‌های موجود در همین نسخه نمایش داده می‌شوند؛ مورد برنامه‌ریزی‌شده به‌عنوان قابلیت آماده معرفی نمی‌شود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }

        Text("ابزارهای استودیو", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(color = colors.tertiaryContainer, shape = RoundedCornerShape(16.dp)) {
                    Text("▶", modifier = Modifier.padding(15.dp), color = colors.onTertiaryContainer, style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ساخت ویدئو و رسانه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("عکس، متن، گویندگی و تدوین خروجی", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Button(onClick = onOpenMedia, shape = RoundedCornerShape(14.dp)) {
                    Text("ورود")
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceVariant,
            shape = RoundedCornerShape(18.dp)
        ) {
            Row(
                Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("✓", color = colors.primary, fontWeight = FontWeight.Bold)
                Text(
                    "کارهای اصلی در دسترس‌اند؛ تنظیمات تخصصی فقط هنگام نیاز نمایش داده می‌شوند.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
    if (showThemeGallery) {
        AlertDialog(
            onDismissRequest = { showThemeGallery = false },
            title = { Text("گالری ظاهر سازه‌بان") },
            text = {
                Column(modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("پیش‌نمایش کوچک هر طرح را ببینید و سپس انتخاب کنید؛ انتخاب شما در همه صفحه‌های برنامه ذخیره می‌شود.")
                    SazehbanThemeOptions.forEach { option ->
                        val chosen = selectedThemeId == option.id
                        Card(
                            onClick = {
                                appearancePrefs.edit().putString("theme_id", option.id).apply()
                                selectedThemeId = option.id
                            },
                            colors = CardDefaults.cardColors(containerColor = option.background),
                            border = androidx.compose.foundation.BorderStroke(
                                if (chosen) 2.dp else 1.dp,
                                if (chosen) option.primary else option.secondary.copy(alpha = 0.25f)
                            ),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(
                                    Modifier.size(width = 66.dp, height = 54.dp)
                                        .background(option.background, RoundedCornerShape(9.dp))
                                        .padding(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(Modifier.fillMaxWidth().height(10.dp).background(option.primary, RoundedCornerShape(4.dp)))
                                    Box(Modifier.fillMaxWidth(0.72f).height(8.dp).background(option.primaryContainer, RoundedCornerShape(4.dp)))
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Box(Modifier.weight(1f).height(13.dp).background(option.secondary, RoundedCornerShape(4.dp)))
                                        Box(Modifier.weight(1f).height(13.dp).background(option.tertiary, RoundedCornerShape(4.dp)))
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(option.title, color = option.ink, fontWeight = FontWeight.Bold)
                                    Text(option.subtitle, color = option.ink.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                                }
                                Text(if (chosen) "✓ انتخاب‌شده" else "انتخاب", color = option.primary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThemeGallery = false }) { Text("تمام") } },
            dismissButton = {
                TextButton(onClick = {
                    appearancePrefs.edit().putString("theme_id", "royal_purple").apply()
                    selectedThemeId = "royal_purple"
                }) { Text("بازگشت به بنفش") }
            }
        )
    }
    if (selectedPanel != null) {
        val title = when (selectedPanel) {
            "model" -> "مدیریت مدل زبانی محلی"
            "local" -> "موتور تحلیل محلی"
            "memory" -> "حافظه تجربه اصلاحی"
            "media" -> "موتور تدوین رسانه"
            "gpu" -> "گزارش GPU دستگاه"
            "external" -> "مدل‌های مولد بیرونی"
            else -> "تخصص‌های اجرایی"
        }
        AlertDialog(
            onDismissRequest = { selectedPanel = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(when (selectedPanel) {
                        "model" -> liveModelStatus + " فایل مدل جدا از APK است؛ پس از انتخاب، اندازه و SHA-256 بررسی می‌شود."
                        "local" -> "موتور قواعد فارسی و بازیابی شواهد است؛ مدل مولد عمومی نیست."
                        "memory" -> "اصلاحات پروژه‌ای بازیابی می‌شوند؛ مدیریت کامل تأیید و رد درس‌ها هنوز ارائه نشده است."
                        "media" -> "تدوین تصویر و صدا به MP4 فعال است؛ تولید مولد ویدئو فعال نیست."
                        "gpu" -> gpuReport.detail
                        "external" -> "اتصال مدل مولد بیرونی در این نسخه تأیید نشده است."
                        else -> "نقش‌ها تعریف شده‌اند؛ اتصال adapter و آزمون اجرایی هر تخصص هنوز لازم است."
                    })
                    if (selectedPanel == "model") {
                        Text("Qwen3 0.6B حدود ۳۲۸ مگابایت؛ Qwen3 1.7B حدود ۹۳۲ مگابایت.")
                        OutlinedButton(onClick = { modelPicker.launch(arrayOf("application/octet-stream", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (liveModelStatus.contains("نصب است")) "جایگزینی یا بازیابی مدل" else "انتخاب فایل مدل")
                        }
                        TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(SazehbanLocalModelCatalog.models[0].modelCardUrl))) }) { Text("صفحه دریافت مدل سبک") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectedPanel = null }) { Text("بستن") } }
        )
    }
}


@Composable
private fun PersianGeometryMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val outerRadius = size.minDimension * 0.44f
        val innerRadius = outerRadius * 0.48f
        val path = Path()
        for (index in 0 until 16) {
            val angle = -PI / 2.0 + index * PI / 8.0
            val radius = if (index % 2 == 0) outerRadius else innerRadius
            val x = centerX + cos(angle).toFloat() * radius
            val y = centerY + sin(angle).toFloat() * radius
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(
            path = path,
            color = Color(0xFFFFE7B8).copy(alpha = 0.52f),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        )
        drawCircle(
            color = Color(0xFFFFE7B8).copy(alpha = 0.42f),
            radius = outerRadius * 0.16f,
            center = androidx.compose.ui.geometry.Offset(centerX, centerY),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
@Composable
private fun EngineStatusRow(title: String, status: String, detail: String, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(50)) {
                    Text(status, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                TextButton(onClick = onSettings) { Text("⚙") }
            }
        }
        Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}
