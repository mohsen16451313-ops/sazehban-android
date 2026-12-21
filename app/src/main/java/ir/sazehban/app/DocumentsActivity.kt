package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private data class ProjectDocument(
    val id: String,
    val name: String,
    val uri: String,
    val mimeType: String,
    val category: String,
    val addedAt: Long,
    val storedPath: String = ""
)

private fun documentStoreKey(project: String): String {
    val encoded = android.util.Base64.encodeToString(
        project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
    )
    return "project_documents_$encoded"
}

private fun readProjectDocuments(context: Context, project: String): MutableList<ProjectDocument> {
    val raw = context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
        .getString(documentStoreKey(project), "[]") ?: "[]"
    return try {
        val array = JSONArray(raw)
        MutableList(array.length()) { i ->
            val item = array.getJSONObject(i)
            ProjectDocument(
                id = item.getString("id"),
                name = item.getString("name"),
                uri = item.optString("uri", ""),
                mimeType = item.optString("mimeType", "application/octet-stream"),
                category = item.optString("category", "سایر"),
                addedAt = item.optLong("addedAt"),
                storedPath = item.optString("storedPath", "")
            )
        }
    } catch (_: Exception) { mutableListOf() }
}

private fun saveProjectDocuments(context: Context, project: String, documents: List<ProjectDocument>) {
    val array = JSONArray()
    documents.forEach { doc ->
        array.put(
            JSONObject()
                .put("id", doc.id).put("name", doc.name).put("uri", doc.uri)
                .put("mimeType", doc.mimeType).put("category", doc.category)
                .put("addedAt", doc.addedAt).put("storedPath", doc.storedPath)
        )
    }
    context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).edit()
        .putString(documentStoreKey(project), array.toString()).apply()
}

private fun safeFileName(name: String): String =
    name.substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(100).ifBlank { "document" }

private fun projectFolder(context: Context, project: String): File {
    val key = android.util.Base64.encodeToString(
        project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
    )
    return File(context.filesDir, "project-documents/$key").apply { mkdirs() }
}

private fun copyIntoProject(context: Context, project: String, source: Uri, displayName: String): File {
    val target = File(projectFolder(context, project), "${System.currentTimeMillis()}_${safeFileName(displayName)}")
    context.contentResolver.openInputStream(source).use { input ->
        requireNotNull(input) { "امکان خواندن فایل انتخاب‌شده وجود ندارد." }
        target.outputStream().use { output -> input.copyTo(output) }
    }
    return target
}

private fun providerUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

private fun documentDisplayUri(context: Context, doc: ProjectDocument): Uri? {
    if (doc.storedPath.isNotBlank()) {
        val file = File(context.filesDir, doc.storedPath)
        if (!file.exists()) return null
        return providerUri(context, file)
    }
    // Backward compatibility with documents registered by earlier app versions.
    return doc.uri.takeIf { it.isNotBlank() }?.let(Uri::parse)
}

class DocumentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name")?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("project_name", "پروژه نمونه") ?: "پروژه نمونه"
        setContent { ProjectDocumentsScreen(project) }
    }
}

