package ir.sazehban.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.sazehban.app.ai.AiEndpointConfig
import ir.sazehban.app.ai.AiSecretStore
import ir.sazehban.app.ai.OpenAiCompatibleClient
import ir.sazehban.app.ai.local.OnDeviceAiProfile
import kotlinx.coroutines.launch

class AiAssistantActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name").orEmpty()
        setContent { MaterialTheme { AiAssistantScreen(project) } }
    }
}

@Composable
private fun AiAssistantScreen(projectName: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val deviceProfile = remember { OnDeviceAiProfile.inspect(context) }
    val prefs = remember { context.getSharedPreferences("sazehban_ai_settings", android.content.Context.MODE_PRIVATE) }
    var baseUrl by remember { mutableStateOf(prefs.getString("base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1") }
    var model by remember { mutableStateOf(prefs.getString("model", "gpt-4o-mini") ?: "gpt-4o-mini") }
    var apiKey by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (AiSecretStore.load(context) == null) "برای اتصال واقعی، آدرس سرویس، مدل و کلید API خود را وارد کنید." else "کلید رمزگذاری‌شده ذخیره شده است؛ آزمون اتصال را اجرا کنید.") }
    var busy by remember { mutableStateOf(false) }
    var includeProjectContext by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun saveSettings(): AiEndpointConfig {
        val config = AiEndpointConfig(baseUrl.trim(), model.trim())
        config.validatedEndpoint()
        prefs.edit().putString("base_url", baseUrl.trim().trimEnd('/')).putString("model", model.trim()).apply()
        if (apiKey.isNotBlank()) {
            AiSecretStore.save(context, apiKey)
            apiKey = ""
        }
        return config
    }

    fun runRequest(text: String) {
        if (busy) return
        val config = try { saveSettings() } catch (e: Exception) {
            status = e.message ?: "تنظیمات نامعتبر است."
            return
        }
        val key = AiSecretStore.load(context)
        if (key.isNullOrBlank()) {
            status = "کلید API ذخیره نشده است."
            return
        }
        busy = true
        status = "در حال ارتباط با سرویس هوش مصنوعی…"
        val enrichedPrompt = if (includeProjectContext) {
            val projectContext = buildProjectContext(context, projectName)
            "اطلاعات خلاصه و فقط‌خواندنی پروژه زیر را در پاسخ لحاظ کن. اگر داده‌ای موجود نیست صریح بگو و هیچ عدد یا واقعیتی را حدس نزن.\n$projectContext\n\nپرسش کاربر: $text"
        } else text
        scope.launch {
            try {
                answer = OpenAiCompatibleClient.ask(config, key, enrichedPrompt)
                status = "پاسخ واقعی از سرویس دریافت شد."
            } catch (e: Exception) {
                status = e.message ?: "ارتباط ناموفق بود."
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("دستیار هوشمند سازه‌بان", style = MaterialTheme.typography.headlineSmall)
        Text("پروژه فعال: " + projectName.ifBlank { "انتخاب نشده" })
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("وضعیت هوش مصنوعی روی همین گوشی", style = MaterialTheme.typography.titleMedium)
                Text("دستگاه: " + deviceProfile.deviceName)
                Text("سطح سخت‌افزار: " + when (deviceProfile.tier) {
                    OnDeviceAiProfile.Tier.ENTRY -> "پایه"
                    OnDeviceAiProfile.Tier.STANDARD -> "استاندارد"
                    OnDeviceAiProfile.Tier.HIGH_MEMORY -> "حافظه بالا"
                })
                Text("RAM کل: " + (deviceProfile.totalRamBytes / (1024L * 1024L * 1024L)) + " گیگابایت | RAM آزاد: " + (deviceProfile.availableRamBytes / (1024L * 1024L)) + " مگابایت")
                Text("فضای آزاد داخلی: " + (deviceProfile.internalFreeBytes / (1024L * 1024L * 1024L)) + " گیگابایت")
                Text("پیشنهاد سخت‌افزاری: " + deviceProfile.recommendedTextModelClass, style = MaterialTheme.typography.bodySmall)
                Text("وضعیت مدل محلی: هنوز فایل مدل نصب و موتور اجرای آفلاین به برنامه متصل نشده است.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                deviceProfile.warnings.forEach { warning ->
                    Text("• " + warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("اتصال سرویس هوش مصنوعی", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("آدرس پایه API (HTTPS)") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("نام مدل") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = apiKey, onValueChange = { apiKey = it }, label = { Text("کلید API (فقط در همین دستگاه)") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text("کلید با Android Keystore رمزگذاری می‌شود و در مخزن کد ذخیره نمی‌شود. اتصال آنلاین به کلید معتبر و اینترنت نیاز دارد.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy, onClick = { runRequest("فقط بنویس: اتصال هوش مصنوعی سازه‌بان برقرار است.") }, modifier = Modifier.weight(1f)) {
                        Text(if (busy) "در حال اتصال…" else "ذخیره و آزمون اتصال")
                    }
                    OutlinedButton(enabled = !busy, onClick = {
                        AiSecretStore.clear(context)
                        apiKey = ""
                        status = "کلید ذخیره‌شده از این دستگاه پاک شد."
                    }) { Text("پاک‌کردن کلید") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("گفت‌وگو با مدل", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("پرسش خود را بنویسید") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = includeProjectContext, onCheckedChange = { includeProjectContext = it })
                    Text("ارسال خلاصه اطلاعات پروژه به هوش مصنوعی")
                }
                Text("با فعال‌سازی، خلاصه هزینه‌ها، شمار کارکنان و تعداد قراردادهای همین پروژه به سرویس بیرونی ارسال می‌شود؛ شماره تماس و اطلاعات هویتی ارسال نمی‌شود.", style = MaterialTheme.typography.bodySmall)
                Button(enabled = !busy && prompt.isNotBlank(), onClick = { runRequest(prompt.trim()) }, modifier = Modifier.fillMaxWidth()) { Text("ارسال پرسش") }
                if (answer.isNotBlank()) {
                    Text("پاسخ مدل", style = MaterialTheme.typography.titleSmall)
                    Text(answer, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        Text("محدودیت فعلی: این نسخه گفت‌وگوی آنلاین را متصل می‌کند؛ هنوز اسناد مالی، فایل‌ها و نقشه‌های پروژه را خودکار به مدل نمی‌فرستد. اتصال داده‌های حساس باید با مجوز و کنترل دسترسی تکمیل شود.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun buildProjectContext(context: android.content.Context, project: String): String {
    val prefs = context.getSharedPreferences("sazehban_data", android.content.Context.MODE_PRIVATE)
    val token = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    val expenses = runCatching { org.json.JSONArray(prefs.getString("expenses_project_$token", "[]") ?: "[]") }.getOrElse { org.json.JSONArray() }
    var total = 0L
    val rows = mutableListOf<String>()
    for (i in 0 until expenses.length()) {
        val item = expenses.optJSONObject(i) ?: continue
        val amount = item.optLong("amount", 0L)
        if (amount > 0) total = runCatching { Math.addExact(total, amount) }.getOrDefault(total)
        if (rows.size < 30) rows.add("- ${item.optString("title", "هزینه بدون عنوان")}: ${String.format(java.util.Locale.US, "%,d", amount)} ریال")
    }
    val employees = runCatching { org.json.JSONArray(prefs.getString("ops_employees_project_$token", "[]") ?: "[]").length() }.getOrDefault(0)
    val teamCount = runCatching { org.json.JSONArray(prefs.getString("team_members_project_$token", "[]") ?: "[]").length() }.getOrDefault(0)
    val contracts = runCatching { org.json.JSONArray(prefs.getString("contractor_contracts_project_$token", "[]") ?: "[]").length() }.getOrDefault(0)
    return "نام پروژه: $project\nتعداد هزینه‌های داشبورد: ${expenses.length()}\nجمع هزینه‌های ثبت‌شده: ${String.format(java.util.Locale.US, "%,d", total)} ریال\nکارکنان کارگاه: $employees\nاعضای تیم مدیریتی ثبت‌شده: $teamCount\nتعداد قراردادهای ذخیره‌شده: $contracts\nریز هزینه‌های محدودشده:\n${rows.joinToString("\n")}"
}
