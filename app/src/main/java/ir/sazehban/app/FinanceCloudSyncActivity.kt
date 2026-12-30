package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val FLOOT_FINANCE_BASE = "https://sazehban.floot.app"

class FinanceCloudSyncActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name").orEmpty()
        setContent { SazehbanTheme { FinanceCloudSyncScreen(project) } }
    }
}

@Composable
private fun FinanceCloudSyncScreen(projectName: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(!FlootFinanceTokenStore.read(context).isNullOrBlank()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (connected) "توکن امن این دستگاه ذخیره شده است." else "ابتدا از پنل وب توکن اتصال بسازید.") }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("اتصال مالی سازه‌بان", style = MaterialTheme.typography.headlineSmall)
            Text("پروژه فعال: " + projectName, style = MaterialTheme.typography.bodyMedium)
            Text("توکن در Android Keystore رمزنگاری می‌شود. فقط هزینه‌های ثبت‌شده و ارسال‌نشده همگام می‌شوند؛ سوابق قدیمیِ تأییدنشده خودکار ارسال نمی‌شوند.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FLOOT_FINANCE_BASE + "/device-connection"))) },
                modifier = Modifier.fillMaxWidth(), enabled = !busy
            ) { Text("بازکردن صفحه ساخت توکن در سرور") }

            if (!connected) {
                OutlinedTextField(
                    value = token, onValueChange = { token = it.trim().take(180) },
                    modifier = Modifier.fillMaxWidth(), label = { Text("توکن اتصال دستگاه") },
                    visualTransformation = PasswordVisualTransformation(), minLines = 2
                )
                Button(onClick = {
                    scope.launch {
                        busy = true
                        status = "در حال اعتبارسنجی توکن…"
                        try {
                            withContext(Dispatchers.IO) {
                                FlootFinanceApi.validateToken(token)
                                FlootFinanceTokenStore.save(context, token)
                            }
                            connected = true
                            token = ""
                            status = "اتصال سرور تأیید شد."
                        } catch (e: Exception) {
                            status = e.message ?: "اعتبارسنجی اتصال ناموفق بود."
                        } finally { busy = false }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !busy && token.startsWith("sb_device_")) {
                    Text(if (busy) "در حال بررسی…" else "تأیید و ذخیره اتصال")
                }
            } else {
                Button(onClick = {
                    scope.launch {
                        busy = true
                        status = "در حال همگام‌سازی هزینه‌های پروژه…"
                        try {
                            val result = withContext(Dispatchers.IO) { FlootFinanceApi.syncProject(context, projectName) }
                            status = "همگام‌سازی پایان یافت: " + result.sent + " هزینه جدید، " + result.duplicates +
                                " مورد تکراریِ شناسایی‌شده؛ " + result.skipped + " مورد قدیمی/تأییدنشده ارسال نشد."
                        } catch (e: Exception) {
                            status = e.message ?: "همگام‌سازی ناموفق بود."
                        } finally { busy = false }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !busy && projectName.isNotBlank()) {
                    Text(if (busy) "در حال همگام‌سازی…" else "همگام‌سازی هزینه‌های این پروژه")
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            withContext(Dispatchers.IO) { FlootFinanceApi.revokeAndClear(context) }
                            connected = false
                            status = "نشست دستگاه از سرور لغو و از گوشی پاک شد."
                        } catch (e: Exception) {
                            status = e.message ?: "لغو نشست سرور انجام نشد؛ توکن محلی حفظ شد."
                        } finally { busy = false }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text("لغو اتصال این دستگاه") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private data class FinanceSyncResult(val sent: Int, val duplicates: Int, val skipped: Int)

private object FlootFinanceApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(java.time.Duration.ofSeconds(15))
        .readTimeout(java.time.Duration.ofSeconds(45))
        .writeTimeout(java.time.Duration.ofSeconds(30))
        .followRedirects(false).followSslRedirects(false).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun call(path: String, method: String, body: JSONObject?, token: String): JSONObject {
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("sazehban.floot.app")
            .addPathSegments(path.trimStart('/')).build()
        val builder = Request.Builder().url(url).header("Accept", "application/json")
            .header("Authorization", "Bearer " + token)
        if (method == "POST") builder.post((body ?: JSONObject()).toString().toRequestBody(jsonType)) else builder.get()
        client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val root = runCatching { JSONObject(raw) }.getOrElse { error("پاسخ سرور قابل‌خواندن نیست.") }
            val data = root.optJSONObject("json") ?: root
            if (!response.isSuccessful || data.has("error")) {
                error(data.optString("error").ifBlank { "خطای سرور (HTTP " + response.code + ")." })
            }
            return data
        }
    }

    fun validateToken(token: String) {
        require(token.startsWith("sb_device_") && token.length >= 70) { "توکن اتصال معتبر نیست." }
        val data = call("_api/dashboard", "GET", null, token)
        require(data.optJSONArray("projects") != null) { "حساب به فهرست پروژه‌های سرور دسترسی ندارد." }
    }

    suspend fun syncProject(context: Context, projectName: String): FinanceSyncResult {
        val token = FlootFinanceTokenStore.read(context) ?: error("ابتدا اتصال سرور را برقرار کنید.")
        val dashboard = call("_api/dashboard", "GET", null, token)
        val projects = dashboard.optJSONArray("projects") ?: error("فهرست پروژه‌های سرور دریافت نشد.")
        var serverProjectId: String? = null
        for (i in 0 until projects.length()) {
            val item = projects.optJSONObject(i) ?: continue
            if (item.optString("name").trim() == projectName.trim()) {
                serverProjectId = item.optString("id").takeIf { it.isNotBlank() }
                break
            }
        }
        val targetId = serverProjectId ?: error("پروژه «" + projectName + "» در سرور پیدا نشد؛ چیزی ارسال نشد.")
        val localId = MessageDigest.getInstance("SHA-256")
            .digest(projectName.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        val local = SazehbanDatabase.get(context).finance()
            .expenses("local-default-organization", localId)
        val pending = local.filter { it.approvalState == "SUBMITTED" }
        val skipped = local.size - pending.size
        if (pending.any { it.amount <= 0L || it.amount % 10L != 0L }) {
            error("مبلغ یک یا چند هزینه به ریال بر ۱۰ بخش‌پذیر نیست؛ برای حفظ دقت، هیچ هزینه‌ای ارسال نشد.")
        }
        var sent = 0
        var duplicates = 0
        for (expense in pending) {
            val method = when (expense.paymentMethod) {
                "CASH" -> "cash"
                "CARD_TO_CARD", "BANK_TRANSFER" -> "bank_transfer"
                "CHEQUE" -> "cheque"
                else -> "other"
            }
            val details = JSONObject()
                .put("source", "sazehban-android")
                .put("localExpenseId", expense.id)
                .put("employeeName", expense.employeeName.take(80))
                .put("vendorName", expense.vendorName?.take(80))
                .put("note", expense.note.take(200))
                .put("paymentTerms", expense.paymentTerms.take(150))
                .put("paidAmountRial", expense.paidAmount)
                .put("paymentStatus", expense.paymentStatus)
                .put("dueDateEpoch", expense.dueDate)
                .put("chequeNumber", expense.chequeNumber?.take(35))
                .put("chequeDueDateEpoch", expense.chequeDueDate)
            val payload = JSONObject()
                .put("projectId", targetId)
                .put("title", expense.title.take(180))
                .put("category", "هزینه کارگاهی")
                .put("amount", expense.amount / 10L)
                .put("paymentMethod", method)
                .put("clientExpenseId", expense.id)
                .put("expenseDate", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(expense.createdAt)))
                .put("description", details.toString().take(1000))
            val result = call("_api/expenses", "POST", JSONObject().put("json", JSONObject().put("json", payload)), token)
            if (result.optBoolean("duplicate")) duplicates++ else sent++
        }
        return FinanceSyncResult(sent, duplicates, skipped)
    }

    fun revokeAndClear(context: Context) {
        val token = FlootFinanceTokenStore.read(context) ?: return
        call("_api/auth/device_logout", "POST", JSONObject().put("json", JSONObject()), token)
        FlootFinanceTokenStore.clear(context)
    }
}

private object FlootFinanceTokenStore {
    private const val PREFS = "sazehban_floot_finance_token"
    private const val KEY_ALIAS = "sazehban_floot_finance_token_v1"
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    fun save(context: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        prefs(context).edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()
    }

    fun read(context: Context): String? {
        val iv = prefs(context).getString("iv", null) ?: return null
        val ciphertext = prefs(context).getString("ciphertext", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrElse { clear(context); null }
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS) }
    }
}
