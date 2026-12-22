package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ProjectDocument(
    val id: String, val name: String, val uri: String, val mimeType: String,
    val category: String, val addedAt: Long, val storedPath: String = "", val extractedText: String = ""
)

private fun documentStoreKey(project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "project_documents_$encoded"
}
private fun readProjectDocuments(context: Context, project: String): MutableList<ProjectDocument> {
    val raw = context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
        .getString(documentStoreKey(project), "[]") ?: "[]"
    return try {
        val array = JSONArray(raw)
        MutableList(array.length()) { i ->
            val item = array.getJSONObject(i)
            ProjectDocument(item.getString("id"), item.getString("name"), item.optString("uri", ""),
                item.optString("mimeType", "application/octet-stream"), item.optString("category", "سایر"),
                item.optLong("addedAt"), item.optString("storedPath", ""), item.optString("extractedText", ""))
        }
    } catch (_: Exception) { mutableListOf() }
}
private fun saveProjectDocuments(context: Context, project: String, documents: List<ProjectDocument>) {
    val array = JSONArray()
    documents.forEach { doc ->
        array.put(JSONObject().put("id", doc.id).put("name", doc.name).put("uri", doc.uri)
            .put("mimeType", doc.mimeType).put("category", doc.category)
            .put("addedAt", doc.addedAt).put("storedPath", doc.storedPath).put("extractedText", doc.extractedText))
    }
    context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE).edit()
        .putString(documentStoreKey(project), array.toString()).apply()
}
private fun safeFileName(name: String): String =
    name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").replace(Regex("\\s+"), "_")
        .take(100).trim('_').ifBlank { "سند" }
