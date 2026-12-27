package ir.sazehban.app

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import android.print.PrintManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import androidx.room.withTransaction
import ir.sazehban.app.data.SazehbanDatabase
import ir.sazehban.app.data.LegacyProjectIndexMigration
import ir.sazehban.app.data.LegacyExpenseMigration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// Restrained Iranian palette: deep turquoise, warm ivory and a small brass accent.
private val Navy = Color(0xFF173B3D)
private val NavySoft = Color(0xFF31585A)
private val Teal = Color(0xFF145B62)
private val Gold = Color(0xFFE9DDC4)
private val Canvas = Color(0xFFF4F7F4)
private val Ink = Color(0xFF1D3030)
private val Muted = Color(0xFF647575)

private data class Expense(val title: String, val amount: Long, val project: String, val recordedBy: String = "")


/** Convert legacy main-dashboard amounts (historically stored as Toman) once.
 * Purchase invoices already use IRR and are deliberately not touched here.
 */
private fun migrateLegacyMainAmountsToRial(prefs: android.content.SharedPreferences) {
    if (prefs.getBoolean("main_amounts_toman_to_rial_v1", false)) return
    val edit = prefs.edit()
    prefs.all.forEach { (key, rawValue) ->
        val raw = rawValue as? String ?: return@forEach
        if (key == "expenses" || key.startsWith("expenses_project_")) {
            runCatching {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val old = item.optLong("amount", -1L)
                    if (old >= 0L) item.put("amount", Math.multiplyExact(old, 10L))
                }
                edit.putString(key, array.toString())
            }
        } else if (key == "contractor_contracts" || key.startsWith("contractor_contracts_project_")) {
            runCatching {
                val array = JSONArray(raw)
                convertLegacyContractsToRial(array)
                edit.putString(key, array.toString())
            }
        }
    }
    edit.putBoolean("main_amounts_toman_to_rial_v1", true).apply()
}

private fun convertLegacyOperationsToRial(key: String, array: JSONArray) {
    val field = when (key) {
        "ops_projects" -> "budget"
        "ops_employees" -> "basePay"
        "ops_checks" -> "amount"
        else -> return
    }
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val old = item.optLong(field, -1L)
        if (old >= 0L) runCatching { Math.multiplyExact(old, 10L) }.onSuccess { item.put(field, it) }
    }
}

private fun convertLegacyContractsToRial(array: JSONArray) {
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        listOf("amount", "advance").forEach { field ->
            val old = item.optString(field, "").trim().replace(",", "")
            if (old.isNotBlank()) {
                runCatching {
                    java.math.BigDecimal(old).multiply(java.math.BigDecimal.TEN)
                        .setScale(0, java.math.RoundingMode.HALF_UP).toPlainString()
                }.onSuccess { item.put(field, it) }
            }
        }
    }
}

private fun projectDataKey(base: String, project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "${base}_project_$encoded"
}

private data class ContractorContract(
    val number: String = "",
    val date: String = "",
    val employer: String = "",
    val employerId: String = "",
    val employerPhone: String = "",
    val contractor: String = "",
    val contractorId: String = "",
    val contractorPhone: String = "",
    val subject: String = "",
    val projectAddress: String = "",
    val amount: String = "",
    val advance: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val workDescription: String = "",
    val materials: String = "",
    val paymentSchedule: String = "",
    val delayPenalty: String = "",
    val warranty: String = "",
    val insuranceSafety: String = "",
    val disputeResolution: String = ""
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val backupRequest = PeriodicWorkRequestBuilder<AutomaticBackupWorker>(24, TimeUnit.HOURS).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "sazehban_daily_backup", ExistingPeriodicWorkPolicy.KEEP, backupRequest
        )
        ir.sazehban.app.ai.research.AiResearchScheduler.schedulePeriodic(this)
        setContent { SazehbanTheme { SazehbanApp() } }
    }
}

