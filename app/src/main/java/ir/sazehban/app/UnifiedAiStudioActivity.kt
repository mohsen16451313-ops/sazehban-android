package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class UnifiedAiStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name").orEmpty()
        setContent {
            SazehbanTheme {
                UnifiedAiStudioScreen(
                    projectName = project,
                    onOpenAssistant = {
                        startActivity(Intent(this, AiAssistantActivity::class.java).putExtra("project_name", project))
                    },
                    onOpenMedia = {
                        startActivity(Intent(this, MediaStudioActivity::class.java).putExtra("project_name", project))
                    }
                )
            }
        }
    }
}

@Composable
private fun UnifiedAiStudioScreen(
    projectName: String,
    onOpenAssistant: () -> Unit,
    onOpenMedia: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("مرکز هوش مصنوعی و استودیو", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (projectName.isBlank()) "فضای یکپارچه ابزارهای هوشمند سازه‌بان"
            else "پروژه فعال: $projectName",
            style = MaterialTheme.typography.bodyMedium
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("دستیار هوشمند", style = MaterialTheme.typography.titleLarge)
                Text("پرسش و پاسخ، تحلیل اطلاعات مجاز پروژه، خلاصه‌سازی، نگارش، گزارش و تبدیل گفتار به متن.")
                Button(onClick = onOpenAssistant, modifier = Modifier.fillMaxWidth()) {
                    Text("شروع کار با دستیار")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("استودیوی تولید و تدوین رسانه", style = MaterialTheme.typography.titleLarge)
                Text("انتخاب تصاویر، تنظیم ترتیب و مدت نماها، افزودن گویندگی یا صدای مجاز و ساخت فایل MP4 روی گوشی.")
                Button(onClick = onOpenMedia, modifier = Modifier.fillMaxWidth()) {
                    Text("ورود به استودیوی رسانه")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("روش کار ساده", style = MaterialTheme.typography.titleMedium)
                Text("۱. نوع کار را انتخاب کنید. ۲. فقط اطلاعات لازم همان کار را وارد کنید. ۳. خروجی را بررسی و ذخیره کنید.")
                Text(
                    "وضعیت قابلیت‌ها شفاف است: تدوین MP4 از تصاویر و صدا درون گوشی انجام می‌شود؛ تولید مولد تصویر یا ویدئو فقط زمانی فعال خواهد شد که موتور واقعی آن در دسترس باشد.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
