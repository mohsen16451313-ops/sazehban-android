package ir.sazehban.app

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ir.sazehban.app.ai.research.AiResearchScheduler
import ir.sazehban.app.data.AiKnowledgeDocumentEntity
import ir.sazehban.app.data.AiResearchSourceEntity
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.launch

class AiKnowledgeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SazehbanTheme { AiKnowledgeScreen() } }
    }
}

@androidx.compose.runtime.Composable
private fun AiKnowledgeScreen() {
    val context = LocalContext.current
    val dao = remember { SazehbanDatabase.get(context).aiKnowledge() }
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("construction") }
    var sources by remember { mutableStateOf(emptyList<AiResearchSourceEntity>()) }
    var pending by remember { mutableStateOf(emptyList<AiKnowledgeDocumentEntity>()) }
    var total by remember { mutableStateOf(0) }
    var feedbackSummary by remember { mutableStateOf("بازخوردی ثبت نشده است.") }
    var status by remember { mutableStateOf("دانش محلی آماده است. برای دریافت اینترنتی، منبع HTTPS اضافه کنید.") }
    var busy by remember { mutableStateOf(false) }

    suspend fun reload() {
        sources = dao.enabledSources()
        pending = dao.pendingVerification(50)
        total = dao.knowledgeCount()
        val feedbackDao = SazehbanDatabase.get(context).aiResponseFeedback()
        val feedbackTotal = feedbackDao.countAll()
        val useful = feedbackDao.countByRating("USEFUL")
        val needsWork = feedbackDao.countByRating("NEEDS_IMPROVEMENT")
        feedbackSummary = if (feedbackTotal == 0) "بازخوردی ثبت نشده است."
            else "بازخوردهای ارزیابی: $feedbackTotal | مفید: $useful | نیازمند اصلاح: $needsWork"
    }

    LaunchedEffect(Unit) { runCatching { reload() }.onFailure { status = "خواندن حافظه دانشی ناموفق بود: " + it.message } }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("مرکز دانش و پژوهش هوشمند", style = MaterialTheme.typography.headlineSmall)
            Text("هسته تحلیل و حافظه داخل سازه‌بان است. اینترنت فقط برای دریافت منابعی است که خودتان اضافه می‌کنید؛ پس از دریافت، محتوا در حافظه محلی ذخیره می‌شود.")
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("افزودن منبع پژوهش", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(url, { url = it }, modifier = Modifier.fillMaxWidth(), label = { Text("نشانی HTTPS یا RSS") }, singleLine = true)
                    OutlinedTextField(label, { label = it }, modifier = Modifier.fillMaxWidth(), label = { Text("نام ناشر یا منبع") }, singleLine = true)
                    OutlinedTextField(domain, { domain = it }, modifier = Modifier.fillMaxWidth(), label = { Text("حوزه (مثلاً construction، law، finance)") }, singleLine = true)
                    Button(
                        enabled = !busy && url.isNotBlank() && label.isNotBlank(),
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    AiResearchScheduler.addSource(context, url, label, domain)
                                    url = ""; label = ""
                                    status = "منبع اضافه شد؛ محتوای دریافتی تا زمان بازبینی در وضعیت تأییدنشده می‌ماند."
                                    reload()
                                    AiResearchScheduler.runNow(context)
                                } catch (error: Exception) {
                                    status = error.message ?: "افزودن منبع ناموفق بود."
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (busy) "در حال ثبت…" else "ثبت منبع و شروع دریافت") }
                    OutlinedButton(onClick = { AiResearchScheduler.runNow(context); status = "درخواست به‌روزرسانی در صف قرار گرفت." }, modifier = Modifier.fillMaxWidth()) {
                        Text("به‌روزرسانی منابع اکنون")
                    }
                }
            }

            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("منابع فعال: " + sources.size)
                Text("اسناد ذخیره‌شده: " + total)
            }
            Text(feedbackSummary, style = MaterialTheme.typography.bodySmall)
            Text("منابع ثبت‌شده", style = MaterialTheme.typography.titleMedium)
            if (sources.isEmpty()) Text("هنوز منبعی ثبت نشده است.")
            sources.forEach { source ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(source.label, style = MaterialTheme.typography.titleSmall)
                        Text(source.domain + " • " + source.trustLevel, style = MaterialTheme.typography.bodySmall)
                        Text(source.url, style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (source.lastFetchedAt == 0L) "هنوز دریافت نشده"
                            else "آخرین دریافت: " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(source.lastFetchedAt)),
                            style = MaterialTheme.typography.bodySmall
                        )
                        source.lastError?.let { Text("خطا: " + it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                dao.disableSource(source.id, System.currentTimeMillis())
                                status = "منبع غیرفعال شد و در دریافت‌های بعدی استفاده نمی‌شود."
                                reload()
                            }
                        }) { Text("غیرفعال‌کردن منبع") }
                    }
                }
            }
            HorizontalDivider()
            Text("اسناد جدید برای بازبینی", style = MaterialTheme.typography.titleMedium)
            Text("هیچ محتوای اینترنتی به‌صورت خودکار دانش تأییدشده نمی‌شود. ابتدا منبع و متن را بررسی کنید؛ سپس آن را تأیید یا رد کنید.")
            if (pending.isEmpty()) Text("سند تأییدنشده‌ای موجود نیست.")
            pending.forEach { document ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(document.title, style = MaterialTheme.typography.titleSmall)
                        Text(document.sourceLabel + " • " + document.domain + " • " + document.language, style = MaterialTheme.typography.bodySmall)
                        Text(document.plainText.take(650), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(document.url))) }
                        }) { Text("بازکردن منبع اصلی") }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                scope.launch {
                                    dao.verifyKnowledge(document.id, "VERIFIED")
                                    status = "سند تأیید و به حافظه دانشی قابل استناد اضافه شد."
                                    reload()
                                }
                            }) { Text("تأیید دانش") }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    dao.verifyKnowledge(document.id, "REJECTED")
                                    status = "سند رد شد و در نتایج دانش تأییدشده استفاده نمی‌شود."
                                    reload()
                                }
                            }) { Text("رد سند") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