@Composable
private fun SazehbanApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE) }
    val projectRenameScope = rememberCoroutineScope()
    migrateLegacyMainAmountsToRial(prefs)
    var language by remember { mutableStateOf(SazehbanLanguage.load(context)) }
    var project by remember { mutableStateOf(prefs.getString("project_name", "پروژه نمونه") ?: "پروژه نمونه") }
    var newProjectName by remember { mutableStateOf("") }
    var projectAddress by remember { mutableStateOf("") }
    var projectLandArea by remember { mutableStateOf("") }
    var projectGrossArea by remember { mutableStateOf("") }
    var projectNetArea by remember { mutableStateOf("") }
    var projectBuildings by remember { mutableStateOf("1") }
    var projectFloorsAbove by remember { mutableStateOf("1") }
    var projectFloorsBelow by remember { mutableStateOf("0") }
    var projectResidentialUnits by remember { mutableStateOf("0") }
    var projectCommercialUnits by remember { mutableStateOf("0") }
    var projectOfficeUnits by remember { mutableStateOf("0") }
    var projectParking by remember { mutableStateOf("0") }
    var projectStorage by remember { mutableStateOf("0") }
    var projectDeedNumber by remember { mutableStateOf("") }
    var projectPermitNumber by remember { mutableStateOf("") }
    var projectOwnersText by remember { mutableStateOf("") }
    var projectDetailsSaving by remember { mutableStateOf(false) }
    var showProjectAdvancedFields by remember { mutableStateOf(false) }
    var projectSearch by remember { mutableStateOf("") }
    var projectMessage by remember { mutableStateOf("") }
    var projectToRemove by remember { mutableStateOf<String?>(null) }
    var projectUnits by remember(project) { mutableStateOf<List<ir.sazehban.app.data.ProjectUnitEntity>>(emptyList()) }
    var projectOwners by remember(project) { mutableStateOf<List<ir.sazehban.app.data.ProjectOwnerEntity>>(emptyList()) }
    var ownerMenuExpanded by remember { mutableStateOf(false) }
    var unitOwnerShares by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var selectedUnit by remember { mutableStateOf<ir.sazehban.app.data.ProjectUnitEntity?>(null) }
    var unitBuilding by remember { mutableStateOf("") }
    var unitNumber by remember { mutableStateOf("") }
    var unitFloor by remember { mutableStateOf("") }
    var unitUseType by remember { mutableStateOf("RESIDENTIAL") }
    var unitArea by remember { mutableStateOf("") }
    var unitParking by remember { mutableStateOf("") }
    var unitStorage by remember { mutableStateOf("") }
    var unitOwnerId by remember { mutableStateOf("") }
    var unitSaleStatus by remember { mutableStateOf("UNASSIGNED") }
    var unitSalePrice by remember { mutableStateOf("") }
    var unitNotes by remember { mutableStateOf("") }
    var unitMessage by remember { mutableStateOf("") }
    var unitSaving by remember { mutableStateOf(false) }
    val projects = remember {
        mutableStateListOf<String>().apply {
            try {
                val saved = JSONArray(prefs.getString("projects_list", "[]") ?: "[]")
                for (i in 0 until saved.length()) {
                    val name = saved.optString(i).trim()
                    if (name.isNotBlank() && !contains(name)) add(name)
                }
            } catch (_: Exception) { clear() }
            val legacy = prefs.getString("project_name", "پروژه نمونه")?.trim().orEmpty()
            if (legacy.isNotBlank() && !contains(legacy)) add(legacy)
            if (isEmpty()) add("پروژه نمونه")
        }
    }
    LaunchedEffect(Unit) {
        runCatching {
            withContext(Dispatchers.IO) {
                val database = SazehbanDatabase.get(context)
                LegacyProjectIndexMigration.migrateOnce(prefs, database)
                database.projects().activeProjects(LegacyProjectIndexMigration.ORGANIZATION_ID)
            }
        }.onSuccess { storedProjects ->
            // Room is the authoritative project index after the one-time legacy import.
            projects.clear()
            projects.addAll(storedProjects.map { it.name })
            if (storedProjects.none { it.name.equals(project, ignoreCase = true) }) {
                project = storedProjects.firstOrNull()?.name ?: "پروژه نمونه"
            }
            prefs.edit().putString("project_name", project).apply()
        }.onFailure { failure ->
            // Keep the legacy in-memory list visible; never erase it on migration failure.
            projectMessage = "انتقال فهرست پروژه‌های قدیمی به پایگاه داده انجام نشد؛ اطلاعات قبلی حفظ شده است. ${failure.message.orEmpty()}"
        }
    }
    var showRenameProjectDialog by remember { mutableStateOf(false) }
    var renameProjectName by remember { mutableStateOf(project) }
    // The project index is stored in Room. Keep only the selected project name as UI state.
    fun persistProjects() {
        prefs.edit().putString("project_name", project).apply()
    }
    fun renameActiveProject(newNameInput: String) {
        val oldName = project.trim()
        val newName = newNameInput.trim()
        require(oldName.isNotBlank() && newName.isNotBlank()) { "نام پروژه نمی‌تواند خالی باشد." }
        require(!projects.any { it != oldName && it.equals(newName, ignoreCase = true) }) {
            "پروژه‌ای با این نام از قبل وجود دارد."
        }
        if (oldName == newName) return

        // Room ledgers use a deterministic project key derived from the name.
        // Move every scoped row before changing the visible project name, otherwise
        // a rename makes existing finance/purchase records appear to disappear.
        projectRenameScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val oldProjectId = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(oldName.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                        .take(16).joinToString("") { "%02x".format(it) }
                    val newProjectId = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(newName.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                        .take(16).joinToString("") { "%02x".format(it) }
                    // Older finance builds used a 12-byte digest; include it so a
                    // rename cannot strand rows that have not yet passed the legacy migration.
                    val oldLegacyFinanceProjectId = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(oldName.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                        .take(12).joinToString("") { "%02x".format(it) }
                    val organizationId = "local-default-organization"
                    val tables = listOf(
                        "finance_contractors", "finance_contractor_bank_accounts",
                        "finance_contractor_receipts", "finance_contracts",
                        "finance_contract_documents", "finance_payments", "finance_expenses",
                        "finance_approvals", "audit_log", "project_sections",
                        "purchase_vendors", "purchase_invoices", "purchase_invoice_lines",
                        "purchase_payment_schedules", "purchase_payments", "sync_outbox", "project_profiles", "project_owners", "project_units"
                    )
                    val database = SazehbanDatabase.get(context)
                    database.withTransaction {
                        val sql = database.openHelper.writableDatabase
                        val targetProjectAlreadyRegistered = sql.query(
                            "SELECT 1 FROM local_projects WHERE organizationId = ? AND (id = ? OR name = ?) LIMIT 1",
                            arrayOf(organizationId, newProjectId, newName)
                        ).use { it.moveToFirst() }
                        check(!targetProjectAlreadyRegistered) {
                            "پروژه‌ای با شناسه یا نام مقصد در پایگاه داده وجود دارد؛ برای جلوگیری از ادغام اطلاعات، تغییر نام متوقف شد."
                        }
                        // Never merge records into a previously used project key by accident.
                        val targetHasRows = tables.any { table ->
                            sql.query(
                                "SELECT 1 FROM $table WHERE organizationId = ? AND projectId = ? LIMIT 1",
                                arrayOf(organizationId, newProjectId)
                            ).use { it.moveToFirst() }
                        }
                        check(!targetHasRows) {
                            "برای نام جدید، اطلاعات پروژه‌ای قبلی وجود دارد. برای جلوگیری از ادغام ناخواسته، ابتدا باید آن اطلاعات بررسی شود."
                        }
                        listOf(oldProjectId, oldLegacyFinanceProjectId).distinct()
                            .filter { it != newProjectId }
                            .forEach { sourceProjectId ->
                                tables.forEach { table ->
                                    sql.execSQL(
                                        "UPDATE $table SET projectId = ? WHERE organizationId = ? AND projectId = ?",
                                        arrayOf(newProjectId, organizationId, sourceProjectId)
                                    )
                                }
                            }
                        sql.execSQL(
                            "UPDATE local_projects SET name = ?, updatedAt = ? WHERE id = ? AND organizationId = ?",
                            arrayOf<Any?>(newName, System.currentTimeMillis(), oldProjectId, organizationId)
                        )
                    }
                }

                val oldEncoded = android.util.Base64.encodeToString(oldName.toByteArray(Charsets.UTF_8),
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
                val newEncoded = android.util.Base64.encodeToString(newName.toByteArray(Charsets.UTF_8),
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
                val editor = prefs.edit()
                prefs.all.keys.toList().forEach { key ->
                    val oldSuffix = "_project_$oldEncoded"
                    when {
                        key.endsWith(oldSuffix) -> {
                            val newKey = key.removeSuffix(oldSuffix) + "_project_$newEncoded"
                            if (!prefs.contains(newKey)) prefs.all[key]?.let { value ->
                                when (value) {
                                    is String -> editor.putString(newKey, value)
                                    is Int -> editor.putInt(newKey, value)
                                    is Long -> editor.putLong(newKey, value)
                                    is Boolean -> editor.putBoolean(newKey, value)
                                    is Float -> editor.putFloat(newKey, value)
                                    is Set<*> -> editor.putStringSet(newKey, value.filterIsInstance<String>().toSet())
                                }
                            }
                            editor.remove(key)
                        }
                        key == "project_documents_$oldEncoded" -> {
                            val newKey = "project_documents_$newEncoded"
                            if (!prefs.contains(newKey)) prefs.getString(key, null)?.let { editor.putString(newKey, it) }
                            editor.remove(key)
                        }
                    }
                }
                val index = projects.indexOf(oldName)
                if (index >= 0) projects[index] = newName else projects.add(newName)
                project = newName
                editor.putString("project_name", newName).apply()
                projectMessage = "نام پروژه تغییر کرد و اطلاعات مالی و خرید در پایگاه داده نیز به نام جدید منتقل شد."
            } catch (e: Exception) {
                projectMessage = e.message ?: "تغییر نام انجام نشد؛ اطلاعات قبلی دست‌نخورده باقی ماند."
            }
        }
    }
    var title by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var expenseRecorder by remember { mutableStateOf("") }
    var isSavingExpense by remember(project) { mutableStateOf(false) }
    var expenseStorageReady by remember(project) { mutableStateOf(false) }
    var expenseSearch by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var contractDraft by remember { mutableStateOf(ContractorContract()) }
    var contractMessage by remember { mutableStateOf("") }
    val contracts = remember {
        mutableStateListOf<ContractorContract>().apply {
            try {
                val scopedContracts = projectDataKey("contractor_contracts", project)
                val rawContracts = prefs.getString(scopedContracts, null) ?: prefs.getString("contractor_contracts", "[]") ?: "[]"
                if (!prefs.contains(scopedContracts)) prefs.edit().putString(scopedContracts, rawContracts).apply()
                val array = JSONArray(rawContracts)
                for (i in 0 until array.length()) {
                    val o = array.getJSONObject(i)
                    add(ContractorContract(
                        number = o.optString("number"), date = o.optString("date"),
                        employer = o.optString("employer"), employerId = o.optString("employerId"),
                        employerPhone = o.optString("employerPhone"), contractor = o.optString("contractor"),
                        contractorId = o.optString("contractorId"), contractorPhone = o.optString("contractorPhone"),
                        subject = o.optString("subject"), projectAddress = o.optString("projectAddress"),
                        amount = o.optString("amount"), advance = o.optString("advance"),
                        startDate = o.optString("startDate"), endDate = o.optString("endDate"),
                        workDescription = o.optString("workDescription"), materials = o.optString("materials"),
                        paymentSchedule = o.optString("paymentSchedule"), delayPenalty = o.optString("delayPenalty"),
                        warranty = o.optString("warranty"), insuranceSafety = o.optString("insuranceSafety"),
                        disputeResolution = o.optString("disputeResolution")
                    ))
                }
            } catch (_: Exception) { clear() }
        }
    }
    val expenses = remember {
        mutableStateListOf<Expense>().apply {
            val scopedExpenses = projectDataKey("expenses", project)
            val raw = prefs.getString(scopedExpenses, null) ?: prefs.getString("expenses", "[]") ?: "[]"
            if (!prefs.contains(scopedExpenses)) prefs.edit().putString(scopedExpenses, raw).apply()
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    add(Expense(item.optString("title"), item.optLong("amount"), item.optString("project"), item.optString("recordedBy")))
                }
            } catch (_: Exception) { clear() }
        }
    }
    val formatter = remember { NumberFormat.getNumberInstance(Locale.forLanguageTag("fa-IR")) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeUri(context, uri, backupJson(project, expenses, prefs))
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) writeUri(context, uri, expensesCsv(expenses))
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) writePdf(context, uri, project, expenses)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalArgumentException("فایل قابل خواندن نیست.")
                val root = JSONObject(raw)
                val format = root.optString("format")
                require(format == "sazehban-backup-v1" || format == "sazehban-automatic-backup-v1" || format == "sazehban-backup-v2") {
                    "قالب فایل پشتیبان سازه‌بان معتبر نیست."
                }
                val imported = root.optJSONArray("expenses") ?: JSONArray()
                val restored = mutableListOf<Expense>()
                for (i in 0 until imported.length()) {
                    val item = imported.getJSONObject(i)
                    val title = item.optString("title").trim()
                    val rawValue = item.optLong("amount", -1L)
                    val value = if (format == "sazehban-backup-v2") rawValue else runCatching { Math.multiplyExact(rawValue, 10L) }.getOrDefault(-1L)
                    require(title.isNotBlank()) { "شرح یکی از هزینه‌ها خالی است." }
                    require(value > 0L) { "مبلغ یکی از هزینه‌ها معتبر نیست." }
                    restored.add(Expense(title, value, item.optString("project"), item.optString("recordedBy")))
                }
                val restoredExtras = linkedMapOf<String, String>()
                val extraKeys = listOf("contractor_contracts", "ops_projects", "ops_employees", "ops_attendance", "ops_checks")
                extraKeys.forEach { key ->
                    if (root.has(key)) {
                        val rawArray = root.optString(key, "[]")
                        val checkedArray = JSONArray(rawArray)
                        if (format == "sazehban-backup-v1" || format == "sazehban-automatic-backup-v1") {
                            if (key == "contractor_contracts") convertLegacyContractsToRial(checkedArray)
                            else convertLegacyOperationsToRial(key, checkedArray)
                        }
                        restoredExtras[key] = checkedArray.toString()
                    }
                }
                val restoredProject = root.optString("project", project).trim()
                require(restoredProject.isNotBlank()) { "نام پروژه داخل فایل پشتیبان معتبر نیست." }
                val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                projectRenameScope.launch {
                    val importResult = runCatching {
                        withContext(Dispatchers.IO) {
                            val records = restored.map { item ->
                                ir.sazehban.app.data.LegacyExpenseRecord(
                                    title = item.title,
                                    amountRial = item.amount,
                                    projectName = item.project.ifBlank { restoredProject },
                                    recordedBy = item.recordedBy
                                )
                            }
                            LegacyExpenseMigration.importRestoredExpenses(
                                database = SazehbanDatabase.get(context),
                                organizationId = LegacyProjectIndexMigration.ORGANIZATION_ID,
                                projectName = restoredProject,
                                records = records,
                                backupFingerprint = fingerprint
                            )
                        }
                    }
                    importResult.onSuccess {
                        restoredExtras.forEach { (key, value) -> prefs.edit().putString(key, value).apply() }
                        project = restoredProject
                        if (projects.none { it.equals(restoredProject, ignoreCase = true) }) projects.add(0, restoredProject)
                        prefs.edit().putString("project_name", restoredProject).apply()
                        expenses.clear()
                        expenses.addAll(restored)
                        saveExpenses(prefs, expenses, restoredProject)
                        error = "بازیابی انجام شد؛ ${restored.size} هزینه به پایگاه داده منتقل شد. سوابق قبلی حذف نشدند."
                    }.onFailure { failure ->
                        error = "بازیابی هزینه‌ها در پایگاه داده انجام نشد؛ اطلاعات فعلی حفظ شدند. ${failure.message.orEmpty()}"
                    }
                }
            } catch (e: Exception) {
                error = "بازیابی ناموفق بود: ${e.message ?: "فایل نامعتبر است."}"
            }
        }
    }
    LaunchedEffect(project) {
        projectUnits = emptyList()
        val scopedProjectId = java.security.MessageDigest.getInstance("SHA-256")
            .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        projectUnits = runCatching {
            withContext(Dispatchers.IO) {
                SazehbanDatabase.get(context).projectProfiles().units("local-default-organization", scopedProjectId)
            }
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(project) {
        expenseStorageReady = false
        val database = SazehbanDatabase.get(context)
        val projectId = LegacyExpenseMigration.projectId(project)
        runCatching {
            withContext(Dispatchers.IO) {
                LegacyExpenseMigration.migrateProjectOnce(
                    preferences = prefs,
                    database = database,
                    organizationId = LegacyProjectIndexMigration.ORGANIZATION_ID,
                    projectName = project
                )
                database.finance().expenses(LegacyProjectIndexMigration.ORGANIZATION_ID, projectId)
            }
        }.onSuccess { storedExpenses ->
            expenses.clear()
            expenses.addAll(storedExpenses.map { row ->
                Expense(row.title, row.amount, project, row.employeeName)
            })
            expenseStorageReady = true
            error = ""
        }.onFailure { failure ->
            error = "هزینه‌ها از پایگاه داده بارگذاری نشدند؛ داده‌های قدیمی حفظ شده‌اند. ${failure.message.orEmpty()}"
        }
    }
    val total = expenses.sumOf { it.amount }
    var financeDashboardRows by remember(project) {
        mutableStateOf<List<ir.sazehban.app.data.FinanceExpenseEntity>?>(null)
    }
    LaunchedEffect(project) {
        financeDashboardRows = null
        val dashboardProjectId = java.security.MessageDigest.getInstance("SHA-256")
            .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        financeDashboardRows = runCatching {
            withContext(Dispatchers.IO) {
                SazehbanDatabase.get(context).finance()
                    .expenses("local-default-organization", dashboardProjectId)
            }
        }.getOrNull()
    }
    val acceptedDashboardExpenses = financeDashboardRows.orEmpty().filter { it.approvalState != "REJECTED" }
    val dashboardRegisteredTotal = if (financeDashboardRows == null || financeDashboardRows!!.isEmpty()) {
        total
    } else acceptedDashboardExpenses.sumOf { it.amount.coerceAtLeast(0L) }
    val dashboardPaidTotal = acceptedDashboardExpenses.sumOf { it.paidAmount.coerceIn(0L, it.amount.coerceAtLeast(0L)) }
    val dashboardRemainingTotal = acceptedDashboardExpenses.sumOf {
        (it.amount.coerceAtLeast(0L) - it.paidAmount.coerceIn(0L, it.amount.coerceAtLeast(0L))).coerceAtLeast(0L)
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Navy,
            secondary = Teal,
            tertiary = Gold,
            background = Canvas,
            surface = Color.White,
            onPrimary = Color.White,
            onSurface = Ink
        )
    ) {
        CompositionLocalProvider(LocalSazehbanLanguage provides language, LocalLayoutDirection provides if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            if (projectToRemove != null) {
                val target = projectToRemove!!
                AlertDialog(
                    onDismissRequest = { projectToRemove = null },
                    title = { Text(tr("حذف پروژه از فهرست")) },
                    text = { Text(tr("پروژه از فهرست فعال خارج می‌شود، اما اطلاعات مالی و اسناد آن برای جلوگیری از حذف ناخواسته در حافظه باقی می‌ماند. برای حذف قطعی داده‌ها باید از بخش پشتیبان‌گیری و مدیریت اطلاعات اقدام شود.")) },
                    confirmButton = {
                        TextButton(onClick = {
                            if (target == project) {
                                projectMessage = "برای حذف از فهرست، ابتدا پروژه دیگری را فعال کنید."
                                projectToRemove = null
                            } else {
                                projectToRemove = null
                                projectRenameScope.launch {
                                    val archived = runCatching {
                                        withContext(Dispatchers.IO) {
                                            SazehbanDatabase.get(context).projects().archiveByNameForOrganization(
                                                LegacyProjectIndexMigration.ORGANIZATION_ID,
                                                target,
                                                System.currentTimeMillis()
                                            ) == 1
                                        }
                                    }.getOrElse { failure ->
                                        projectMessage = "خروج پروژه از فهرست انجام نشد: ${failure.message.orEmpty()}"
                                        false
                                    }
                                    if (archived) {
                                        projects.remove(target)
                                        projectMessage = "پروژه از فهرست فعال خارج شد؛ اطلاعات و اسناد آن در پایگاه داده حفظ شدند."
                                    } else if (projectMessage.isBlank()) {
                                        projectMessage = "پروژه در فهرست فعال پیدا نشد؛ اطلاعات آن حذف نشده است."
                                    }
                                }
                            }
                        }) { Text(tr("تأیید حذف از فهرست")) }
                    },
                    dismissButton = {
                        TextButton(onClick = { projectToRemove = null }) { Text(tr("انصراف")) }
                    }
                )
            }
            if (showMoreMenu) {
                AlertDialog(
                    onDismissRequest = { showMoreMenu = false },
                    title = { Text("بخش‌های بیشتر سازه‌بان", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            @Composable
                            fun MoreItem(label: String, action: () -> Unit) {
                                TextButton(
                                    onClick = { showMoreMenu = false; action() },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(label, modifier = Modifier.fillMaxWidth()) }
                            }
                            MoreItem("دفتر مالی و پرداخت‌ها") {
                                context.startActivity(Intent(context, FinanceActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("هزینه‌ها") { selectedTab = 2 }
                            MoreItem("قراردادهای پیمانکاران") { selectedTab = 3 }
                            MoreItem("مدیریت پیمانکاران") {
                                context.startActivity(Intent(context, ContractorDirectoryActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("خریدهای پروژه") {
                                context.startActivity(Intent(context, ProjectPurchasesActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("فروش‌های پروژه") {
                                context.startActivity(Intent(context, ProjectSalesActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("اسناد و مدارک") {
                                context.startActivity(Intent(context, DocumentsActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("تیم و عوامل پروژه") {
                                context.startActivity(Intent(context, ProjectTeamActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("برآورد هزینه ساخت") {
                                context.startActivity(Intent(context, BuildingEstimatorActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("اندازه‌گیری نقشه") {
                                context.startActivity(Intent(context, PlanMeasurementActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("استودیوی هوش مصنوعی") {
                                context.startActivity(Intent(context, UnifiedAiStudioActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("دانش و منابع هوشمند") {
                                context.startActivity(Intent(context, AiKnowledgeActivity::class.java).putExtra("project_name", project))
                            }
                            MoreItem("تنظیم اتصال هوش مصنوعی") {
                                context.startActivity(Intent(context, BackendConnectionActivity::class.java))
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showMoreMenu = false }) { Text("بستن") }
                    }
                )
            }
            Scaffold(
                containerColor = Canvas,
                bottomBar = {
                    NavigationBar(containerColor = Color.White, tonalElevation = 4.dp) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Text("⌂", style = MaterialTheme.typography.titleLarge) },
                            label = { Text(language.text("خانه", "الرئيسية", "Home")) }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Text("▦", style = MaterialTheme.typography.titleLarge) },
                            label = { Text(language.text("پروژه‌ها", "المشاريع", "Projects")) }
                        )
                        NavigationBarItem(
                            selected = false,
                            onClick = {
                                context.startActivity(
                                    Intent(context, UnifiedAiStudioActivity::class.java)
                                        .putExtra("project_name", project)
                                )
                            },
                            icon = { Text("✦", style = MaterialTheme.typography.titleLarge, color = Teal) },
                            label = { Text(language.text("دستیار", "المساعد", "Assistant")) }
                        )
                        NavigationBarItem(
                            selected = false,
                            onClick = {
                                context.startActivity(
                                    Intent(context, OperationsActivity::class.java)
                                        .putExtra("project_name", project)
                                )
                            },
                            icon = { Text("✓", style = MaterialTheme.typography.titleLarge) },
                            label = { Text(language.text("کارها", "المهام", "Tasks")) }
                        )
                        NavigationBarItem(
                            selected = showMoreMenu,
                            onClick = { showMoreMenu = true },
                            icon = { Text("•••", style = MaterialTheme.typography.titleLarge) },
                            label = { Text(language.text("بیشتر", "المزيد", "More")) }
                        )
                    }
                }
            ) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(
                                    Brush.linearGradient(listOf(Navy, Teal, Color(0xFF2C7772))),
                                    RoundedCornerShape(22.dp)
                                )
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        language.text("سازه‌بان", "سازه‌بان", "Sazehban"),
                                        color = Color.White,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        language.text("مدیریت یکپارچه ساخت‌وساز", "الإدارة المتكاملة للبناء", "Integrated Construction Management"),
                                        color = Color.White.copy(alpha = 0.86f),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Surface(
                                    color = Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    TextButton(
                                        onClick = {
                                            language = language.next()
                                            SazehbanLanguage.save(context, language)
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(language.nativeName, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.18f))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(tr("پروژه فعال"), color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
                                    Text(project, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                                Text(
                                    tr("نسخه ${BuildConfig.VERSION_NAME}"),
                                    color = Color.White.copy(alpha = 0.78f),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            when (selectedTab) {
                                1 -> language.text("مدیریت پروژه", "إدارة المشاريع", "Project Management")
                                2 -> language.text("ثبت و پیگیری هزینه‌ها", "تسجيل المصروفات ومتابعتها", "Expense Tracking")
                                3 -> language.text("قراردادهای پیمانکاران", "عقود المقاولين", "Contractor Contracts")
                                else -> language.text("نمای کلی", "نظرة عامة", "Overview")
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Ink
                        )
                    }
                    if (selectedTab == 0) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr("پروژه فعال"), color = Muted, style = MaterialTheme.typography.labelSmall)
                                        Text(project, color = Navy, fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleMedium)
                                    }
                                    OutlinedButton(onClick = {
                                        renameProjectName = project
                                        showRenameProjectDialog = true
                                    }) { Text(tr("✏️ تغییر نام")) }
                                }
                            }
                        }
                    }
                    if (selectedTab == 0) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricCard("پروژه‌های ثبت‌شده", formatter.format(projects.size), "🏢", Teal, Modifier.weight(1f))
                                MetricCard("تعداد هزینه‌ها", formatter.format(expenses.size), "🧾", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                            }
                        }
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("خلاصه مالی پروژه", color = Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        DashboardMoneyMetric("مجموع هزینه‌ها", "${formatAmountWithCommas(dashboardRegisteredTotal)}", MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                                        DashboardMoneyMetric(
                                            "پرداخت‌شده",
                                            if (financeDashboardRows == null) "…" else if (financeDashboardRows!!.isEmpty()) "ثبت نشده" else "${formatAmountWithCommas(dashboardPaidTotal)}",
                                            Teal,
                                            Modifier.weight(1f)
                                        )
                                        DashboardMoneyMetric(
                                            "مانده پرداخت",
                                            if (financeDashboardRows == null) "…" else if (financeDashboardRows!!.isEmpty()) "ثبت نشده" else "${formatAmountWithCommas(dashboardRemainingTotal)}",
                                            MaterialTheme.colorScheme.tertiary,
                                            Modifier.weight(1f)
                                        )
                                    }
                                    Text(
                                        if (financeDashboardRows.isNullOrEmpty())
                                            "پرداخت و مانده برای سوابق قدیمی تا زمان ثبت جزئیات تسویه در دفتر مالی قابل محاسبه نیست."
                                        else
                                            "مبالغ بر اساس هزینه‌های دفتر مالی همین پروژه محاسبه شده‌اند؛ هزینه‌های ردشده لحاظ نشده‌اند.",
                                        color = Muted,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                    Text("مبالغ به ریال", color = Muted, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                shape = RoundedCornerShape(20.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                            ) {
                                Column(Modifier.padding(18.dp)) {
                                    Text("پرونده و عملیات پروژه", fontWeight = FontWeight.Bold, color = Ink)
                                    Text("تمام مشخصات، واحدها، مالکین، گردش مالی و ابزارهای اجرایی پروژه از صفحه پرونده جامع قابل دسترسی است.", color = Muted, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        onClick = { context.startActivity(Intent(context, ProjectWorkspaceActivity::class.java).putExtra("project_name", project)) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Teal)
                                    ) { Text("بازکردن پرونده جامع پروژه") }
                                }
                            }
                        }
                    }
                    if (selectedTab == 1) {
                        item {
                            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(tr("مدیریت و انتخاب پروژه‌ها"), fontWeight = FontWeight.Bold, color = Navy, style = MaterialTheme.typography.titleLarge)
                                    Text(tr("پروژه فعال: $project"), color = Teal, fontWeight = FontWeight.SemiBold)
                                    Text("پرونده پایه فنی و ملکی", fontWeight = FontWeight.Bold, color = Navy)
                                    OutlinedTextField(value = newProjectName, onValueChange = { newProjectName = it; projectMessage = "" },
                                        label = { Text(tr("نام پروژه جدید")) }, placeholder = { Text(tr("مثلاً ساختمان مسکونی آفتاب")) },
                                        modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                                    OutlinedTextField(value = projectAddress, onValueChange = { projectAddress = it }, label = { Text("نشانی کامل پروژه") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                                    OutlinedButton(onClick={showProjectAdvancedFields=!showProjectAdvancedFields},modifier=Modifier.fillMaxWidth()) {
                                        Text(if(showProjectAdvancedFields) "بستن مشخصات تکمیلی پروژه" else "مشخصات تکمیلی پروژه · سند، مجوز، متراژ، واحدها و مالکین")
                                    }
                                    if(showProjectAdvancedFields) {
                                        OutlinedTextField(value = projectDeedNumber, onValueChange = { projectDeedNumber = it }, label = { Text("شماره سند / پلاک ثبتی") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                                        OutlinedTextField(value = projectPermitNumber, onValueChange = { projectPermitNumber = it }, label = { Text("شماره پروانه ساخت") }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = projectLandArea, onValueChange = { projectLandArea = it }, label = { Text("مساحت زمین (متر)") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                            OutlinedTextField(value = projectGrossArea, onValueChange = { projectGrossArea = it }, label = { Text("زیربنای کل (متر)") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                        }
                                        OutlinedTextField(value = projectNetArea, onValueChange = { projectNetArea = it }, label = { Text("زیربنای مفید (متر)") }, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = projectBuildings, onValueChange = { projectBuildings = it }, label = { Text("تعداد ساختمان") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = projectFloorsAbove, onValueChange = { projectFloorsAbove = it }, label = { Text("طبقات روی زمین") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = projectFloorsBelow, onValueChange = { projectFloorsBelow = it }, label = { Text("زیرزمین") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        }
                                        Text("تعداد واحدها بر اساس کاربری", fontWeight = FontWeight.SemiBold, color = Ink)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = projectResidentialUnits, onValueChange = { projectResidentialUnits = it }, label = { Text("مسکونی") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = projectCommercialUnits, onValueChange = { projectCommercialUnits = it }, label = { Text("تجاری") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = projectOfficeUnits, onValueChange = { projectOfficeUnits = it }, label = { Text("اداری") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = projectParking, onValueChange = { projectParking = it }, label = { Text("پارکینگ") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = projectStorage, onValueChange = { projectStorage = it }, label = { Text("انباری") }, modifier = Modifier.weight(1f), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        }
                                        OutlinedTextField(
                                            value = projectOwnersText,
                                            onValueChange = { projectOwnersText = it },
                                            label = { Text("مالکین و سهم هرکدام") },
                                            placeholder = { Text("هر مالک در یک خط: نام | سهم درصد | آورده به ریال\nمثال: علی رضایی | 60 | 5000000000") },
                                            modifier = Modifier.fillMaxWidth(),
                                            minLines = 3,
                                            shape = RoundedCornerShape(14.dp)
                                        )
    
                                    }
                                    Text("جمع سهم مالکین باید دقیقاً ۱۰۰٪ باشد. واحدها با شماره اولیه خودکار ساخته می‌شوند و بعداً قابل ویرایش خواهند بود.", color = Muted, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        enabled = !projectDetailsSaving,
                                        onClick = {
                                            val name = newProjectName.trim()
                                            val normalizedDigits = { raw: String -> raw.map { ch -> when (ch) {
                                                in '۰'..'۹' -> '0' + (ch - '۰')
                                                in '٠'..'٩' -> '0' + (ch - '٠')
                                                else -> ch
                                            } }.joinToString("").replace(",", "").replace("٬", "").trim() }
                                            fun decimal(raw: String): Double? = runCatching { java.math.BigDecimal(normalizedDigits(raw).replace("٫", ".")).toDouble() }.getOrNull()
                                            fun integer(raw: String): Int? = normalizedDigits(raw).toIntOrNull()
                                            val land = decimal(projectLandArea)
                                            val gross = decimal(projectGrossArea)
                                            val net = if (projectNetArea.isBlank()) 0.0 else decimal(projectNetArea)
                                            val buildings = integer(projectBuildings)
                                            val above = integer(projectFloorsAbove)
                                            val below = integer(projectFloorsBelow)
                                            val residential = integer(projectResidentialUnits)
                                            val commercial = integer(projectCommercialUnits)
                                            val office = integer(projectOfficeUnits)
                                            val parking = integer(projectParking)
                                            val storage = integer(projectStorage)
                                            val owners = projectOwnersText.lines().mapNotNull { line ->
                                                val parts = line.split("|").map { it.trim() }
                                                if (line.isBlank()) null else if (parts.size < 2) null else {
                                                    val share = decimal(parts[1])
                                                    val contribution = if (parts.size > 2 && parts[2].isNotBlank()) normalizedDigits(parts[2]).toLongOrNull() else 0L
                                                    if (parts[0].isBlank() || share == null || contribution == null) null
                                                    else Triple(parts[0], share, contribution)
                                                }
                                            }
                                            val totalUnits = (residential ?: -1) + (commercial ?: -1) + (office ?: -1)
                                            val shareTotal = owners.sumOf { it.second }
                                            val validationError = when {
                                                name.isBlank() -> "نام پروژه الزامی است."
                                                land == null || land <= 0.0 -> "مساحت زمین باید عددی بزرگ‌تر از صفر باشد."
                                                gross == null || gross <= 0.0 -> "زیربنای کل باید عددی بزرگ‌تر از صفر باشد."
                                                net == null || net < 0.0 || net > gross -> "زیربنای مفید نامعتبر است یا از زیربنای کل بیشتر است."
                                                buildings == null || buildings <= 0 -> "تعداد ساختمان نامعتبر است."
                                                above == null || above < 0 || below == null || below < 0 || above + below == 0 -> "تعداد طبقات نامعتبر است."
                                                residential == null || commercial == null || office == null || parking == null || storage == null || listOf(residential, commercial, office, parking, storage).any { it < 0 } -> "تعداد واحدها، پارکینگ یا انباری نامعتبر است."
                                                owners.isEmpty() || owners.size != projectOwnersText.lines().count { it.isNotBlank() } -> "اطلاعات مالکین ناقص است؛ قالب هر خط: نام | سهم درصد | آورده ریال"
                                                owners.any { it.second <= 0.0 || it.second > 100.0 || it.third < 0L } -> "سهم هر مالک باید بیشتر از صفر و حداکثر ۱۰۰ درصد باشد و آورده نمی‌تواند منفی باشد."
                                                kotlin.math.abs(shareTotal - 100.0) > 0.0001 -> "مجموع سهم مالکین باید دقیقاً ۱۰۰ درصد باشد."
                                                owners.sumOf { (it.second * 100.0).roundToInt() } != 10000 -> "سهم‌ها پس از تبدیل به واحد دقیق درصدی باید جمعاً ۱۰۰٫۰۰ درصد باشند."
                                                totalUnits > 1000 -> "تعداد واحدها بیش از حد مجاز است."
                                                else -> null
                                            }
                                            if (validationError != null) {
                                                showProjectAdvancedFields = true
                                                projectMessage = validationError
                                            } else {
                                                projectDetailsSaving = true
                                                projectRenameScope.launch {
                                                    try {
                                                        val now = System.currentTimeMillis()
                                                        val organizationId = "local-default-organization"
                                                        val projectId = java.security.MessageDigest.getInstance("SHA-256")
                                                            .digest(name.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                                                            .take(16).joinToString("") { "%02x".format(it) }
                                                        withContext(Dispatchers.IO) {
                                                            val database = SazehbanDatabase.get(context)
                                                            database.withTransaction {
                                                                val existingProject = database.projects().activeProjects(organizationId)
                                                                    .firstOrNull { it.name.equals(name, ignoreCase = true) }
                                                                check(existingProject == null) {
                                                                    "این نام قبلاً در پایگاه داده ثبت شده است؛ برای تکمیل پرونده همان پروژه را از فهرست انتخاب کنید."
                                                                }
                                                                database.projects().insert(ir.sazehban.app.data.LocalProjectEntity(projectId, organizationId, name, now, now))
                                                                database.projectProfiles().saveProfile(ir.sazehban.app.data.ProjectProfileEntity(
                                                                    projectId = projectId,
                                                                    organizationId = organizationId,
                                                                    address = projectAddress.trim(),
                                                                    deedNumber = projectDeedNumber.trim(),
                                                                    permitNumber = projectPermitNumber.trim(),
                                                                    projectType = when {
                                                                        (commercial ?: 0) > 0 && (residential ?: 0) > 0 -> "MIXED"
                                                                        (commercial ?: 0) > 0 -> "COMMERCIAL"
                                                                        (office ?: 0) > 0 -> "OFFICE"
                                                                        else -> "RESIDENTIAL"
                                                                    },
                                                                    landAreaSqm = land!!,
                                                                    grossFloorAreaSqm = gross!!,
                                                                    netAreaSqm = net!!,
                                                                    buildingCount = buildings!!,
                                                                    floorsAbove = above!!,
                                                                    floorsBelow = below!!,
                                                                    residentialUnitCount = residential!!,
                                                                    commercialUnitCount = commercial!!,
                                                                    officeUnitCount = office!!,
                                                                    parkingCount = parking!!,
                                                                    storageCount = storage!!,
                                                                    updatedAt = now
                                                                ))
                                                                database.projectProfiles().insertOwners(owners.map { owner ->
                                                                    ir.sazehban.app.data.ProjectOwnerEntity(
                                                                        id = java.util.UUID.randomUUID().toString(),
                                                                        organizationId = organizationId,
                                                                        projectId = projectId,
                                                                        name = owner.first,
                                                                        normalizedName = SazehbanSearch.normalize(owner.first),
                                                                        shareBasisPoints = (owner.second * 100.0).roundToInt(),
                                                                        contributionAmountRial = owner.third,
                                                                        createdAt = now,
                                                                        updatedAt = now
                                                                    )
                                                                })
                                                                val floorNumbers = (-below!!..above!!).toList()
                                                                val unitRows = mutableListOf<ir.sazehban.app.data.ProjectUnitEntity>()
                                                                fun addUnits(count: Int, prefix: String, useType: String) {
                                                                    repeat(count) { index ->
                                                                        val number = "$prefix-${(index + 1).toString().padStart(3, '0')}"
                                                                        unitRows.add(ir.sazehban.app.data.ProjectUnitEntity(
                                                                            id = java.util.UUID.randomUUID().toString(),
                                                                            organizationId = organizationId,
                                                                            projectId = projectId,
                                                                            buildingNumber = (index % buildings!!).plus(1),
                                                                            unitNumber = number,
                                                                            floorNumber = floorNumbers[(index / buildings!!) % floorNumbers.size],
                                                                            useType = useType,
                                                                            createdAt = now,
                                                                            updatedAt = now
                                                                        ))
                                                                    }
                                                                }
                                                                addUnits(residential!!, "M", "RESIDENTIAL")
                                                                addUnits(commercial!!, "T", "COMMERCIAL")
                                                                addUnits(office!!, "A", "OFFICE")
                                                                if (unitRows.isNotEmpty()) database.projectProfiles().insertUnits(unitRows)
                                                            }
                                                            val savedProject = database.projects().findByIdForOrganization(projectId, organizationId)
                                                            check(savedProject != null) { "رکورد اصلی پروژه پس از ذخیره در پایگاه داده پیدا نشد." }
                                                            check(database.projectProfiles().profile(organizationId, projectId) != null) {
                                                                "مشخصات فنی پروژه در پایگاه داده تأیید نشد."
                                                            }
                                                            check(database.projectProfiles().owners(organizationId, projectId).size == owners.size) {
                                                                "اطلاعات مالکین به‌طور کامل ذخیره نشد."
                                                            }
                                                            check(database.projectProfiles().units(organizationId, projectId).size == totalUnits) {
                                                                "تعداد واحدهای ذخیره‌شده با تعداد مورد انتظار برابر نیست."
                                                            }
                                                        }
                                                        if (!projects.any { it.equals(name, ignoreCase = true) }) projects.add(name)
                                                        project = name
                                                        persistProjects()
                                                        newProjectName = ""
                                                        showProjectAdvancedFields = false
                                                        projectMessage = "پرونده پروژه، مالکین و ${totalUnits} واحد اولیه با موفقیت ذخیره شد."
                                                        context.startActivity(Intent(context, ProjectWorkspaceActivity::class.java).putExtra("project_name", name))
                                                    } catch (error: Exception) {
                                                        projectMessage = "ذخیره پروژه انجام نشد: ${error.message ?: "خطای پایگاه داده"}"
                                                    } finally {
                                                        projectDetailsSaving = false
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                                    ) { Text(if (projectDetailsSaving) "در حال ذخیره پرونده..." else "＋ ثبت کامل پروژه و ایجاد واحدها") }
                                    if (projectMessage.isNotBlank()) Text(
                                        projectMessage,
                                        color = if (projectMessage.startsWith("ذخیره پروژه انجام نشد:")) Color(0xFFB3261E) else Teal,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    HorizontalDivider()
                                    Text(tr("فهرست پروژه‌های ذخیره‌شده (${projects.size})"), fontWeight = FontWeight.Bold, color = Ink)
                                    OutlinedTextField(projectSearch,{projectSearch=it},label={Text(tr("جست‌وجوی نام پروژه"))},modifier=Modifier.fillMaxWidth(),singleLine=true,trailingIcon={if(projectSearch.isNotBlank()) TextButton(onClick={projectSearch=""}){Text("پاک")}})
                                    projects.filter { SazehbanSearch.matches(it, projectSearch) }.forEach { savedProject ->
                                        Card(colors = CardDefaults.cardColors(containerColor = if (savedProject == project) MaterialTheme.colorScheme.primaryContainer else Canvas),
                                            shape = RoundedCornerShape(14.dp)) {
                                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Text(savedProject, fontWeight = FontWeight.SemiBold, color = Navy)
                                                    if (savedProject == project) Text(tr("پروژه فعال"), color = Teal, style = MaterialTheme.typography.labelSmall)
                                                }
                                                TextButton(onClick = { projectToRemove = savedProject }) { Text(tr("حذف")) }
                                                TextButton(onClick = {
                                                    project = savedProject
                                                    persistProjects()
                                                    val scopedExpenses = prefs.getString(projectDataKey("expenses", savedProject), null)
                                                    val scopedContracts = prefs.getString(projectDataKey("contractor_contracts", savedProject), null)
                                                    expenses.clear()
                                                    try {
                                                        val data = JSONArray(scopedExpenses ?: "[]")
                                                        for (i in 0 until data.length()) { val item = data.getJSONObject(i); expenses.add(Expense(item.optString("title"), item.optLong("amount"), item.optString("project"), item.optString("recordedBy"))) }
                                                    } catch (_: Exception) { }
                                                    contracts.clear()
                                                    try {
                                                        val data = JSONArray(scopedContracts ?: "[]")
                                                        for (i in 0 until data.length()) { val o = data.getJSONObject(i); contracts.add(ContractorContract(number=o.optString("number"), date=o.optString("date"), employer=o.optString("employer"), employerId=o.optString("employerId"), employerPhone=o.optString("employerPhone"), contractor=o.optString("contractor"), contractorId=o.optString("contractorId"), contractorPhone=o.optString("contractorPhone"), subject=o.optString("subject"), projectAddress=o.optString("projectAddress"), amount=o.optString("amount"), advance=o.optString("advance"), startDate=o.optString("startDate"), endDate=o.optString("endDate"), workDescription=o.optString("workDescription"), materials=o.optString("materials"), paymentSchedule=o.optString("paymentSchedule"), delayPenalty=o.optString("delayPenalty"), warranty=o.optString("warranty"), insuranceSafety=o.optString("insuranceSafety"), disputeResolution=o.optString("disputeResolution"))) }
                                                    } catch (_: Exception) { }
                                                    projectMessage = "پروژه «$savedProject» انتخاب شد؛ پرونده جامع در حال بازشدن است."
                                                    context.startActivity(Intent(context, ProjectWorkspaceActivity::class.java).putExtra("project_name", savedProject))
                                                }) { Text(if (savedProject == project) tr("بازکردن پرونده") else tr("انتخاب و بازکردن")) }
                                            }
                                        }
                                    }
                                    HorizontalDivider()
                                    Text("واحدهای پروژه فعال: " + projectUnits.size, fontWeight = FontWeight.Bold, color = Navy)
                                    projectUnits.forEach { unit ->
                                        Card(colors = CardDefaults.cardColors(containerColor = Canvas), shape = RoundedCornerShape(12.dp)) {
                                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("واحد " + unit.unitNumber, fontWeight = FontWeight.SemiBold, color = Ink)
                                                    Text("ساختمان " + unit.buildingNumber + " | طبقه " + unit.floorNumber + " | " + unit.useType, color = Muted, style = MaterialTheme.typography.bodySmall)
                                                    Text(if (unit.areaSqm > 0.0) "متراژ: " + unit.areaSqm + " مترمربع" else "متراژ ثبت نشده", color = Muted, style = MaterialTheme.typography.bodySmall)
                                                }
                                                TextButton(onClick = {
                                                    selectedUnit = unit
                                                    ownerMenuExpanded = false
                                                    projectRenameScope.launch {
                                                        val projectId = java.security.MessageDigest.getInstance("SHA-256")
                                                            .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                                                            .take(16).joinToString("") { "%02x".format(it) }
                                                        val dao = SazehbanDatabase.get(context).projectProfiles()
                                                        val savedAllocations = withContext(Dispatchers.IO) {
                                                            dao.unitOwners("local-default-organization", projectId, unit.id)
                                                        }
                                                        val loadedOwners = withContext(Dispatchers.IO) {
                                                            val activeOwners = dao.owners("local-default-organization", projectId)
                                                            val linkedArchivedOwners = savedAllocations.mapNotNull { allocation ->
                                                                dao.ownerForProject("local-default-organization", projectId, allocation.ownerId)
                                                                    ?.takeIf { it.archived }
                                                            }
                                                            (activeOwners + linkedArchivedOwners).distinctBy { it.id }
                                                        }
                                                        projectOwners = loadedOwners
                                                        unitOwnerShares = if (savedAllocations.isNotEmpty()) {
                                                            savedAllocations.associate { it.ownerId to String.format(Locale.US, "%.2f", it.shareBasisPoints / 100.0) }
                                                        } else {
                                                            unit.ownerId?.let { mapOf(it to "100.00") } ?: emptyMap()
                                                        }
                                                    }
                                                    unitBuilding = unit.buildingNumber.toString()
                                                    unitNumber = unit.unitNumber
                                                    unitFloor = unit.floorNumber.toString()
                                                    unitUseType = unit.useType
                                                    unitArea = if (unit.areaSqm > 0.0) unit.areaSqm.toString() else ""
                                                    unitParking = unit.parkingNumber.orEmpty()
                                                    unitStorage = unit.storageNumber.orEmpty()
                                                    unitOwnerId = unit.ownerId.orEmpty()
                                                    unitSaleStatus = unit.saleStatus
                                                    unitSalePrice = if (unit.salePriceRial > 0L) unit.salePriceRial.toString() else ""
                                                    unitNotes = unit.notes
                                                    unitMessage = ""
                                                }) { Text("ویرایش") }
                                            }
                                        }
                                    }
                                    Text("ویرایش واحدها فقط اطلاعات همان پروژه را تغییر می‌دهد؛ سوابق مالی و اسناد مستقل حفظ می‌شوند.",
                                        color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (selectedTab == 2) {
                        item {
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                            ) {
                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(tr("ثبت هزینه جدید"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
                                    OutlinedTextField(
                                        value = title,
                                        onValueChange = { title = it; error = "" },
                                        label = { Text(tr("شرح هزینه")) },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    Text(tr("پروژه فعال: $project"), color = Teal, fontWeight = FontWeight.SemiBold)
                                    OutlinedTextField(
                                        value = expenseRecorder,
                                        onValueChange = { expenseRecorder = it },
                                        label = { Text(tr("نام ثبت‌کننده (اجباری)")) },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    OutlinedTextField(
                                        value = amount,
                                        onValueChange = { amount = SazehbanFormat.normalizeDigits(it); error = "" },
                                        label = { Text(tr("مبلغ به ریال")) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        enabled = expenseStorageReady && !isSavingExpense,
                                        onClick = {
                                            val value = SazehbanFormat.parseRial(amount)
                                            val activeProjectName = project.trim()
                                            if (title.isBlank() || expenseRecorder.isBlank() || activeProjectName.isBlank() || value == null || value <= 0L) {
                                                error = "نام ثبت‌کننده، پروژه، شرح و مبلغ معتبر را وارد کنید."
                                            } else if (!expenseStorageReady || isSavingExpense) {
                                                error = "پایگاه داده هزینه‌ها هنوز آماده نیست؛ پس از تکمیل بارگذاری دوباره تلاش کنید."
                                            } else {
                                                isSavingExpense = true
                                                projectRenameScope.launch {
                                                    val saved = runCatching {
                                                        withContext(Dispatchers.IO) {
                                                            LegacyExpenseMigration.saveNewExpense(
                                                                database = SazehbanDatabase.get(context),
                                                                organizationId = LegacyProjectIndexMigration.ORGANIZATION_ID,
                                                                projectName = activeProjectName,
                                                                title = title.trim(),
                                                                amountRial = value,
                                                                recordedBy = expenseRecorder.trim()
                                                            )
                                                        }
                                                    }
                                                    saved.onSuccess { row ->
                                                        expenses.add(0, Expense(row.title, row.amount, activeProjectName, row.employeeName))
                                                        financeDashboardRows = (financeDashboardRows.orEmpty().filterNot { it.id == row.id } + row)
                                                            .sortedByDescending { it.createdAt }
                                                        saveExpenses(prefs, expenses, activeProjectName)
                                                        title = ""
                                                        amount = ""
                                                        expenseRecorder = ""
                                                        error = ""
                                                    }.onFailure { failure ->
                                                        error = "ثبت هزینه در پایگاه داده انجام نشد: ${failure.message.orEmpty()}"
                                                    }
                                                    isSavingExpense = false
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                                    ) { Text(if (isSavingExpense) tr("در حال ثبت…") else tr("ذخیره هزینه")) }
                                }
                            }
                        }
                    }

                    if (selectedTab == 3) {
                        item {
                            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(tr("تنظیم قرارداد پیمانکار"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Navy)
                                    Text(tr("فرم عمومی قرارداد پیمانکاری؛ موارد ستاره‌دار برای ثبت اولیه ضروری‌اند."), color = Muted, style = MaterialTheme.typography.bodySmall)
                                    ContractInput("شماره قرارداد", contractDraft.number) { contractDraft = contractDraft.copy(number = it) }
                                    ContractInput("تاریخ تنظیم", contractDraft.date) { contractDraft = contractDraft.copy(date = it) }
                                    Text(tr("۱. مشخصات طرفین"), fontWeight = FontWeight.Bold, color = Teal)
                                    ContractInput("نام و مشخصات کارفرما *", contractDraft.employer) { contractDraft = contractDraft.copy(employer = it) }
                                    ContractInput("کد ملی / شناسه ملی کارفرما", contractDraft.employerId) { contractDraft = contractDraft.copy(employerId = it) }
                                    ContractInput("تلفن کارفرما", contractDraft.employerPhone) { contractDraft = contractDraft.copy(employerPhone = it) }
                                    ContractInput("نام و مشخصات پیمانکار *", contractDraft.contractor) { contractDraft = contractDraft.copy(contractor = it) }
                                    ContractInput("کد ملی / شناسه ملی پیمانکار", contractDraft.contractorId) { contractDraft = contractDraft.copy(contractorId = it) }
                                    ContractInput("تلفن پیمانکار", contractDraft.contractorPhone) { contractDraft = contractDraft.copy(contractorPhone = it) }
                                    HorizontalDivider()
                                    Text(tr("۲. موضوع و مبلغ قرارداد"), fontWeight = FontWeight.Bold, color = Teal)
                                    ContractInput("موضوع قرارداد *", contractDraft.subject) { contractDraft = contractDraft.copy(subject = it) }
                                    ContractInput("نشانی و محل اجرای کار", contractDraft.projectAddress) { contractDraft = contractDraft.copy(projectAddress = it) }
                                    ContractInput("مبلغ کل قرارداد (ریال) *", contractDraft.amount) { contractDraft = contractDraft.copy(amount = it) }
                                    ContractInput("مبلغ پیش‌پرداخت", contractDraft.advance) { contractDraft = contractDraft.copy(advance = it) }
                                    ContractInput("تاریخ شروع", contractDraft.startDate) { contractDraft = contractDraft.copy(startDate = it) }
                                    ContractInput("تاریخ پایان / مدت اجرا", contractDraft.endDate) { contractDraft = contractDraft.copy(endDate = it) }
                                    HorizontalDivider()
                                    Text(tr("۳. شرح فنی و تعهدات"), fontWeight = FontWeight.Bold, color = Teal)
                                    ContractInput("شرح دقیق عملیات، مقدار و کیفیت کار", contractDraft.workDescription, true) { contractDraft = contractDraft.copy(workDescription = it) }
                                    ContractInput("وضعیت تأمین مصالح و ابزار", contractDraft.materials, true) { contractDraft = contractDraft.copy(materials = it) }
                                    ContractInput("مراحل پرداخت و صورت‌وضعیت‌ها", contractDraft.paymentSchedule, true) { contractDraft = contractDraft.copy(paymentSchedule = it) }
                                    ContractInput("وجه التزام تأخیر و شرایط تمدید", contractDraft.delayPenalty, true) { contractDraft = contractDraft.copy(delayPenalty = it) }
                                    ContractInput("تضمین کیفیت، رفع نقص و دوره ضمانت", contractDraft.warranty, true) { contractDraft = contractDraft.copy(warranty = it) }
                                    ContractInput("بیمه، ایمنی، حوادث و مسئولیت نیروی انسانی", contractDraft.insuranceSafety, true) { contractDraft = contractDraft.copy(insuranceSafety = it) }
                                    ContractInput("فسخ، تحویل کار و حل اختلاف", contractDraft.disputeResolution, true) { contractDraft = contractDraft.copy(disputeResolution = it) }
                                    if (contractMessage.isNotBlank()) Text(contractMessage, color = Teal, style = MaterialTheme.typography.bodySmall)
                                    Button(
                                        onClick = {
                                            if (contractDraft.employer.isBlank() || contractDraft.contractor.isBlank() ||
                                                contractDraft.subject.isBlank() || contractDraft.amount.isBlank()) {
                                                contractMessage = "لطفاً مشخصات کارفرما، پیمانکار، موضوع و مبلغ را تکمیل کنید."
                                            } else {
                                                val saved = contractDraft.copy(
                                                    number = contractDraft.number.ifBlank { "SR-" + (contracts.size + 1).toString().padStart(4, '0') },
                                                    date = contractDraft.date.ifBlank { SimpleDateFormat("yyyy/MM/dd", Locale.forLanguageTag("fa-IR")).format(Date()) }
                                                )
                                                contracts.add(0, saved)
                                                saveContracts(prefs, contracts, project)
                                                contractDraft = ContractorContract()
                                                contractMessage = "قرارداد ذخیره شد. برای نسخه چاپی، دکمه چاپ را بزنید."
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Navy)
                                    ) { Text(tr("ذخیره قرارداد")) }
                                }
                            }
                        }
                        item {
                            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(tr("قراردادهای ذخیره‌شده (") + contracts.size + ")", fontWeight = FontWeight.Bold, color = Ink)
                                    if (contracts.isEmpty()) {
                                        Text(tr("هنوز قراردادی ثبت نشده است."), color = Muted)
                                    } else {
                                        contracts.forEach { contract ->
                                            Card(colors = CardDefaults.cardColors(containerColor = Canvas)) {
                                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    Text(contract.subject, fontWeight = FontWeight.Bold, color = Navy)
                                                    Text(tr("شماره: ") + contract.number + "  |  پیمانکار: " + contract.contractor, color = Muted, style = MaterialTheme.typography.bodySmall)
                                                    Text(tr("مبلغ: ") + contract.amount + " ریال", color = Teal, fontWeight = FontWeight.SemiBold)
                                                    OutlinedButton(onClick = { printContract(context, contract) }, modifier = Modifier.fillMaxWidth()) {
                                                        Text(tr("چاپ قرارداد / ذخیره PDF"))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(tr("درباره سازه‌بان"), fontWeight = FontWeight.Bold, color = Navy)
                                    Text(tr("تیم سازنده: گروه فنی و مهندسی رایکا"), color = Ink)
                                    Text(tr("با کمک هوش مصنوعی ChatGPT"), color = Ink)
                                    Text(tr("نسخه " + BuildConfig.VERSION_NAME + " | ساخت " + BuildConfig.VERSION_CODE + " | مبنای فرم: قرارداد عمومی پیمانکاری با توجه به چارچوب حقوقی ایران"), color = Muted, style = MaterialTheme.typography.bodySmall)
                                    Text(tr("این فرم نمونه است و جایگزین بررسی و تنظیم حقوقی قرارداد متناسب با پروژه، قوانین کار، بیمه و مالیات نیست."), color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    if (selectedTab != 3) {
                    item {
                        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text(tr("گزارش‌گیری و پشتیبان‌گیری"), fontWeight = FontWeight.Bold, color = Ink)
                                Text(
                                    tr("هشدار حریم خصوصی: فایل JSON رمزگذاری نشده و فقط شامل هزینه‌های پروژه انتخاب‌شده و اطلاعات قراردادها، پروژه‌های عملیاتی، کارکنان، حضور و چک‌هاست؛ اسناد پیوست، مکالمات، مدل‌های هوش مصنوعی و کل پایگاه‌داده را شامل نمی‌شود. آن را فقط در محل امن ذخیره کنید و بدون مجوز در اختیار دیگران نگذارید."),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                OutlinedButton(onClick = { pdfLauncher.launch("gozaresh-sazehban.pdf") }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("دریافت گزارش PDF و چاپ"))
                                }
                                OutlinedButton(onClick = { csvLauncher.launch("hazinehaye-sazehban.csv") }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("خروجی اکسل (CSV)"))
                                }
                                OutlinedButton(onClick = { backupLauncher.launch("backup-sazehban.json") }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("تهیه نسخه پشتیبان"))
                                }
                                OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "text/json")) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("بازیابی نسخه پشتیبان"))
                                }
                            }
                        }
                    }
                    }
                    if (selectedTab != 3) {
                    item {
                        Text(
                            if (selectedTab == 2) "سوابق هزینه" else "آخرین هزینه‌ها",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Ink
                        )
                    }
                    item {
                        OutlinedTextField(expenseSearch,{expenseSearch=it},label={Text(tr("جست‌وجوی هزینه با شرح، نام ثبت‌کننده، مبلغ یا پروژه"))},modifier=Modifier.fillMaxWidth(),singleLine=true,trailingIcon={if(expenseSearch.isNotBlank()) TextButton(onClick={expenseSearch=""}){Text("پاک")}})
                    }
                    val visibleExpenses = expenses.filter { SazehbanSearch.matchesAny(expenseSearch,it.title,it.amount.toString(),it.project,it.recordedBy) }
                    if (visibleExpenses.isEmpty()) {
                        item {
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Text(tr("هنوز هزینه‌ای ثبت نشده است."), modifier = Modifier.fillMaxWidth().padding(18.dp), color = Muted)
                            }
                        }
                    } else {
                        items(visibleExpenses.take(if (selectedTab == 0) 3 else visibleExpenses.size)) { expense ->
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(tr("🧾"), style = MaterialTheme.typography.titleLarge)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(expense.title, fontWeight = FontWeight.SemiBold, color = Ink)
                                        Text(expense.project, color = Muted, style = MaterialTheme.typography.bodySmall)
                                        Text(tr("ثبت‌کننده: ")+expense.recordedBy, color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(formatAmountWithCommas(expense.amount), color = Teal, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "نسخه " + BuildConfig.VERSION_NAME + " | ساخت " + BuildConfig.VERSION_CODE + " آزمایشی: اطلاعات این نسخه روی همین گوشی ذخیره می‌شود؛ همگام‌سازی ابری و چندسازمانی هنوز فعال نیست.",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    }
                }
            }
        }
    }
        if (selectedUnit != null) {
            AlertDialog(
                onDismissRequest = { if (!unitSaving) selectedUnit = null },
                title = { Text("ویرایش واحد " + selectedUnit?.unitNumber.orEmpty()) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.heightIn(max = 520.dp)) {
                        OutlinedTextField(unitNumber, { unitNumber = it }, label = { Text("شماره واحد") }, singleLine = true)
                        OutlinedTextField(unitBuilding, { unitBuilding = it }, label = { Text("شماره ساختمان") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(unitFloor, { unitFloor = it }, label = { Text("طبقه") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(unitArea, { unitArea = it }, label = { Text("متراژ مترمربع") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(unitUseType, { unitUseType = it.trim().uppercase(Locale.ROOT) }, label = { Text("کاربری: RESIDENTIAL / COMMERCIAL / OFFICE / OTHER") }, singleLine = true)
                        OutlinedTextField(unitParking, { unitParking = it }, label = { Text("شماره پارکینگ") }, singleLine = true)
                        OutlinedTextField(unitStorage, { unitStorage = it }, label = { Text("شماره انباری") }, singleLine = true)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("مالکان این واحد", style = MaterialTheme.typography.labelLarge)
                            Text("برای مالکیت مشاع، چند مالک را انتخاب و سهم هرکدام را به درصد وارد کنید. مجموع باید دقیقاً ۱۰۰٪ باشد.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            if (projectOwners.isEmpty()) {
                                Text("برای این پروژه مالک فعالی ثبت نشده است.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            } else {
                                projectOwners.forEach { owner ->
                                    val selected = unitOwnerShares.containsKey(owner.id)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Checkbox(
                                            checked = selected,
                                            onCheckedChange = { checked ->
                                                unitOwnerShares = if (checked) unitOwnerShares + (owner.id to "") else unitOwnerShares - owner.id
                                            }
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(owner.name, style = MaterialTheme.typography.bodyMedium)
                                            if (selected) {
                                                OutlinedTextField(
                                                    value = unitOwnerShares[owner.id].orEmpty(),
                                                    onValueChange = { value -> unitOwnerShares = unitOwnerShares + (owner.id to value) },
                                                    label = { Text("سهم درصدی") },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedTextField(unitSaleStatus, { unitSaleStatus = it.trim().uppercase(Locale.ROOT) }, label = { Text("وضعیت: UNASSIGNED / AVAILABLE / RESERVED / SOLD / NOT_FOR_SALE") }, singleLine = true)
                        OutlinedTextField(unitSalePrice, { unitSalePrice = it }, label = { Text("قیمت فروش به ریال") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(unitNotes, { unitNotes = it }, label = { Text("توضیحات") }, minLines = 2)
                        if (unitMessage.isNotBlank()) Text(unitMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(enabled = !unitSaving, onClick = {
                        val target = selectedUnit ?: return@TextButton
                        val building = unitBuilding.toIntOrNull()
                        val floor = unitFloor.toIntOrNull()
                        val area = runCatching { java.math.BigDecimal(normalizeDigits(unitArea).replace("٫", ".")).toDouble() }.getOrNull()
                        val normalizedPrice = normalizeDigits(unitSalePrice).replace(",", "").replace("٬", "").trim()
                        val price = if (normalizedPrice.isBlank()) 0L else normalizedPrice.toLongOrNull() ?: -1L
                        val validTypes = setOf("RESIDENTIAL", "COMMERCIAL", "OFFICE", "OTHER")
                        val validStatuses = setOf("UNASSIGNED", "AVAILABLE", "RESERVED", "SOLD", "NOT_FOR_SALE")
                        when {
                            unitNumber.isBlank() -> unitMessage = "شماره واحد الزامی است."
                            building == null || building <= 0 || floor == null -> unitMessage = "شماره ساختمان و طبقه معتبر وارد کنید."
                            area == null || area < 0.0 || !area.isFinite() -> unitMessage = "متراژ باید عدد معتبر و غیرمنفی باشد."
                            unitUseType !in validTypes -> unitMessage = "کاربری نامعتبر است."
                            unitSaleStatus !in validStatuses -> unitMessage = "وضعیت فروش نامعتبر است."
                            price < 0L -> unitMessage = "قیمت فروش نامعتبر است."
                            projectUnits.any { it.id != target.id && it.buildingNumber == building && it.unitNumber.equals(unitNumber.trim(), true) } -> unitMessage = "این شماره واحد در همین ساختمان تکراری است."
                            else -> {
                                unitSaving = true
                                projectRenameScope.launch {
                                    try {
                                        val projectId = java.security.MessageDigest.getInstance("SHA-256")
                                            .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
                                            .take(16).joinToString("") { "%02x".format(it) }
                                        withContext(Dispatchers.IO) {
                                            val profileDao = SazehbanDatabase.get(context).projectProfiles()
                                            val now = System.currentTimeMillis()
                                            val allocations = unitOwnerShares.map { (ownerId, rawPercent) ->
                                                val basisPoints = ir.sazehban.app.data.percentTextToBasisPoints(rawPercent)
                                                require(basisPoints > 0) { "سهم هر مالک باید بیشتر از صفر باشد." }
                                                ir.sazehban.app.data.ProjectUnitOwnerEntity(
                                                    id = java.util.UUID.randomUUID().toString(),
                                                    organizationId = "local-default-organization",
                                                    projectId = projectId,
                                                    unitId = target.id,
                                                    ownerId = ownerId,
                                                    shareBasisPoints = basisPoints,
                                                    createdAt = now,
                                                    updatedAt = now
                                                )
                                            }
                                            val changed = profileDao.updateUnitWithOwners(
                                                "local-default-organization", projectId, target.id, building!!,
                                                unitNumber.trim(), floor!!, unitUseType, area!!,
                                                unitParking.trim().ifBlank { null }, unitStorage.trim().ifBlank { null },
                                                unitSaleStatus, price, unitNotes.trim(), now, allocations
                                            )
                                            check(changed == 1) { "واحد پیدا نشد یا بایگانی شده است." }
                                        }
                                        projectUnits = withContext(Dispatchers.IO) {
                                            SazehbanDatabase.get(context).projectProfiles().units("local-default-organization", projectId)
                                        }
                                        selectedUnit = null
                                        projectMessage = "مشخصات واحد با موفقیت ذخیره شد."
                                    } catch (e: Exception) {
                                        unitMessage = e.message ?: "ذخیره واحد ناموفق بود."
                                    } finally { unitSaving = false }
                                }
                            }
                        }
                    }) { Text(if (unitSaving) "در حال ذخیره..." else "ذخیره تغییرات") }
                },
                dismissButton = { TextButton(enabled = !unitSaving, onClick = { selectedUnit = null }) { Text("انصراف") } }
            )
        }
        if (showRenameProjectDialog) {
            AlertDialog(
                onDismissRequest = { showRenameProjectDialog = false },
                title = { Text(tr("تغییر نام پروژه")) },
                text = {
                    OutlinedTextField(
                        value = renameProjectName,
                        onValueChange = { renameProjectName = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(tr("نام جدید پروژه")) }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        renameActiveProject(renameProjectName)
                        showRenameProjectDialog = false
                    }) { Text(tr("ذخیره تغییرات")) }
                },
                dismissButton = {
                    TextButton(onClick = { showRenameProjectDialog = false }) { Text(tr("انصراف")) }
                }
            )
        }

}

@Composable
private fun ContractInput(label: String, value: String, multiline: Boolean = false, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(tr(label)) },
        modifier = Modifier.fillMaxWidth(),
        minLines = if (multiline) 3 else 1,
        maxLines = if (multiline) 5 else 1,
        shape = RoundedCornerShape(12.dp)
    )
}

@Composable
private fun DashboardMoneyMetric(title: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Text(
            value,
            color = accent,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 2
        )
    }
}

@Composable
private fun MetricCard(title: String, value: String, icon: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(icon, style = MaterialTheme.typography.titleLarge)
            Text(tr(title), color = Muted, style = MaterialTheme.typography.bodySmall)
            Text(value, color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
        }
    }
}


private fun saveContracts(prefs: android.content.SharedPreferences, contracts: List<ContractorContract>, project: String) {
    val array = JSONArray()
    contracts.forEach { c ->
        array.put(JSONObject()
            .put("number", c.number).put("date", c.date)
            .put("employer", c.employer).put("employerId", c.employerId).put("employerPhone", c.employerPhone)
            .put("contractor", c.contractor).put("contractorId", c.contractorId).put("contractorPhone", c.contractorPhone)
            .put("subject", c.subject).put("projectAddress", c.projectAddress)
            .put("amount", c.amount).put("advance", c.advance)
            .put("startDate", c.startDate).put("endDate", c.endDate)
            .put("workDescription", c.workDescription).put("materials", c.materials)
            .put("paymentSchedule", c.paymentSchedule).put("delayPenalty", c.delayPenalty)
            .put("warranty", c.warranty).put("insuranceSafety", c.insuranceSafety)
            .put("disputeResolution", c.disputeResolution))
    }
    prefs.edit().putString(projectDataKey("contractor_contracts", project), array.toString()).apply()
}

private fun htmlEscape(value: String): String = value
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;").replace("\n", "<br>")

private fun printContract(context: Context, c: ContractorContract) {
    val sections = listOf(
        "مشخصات قرارداد" to ("شماره: " + c.number + "　 تاریخ: " + c.date),
        "مشخصات کارفرما" to ("نام: " + c.employer + "　 شناسه: " + c.employerId + "　 تلفن: " + c.employerPhone),
        "مشخصات پیمانکار" to ("نام: " + c.contractor + "　 شناسه: " + c.contractorId + "　 تلفن: " + c.contractorPhone),
        "موضوع و محل اجرا" to ("موضوع: " + c.subject + "　 محل: " + c.projectAddress),
        "مبلغ و مدت" to ("مبلغ کل: " + c.amount + " ریال　 پیش‌پرداخت: " + c.advance + " ریال　 شروع: " + c.startDate + "　 پایان: " + c.endDate),
        "شرح عملیات و مشخصات فنی" to c.workDescription,
        "مصالح، ابزار و تجهیزات" to c.materials,
        "مراحل پرداخت و صورت‌وضعیت‌ها" to c.paymentSchedule,
        "تأخیر، تمدید و وجه التزام" to c.delayPenalty,
        "تضمین کیفیت و رفع نقص" to c.warranty,
        "بیمه، ایمنی و مسئولیت‌ها" to c.insuranceSafety,
        "فسخ، تحویل و حل اختلاف" to c.disputeResolution
    )
    val body = StringBuilder()
    sections.forEach { (title, value) ->
        body.append("<section><h2>").append(htmlEscape(title)).append("</h2><p>")
            .append(htmlEscape(value.ifBlank { "طبق توافق کتبی طرفین و قوانین لازم‌الاجرا تعیین شود." }))
            .append("</p></section>")
    }
    body.append("<section><h2>شرایط عمومی و تأیید طرفین</h2>")
        .append("<p>طرفین اقرار می‌نمایند مفاد قرارداد و پیوست‌های آن را مطالعه کرده و با اختیار و اهلیت قانونی امضا می‌کنند. هرگونه تغییر یا الحاق باید به‌صورت مکتوب و با امضای طرفین باشد. پیمانکار متعهد به اجرای کار مطابق مشخصات فنی، مقررات ایمنی و الزامات قانونی مرتبط است. کارفرما متعهد به فراهم‌کردن دسترسی‌های توافق‌شده و پرداخت مطالبات طبق برنامه مصوب است. تحویل کار با صورت‌جلسه کتبی انجام می‌شود و موارد نقص در صورت‌جلسه درج خواهد شد.</p>")
        .append("<p>این متن قالب عمومی است؛ شروط اختصاصی، بیمه، مالیات، روابط کار، تضمین‌ها و مرجع حل اختلاف باید پیش از امضا با توجه به نوع پروژه بررسی و تکمیل شوند.</p>")
        .append("<div class='sign'><div>امضا و اثر انگشت کارفرما<br><br><br>نام و تاریخ: ....................</div><div>امضا و اثر انگشت پیمانکار<br><br><br>نام و تاریخ: ....................</div></div>")
        .append("<div class='sign'><div>شاهد اول: نام، شناسه و امضا<br><br>............................</div><div>شاهد دوم: نام، شناسه و امضا<br><br>............................</div></div>")
        .append("<p>پیوست‌ها: نقشه‌ها، مشخصات فنی، فهرست مقادیر، برنامه زمان‌بندی، صورت‌جلسات و مدارک هویتی.</p></section>")
    val html = "<!doctype html><html lang='fa' dir='rtl'><head><meta charset='utf-8'><style>" +
        "@page{size:A4;margin:18mm}body{font-family:sans-serif;color:#17283b;line-height:2;font-size:12pt}" +
        "h1{font-size:20pt;color:#071d35;text-align:center}h2{font-size:14pt;color:#0e756f;border-bottom:1px solid #bbb;padding-bottom:4px}" +
        "section{break-inside:avoid;margin:12px 0}.meta{text-align:center;color:#555}.sign{display:flex;gap:24px;margin-top:30px}.sign div{width:50%;border:1px solid #aaa;padding:12px;min-height:90px}" +
        ".footer{margin-top:24px;text-align:center;font-size:9pt;color:#777}</style></head><body>" +
        "<h1>قرارداد پیمانکاری</h1><div class='meta'>سازه‌بان | نسخه " + BuildConfig.VERSION_NAME + "</div>" + body.toString() +
        "<div class='footer'>فرم نمونه گروه فنی و مهندسی رایکا با کمک ChatGPT</div></body></html>"
    val webView = WebView(context)
    webView.settings.javaScriptEnabled = false
    webView.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String?) {
            val manager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val adapter = view.createPrintDocumentAdapter("قرارداد-" + c.number)
            manager.print("قرارداد-" + c.number, adapter, android.print.PrintAttributes.Builder()
                .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(android.print.PrintAttributes.Margins.NO_MARGINS).build())
        }
    }
    webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
}

private fun normalizeDigits(value: String): String = value
    .replace('۰', '0').replace('۱', '1').replace('۲', '2').replace('۳', '3').replace('۴', '4')
    .replace('۵', '5').replace('۶', '6').replace('۷', '7').replace('۸', '8').replace('۹', '9')
    .replace('٠', '0').replace('١', '1').replace('٢', '2').replace('٣', '3').replace('٤', '4')
    .replace('٥', '5').replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')

private fun formatAmountWithCommas(value: Long): String = String.format(Locale.US, "%,d", value)

private fun formatGroupedAmount(input: String): String {
    val digits = normalizeDigits(input).filter(Char::isDigit).take(15)
    if (digits.isEmpty()) return ""
    return digits.toLongOrNull()?.let(::formatAmountWithCommas) ?: digits
}

private fun saveExpenses(prefs: android.content.SharedPreferences, expenses: List<Expense>, project: String) {
    val array = JSONArray()
    expenses.forEach { expense ->
        array.put(
            JSONObject()
                .put("title", expense.title)
                .put("amount", expense.amount)
                .put("project", expense.project)
                .put("recordedBy", expense.recordedBy)
        )
    }
    prefs.edit().putString(projectDataKey("expenses", project), array.toString()).apply()
}

private fun backupJson(project: String, expenses: List<Expense>, prefs: android.content.SharedPreferences): String {
    val items = JSONArray()
    expenses.forEach { e ->
        items.put(JSONObject().put("title", e.title).put("amount", e.amount).put("project", e.project).put("recordedBy", e.recordedBy))
    }
    val backup = JSONObject().put("format", "sazehban-backup-v2").put("currency", "IRR")
        .put("createdAt", System.currentTimeMillis())
        .put("project", project).put("expenses", items)
    listOf("contractor_contracts", "ops_projects", "ops_employees", "ops_attendance", "ops_checks").forEach { key ->
        backup.put(key, prefs.getString(key, "[]") ?: "[]")
    }
    return backup.toString(2)
}

private fun expensesCsv(expenses: List<Expense>): String {
    val out = StringBuilder("\uFEFFشرح هزینه,مبلغ به ریال,پروژه,ثبت‌کننده\r\n")
    expenses.forEach { e ->
        val title = e.title.replace("\"", "\"\"")
        val project = e.project.replace("\"", "\"\"")
        val recorder = e.recordedBy.replace("\"", "\"\"")
        out.append("\"").append(title).append("\",")
            .append(e.amount).append(",\"").append(project).append("\",\"").append(recorder).append("\"\r\n")
    }
    return out.toString()
}

private fun writeUri(context: Context, uri: Uri, content: String) {
    context.contentResolver.openOutputStream(uri)?.use { stream ->
        OutputStreamWriter(stream, StandardCharsets.UTF_8).use { it.write(content) }
    }
}

private fun writePdf(context: Context, uri: Uri, project: String, expenses: List<Expense>) {
    val pdf = PdfDocument()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; color = android.graphics.Color.BLACK }
    val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
    val canvas = page.canvas
    paint.textSize = 22f
    paint.isFakeBoldText = true
    canvas.drawText(tr(context, "SAZEHBAN - Project Expense Report"), 40f, 55f, paint)
    paint.textSize = 14f
    paint.isFakeBoldText = false
    canvas.drawText(tr(context, "Project: $project"), 40f, 90f, paint)
    canvas.drawText(tr(context, "Generated: ") + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()), 40f, 115f, paint)
    canvas.drawLine(40f, 135f, 555f, 135f, paint)
    var y = 165f
    canvas.drawText(tr(context, "No."), 40f, y, paint)
    canvas.drawText(tr(context, "Description"), 85f, y, paint)
    canvas.drawText(tr(context, "Amount (Rial)"), 390f, y, paint)
    y += 28f
    expenses.forEachIndexed { index, e ->
        if (y > 790f) return@forEachIndexed
        canvas.drawText((index + 1).toString(), 40f, y, paint)
        canvas.drawText(e.title.take(42), 85f, y, paint)
        canvas.drawText(e.amount.toString(), 390f, y, paint)
        y += 24f
    }
    canvas.drawLine(40f, y + 8f, 555f, y + 8f, paint)
    paint.isFakeBoldText = true
    canvas.drawText(tr(context, "Total expenses: ") + expenses.sumOf { it.amount } + " Rial", 40f, y + 35f, paint)
    pdf.finishPage(page)
    context.contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) }
    pdf.close()
}
