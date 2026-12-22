package ir.sazehban.app

import android.os.Bundle
import android.content.Intent
import android.speech.RecognizerIntent
import android.app.Activity
import android.content.ActivityNotFoundException
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import ir.sazehban.app.ai.core.AiCapability
import ir.sazehban.app.ai.core.AiDataClass
import ir.sazehban.app.ai.core.AiProviderRuntime
import ir.sazehban.app.ai.core.AiTaskRequest
import ir.sazehban.app.ai.core.OpenAiCompatibleChatAdapter
import ir.sazehban.app.ai.local.OnDeviceAiProfile
import kotlinx.coroutines.launch
import java.util.Locale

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
    var ttsReady by remember { mutableStateOf(false) }
    var speechStatus by remember { mutableStateOf("آماده‌سازی موتور گفتار دستگاه…") }
    val textToSpeech = remember(context) {
        TextToSpeech(context) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
            speechStatus = if (result == TextToSpeech.SUCCESS) {
                "موتور گفتار دستگاه آماده است؛ پشتیبانی فارسی به صدای نصب‌شده بستگی دارد."
            } else {
                "موتور گفتار دستگاه در دسترس نیست."
            }
        }
    }
    DisposableEffect(textToSpeech) {
        onDispose {
            textToSpeech.stop()
            textToSpeech.shutdown()
        }
    }
    val prefs = remember { context.getSharedPreferences("sazehban_ai_settings", android.content.Context.MODE_PRIVATE) }
    var baseUrl by remember { mutableStateOf(prefs.getString("base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1") }
    var model by remember { mutableStateOf(prefs.getString("model", "gpt-4o-mini") ?: "gpt-4o-mini") }
    var apiKey by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (AiSecretStore.load(context) == null) "برای اتصال واقعی، آدرس سرویس، مدل و کلید API خود را وارد کنید." else "کلید رمزگذاری‌شده ذخیره شده است؛ آزمون اتصال را اجرا کنید.") }
    var busy by remember { mutableStateOf(false) }
    var includeProjectContext by remember { mutableStateOf(false) }
    var remoteAiConsent by remember { mutableStateOf(false) }
    var approveSensitiveContext by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var speechInputStatus by remember { mutableStateOf("ورودی صوتی آماده است.") }
    val speechInput = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                prompt = listOf(prompt.trim(), spoken).filter { it.isNotBlank() }.joinToString("\n")
                speechInputStatus = "گفتار به متن تبدیل و به پرسش اضافه شد؛ پیش از ارسال آن را بررسی کنید."
            } else speechInputStatus = "متنی از گفتار دریافت نشد."
        } else speechInputStatus = "ورودی صوتی لغو شد یا نتیجه‌ای نداشت."
    }

    fun startSpeechInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "پرسش خود را بیان کنید")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try { speechInput.launch(intent) }
        catch (_: ActivityNotFoundException) { speechInputStatus = "موتور تشخیص گفتار روی دستگاه نصب یا فعال نیست." }
    }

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
        if (!remoteAiConsent) {
            status = "برای ارسال درخواست به سرویس بیرونی، رضایت صریح ارسال داده را فعال کنید."
            return
        }
        if (includeProjectContext && !approveSensitiveContext) {
            status = "خلاصه مالی پروژه داده حساس محسوب می‌شود؛ تأیید جداگانه ارسال آن لازم است."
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
                val runtime = AiProviderRuntime(
                    listOf(OpenAiCompatibleChatAdapter(config, key))
                )
                val request = AiTaskRequest(
                    taskId = java.util.UUID.randomUUID().toString(),
                    capability = AiCapability.CHAT,
                    dataClass = if (includeProjectContext) AiDataClass.FINANCIAL else AiDataClass.PUBLIC,
                    remoteDataConsent = remoteAiConsent,
                    humanApproved = approveSensitiveContext
                )
                answer = runtime.execute(request, enrichedPrompt)
                status = "پاسخ از موتور انتخاب‌شده توسط مسیریاب سیاست‌محور دریافت شد."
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
                Text("این نسخه هنوز موتور آفلاین نصب‌شده ندارد. برای پاسخ واقعی آنلاین باید کلید API معتبرِ ارائه‌دهنده را در همین دستگاه وارد کنید؛ اشتراک ChatGPT به‌تنهایی کلید API ایجاد نمی‌کند. کلید با Android Keystore رمزگذاری می‌شود و در مخزن کد ذخیره نمی‌شود.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = remoteAiConsent, onCheckedChange = { remoteAiConsent = it })
                    Text("اجازه می‌دهم متن آزمون و پرسش‌ها به سرویس بیرونی ارسال شود.")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(enabled = !busy, onClick = {
                        try {
                            saveSettings()
                            status = "تنظیمات سرویس ذخیره شد. برای بررسی دسترسی، «آزمون اتصال» را اجرا کنید."
                        } catch (e: Exception) {
                            status = e.message ?: "ذخیره تنظیمات ناموفق بود."
                        }
                    }, modifier = Modifier.weight(1f)) { Text("ذخیره تنظیمات") }
                    Button(enabled = !busy, onClick = { runRequest("فقط بنویس: اتصال هوش مصنوعی سازه‌بان برقرار است.") }, modifier = Modifier.weight(1f)) {
                        Text(if (busy) "در حال اتصال…" else "آزمون اتصال")
                    }
                }
                OutlinedButton(enabled = !busy, onClick = {
                    AiSecretStore.clear(context)
                    apiKey = ""
                    status = "کلید ذخیره‌شده از این دستگاه پاک شد."
                }, modifier = Modifier.fillMaxWidth()) { Text("پاک‌کردن کلید ذخیره‌شده") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("گفت‌وگو با مدل", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("پرسش خود را بنویسید") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                OutlinedButton(onClick = { startSpeechInput() }, modifier = Modifier.fillMaxWidth()) { Text("🎙 تبدیل گفتار فارسی به متن") }
                Text(speechInputStatus, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = includeProjectContext, onCheckedChange = { includeProjectContext = it })
                    Text("ارسال خلاصه اطلاعات پروژه به هوش مصنوعی")
                }
                Text("با فعال‌سازی، خلاصه هزینه‌ها، شمار کارکنان و تعداد قراردادهای همین پروژه به سرویس بیرونی ارسال می‌شود؛ شماره تماس و اطلاعات هویتی ارسال نمی‌شود.", style = MaterialTheme.typography.bodySmall)
                if (includeProjectContext) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = approveSensitiveContext, onCheckedChange = { approveSensitiveContext = it })
                        Text("تأیید جداگانه ارسال خلاصه مالی و داخلی این پروژه")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = !busy && prompt.isNotBlank(),
                        onClick = { runRequest(prompt.trim()) },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (busy) "در حال ارسال…" else "ارسال پرسش") }
                    OutlinedButton(
                        enabled = !busy && (prompt.isNotBlank() || answer.isNotBlank()),
                        onClick = { prompt = ""; answer = ""; status = "متن گفت‌وگو پاک شد." },
                        modifier = Modifier.weight(1f)
                    ) { Text("گفت‌وگوی جدید") }
                }
                Text("برای پاسخ واقعی، اتصال معتبر و کلید API لازم است؛ بدون آن دکمه ارسال خطای روشن نشان می‌دهد و پاسخ ساختگی تولید نمی‌کند.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (answer.isNotBlank()) {
                    Text("پاسخ مدل", style = MaterialTheme.typography.titleSmall)
                    Text(answer, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = ttsReady, onClick = {
                            val languageResult = textToSpeech.setLanguage(Locale("fa", "IR"))
                            if (languageResult >= TextToSpeech.LANG_AVAILABLE) {
                                textToSpeech.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "sazehban-answer")
                                speechStatus = "در حال خواندن پاسخ با موتور گفتار نصب‌شده روی گوشی."
                            } else {
                                speechStatus = "صدای فارسی روی این دستگاه نصب یا پشتیبانی نمی‌شود؛ موتور گفتار فارسی را در تنظیمات Android نصب کنید."
                            }
                        }) { Text("خواندن پاسخ با صدا") }
                        OutlinedButton(enabled = ttsReady, onClick = {
                            textToSpeech.stop()
                            speechStatus = "پخش گفتار متوقف شد."
                        }) { Text("توقف صدا") }
                    }
                    Text(speechStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(status, color = if(status.contains("ناموفق") || status.contains("نیست") || status.contains("لازم") || status.contains("معتبر")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        Text("وضعیت قابلیت‌ها: گفت‌وگوی آنلاین فقط پس از تنظیم کلید API و تأیید ارسال فعال است؛ مدل محلی آفلاین، جست‌وجوی اسناد و اتصال خودکار فایل‌ها هنوز در این نسخه پیاده‌سازی نشده‌اند.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun buildProjectContext(context: android.content.Context, project: String): String {
    val prefs = context.getSharedPreferences("sazehban_data", android.content.Context.MODE_PRIVATE)
    val token = android.util.Base64.encodeToString(
        project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
    )
    fun readArray(key: String): org.json.JSONArray =
        runCatching { org.json.JSONArray(prefs.getString(key, "[]") ?: "[]") }
            .getOrElse { org.json.JSONArray() }

    // FinanceActivity stores these records under fin_*_project_<Base64 project token>.
    // Read the same canonical keys; the former expenses_project_* key never existed.
    val expenses = readArray("fin_expenses_project_$token")
    val contracts = readArray("fin_contracts_project_$token")
    val payments = readArray("fin_payments_project_$token")
    var expenseTotal = 0L
    var paymentTotal = 0L
    val expenseRows = mutableListOf<String>()
    for (i in 0 until expenses.length()) {
        val item = expenses.optJSONObject(i) ?: continue
        val amount = item.optLong("amount", 0L).coerceAtLeast(0L)
        expenseTotal = runCatching { Math.addExact(expenseTotal, amount) }.getOrDefault(expenseTotal)
        if (expenseRows.size < 30) {
            expenseRows.add("- ${item.optString("title", "هزینه بدون عنوان")}: ${String.format(java.util.Locale.US, "%,d", amount)} ریال")
        }
    }
    for (i in 0 until payments.length()) {
        val item = payments.optJSONObject(i) ?: continue
        val amount = item.optLong("amount", 0L).coerceAtLeast(0L)
        paymentTotal = runCatching { Math.addExact(paymentTotal, amount) }.getOrDefault(paymentTotal)
    }
    val employees = readArray("ops_employees_project_$token").length()
    val teamCount = readArray("team_members_project_$token").length()
    return "نام پروژه: $project\n" +
        "تعداد هزینه‌های ثبت‌شده در حسابداری: ${expenses.length()}\n" +
        "جمع هزینه‌های ثبت‌شده: ${String.format(java.util.Locale.US, "%,d", expenseTotal)} ریال\n" +
        "تعداد قراردادهای مالی قدیمی/ثبت‌شده: ${contracts.length()}\n" +
        "تعداد پرداخت‌های ثبت‌شده: ${payments.length()}\n" +
        "جمع پرداخت‌های ثبت‌شده: ${String.format(java.util.Locale.US, "%,d", paymentTotal)} ریال\n" +
        "کارکنان کارگاه: $employees\n" +
        "اعضای تیم مدیریتی ثبت‌شده: $teamCount\n" +
        "ریز هزینه‌های محدودشده به ۳۰ مورد نخست:\n${expenseRows.joinToString("\n")}"
}
