package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private data class ProjectDocument(val id: String, val name: String, val uri: String, val mimeType: String, val category: String, val addedAt: Long)

private fun documentStoreKey(project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "project_documents_$encoded"
}

private fun readProjectDocuments(context: Context, project: String): MutableList<ProjectDocument> {
    val raw = context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).getString(documentStoreKey(project), "[]") ?: "[]"
    val result = mutableListOf<ProjectDocument>()
    return try {
        val array = JSONArray(raw)
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            result.add(ProjectDocument(item.getString("id"), item.getString("name"), item.getString("uri"), item.optString("mimeType", "application/octet-stream"), item.optString("category", "سایر"), item.optLong("addedAt")))
        }
        result
    } catch (_: Exception) { result }
}

private fun saveProjectDocuments(context: Context, project: String, documents: List<ProjectDocument>) {
    val array = JSONArray()
    documents.forEach { doc ->
        array.put(JSONObject().put("id", doc.id).put("name", doc.name).put("uri", doc.uri).put("mimeType", doc.mimeType).put("category", doc.category).put("addedAt", doc.addedAt))
    }
    context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).edit().putString(documentStoreKey(project), array.toString()).apply()
}

class DocumentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name")?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).getString("project_name", "پروژه نمونه") ?: "پروژه نمونه"
        setContent { ProjectDocumentsScreen(project) }
    }
}

@Composable
private fun ProjectDocumentsScreen(project: String) {
    val context = LocalContext.current
    val language = remember { SazehbanLanguage.load(context) }
    val documents = remember(project) { mutableStateListOf<ProjectDocument>().apply { addAll(readProjectDocuments(context, project)) } }
    var category by remember { mutableStateOf("سایر") }
    var search by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                notice = language.text("مجوز ماندگار فایل داده نشد؛ ممکن است دسترسی پس از راه‌اندازی مجدد از بین برود.", "لم يتم منح إذن دائم للملف؛ قد ينتهي الوصول بعد إعادة تشغيل التطبيق.", "Persistent file permission was not granted; access may be lost after app restart.")
            }
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: ("document_" + System.currentTimeMillis())
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            documents.add(0, ProjectDocument(java.util.UUID.randomUUID().toString(), name, uri.toString(), mime, category.trim().ifBlank { "سایر" }, System.currentTimeMillis()))
            saveProjectDocuments(context, project, documents)
            notice = language.text("سند به پرونده همین پروژه اضافه شد.", "تمت إضافة المستند إلى ملف هذا المشروع.", "Document added to this project's file.")
        }
    }

    MaterialTheme {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(language.text("پرونده دیجیتال پروژه", "الملف الرقمي للمشروع", "Project document vault"), style = MaterialTheme.typography.headlineSmall)
            Text(language.text("پروژه: $project", "المشروع: $project", "Project: $project"), style = MaterialTheme.typography.titleMedium)
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(language.text("افزودن سند به پروژه", "إضافة مستند إلى المشروع", "Add a document to this project"), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = category, onValueChange = { category = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(language.text("دسته‌بندی: قرارداد، فاکتور، نقشه و ...", "التصنيف: عقد، فاتورة، مخطط...", "Category: contract, invoice, drawing...")) })
                    Button(onClick = { picker.launch(arrayOf("application/pdf", "image/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text(language.text("＋ انتخاب PDF یا تصویر", "＋ اختيار PDF أو صورة", "＋ Choose PDF or image"))
                    }
                    Text(language.text(
                        "فایل انتخاب‌شده به فهرست اسناد این پروژه متصل می‌شود. فایل اصلی در محل انتخاب‌شده باقی می‌ماند؛ حذف از این صفحه فقط پیوند آن را برمی‌دارد.",
                        "يرتبط الملف المحدد بقائمة مستندات هذا المشروع. يبقى الملف الأصلي في موقعه؛ وإزالته من هنا تحذف الرابط فقط.",
                        "The selected file is linked to this project's document list. The original remains in its source location; removing it here only removes the link."
                    ), style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(value = search, onValueChange = { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(language.text("جست‌وجوی نام یا دسته‌بندی", "البحث بالاسم أو التصنيف", "Search name or category")) })
            if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
            Text(language.text("اسناد ثبت‌شده: " + documents.size, "المستندات المسجلة: " + documents.size, "Saved documents: " + documents.size), style = MaterialTheme.typography.titleMedium)
            val filtered = documents.filter { search.isBlank() || it.name.contains(search, true) || it.category.contains(search, true) }
            if (filtered.isEmpty()) Text(language.text("هنوز سندی برای این پروژه ثبت نشده است.", "لا توجد مستندات لهذا المشروع بعد.", "No documents have been added to this project yet."))
            filtered.forEach { doc ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall)
                        Text(language.text("دسته: " + doc.category, "التصنيف: " + doc.category, "Category: " + doc.category), style = MaterialTheme.typography.bodySmall)
                        Text(language.text("نوع فایل: " + doc.mimeType, "نوع الملف: " + doc.mimeType, "File type: " + doc.mimeType), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(Uri.parse(doc.uri), doc.mimeType); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    notice = language.text("برنامه‌ای برای بازکردن فایل پیدا نشد یا دسترسی آن منقضی شده است.", "لم يتم العثور على تطبيق لفتح الملف أو انتهت صلاحية الوصول إليه.", "No app can open this file, or file access has expired.")
                                }
                            }) { Text(language.text("بازکردن", "فتح", "Open")) }
                            OutlinedButton(onClick = {
                                documents.removeAll { it.id == doc.id }
                                saveProjectDocuments(context, project, documents)
                                runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(doc.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                                notice = language.text("پیوند سند از پرونده پروژه حذف شد؛ فایل اصلی حذف نشده است.", "تمت إزالة رابط المستند من ملف المشروع؛ لم يُحذف الملف الأصلي.", "Document link removed from this project; the original file was not deleted.")
                            }) { Text(language.text("برداشتن از پروژه", "إزالة من المشروع", "Remove from project")) }
                        }
                    }
                }
            }
        }
    }
}
