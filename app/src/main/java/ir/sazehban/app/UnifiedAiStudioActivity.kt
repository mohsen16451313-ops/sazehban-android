package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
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
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("هوش مصنوعی و استودیو", style = MaterialTheme.typography.headlineSmall)
        if (projectName.isNotBlank()) {
            Text("پروژه فعال: $projectName", style = MaterialTheme.typography.bodyMedium)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("دستیار هوشمند", style = MaterialTheme.typography.titleLarge)
                Text("پرسش، تحلیل، خلاصه، گزارش و تبدیل گفتار به متن.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = onOpenAssistant, modifier = Modifier.fillMaxWidth()) {
                    Text("شروع گفتگو")
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ساخت و تدوین رسانه", style = MaterialTheme.typography.titleLarge)
                Text("انتخاب عکس، گویندگی، صدا و ساخت فایل ویدئویی.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = onOpenMedia, modifier = Modifier.fillMaxWidth()) {
                    Text("ساخت ویدئو")
                }
            }
        }
        Text(
            "همه ابزارها از همین بخش در دسترس‌اند؛ فقط کار موردنیاز را انتخاب کنید.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
