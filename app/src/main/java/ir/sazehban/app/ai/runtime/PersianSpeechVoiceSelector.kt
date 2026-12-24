package ir.sazehban.app.ai.runtime

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

@Composable
fun PersianSpeechVoiceSelector(
    selectedVoiceId: String,
    installedVoiceIds: Set<String>,
    onVoiceSelected: (String) -> Unit,
    enabled: Boolean = true
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = PersianSpeechVoices.find(selectedVoiceId)
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("گوینده پاسخ: \${selected.displayName}")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            PersianSpeechVoices.all.forEach { voice ->
                val installed = voice.id in installedVoiceIds
                DropdownMenuItem(
                    text = {
                        Text(
                            "\${voice.displayName} · \${if (installed) "نصب‌شده" else "نیازمند ورود مدل"}",
                            color = if (installed) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    onClick = {
                        expanded = false
                        onVoiceSelected(voice.id)
                    }
                )
            }
        }
    }
}
