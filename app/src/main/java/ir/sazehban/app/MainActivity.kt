package ir.sazehban.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale

private data class Expense(val title: String, val amount: Long, val project: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SazehbanHome() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SazehbanHome() {
    var project by remember { mutableStateOf("پروژه نمونه") }
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    val expenses = remember { mutableStateListOf<Expense>() }
    val formatter = remember { NumberFormat.getNumberInstance(Locale("fa", "IR")) }

    CompositionLocalProvider(LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
        Scaffold(topBar = { TopAppBar(title = { Text("سازه‌بان | مدیریت ساخت‌وساز", fontWeight = FontWeight.Bold) }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text("داشبورد پروژه", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                item { OutlinedTextField(project, { project = it }, label = { Text("نام پروژه") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text("ثبت هزینه جدید", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(title, { title = it }, label = { Text("شرح هزینه") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(amount, { amount = it.filter(Char::isDigit) }, label = { Text("مبلغ به تومان") }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                val value = amount.toLongOrNull()
                                if (title.isNotBlank() && value != null && value > 0) {
                                    expenses.add(0, Expense(title.trim(), value, project.trim().ifBlank { "بدون نام" }))
                                    title = ""; amount = ""
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("افزودن هزینه") }
                        }
                    }
                }
                item { Text("هزینه‌های ثبت‌شده در این نشست", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                if (expenses.isEmpty()) item { Text("هنوز هزینه‌ای ثبت نشده است.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(expenses) { e ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(e.title, fontWeight = FontWeight.SemiBold)
                            Text("${formatter.format(e.amount)} تومان · ${e.project}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item { Text("نسخه آزمایشی ۰.۱ — داده‌ها فعلاً فقط تا بسته‌شدن برنامه در حافظه می‌مانند.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