@Composable
private fun ProjectDocumentsScreen(project: String) {
    val context = LocalContext.current
    val language = remember { SazehbanLanguage.load(context) }
    val documents = remember(project) {
        mutableStateListOf<ProjectDocument>().apply { addAll(readProjectDocuments(context, project)) }
    }
    var category by remember { mutableStateOf("سایر") }
    var search by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    var ocrBusyDocumentId by remember { mutableStateOf<String?>(null) }
    var showOcrReview by remember { mutableStateOf(false) }
    var ocrTextDraft by remember { mutableStateOf("") }
    var ocrSourceName by remember { mutableStateOf("") }

    fun addStoredFile(file: File, mime: String, displayName: String, selectedCategory: String = category) {
        val relative = file.relativeTo(context.filesDir).path
        documents.add(0, ProjectDocument(
            id = java.util.UUID.randomUUID().toString(),
            name = displayName,
            uri = "",
            mimeType = mime,
            category = selectedCategory.trim().ifBlank { "سایر" },
            addedAt = System.currentTimeMillis(),
            storedPath = relative
        ))
        saveProjectDocuments(context, project, documents)
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null && file.exists() && file.length() > 0L) {
            addStoredFile(file, "image/jpeg", "اسکن_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg", "اسکن")
            notice = language.text("تصویر اسکن‌شده در پرونده همین پروژه ذخیره شد.", "تم حفظ الصورة الممسوحة في ملف المشروع.", "Scanned image saved in this project's file.")
        } else {
            file?.delete()
            notice = language.text("اسکن انجام نشد یا لغو شد.", "لم يكتمل المسح أو تم إلغاؤه.", "Scan was cancelled or did not complete.")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }?.takeIf { it.isNotBlank() } ?: "document_${System.currentTimeMillis()}"
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val copied = copyIntoProject(context, project, uri, name)
                addStoredFile(copied, mime, name)
                notice = language.text("فایل به‌صورت امن در پرونده همین پروژه کپی و ثبت شد.", "تم نسخ الملف بأمان وتسجيله في ملف المشروع.", "File copied into this project's private storage and registered.")
            } catch (e: Exception) {
                notice = language.text("ثبت فایل ناموفق بود: ${e.message ?: "خطای دسترسی"}", "فشل تسجيل الملف: ${e.message ?: "خطأ في الوصول"}", "Could not save file: ${e.message ?: "access error"}")
            }
        }
    }

    MaterialTheme {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(language.text("مرکز اسناد پروژه", "مركز مستندات المشروع", "Project document center"), style = MaterialTheme.typography.headlineSmall)
            Text(language.text("پروژه: $project", "المشروع: $project", "Project: $project"), style = MaterialTheme.typography.titleMedium)
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(language.text("ثبت سند، تصویر و فیلم", "إضافة مستند وصورة وفيديو", "Add documents, photos and videos"), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = category, onValueChange = { category = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(language.text("دسته‌بندی: قرارداد، فاکتور، نقشه، رسید...", "التصنيف: عقد، فاتورة، مخطط، إيصال...", "Category: contract, invoice, drawing, receipt...")) }
                    )
                    Button(onClick = {
                        try {
                            val file = File(projectFolder(context, project), "scan_${System.currentTimeMillis()}.jpg")
                            pendingCameraFile = file
                            camera.launch(providerUri(context, file))
                        } catch (e: Exception) {
                            notice = language.text("آماده‌سازی دوربین ناموفق بود: ${e.message}", "تعذر تشغيل الكاميرا: ${e.message}", "Could not prepare camera: ${e.message}")
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(language.text("📷 اسکن با دوربین", "📷 مسح بالكاميرا", "📷 Scan with camera"))
                    }
                    Button(onClick = { picker.launch(arrayOf("application/pdf", "image/*", "video/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text(language.text("＋ انتخاب PDF، عکس یا فیلم", "＋ اختيار PDF أو صورة أو فيديو", "＋ Choose PDF, photo or video"))
                    }
                    Text(
                        language.text(
                            "فایل‌های انتخاب‌شده در فضای خصوصی برنامه و پوشه همین پروژه کپی می‌شوند؛ با حذف برنامه، بدون پشتیبان ممکن است از بین بروند.",
                            "تُنسخ الملفات المحددة إلى مساحة التطبيق الخاصة ومجلد هذا المشروع؛ قد تُفقد عند حذف التطبيق دون نسخة احتياطية.",
                            "Selected files are copied into the app's private storage for this project; they may be lost if the app is uninstalled without a backup."
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(language.text("جست‌وجو در نام، دسته و نوع فایل", "البحث في الاسم والتصنيف ونوع الملف", "Search name, category or file type")) }
            )
            if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
            Text(language.text("تعداد اسناد: ${documents.size}", "عدد المستندات: ${documents.size}", "Documents: ${documents.size}"), style = MaterialTheme.typography.titleMedium)
            val filtered = documents.filter {
                search.isBlank() || it.name.contains(search, true) ||
                    it.category.contains(search, true) || it.mimeType.contains(search, true)
            }
            if (filtered.isEmpty()) Text(language.text("سندی مطابق جست‌وجو پیدا نشد.", "لم يتم العثور على مستند مطابق.", "No matching documents found."))
            filtered.forEach { doc ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall)
                        Text(language.text("دسته: ${doc.category}", "التصنيف: ${doc.category}", "Category: ${doc.category}"), style = MaterialTheme.typography.bodySmall)
                        Text(language.text("نوع: ${doc.mimeType}", "النوع: ${doc.mimeType}", "Type: ${doc.mimeType}"), style = MaterialTheme.typography.bodySmall)
                        Text(SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(doc.addedAt)), style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                try {
                                    val uri = documentDisplayUri(context, doc)
                                    requireNotNull(uri) { "فایل در حافظه برنامه پیدا نشد." }
                                    val view = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, doc.mimeType)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(view)
                                } catch (e: Exception) {
                                    notice = language.text("بازکردن فایل ممکن نشد: ${e.message}", "تعذر فتح الملف: ${e.message}", "Could not open file: ${e.message}")
                                }
                            }) { Text(language.text("نمایش", "عرض", "Open")) }
                            if (doc.mimeType.startsWith("image/") || doc.mimeType == "application/pdf" || doc.name.endsWith(".pdf", ignoreCase = true)) {
                                OutlinedButton(enabled = ocrBusyDocumentId == null, onClick = {
                                    scope.launch {
                                        ocrBusyDocumentId = doc.id
                                        try {
                                            val source = if (doc.storedPath.isNotBlank()) File(context.filesDir, doc.storedPath)
                                            else copyIntoProject(context, project, requireNotNull(documentDisplayUri(context, doc)), doc.name)
                                            ocrTextDraft = if (doc.mimeType == "application/pdf" || doc.name.endsWith(".pdf", ignoreCase = true))
                                                ProjectReceiptOcr.recognizePdf(context, source)
                                            else ProjectReceiptOcr.recognize(context, source)
                                            ocrSourceName = doc.name
                                            showOcrReview = true
                                            notice = language.text("متن استخراج شد؛ همه خطوط و مبالغ را بازبینی کنید.", "تم استخراج النص؛ راجع جميع الأسطر والمبالغ.", "Text extracted; review every line and amount.")
                                        } catch (e: Exception) {
                                            notice = language.text("خواندن تصویر ناموفق بود: ${e.message}", "تعذر قراءة الصورة: ${e.message}", "Image recognition failed: ${e.message}")
                                        } finally {
                                            ocrBusyDocumentId = null
                                        }
                                    }
                                }) {
                                    Text(if (ocrBusyDocumentId == doc.id) language.text("در حال خواندن…", "جارٍ القراءة…", "Reading…")
                                        else language.text("خواندن متن (OCR)", "استخراج النص", "Read text (OCR)"))
                                }
                            }
                            OutlinedButton(onClick = {
                                doc.storedPath.takeIf { it.isNotBlank() }?.let { File(context.filesDir, it).delete() }
                                documents.removeAll { it.id == doc.id }
                                saveProjectDocuments(context, project, documents)
                                notice = language.text("سند از پرونده این پروژه برداشته شد.", "تمت إزالة المستند من ملف هذا المشروع.", "Document removed from this project's file.")
                            }) { Text(language.text("حذف از پروژه", "إزالة من المشروع", "Remove")) }
                        }
                    }
                }
            }
            if (showOcrReview) {
                val candidates = remember(ocrTextDraft) { ReceiptTextAnalyzer.analyze(ocrTextDraft) }
                AlertDialog(
                    onDismissRequest = { showOcrReview = false },
                    title = { Text(language.text("بازبینی متن استخراج‌شده", "مراجعة النص المستخرج", "Review extracted text")) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(language.text(
                                "سند مبنا: $ocrSourceName. پردازش روی همین دستگاه انجام شده است. متن را اصلاح کنید؛ هیچ مبلغی خودکار وارد حسابداری نمی‌شود.",
                                "المستند الأصلي: $ocrSourceName. تمت المعالجة على هذا الجهاز. صحح النص؛ لا يتم ترحيل أي مبلغ تلقائياً إلى الحسابات.",
                                "Source: $ocrSourceName. Processing stayed on this device. Edit the text; no amount is posted automatically."
                            ), style = MaterialTheme.typography.bodySmall)
                            Text(language.text("پیشنهادهای قابل بررسی (ثبت خودکار نیست):", "اقتراحات للمراجعة (ليست تسجيلاً تلقائياً):", "Review suggestions (not automatic entries):"), style = MaterialTheme.typography.titleSmall)
                            candidates.invoiceNumbers.forEach { Text(language.text("شماره سند احتمالی: $it", "رقم المستند المحتمل: $it", "Possible document number: $it")) }
                            candidates.dateCandidates.forEach { Text(language.text("تاریخ احتمالی: $it", "التاريخ المحتمل: $it", "Possible date: $it")) }
                            candidates.totalAmountCandidates.forEach { Text(language.text("مبلغ کل احتمالی: $it", "الإجمالي المحتمل: $it", "Possible total: $it")) }
                            candidates.warnings.forEach { Text("⚠ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                            OutlinedTextField(value = ocrTextDraft, onValueChange = { ocrTextDraft = it },
                                modifier = Modifier.fillMaxWidth(), minLines = 8, maxLines = 16,
                                label = { Text(language.text("تمام متن قابل ویرایش", "النص الكامل القابل للتعديل", "Full editable text")) })
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            try {
                                require(ocrTextDraft.isNotBlank()) { "متن خالی است." }
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                val file = File(projectFolder(context, project), "OCR_$stamp.txt")
                                file.writeText("سند مبنا: $ocrSourceName\nتاریخ استخراج: ${SazehbanDate.today()}\n\n$ocrTextDraft", Charsets.UTF_8)
                                addStoredFile(file, "text/plain", "متن_استخراج‌شده_$stamp.txt", "متن استخراج‌شده از رسید")
                                showOcrReview = false
                                notice = language.text(
                                    "متن کامل به پرونده همین پروژه افزوده شد. برای ثبت مالی، اطلاعات را در خرید/هزینه وارد و تأیید کنید.",
                                    "أضيف النص الكامل إلى ملف المشروع نفسه. للتسجيل المالي أدخل البيانات في المشتريات/المصروفات ثم اعتمدها.",
                                    "Full text saved in this project's file. Enter and approve it in purchases/expenses to create a financial entry."
                                )
                            } catch (e: Exception) {
                                notice = language.text("ذخیره متن ناموفق بود: ${e.message}", "فشل حفظ النص: ${e.message}", "Could not save text: ${e.message}")
                            }
                        }) { Text(language.text("ذخیره در پرونده پروژه", "حفظ في ملف المشروع", "Save to project file")) }
                    },
                    dismissButton = { TextButton(onClick = { showOcrReview = false }) { Text(language.text("انصراف", "إلغاء", "Cancel")) } }
                )
            }
        }
    }
}