private fun projectFolder(context: Context, project: String): File {
    val key = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return File(context.filesDir, "project-documents/$key").apply { mkdirs() }
}
private fun copyIntoProject(context: Context, project: String, source: Uri, displayName: String): File {
    val folder = projectFolder(context, project)
    val uniqueName = "${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_${safeFileName(displayName)}"
    val target = File(folder, uniqueName)
    val temporary = File(folder, "$uniqueName.part")
    try {
        context.contentResolver.openInputStream(source).use { input ->
            requireNotNull(input) { "امکان خواندن فایل انتخاب‌شده وجود ندارد." }
            temporary.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        check(temporary.length() > 0L) { "فایل انتخاب‌شده خالی است." }
        check(temporary.renameTo(target)) { "ذخیره نهایی فایل انجام نشد." }
        return target
    } catch (error: Exception) {
        temporary.delete()
        target.delete()
        throw error
    }
}
private fun providerUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
private fun documentDisplayUri(context: Context, doc: ProjectDocument): Uri? {
    if (doc.storedPath.isNotBlank()) {
        val file = File(context.filesDir, doc.storedPath)
        if (!file.exists()) return null
        return providerUri(context, file)
    }
    return doc.uri.takeIf { it.isNotBlank() }?.let(Uri::parse)
}

class DocumentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name")?.takeIf { it.isNotBlank() }
            ?: getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
                .getString("project_name", "پروژه نمونه") ?: "پروژه نمونه"
        setContent { SazehbanTheme { ProjectDocumentsScreen(project) } }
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
    var appliedSearch by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var documentName by remember { mutableStateOf("") }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var ocrBusyId by remember { mutableStateOf<String?>(null) }
    var reviewDocument by remember { mutableStateOf<ProjectDocument?>(null) }
    var reviewedText by remember { mutableStateOf("") }
    var reviewedName by remember { mutableStateOf("") }
    var reviewedCategory by remember { mutableStateOf("") }

    fun addStoredFile(file: File, mime: String, displayName: String, selectedCategory: String = category) {
        val relative = file.relativeTo(context.filesDir).path
        documents.add(0, ProjectDocument(java.util.UUID.randomUUID().toString(), displayName, "",
            mime, selectedCategory.trim().ifBlank { "سایر" }, System.currentTimeMillis(), relative))
        saveProjectDocuments(context, project, documents)
    }
    fun chosenName(extension: String): String {
        val base = safeFileName(documentName.ifBlank { "سند_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}" })
        return if (base.endsWith(extension, true)) base else "$base$extension"
    }

    val scannerOptions = remember {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF, GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .build()
    }
    val scanner = remember { GmsDocumentScanning.getClient(scannerOptions) }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            var saved = 0
            scan?.pdf?.let { pdf ->
                runCatching {
                    val file = copyIntoProject(context, project, pdf.uri, chosenName(".pdf"))
                    addStoredFile(file, "application/pdf", chosenName(".pdf"), "اسکن")
                    saved++
                }.onFailure { notice = "ذخیره PDF ناموفق بود: ${it.message}" }
            }
            scan?.pages?.forEachIndexed { index, page ->
                runCatching {
                    val name = if ((scan.pdf) == null) chosenName("_${index + 1}.jpg") else chosenName("_${index + 1}.jpg")
                    val file = copyIntoProject(context, project, page.imageUri, name)
                    addStoredFile(file, "image/jpeg", name, "اسکن")
                    saved++
                }.onFailure { notice = "ذخیره تصویر صفحه ${index + 1} ناموفق بود: ${it.message}" }
            }
            documentName = ""
            if (saved > 0) notice = "اسکن واقعی انجام شد؛ $saved فایل با نام و در پرونده «$project» ذخیره شد."
            else if (notice.isBlank()) notice = "اسکن فایلی برنگرداند."
        } else {
            notice = "فرآیند اسکن لغو شد."
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null && file.exists() && file.length() > 0L) {
            val targetName = chosenName(".jpg")
            val named = File(file.parentFile, "${System.currentTimeMillis()}_$targetName")
            if (file.renameTo(named)) addStoredFile(named, "image/jpeg", targetName, category)
            else addStoredFile(file, "image/jpeg", file.name, category)
            documentName = ""
            notice = "عکس در پرونده پروژه ذخیره شد؛ برای اسکن چندصفحه‌ای از گزینه «اسکن هوشمند سند» استفاده کنید."
        } else {
            file?.delete()
            notice = "عکس‌برداری لغو شد یا انجام نشد."
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                val original = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }?.takeIf { it.isNotBlank() } ?: "document_${System.currentTimeMillis()}"
                val chosen = documentName.takeIf { it.isNotBlank() }?.let { safeFileName(it) + original.substringAfterLast('.', "").let { ext -> if (ext.isBlank()) "" else ".$ext" } } ?: original
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val copied = copyIntoProject(context, project, uri, chosen)
                addStoredFile(copied, mime, chosen)
                documentName = ""
                notice = "فایل با نام «$chosen» در پرونده «$project» ثبت شد."
            } catch (e: Exception) {
                notice = "ثبت فایل ناموفق بود: ${e.message ?: "خطای دسترسی"}"
            }
        }
    }

    reviewDocument?.let { doc ->
        AlertDialog(
            onDismissRequest = { reviewDocument = null },
            title = { Text("بررسی متن سند") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("اطلاعات را بررسی کنید؛ فقط پس از تأیید شما در پرونده همین پروژه ذخیره می‌شود.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = reviewedName, onValueChange = { reviewedName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("نام سند") })
                    OutlinedTextField(value = reviewedCategory, onValueChange = { reviewedCategory = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("دسته‌بندی سند") })
                    OutlinedTextField(value = reviewedText, onValueChange = { reviewedText = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text("متن خوانده‌شده") })
                    Text("تشخیص فعلی برای خط لاتین مناسب‌تر است؛ متن فارسی و عربی ممکن است ناقص باشد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val updated = doc.copy(
                        name = reviewedName.trim().ifBlank { doc.name },
                        category = reviewedCategory.trim().ifBlank { doc.category },
                        extractedText = reviewedText.trim()
                    )
                    val index = documents.indexOfFirst { it.id == doc.id }
                    if (index >= 0) documents[index] = updated
                    saveProjectDocuments(context, project, documents)
                    reviewDocument = null
                    notice = "متن و دسته‌بندی در پرونده همین پروژه ذخیره شد."
                }) { Text("تأیید و ذخیره") }
            },
            dismissButton = { TextButton(onClick = { reviewDocument = null }) { Text("انصراف") } }
        )
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("مرکز اسناد پروژه", style = MaterialTheme.typography.headlineSmall)
            Text("پروژه فعال: $project", style = MaterialTheme.typography.titleMedium)
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("ثبت سند با نام و دسته‌بندی", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(value = documentName, onValueChange = { documentName = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("نام سند (مثلاً قرارداد اسکلت، فاکتور سیمان)") },
                        placeholder = { Text("اگر خالی باشد نام پیش‌فرض با تاریخ ثبت می‌شود") })
                    OutlinedTextField(value = category, onValueChange = { category = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("دسته‌بندی: قرارداد، فاکتور، نقشه، رسید...") })
                    Button(onClick = {
                        try {
                            scanner.getStartScanIntent(context as android.app.Activity)
                                .addOnSuccessListener { intentSender ->
                                    scanLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                                }
                                .addOnFailureListener { error ->
                                    notice = "راه‌اندازی اسکنر هوشمند ناموفق بود: ${error.localizedMessage ?: "سرویس اسکن در دسترس نیست"}"
                                }
                        } catch (e: Exception) {
                            notice = "اسکنر در این دستگاه در دسترس نیست: ${e.message}"
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("📄 اسکن هوشمند سند (برش و اصلاح خودکار)")
                    }
                    OutlinedButton(onClick = {
                        try {
                            val file = File(projectFolder(context, project), "camera_${System.currentTimeMillis()}.jpg")
                            pendingCameraFile = file
                            camera.launch(providerUri(context, file))
                        } catch (e: Exception) { notice = "آماده‌سازی دوربین ناموفق بود: ${e.message}" }
                    }, modifier = Modifier.fillMaxWidth()) { Text("📷 عکس معمولی با دوربین") }
                    OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf", "image/*", "video/*")) },
                        modifier = Modifier.fillMaxWidth()) { Text("＋ انتخاب PDF، عکس یا فیلم") }
                    Text("اسکن هوشمند، لبه‌های صفحه را تشخیص می‌دهد و خروجی PDF چندصفحه‌ای یا تصویر اصلاح‌شده می‌سازد. فایل‌ها در فضای خصوصی برنامه و پوشه همین پروژه ذخیره می‌شوند؛ پشتیبان‌گیری منظم ضروری است.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("جست‌وجو در نام، دسته و متن سند") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { appliedSearch = search.trim() }, modifier = Modifier.weight(1f)) { Text("تأیید و اجرای جست‌وجو") }
                OutlinedButton(onClick = { search = ""; appliedSearch = "" }) { Text("پاک‌کردن") }
            }
            if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
            Text("تعداد اسناد: ${documents.size}", style = MaterialTheme.typography.titleMedium)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    "نکته درباره خواندن متن: موتور فعلی ML Kit برای متن لاتین است؛ خواندن فارسی و عربی هنوز تضمین‌شده نیست. متن استخراج‌شده را پیش از ذخیره حتماً بازبینی کنید. فایل اصلی بدون تغییر نگهداری می‌شود.",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val filtered = documents.filter { SazehbanSearch.matchesAny(appliedSearch, it.name, it.category, it.mimeType, it.extractedText) }
            if (filtered.isEmpty()) Text("سندی مطابق جست‌وجو پیدا نشد.")
            filtered.forEach { doc ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(doc.name, style = MaterialTheme.typography.titleSmall)
                        Text("دسته: ${doc.category}", style = MaterialTheme.typography.bodySmall)
                        Text("نوع: ${doc.mimeType}", style = MaterialTheme.typography.bodySmall)
                        if (doc.extractedText.isNotBlank()) Text("متن استخراج‌شده ذخیره شده • ${doc.extractedText.length} نویسه", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        Text(SazehbanFormat.formatEpochMillisJalaliDateTime(doc.addedAt),
                            style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (doc.mimeType.startsWith("image/") && doc.storedPath.isNotBlank()) {
                                OutlinedButton(enabled = ocrBusyId == null, onClick = {
                                    val file = File(context.filesDir, doc.storedPath)
                                    if (!file.exists()) notice = "فایل تصویر در حافظه پروژه پیدا نشد."
                                    else {
                                        ocrBusyId = doc.id
                                        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                                        runCatching {
                                            val image = InputImage.fromFilePath(context, providerUri(context, file))
                                            recognizer.process(image)
                                                .addOnSuccessListener { result ->
                                                    recognizer.close()
                                                    ocrBusyId = null
                                                    val raw = result.text.trim()
                                                    if (raw.isBlank()) notice = "متنی از تصویر خوانده نشد؛ تصویر واضح‌تری انتخاب کنید."
                                                    else {
                                                        reviewedText = raw
                                                        reviewedName = doc.name
                                                        reviewedCategory = when {
                                                            raw.contains("invoice", true) || raw.contains("receipt", true) || raw.contains("فاکتور") || raw.contains("رسید") -> "فاکتور و رسید"
                                                            raw.contains("contract", true) || raw.contains("قرارداد") -> "قرارداد"
                                                            raw.contains("permit", true) || raw.contains("مجوز") -> "مجوز"
                                                            raw.contains("plan", true) || raw.contains("نقشه") -> "نقشه"
                                                            else -> doc.category
                                                        }
                                                        reviewDocument = doc
                                                        notice = "متن تصویر آماده بازبینی است."
                                                    }
                                                }
                                                .addOnFailureListener { recognizer.close(); ocrBusyId = null; notice = "خواندن متن تصویر ناموفق بود؛ فایل اصلی محفوظ است." }
                                        }.onFailure { recognizer.close(); ocrBusyId = null; notice = "پردازش تصویر شروع نشد؛ فایل اصلی محفوظ است." }
                                    }
                                }) { Text(if (ocrBusyId == doc.id) "در حال خواندن…" else if (doc.extractedText.isBlank()) "خواندن متن" else "بازبینی متن") }
                            }
                            Button(onClick = {
                                try {
                                    val uri = documentDisplayUri(context, doc)
                                    requireNotNull(uri) { "فایل در حافظه برنامه پیدا نشد." }
                                    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(uri, doc.mimeType)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    })
                                } catch (e: Exception) { notice = "بازکردن فایل ممکن نشد: ${e.message}" }
                            }) { Text("نمایش") }
                            OutlinedButton(onClick = {
                                doc.storedPath.takeIf { it.isNotBlank() }?.let { File(context.filesDir, it).delete() }
                                documents.removeAll { it.id == doc.id }
                                saveProjectDocuments(context, project, documents)
                                notice = "سند از پرونده این پروژه برداشته شد."
                            }) { Text("حذف از پروژه") }
                        }
                    }
                }
            }
        }
}
