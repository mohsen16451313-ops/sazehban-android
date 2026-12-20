package ir.sazehban.app

import android.content.Context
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
                            MetricCard("جمع هزینه‌های ثبت‌شده", "${formatter.format(total)} تومان", "💳", Color(0xFF9A63D7), Modifier.fillMaxWidth())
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
                                        onValueChange = { amount = it.filter(Char::isDigit); error = "" },
                                        label = { Text("مبلغ به تومان") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        onClick = {
                                            val value = amount.toLongOrNull()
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
                                    Text("${formatter.format(expense.amount)}", color = Teal, fontWeight = FontWeight.Bold)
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