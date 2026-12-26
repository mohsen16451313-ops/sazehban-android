package ir.sazehban.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.sazehban.app.ai.runtime.BackendApiClient
import ir.sazehban.app.ai.runtime.BackendSecureStore
import kotlinx.coroutines.launch

class BackendConnectionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SazehbanTheme { BackendConnectionScreen(onClose = { finish() }) } }
    }
}

@Composable
private fun BackendConnectionScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(BackendSecureStore.serverUrl(context)) }
    var organizationSlug by remember { mutableStateOf(BackendSecureStore.organizationSlug(context)) }
    var email by remember { mutableStateOf(BackendSecureStore.email(context)) }
    var password by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(!BackendSecureStore.accessToken(context).isNullOrBlank()) }
    var remoteEnabled by remember { mutableStateOf(BackendSecureStore.isRemoteEnabled(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (connected) "نشست سرور در این دستگاه ذخیره شده است." else "برای اتصال، نشانی سرور و اطلاعات حساب سازمانی را وارد کنید.") }
    var engineInfo by remember { mutableStateOf("") }
    var engineReady by remember { mutableStateOf(false) }

    LaunchedEffect(connected) {
        if (connected) {
            runCatching { BackendApiClient.engineStatus(context) }
                .onSuccess {
                    engineInfo = it.message
                    engineReady = it.ready
                    if (!it.ready && remoteEnabled) {
                        remoteEnabled = false
                        BackendSecureStore.setRemoteEnabled(context, false)
                        status = "موتور پاسخ‌گو آماده نیست؛ ارسال از راه دور برای جلوگیری از شکست گفتگو خاموش شد."
                    }
                }
                .onFailure {
                    engineReady = false
                    if (remoteEnabled) {
                        remoteEnabled = false
                        BackendSecureStore.setRemoteEnabled(context, false)
                    }
                    status = it.message ?: "دریافت وضعیت موتورها ناموفق بود."
                }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("اتصال به هوش مصنوعی سازمانی", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "این اتصال، مکالمه را از موتور محلی به Backend سازمان منتقل می‌کند. اطلاعات ورود فقط روی دستگاه نگهداری می‌شود و توکن با Android Keystore رمزنگاری می‌شود.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it.trim().take(240) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("نشانی اصلی سرور (HTTPS)") },
                singleLine = true,
                enabled = !busy && !connected
            )
            OutlinedTextField(
                value = organizationSlug,
                onValueChange = { organizationSlug = it.trim().lowercase().take(48) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("شناسه سازمان") },
                singleLine = true,
                enabled = !busy && !connected
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it.trim().take(254) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("ایمیل حساب") },
                singleLine = true,
                enabled = !busy && !connected
            )
            if (!connected) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(128) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("گذرواژه") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !busy
                )
            }

            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        status = "در حال برقراری ارتباط امن…"
                        try {
                            val token = BackendApiClient.login(
                                serverUrl, organizationSlug, email, password
                            )
                            BackendSecureStore.saveConnection(
                                context, serverUrl, organizationSlug, email, token
                            )
                            password = ""
                            connected = true
                            remoteEnabled = false
                            status = "ورود موفق بود. ابتدا وضعیت موتورهای سرور را بررسی کنید."
                            val engineStatus = BackendApiClient.engineStatus(context)
                            engineInfo = engineStatus.message
                            engineReady = engineStatus.ready
                        } catch (error: Exception) {
                            status = error.message ?: "اتصال به سرور ناموفق بود."
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !connected && serverUrl.isNotBlank() &&
                    organizationSlug.isNotBlank() && email.isNotBlank() && password.isNotBlank()
            ) {
                Text(if (busy) "در حال اتصال…" else "ورود و بررسی اتصال")
            }

            if (connected) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("وضعیت موتورهای سرور", style = MaterialTheme.typography.titleMedium)
                        Text(
                            engineInfo.ifBlank { "وضعیت موتورها هنوز دریافت نشده است." },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = remoteEnabled,
                        enabled = engineReady && !busy,
                        onCheckedChange = {
                            remoteEnabled = it
                            BackendSecureStore.setRemoteEnabled(context, it)
                            status = if (it) {
                                "موتور سازمانی برای پیام‌های جدید فعال شد."
                            } else {
                                "ارسال پیام‌ها به Backend غیرفعال شد؛ موتور محلی استفاده می‌شود."
                            }
                        }
                    )
                    Column(Modifier.weight(1f)) {
                        Text("استفاده از هوش مصنوعی سازمانی برای پیام‌های جدید")
                        Text(
                            if (engineReady) "در صورت خاموش بودن، پیام‌ها فقط در موتور محلی پردازش می‌شوند."
                            else "تا آماده‌شدن حداقل یک موتور متنی در سرور، این گزینه غیرفعال است.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        BackendSecureStore.disconnect(context)
                        connected = false
                        remoteEnabled = false
                        engineInfo = ""
                        status = "نشست سرور از دستگاه پاک شد."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                ) { Text("قطع اتصال و پاک‌کردن توکن") }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("حریم خصوصی و امنیت", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "با فعال‌کردن حالت سازمانی، متن پیام‌ها و زمینه‌ای که خودتان برای ارسال انتخاب کرده‌اید به سرور سازمان فرستاده می‌شود. اگر مدیر سرور پردازش Provider خارجی را فعال کرده باشد، پردازشگر انتخاب‌شده نیز ممکن است متن را دریافت کند. کلید Provider هرگز به گوشی منتقل نمی‌شود. فقط به سروری متصل شوید که به آن اعتماد دارید.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Text(status, style = MaterialTheme.typography.bodySmall,
                color = if (status.contains("ناموفق") || status.contains("خطا")) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text("بازگشت به دستیار")
            }
        }
    }
}
