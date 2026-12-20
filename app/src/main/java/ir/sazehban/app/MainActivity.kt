package ir.sazehban.app

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

private val Navy = Color(0xFF071D35)
private val NavySoft = Color(0xFF123653)
private val Teal = Color(0xFF0E9C91)
private val Gold = Color(0xFFF2B84B)
private val Canvas = Color(0xFFF3F6FA)
private val Ink = Color(0xFF17283B)
private val Muted = Color(0xFF718096)

private data class Expense(val title: String, val amount: Long, val project: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val backupRequest = PeriodicWorkRequestBuilder<AutomaticBackupWorker>(24, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "sazehban_daily_backup", ExistingPeriodicWorkPolicy.KEEP, backupRequest
        )
        setContent { SazehbanApp() }
    }
}

@Composable
private fun SazehbanApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE) }
    var project by remember { mutableStateOf(prefs.getString("project_name", "پروژه نمونه") ?: "پروژه نمونه") }
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    val expenses = remember {
        mutableStateListOf<Expense>().apply {
            val raw = prefs.getString("expenses", "[]") ?: "[]"
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    add(Expense(item.optString("title"), item.optLong("amount"), item.optString("project")))
                }
            } catch (_: Exception) { clear() }
        }
    }
    val formatter = remember { NumberFormat.getNumberInstance(Locale("fa", "IR")) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeUri(context, uri, backupJson(project, expenses))
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) writeUri(context, uri, expensesCsv(expenses))
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) writePdf(context, uri, project, expenses)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalArgumentException("فایل قابل خواندن نیست.")
                val root = JSONObject(raw)
                val format = root.optString("format")
                require(format == "sazehban-backup-v1" || format == "sazehban-automatic-backup-v1") {
                    "قالب فایل پشتیبان سازه‌بان معتبر نیست."
                }
                val imported = root.optJSONArray("expenses") ?: JSONArray()
                val restored = mutableListOf<Expense>()
                for (i in 0 until imported.length()) {
                    val item = imported.getJSONObject(i)
                    val value = item.optLong("amount", -1L)
                    require(value > 0L) { "مبلغ یکی از هزینه‌ها معتبر نیست." }
                    restored.add(Expense(item.optString("title"), value, item.optString("project")))
                }
                val restoredProject = root.optString("project", project)
                project = restoredProject
                prefs.edit().putString("project_name", restoredProject).apply()
                expenses.clear()
                expenses.addAll(restored)
                saveExpenses(prefs, expenses)
                error = "بازیابی انجام شد؛ ${restored.size} هزینه بارگذاری شد."
            } catch (e: Exception) {
                error = "بازیابی ناموفق بود: ${e.message ?: "فایل نامعتبر است."}"
            }
        }
    }
    val total = expenses.sumOf { it.amount }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Navy,
            secondary = Teal,
            tertiary = Gold,
            background = Canvas,
            surface = Color.White,
            onPrimary = Color.White,
            onSurface = Ink
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Scaffold(
                containerColor = Canvas,
                bottomBar = {
                    NavigationBar(containerColor = Color.White) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Text("⌂", style = MaterialTheme.typography.titleLarge) },
                            label = { Text("خانه") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Text("▦", style = MaterialTheme.typography.titleLarge) },
                            label = { Text("پروژه") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Text("▤", style = MaterialTheme.typography.titleLarge) },
                            label = { Text("هزینه‌ها") }
                        )
                    }
                }
            ) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(Navy, RoundedCornerShape(24.dp))
                                .padding(20.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("سازه‌بان", color = Gold, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                                    Text("مدیریت هوشمند ساخت‌وساز", color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.bodyMedium)
                                }
                                Text("🏗️", style = MaterialTheme.typography.displaySmall)
                            }
                            Spacer(Modifier.height(18.dp))
                            Text("نظم بیشتر، کنترل دقیق‌تر", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("داشبورد مدیریتی پروژه‌های شما", color = Color(0xFFB8C8D8), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item {
                        Text(
                            when (selectedTab) { 1 -> "مدیریت پروژه"; 2 -> "ثبت و پیگیری هزینه‌ها"; else -> "نمای کلی" },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Ink
                        )
                    }
                    if (selectedTab != 2) {
                        item {
                            OutlinedTextField(
                                value = project,
                                onValueChange = {
                                    project = it
                                    prefs.edit().putString("project_name", it).apply()
                                },
                                label = { Text("نام پروژه فعال") },
                                leadingIcon = { Text("🏢") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp)
                            )
                        }
                    }
                    if (selectedTab == 0) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricCard("پروژه فعال", "۱", "🏢", Teal, Modifier.weight(1f))
                                MetricCard("تعداد هزینه‌ها", formatter.format(expenses.size), "🧾", Color(0xFF2874D0), Modifier.weight(1f))
                            }
                        }
                        item {
                            MetricCard("جمع هزینه‌های ثبت‌شده", "${formatAmountWithCommas(total)} تومان", "💳", Color(0xFF9A63D7), Modifier.fillMaxWidth())
                        }
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                shape = RoundedCornerShape(20.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                            ) {
                                Column(Modifier.padding(18.dp)) {
                                    Text("دسترسی سریع", fontWeight = FontWeight.Bold, color = Ink)
                                    Spacer(Modifier.height(12.dp))
                                    Button(
                                        onClick = { selectedTab = 2 },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Teal)
                                    ) { Text("＋ ثبت هزینه جدید") }
                                }
                            }
                        }
                    }
                    if (selectedTab == 1) {
                        item {
                            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("پروژه جاری", fontWeight = FontWeight.Bold, color = Ink)
                                    Text(project.ifBlank { "نام پروژه تعیین نشده" }, style = MaterialTheme.typography.titleMedium, color = Navy)
                                    Text("در این نسخه، ثبت نام پروژه و نگهداری اطلاعات هزینه‌ها فعال است.", color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (selectedTab != 1) {
                        item {
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                            ) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("ثبت هزینه جدید", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
                                    OutlinedTextField(
                                        value = title,
                                        onValueChange = { title = it; error = "" },
                                        label = { Text("شرح هزینه") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    OutlinedTextField(
                                        value = amount,
                                        onValueChange = { amount = formatGroupedAmount(it); error = "" },
                                        label = { Text("مبلغ به تومان") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        onClick = {
                                            val value = amount.replace(",", "").toLongOrNull()
                                            if (title.isBlank() || value == null || value <= 0L) {
                                                error = "شرح و مبلغ معتبر را وارد کنید."
                                            } else {
                                                expenses.add(0, Expense(title.trim(), value, project.trim().ifBlank { "بدون نام" }))
                                                saveExpenses(prefs, expenses)
                                                title = ""
                                                amount = ""
                                                error = ""
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                                    ) { Text("ذخیره هزینه") }
                                }
                            }
                        }
                    }
                    item {
                        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("گزارش‌گیری و پشتیبان‌گیری", fontWeight = FontWeight.Bold, color = Ink)
                                OutlinedButton(onClick = { pdfLauncher.launch("gozaresh-sazehban.pdf") }, modifier = Modifier.fillMaxWidth()) {
                                    Text("دریافت گزارش PDF و چاپ")
                                }
                                OutlinedButton(onClick = { csvLauncher.launch("hazinehaye-sazehban.csv") }, modifier = Modifier.fillMaxWidth()) {
                                    Text("خروجی اکسل (CSV)")
                                }
                                OutlinedButton(onClick = { backupLauncher.launch("backup-sazehban.json") }, modifier = Modifier.fillMaxWidth()) {
                                    Text("تهیه نسخه پشتیبان")
                                }
                                OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "text/json")) }, modifier = Modifier.fillMaxWidth()) {
                                    Text("بازیابی نسخه پشتیبان")
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            if (selectedTab == 2) "سوابق هزینه" else "آخرین هزینه‌ها",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Ink
                        )
                    }
                    if (expenses.isEmpty()) {
                        item {
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Text("هنوز هزینه‌ای ثبت نشده است.", modifier = Modifier.fillMaxWidth().padding(18.dp), color = Muted)
                            }
                        }
                    } else {
                        items(expenses.take(if (selectedTab == 0) 3 else expenses.size)) { expense ->
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("🧾", style = MaterialTheme.typography.titleLarge)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(expense.title, fontWeight = FontWeight.SemiBold, color = Ink)
                                        Text(expense.project, color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(formatAmountWithCommas(expense.amount), color = Teal, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "نسخه آزمایشی: اطلاعات پروژه و هزینه‌ها روی همین گوشی ذخیره می‌شود. امکانات حسابداری پیشرفته هنوز در حال توسعه است.",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCard(title: String, value: String, icon: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(icon, style = MaterialTheme.typography.titleLarge)
            Text(title, color = Muted, style = MaterialTheme.typography.bodySmall)
            Text(value, color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
        }
    }
}

private fun normalizeDigits(value: String): String = value
    .replace('۰', '0').replace('۱', '1').replace('۲', '2').replace('۳', '3').replace('۴', '4')
    .replace('۵', '5').replace('۶', '6').replace('۷', '7').replace('۸', '8').replace('۹', '9')
    .replace('٠', '0').replace('١', '1').replace('٢', '2').replace('٣', '3').replace('٤', '4')
    .replace('٥', '5').replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')

private fun formatAmountWithCommas(value: Long): String = String.format(Locale.US, "%,d", value)

private fun formatGroupedAmount(input: String): String {
    val digits = normalizeDigits(input).filter(Char::isDigit).take(15)
    if (digits.isEmpty()) return ""
    return digits.toLongOrNull()?.let(::formatAmountWithCommas) ?: digits
}

private fun saveExpenses(prefs: android.content.SharedPreferences, expenses: List<Expense>) {
    val array = JSONArray()
    expenses.forEach { expense ->
        array.put(
            JSONObject()
                .put("title", expense.title)
                .put("amount", expense.amount)
                .put("project", expense.project)
        )
    }
    prefs.edit().putString("expenses", array.toString()).apply()
}

private fun backupJson(project: String, expenses: List<Expense>): String {
    val items = JSONArray()
    expenses.forEach { e ->
        items.put(JSONObject().put("title", e.title).put("amount", e.amount).put("project", e.project))
    }
    return JSONObject().put("format", "sazehban-backup-v1")
        .put("createdAt", System.currentTimeMillis())
        .put("project", project).put("expenses", items).toString(2)
}

private fun expensesCsv(expenses: List<Expense>): String {
    val out = StringBuilder("\uFEFFشرح هزینه,مبلغ به تومان,پروژه\r\n")
    expenses.forEach { e ->
        val title = e.title.replace("\"", "\"\"")
        val project = e.project.replace("\"", "\"\"")
        out.append("\"").append(title).append("\",")
            .append(e.amount).append(",\"").append(project).append("\"\r\n")
    }
    return out.toString()
}

private fun writeUri(context: Context, uri: Uri, content: String) {
    context.contentResolver.openOutputStream(uri)?.use { stream ->
        OutputStreamWriter(stream, StandardCharsets.UTF_8).use { it.write(content) }
    }
}

private fun writePdf(context: Context, uri: Uri, project: String, expenses: List<Expense>) {
    val pdf = PdfDocument()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; color = android.graphics.Color.BLACK }
    val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    val canvas = page.canvas
    paint.textSize = 22f
    paint.isFakeBoldText = true
    canvas.drawText("SAZEHBAN - Project Expense Report", 40f, 55f, paint)
    paint.textSize = 14f
    paint.isFakeBoldText = false
    canvas.drawText("Project: $project", 40f, 90f, paint)
    canvas.drawText("Generated: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()), 40f, 115f, paint)
    canvas.drawLine(40f, 135f, 555f, 135f, paint)
    var y = 165f
    canvas.drawText("No.", 40f, y, paint)
    canvas.drawText("Description", 85f, y, paint)
    canvas.drawText("Amount (Toman)", 390f, y, paint)
    y += 28f
    expenses.forEachIndexed { index, e ->
        if (y > 790f) return@forEachIndexed
        canvas.drawText((index + 1).toString(), 40f, y, paint)
        canvas.drawText(e.title.take(42), 85f, y, paint)
        canvas.drawText(e.amount.toString(), 390f, y, paint)
        y += 24f
    }
    canvas.drawLine(40f, y + 8f, 555f, y + 8f, paint)
    paint.isFakeBoldText = true
    canvas.drawText("Total expenses: " + expenses.sumOf { it.amount } + " Toman", 40f, y + 35f, paint)
    pdf.finishPage(page)
    context.contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) }
    pdf.close()
}
