package ir.sazehban.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.room.withTransaction
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import org.json.JSONArray
import org.json.JSONObject
import ir.sazehban.app.ai.core.PersianExpenseVoiceParser
import ir.sazehban.app.data.FinanceContractorEntity
import ir.sazehban.app.data.FinanceContractEntity
import ir.sazehban.app.data.FinancePaymentEntity
import ir.sazehban.app.data.FinanceExpenseEntity
import ir.sazehban.app.data.SazehbanDatabase
import java.math.BigInteger
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private fun financeKey(base: String, project: String): String {
    val encoded = android.util.Base64.encodeToString(project.trim().toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    return "${base}_project_${encoded}"
}
private fun financeDigits(s: String): Long? = SazehbanFormat.parseRial(s)
private fun financeMoney(n: Long) = String.format(Locale.US, "%,d", n)
private fun financeMoney(n: BigInteger) = String.format(Locale.US, "%,d", n)
private fun financeFormatInput(input: String): String {
    // Keep the user's literal numeric input while normalizing Persian/Arabic digits.
    // Invalid decimals/characters remain visible so parseRial rejects them instead of
    // silently turning e.g. 1.5 into 15. No grouping is inserted during typing.
    return SazehbanFormat.normalizeDigits(input)
}
private fun parseVoiceAmountRial(spoken: String): Long? {
    val normalized = SazehbanFormat.normalizeDigits(spoken).replace(",", "").replace("٬", "").replace(" ", "")
    val match = Regex("(\\d+(?:\\.\\d+)?)\\s*(میلیارد|میلیون|هزار)?").find(normalized) ?: return null
    val number = match.groupValues[1].toBigDecimalOrNull() ?: return null
    val multiplier = when (match.groupValues[2]) { "میلیارد" -> 1000000000L; "میلیون" -> 1000000L; "هزار" -> 1000L; else -> 1L }
    return runCatching { number.multiply(java.math.BigDecimal.valueOf(multiplier)).longValueExact() }.getOrNull()
}
private fun financeDate() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
private fun financeDateFromTimestamp(value: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(value))
/** Persist the stable Gregorian timestamp format for migrations; show dates in Jalali in the UI. */
private fun financeDisplayDate(value: String): String {
    val parsed = runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(value)
    }.getOrNull() ?: return value
    val calendar = java.util.Calendar.getInstance().apply { time = parsed }
    return SazehbanFormat.jalaliDateTime(
        calendar.get(java.util.Calendar.YEAR),
        calendar.get(java.util.Calendar.MONTH) + 1,
        calendar.get(java.util.Calendar.DAY_OF_MONTH),
        calendar.get(java.util.Calendar.HOUR_OF_DAY),
        calendar.get(java.util.Calendar.MINUTE)
    )
}
private fun financeProjectId(project: String): String = MessageDigest.getInstance("SHA-256")
    .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
    .take(16).joinToString("") { "%02x".format(it) }

/** Previous finance screens used only the first 12 digest bytes. */
private fun legacyFinanceProjectId(project: String): String = MessageDigest.getInstance("SHA-256")
    .digest(project.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
    .take(12).joinToString("") { "%02x".format(it) }

private data class FinContract(val id: Long, val name: String, val trade: String, val total: Long)
private data class FinPayment(val id: Long, val contractorId: Long, val name: String, val amount: Long, val note: String, val date: String, val settled: Boolean = false)
private data class FinExpense(val id: Long, val title: String, val amount: Long, val employee: String, val note: String, val status: String, val accountant: String, val manager: String, val date: String, val paymentMethod: String = "UNSPECIFIED", val paymentTerms: String = "", val paidAmount: Long = 0L, val paymentStatus: String = "UNPAID", val dueDate: Long? = null, val chequeNumber: String? = null, val chequeDueDate: Long? = null)

class FinanceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val language = SazehbanLanguage.load(this)
        val selectedProject = intent.getStringExtra("project_name")
        setContent { SazehbanTheme {
                CompositionLocalProvider(
                    LocalSazehbanLanguage provides language,
                    LocalLayoutDirection provides if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) { FinanceScreen(this, selectedProject) }
            }
        }
    }
}

@Composable
private fun FinanceScreen(context: Context, selectedProject: String?) {
    val prefs = remember { context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE) }
    val database = remember { SazehbanDatabase.get(context) }
    val organizationId = "local-default-organization"
    val project = remember(selectedProject) {
        selectedProject?.takeIf { it.isNotBlank() }
            ?: prefs.getString("project_name", "پروژه نمونه")?.takeIf { it.isNotBlank() }
            ?: "پروژه نمونه"
    }
    // Assistant hand-off is a prefill only. The user must review and explicitly save.
    val assistantIntent = remember { (context as? android.app.Activity)?.intent }
    val assistantAction = remember(project) { assistantIntent?.getStringExtra("assistant_action").orEmpty() }
    val assistantAmount = remember(project) { assistantIntent?.getStringExtra("assistant_amount").orEmpty() }
    val assistantCounterparty = remember(project) { assistantIntent?.getStringExtra("assistant_counterparty").orEmpty() }
    val assistantDescription = remember(project) { assistantIntent?.getStringExtra("assistant_description").orEmpty() }
    val assistantNote = remember(project) { assistantIntent?.getStringExtra("assistant_note").orEmpty() }
    val roomProjectId = remember(project) { financeProjectId(project) }
    val oldRoomProjectId = remember(project) { legacyFinanceProjectId(project) }
    val appLanguage = remember { SazehbanLanguage.load(context) }
    val financeScope = rememberCoroutineScope()
    val speechLocale = when (appLanguage) {
        SazehbanLanguage.PERSIAN -> "fa-IR"
        SazehbanLanguage.ARABIC -> "ar-SA"
        SazehbanLanguage.ENGLISH -> "en-US"
    }
    val contracts = remember(project) { mutableStateListOf<FinContract>().apply {
        runCatching { val a=JSONArray(prefs.getString(financeKey("fin_contracts",project),"[]")); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(FinContract(o.optLong("id"),o.optString("name"),o.optString("trade"),o.optLong("total"))) } }
    } }
    // Key the in-memory payment ledger by project exactly like contracts and expenses.
    // Without this key, switching projects can display/save the previous project's payments.
    val payments = remember(project) { mutableStateListOf<FinPayment>().apply {
        runCatching { val a=JSONArray(prefs.getString(financeKey("fin_payments",project),"[]")); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(FinPayment(o.optLong("id"),o.optLong("contractorId"),o.optString("name"),o.optLong("amount"),o.optString("note"),o.optString("date"))) } }
    } }
    // Keep the expense ledger scoped to the selected project, matching contracts and payments.
    val expenses = remember(project) { mutableStateListOf<FinExpense>().apply {
        runCatching { val a=JSONArray(prefs.getString(financeKey("fin_expenses",project),"[]")); for(i in 0 until a.length()){val o=a.getJSONObject(i);add(FinExpense(o.optLong("id"),o.optString("title"),o.optLong("amount"),o.optString("employee"),o.optString("note"),o.optString("status","در انتظار حسابدار"),o.optString("accountant"),o.optString("manager"),o.optString("date"))) } }
    } }
    // SharedPreferences is read only by the one-time legacy importer below.
    // All current finance writes and screen reloads go through Room.

    // One-time compatibility conversion: legacy entries were entered in toman.
    // Persist all converted ledgers and the completion marker in ONE synchronous
    // SharedPreferences commit. Separate apply() calls could leave converted values
    // on disk without the marker after process death, multiplying them by ten again.
    val rialMigrationKey = financeKey("finance_legacy_toman_to_rial_v1", project)
    if (!prefs.getBoolean(rialMigrationKey, false)) {
        val converted = runCatching {
            Triple(
                contracts.map { it.copy(total = SazehbanFormat.tomanToRialExact(it.total)) },
                payments.map { it.copy(amount = SazehbanFormat.tomanToRialExact(it.amount)) },
                expenses.map { it.copy(amount = SazehbanFormat.tomanToRialExact(it.amount)) }
            )
        }.getOrNull()
        if (converted != null) {
            val contractJson = JSONArray().apply {
                converted.first.forEach { item ->
                    put(JSONObject().put("id", item.id).put("name", item.name)
                        .put("trade", item.trade).put("total", item.total))
                }
            }.toString()
            val paymentJson = JSONArray().apply {
                converted.second.forEach { item ->
                    put(JSONObject().put("id", item.id).put("contractorId", item.contractorId)
                        .put("name", item.name).put("amount", item.amount)
                        .put("note", item.note).put("date", item.date))
                }
            }.toString()
            val expenseJson = JSONArray().apply {
                converted.third.forEach { item ->
                    put(JSONObject().put("id", item.id).put("title", item.title)
                        .put("amount", item.amount).put("employee", item.employee)
                        .put("note", item.note).put("status", item.status)
                        .put("accountant", item.accountant).put("manager", item.manager)
                        .put("date", item.date))
                }
            }.toString()
            val committed = prefs.edit()
                .putString(financeKey("fin_contracts", project), contractJson)
                .putString(financeKey("fin_payments", project), paymentJson)
                .putString(financeKey("fin_expenses", project), expenseJson)
                .putBoolean(rialMigrationKey, true)
                .commit()
            if (committed) {
                contracts.clear(); contracts.addAll(converted.first)
                payments.clear(); payments.addAll(converted.second)
                expenses.clear(); expenses.addAll(converted.third)
            }
        }
    }

    LaunchedEffect(roomProjectId) {
        // Migrate old finance rows from the 12-byte project key to the shared
        // 16-byte project key used by purchasing. This keeps both ledgers visible
        // under exactly the same selected project without discarding old records.
        val projectKeyMigration = financeKey("finance_project_key_12_to_16_v1", project)
        if (!prefs.getBoolean(projectKeyMigration, false)) {
            database.withTransaction {
                val sql = database.openHelper.writableDatabase
                val financeTables = listOf(
                    "finance_contractors", "finance_contractor_bank_accounts",
                    "finance_contractor_receipts", "finance_contracts",
                    "finance_contract_documents", "finance_payments",
                    "finance_expenses", "finance_approvals", "audit_log"
                )
                financeTables.forEach { table ->
                    sql.execSQL(
                        "UPDATE $table SET projectId = ? WHERE organizationId = ? AND projectId = ?",
                        arrayOf(roomProjectId, organizationId, oldRoomProjectId)
                    )
                }
            }
            prefs.edit().putBoolean(projectKeyMigration, true).apply()
        }
        // Cache each ledger-size snapshot separately: the current screen still writes
        // new rows to legacy JSON, so a permanent one-time marker would miss later rows.
        // A crash before the marker commit safely retries deterministic IGNORE inserts.
        val legacyImportKey = financeKey(
            "finance_legacy_json_to_room_v1_${contracts.size}_${payments.size}_${expenses.size}",
            project
        )
        if (!prefs.getBoolean(legacyImportKey, false)) {
            val dao = database.finance()
            // Import contracts, payments and expenses atomically. Every legacy row uses a
        // deterministic ID and IGNORE semantics, so retries cannot overwrite reviewed data.
        database.withTransaction {
            contracts.forEach { legacy ->
                val normalized = legacy.name.trim().lowercase(Locale.ROOT)
                if (normalized.isNotBlank()) {
                    val contractorId = "legacy-contractor-${legacy.id}"
                    dao.insertContractorIfAbsent(FinanceContractorEntity(
                        id = contractorId, organizationId = organizationId,
                        projectId = roomProjectId, name = legacy.name.trim(), normalizedName = normalized,
                        trade = legacy.trade, phone = null, createdAt = legacy.id,
                        updatedAt = System.currentTimeMillis()
                    ))
                    // Read back by stable primary key. Do not silently link a contract
                    // to another person merely because their names happen to match.
                    val contractor = dao.contractorById(organizationId, roomProjectId, contractorId)
                    if (contractor != null) {
                        dao.insertContractIfAbsent(FinanceContractEntity(
                            id = "legacy-contract-${legacy.id}", organizationId = organizationId,
                            projectId = roomProjectId, contractorId = contractor.id,
                            title = legacy.trade.ifBlank { "قرارداد استادکار" }, totalAmount = legacy.total,
                            currency = "IRR", status = "LEGACY_LOCAL", startDate = null, endDate = null,
                            createdAt = legacy.id, updatedAt = System.currentTimeMillis()
                        ))
                    }
                }
            }
            payments.forEach { legacyPayment ->
                // In the legacy JSON, contractorId actually stores the local contract ID.
                val legacyContract = contracts.firstOrNull { it.id == legacyPayment.contractorId }
                if (legacyContract != null) {
                    val contractorId = "legacy-contractor-${legacyContract.id}"
                    val contractor = dao.contractorById(organizationId, roomProjectId, contractorId)
                    if (contractor != null) {
                        val contractId = "legacy-contract-${legacyContract.id}"
                        val paidAt = runCatching {
                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(legacyPayment.date)?.time
                        }.getOrNull() ?: legacyPayment.id
                        dao.insertPaymentIfAbsent(FinancePaymentEntity(
                            id = "legacy-payment-${legacyPayment.id}", organizationId = organizationId,
                            projectId = roomProjectId, contractId = contractId, contractorId = contractor.id,
                            amount = legacyPayment.amount, currency = "IRR", note = legacyPayment.note,
                            receiptUri = null, approvalState = "LEGACY_LOCAL_UNVERIFIED",
                            createdBy = "local-legacy-import", createdAt = paidAt, updatedAt = paidAt
                        ))
                    }
                }
            }
            // Legacy expense status labels are preserved as unverified notes only.
            expenses.forEach { legacyExpense ->
                val createdAt = runCatching {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(legacyExpense.date)?.time
                }.getOrNull() ?: legacyExpense.id
                val legacyStatusNote = "وضعیت ثبت‌شده در نسخه قدیمی (تأییدنشده): ${legacyExpense.status}"
                val note = listOf(legacyExpense.note, legacyStatusNote)
                    .filter { it.isNotBlank() }.joinToString(" | ")
                dao.insertExpenseIfAbsent(FinanceExpenseEntity(
                    id = "legacy-expense-${legacyExpense.id}",
                    organizationId = organizationId,
                    projectId = roomProjectId,
                    title = legacyExpense.title,
                    amount = legacyExpense.amount,
                    currency = "IRR",
                    employeeName = legacyExpense.employee,
                    vendorName = null,
                    note = note,
                    receiptUri = null,
                    approvalState = "LEGACY_LOCAL_UNVERIFIED",
                    createdBy = "local-legacy-import",
                    createdAt = createdAt,
                    updatedAt = createdAt
                ))
            }
            }
            // If this preference commit fails, the next visit retries the idempotent import.
            prefs.edit().putBoolean(legacyImportKey, true).commit()
        }

        // Room is the source of truth for the screen after legacy import.
        val dao = database.finance()
        val roomContracts = dao.contracts(organizationId, roomProjectId)
        val roomContractors = dao.contractors(organizationId, roomProjectId).associateBy { it.id }
        val roomPayments = dao.paymentsForProject(organizationId, roomProjectId)
        val roomExpenses = dao.expenses(organizationId, roomProjectId)
        contracts.clear()
        contracts.addAll(roomContracts.mapNotNull { item ->
            val legacyId = item.id.substringAfterLast('-', "").toLongOrNull()
            val contractor = roomContractors[item.contractorId]
            val id = legacyId ?: item.createdAt
            if (contractor == null) null else FinContract(id, contractor.name, item.title, item.totalAmount)
        })
        payments.clear()
        payments.addAll(roomPayments.mapNotNull { item ->
            val contract = roomContracts.firstOrNull { it.id == item.contractId } ?: return@mapNotNull null
            val contractor = roomContractors[item.contractorId] ?: return@mapNotNull null
            val contractNumericId = contract.id.substringAfterLast('-', "").toLongOrNull() ?: contract.createdAt
            FinPayment(item.createdAt, contractNumericId, contractor.name, item.amount, item.note, financeDateFromTimestamp(item.createdAt),
                settled = item.paymentDate != null && item.approvalState in setOf("APPROVED", "POSTED", "SETTLED"))
        })
        expenses.clear()
        expenses.addAll(roomExpenses.map { item ->
            val status = when (item.approvalState) {
                "SUBMITTED" -> "در انتظار حسابدار"
                "ACCOUNTANT_APPROVED" -> "تأیید حسابدار؛ در انتظار مدیر"
                "APPROVED" -> "تأیید نهایی"
                "REJECTED" -> "رد شده"
                else -> "ثبت محلی تأییدنشده"
            }
            FinExpense(item.createdAt, item.title, item.amount, item.employeeName, item.note, status, "", "", financeDateFromTimestamp(item.createdAt), item.paymentMethod, item.paymentTerms, item.paidAmount, item.paymentStatus, item.dueDate, item.chequeNumber, item.chequeDueDate)
        })
    }

    var tab by remember(project) { mutableIntStateOf(if (assistantAction == "expense") 1 else 0) }
    var showContractForm by remember(project) { mutableStateOf(false) }
    var showPaymentForm by remember(project) { mutableStateOf(false) }
    var showExpenseForm by remember(project) { mutableStateOf(assistantAction == "expense") }
    var showFinanceSafetyDetails by remember(project) { mutableStateOf(false) }
    var contractorName by remember(project) { mutableStateOf("") }; var trade by remember(project) { mutableStateOf("") }; var contractTotal by remember(project) { mutableStateOf("") }
    var selectedContract by remember(project) { mutableStateOf<Long?>(null) }; var payAmount by remember(project) { mutableStateOf(if (assistantAction == "payment") assistantAmount else "") }; var payNote by remember(project) { mutableStateOf(if (assistantAction == "payment") assistantNote else "") }
    var paymentRecorder by remember(project) { mutableStateOf("") }
    var search by remember(project) { mutableStateOf("") }
    var expenseVendorName by remember(project) { mutableStateOf(if (assistantAction == "expense") assistantCounterparty else "") }
    var voiceCommandInput by remember(project) { mutableStateOf("") }
    var expenseTitle by remember(project) { mutableStateOf(if (assistantAction == "expense") assistantDescription else "") }; var expenseAmount by remember(project) { mutableStateOf(if (assistantAction == "expense") assistantAmount else "") }; var employeeName by remember(project) { mutableStateOf("") }; var expenseNote by remember(project) { mutableStateOf(if (assistantAction == "expense") assistantNote else "") }
    var expensePaymentMethod by remember(project) { mutableStateOf(if (assistantAction == "expense") "UNSPECIFIED" else "CASH") }
    var expensePaymentTerms by remember(project) { mutableStateOf("") }
    var expenseDueDate by remember(project) { mutableStateOf("") }
    var expenseChequeNumber by remember(project) { mutableStateOf("") }
    var expenseChequeDueDate by remember(project) { mutableStateOf("") }
    var expensePaidAmount by remember(project) { mutableStateOf(if (assistantAction == "expense") "0" else "") }
    var showExpenseDetails by remember(project) { mutableStateOf(false) }
    var isSavingExpense by remember(project) { mutableStateOf(false) }
    var expenseSearch by remember(project) { mutableStateOf("") }
    var voiceTarget by remember(project) { mutableStateOf("title") }
    var pendingVoiceTarget by remember(project) { mutableStateOf("title") }
    var voicePreview by remember(project) { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    LaunchedEffect(assistantAction, assistantCounterparty, contracts.map { it.id to it.name }) {
        if (assistantAction == "payment" && assistantCounterparty.isNotBlank() && contracts.isNotEmpty()) {
            val matches = contracts.filter {
                it.name.contains(assistantCounterparty, ignoreCase = true) ||
                    assistantCounterparty.contains(it.name, ignoreCase = true)
            }
            if (matches.size == 1) {
                selectedContract = matches.single().id
                showPaymentForm = true
                tab = 0
                notice = "قرارداد طرف حساب از روی سوابق پروژه پیشنهاد شد؛ پیش از ذخیره، نام قرارداد و مبلغ را بررسی کنید."
            } else if (matches.size > 1) {
                selectedContract = null
                showPaymentForm = false
                notice = "چند قرارداد برای این طرف حساب پیدا شد؛ قرارداد درست را خودتان انتخاب کنید."
            } else {
                selectedContract = null
                showPaymentForm = false
                notice = "طرف حساب در قراردادهای این پروژه تطبیق قطعی نداشت؛ قرارداد صحیح را از فهرست انتخاب کنید."
            }
        } else if (assistantAction == "payment" && assistantCounterparty.isBlank()) {
            notice = "برای پیش‌نویس پرداخت، انتخاب قرارداد و طرف حساب الزامی است."
        }
        if (assistantAction == "expense") {
            notice = "فرمان دستیار به فرم هزینه منتقل شد؛ نام ثبت‌کننده و جزئیات را بازبینی و سپس ارسال کنید."
        }
    }
    val speechRecognizer = remember(context) {
        runCatching {
            if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
        }.getOrNull()
    }
    fun applyVoiceText(spoken: String) {
        when (voiceTarget) {
            "title" -> expenseTitle = spoken
            "amount" -> expenseAmount = financeFormatInput(spoken)
            "employee" -> employeeName = spoken
            "note" -> expenseNote = spoken
            "contractor" -> contractorName = spoken
            "pay" -> payAmount = financeFormatInput(spoken)
            "paynote" -> payNote = spoken
            "command" -> {
                voiceCommandInput = spoken
                if (spoken.contains("پرداخت")) {
                    val amount = parseVoiceAmountRial(spoken)
                    val vendor = Regex("""(?:از|به)\s+(?:(?:آقای|اقای|خانم)\s*)?([^،,.]+?)(?:\s+به\s+مبلغ|\s+مبلغ|$)""").find(spoken)?.groupValues?.get(1)?.trim()
                    tab = 0
                    showPaymentForm = true
                    if (vendor != null) {
                        val matched = contracts.firstOrNull { it.name.contains(vendor, true) || vendor.contains(it.name, true) }
                        if (matched != null) selectedContract = matched.id
                        payNote = "فرمان صوتی: $spoken"
                    }
                    if (amount != null) payAmount = amount.toString()
                    notice = "پیش‌نویس اطلاعات پرداخت از گفتار آماده شد؛ پیش از ذخیره بازبینی کنید."
                } else if (spoken.contains("خرید") || spoken.contains("هزینه")) {
                    val draft = PersianExpenseVoiceParser.parse(spoken)
                    tab = 1
                    showExpenseForm = true
                    expenseTitle = draft.description
                    expenseVendorName = draft.vendor.orEmpty()
                    expenseNote = draft.note
                    if (draft.amountRial != null) {
                        expenseAmount = draft.amountRial.toString()
                        expensePaidAmount = "0"
                        showExpenseDetails = true
                        expensePaymentMethod = "UNSPECIFIED"
                    }
                    notice = buildString {
                        append("پیش‌نویس هزینه از گفتار تفکیک شد؛ نام ثبت‌کننده و روش پرداخت را خودتان تکمیل کنید.")
                        if (draft.warnings.isNotEmpty()) append(" " + draft.warnings.joinToString(" "))
                    }
                } else notice = "نوع عملیات مشخص نیست؛ از عبارت خرید، هزینه یا پرداخت استفاده کنید."
            }
        }
    }
    fun startVoiceRecognition(target: String) {
        val recognizer = speechRecognizer
        if (recognizer == null) {
            notice = "سرویس تشخیص گفتار روی این گوشی در دسترس نیست."
            return
        }
        if (isListening) runCatching { recognizer.cancel() }
        voiceTarget = target
        voicePreview = ""
        isListening = true
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLocale)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, speechLocale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // Do not force offline mode: many devices do not have an installed offline model for this language.
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        runCatching { recognizer.startListening(intent) }
            .onFailure {
                isListening = false
                voicePreview = ""
                notice = "شروع تشخیص گفتار ناموفق بود؛ مجوز میکروفون، اینترنت و سرویس گفتار گوشی را بررسی کنید."
            }
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceRecognition(pendingVoiceTarget)
        else notice = "برای ورود صوتی، اجازه استفاده از میکروفون لازم است."
    }
    fun speak(target: String) {
        pendingVoiceTarget = target
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoiceRecognition(target)
        } else {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    fun stopOrSpeak(target: String) {
        if (isListening && voiceTarget == target) {
            speechRecognizer?.stopListening()
            notice = "در حال نهایی‌کردن متن..."
        } else {
            speak(target)
        }
    }
    DisposableEffect(speechRecognizer) {
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { notice = "آماده دریافت گفتار..." }
            override fun onBeginningOfSpeech() { notice = "در حال شنیدن؛ متن به‌صورت زنده نمایش داده می‌شود." }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { notice = "گفتار پایان یافت؛ متن در حال نهایی‌شدن است..." }
            override fun onError(error: Int) {
                isListening = false
                voicePreview = ""
                notice = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "خطای دریافت صدا؛ میکروفون را بررسی کنید."
                    SpeechRecognizer.ERROR_CLIENT -> "سرویس گفتار متوقف شد؛ دوباره تلاش کنید."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "مجوز میکروفون داده نشده است."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "سرویس گفتار به شبکه دسترسی ندارد؛ امکان آفلاین به سرویس گوشی وابسته است."
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "گفتاری تشخیص داده نشد؛ نزدیک‌تر و واضح‌تر صحبت کنید."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "موتور گفتار مشغول است؛ چند لحظه بعد دوباره تلاش کنید."
                    SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "ارتباط با موتور تشخیص گفتار قطع شد؛ اتصال و سرویس گفتار گوشی را بررسی کنید."
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "زبان انتخاب‌شده توسط سرویس گفتار پشتیبانی نمی‌شود؛ زبان گفتار گوشی را بررسی کنید."
                    else -> "تشخیص گفتار ناموفق بود؛ دوباره تلاش کنید."
                }
            }
            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                isListening = false
                voicePreview = ""
                if (spoken.isNotBlank()) {
                    applyVoiceText(spoken)
                    notice = "متن تشخیص داده شد؛ پیش از ذخیره آن را بازبینی کنید."
                } else {
                    notice = "متنی دریافت نشد؛ دوباره تلاش کنید."
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                voicePreview = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
    }
    val filteredContracts=contracts.filter{SazehbanSearch.matchesAny(search,it.name,it.trade,it.total.toString())}
    val filteredPayments=payments.filter{SazehbanSearch.matchesAny(search,it.name,it.note,it.amount.toString(),it.date)}
    val filteredExpenses=expenses.filter{SazehbanSearch.matchesAny(expenseSearch,it.title,it.employee,it.note,it.status,it.amount.toString(),it.date)}
    val totalPaid=payments.filter { it.settled }.fold(BigInteger.ZERO){sum,item->sum.add(BigInteger.valueOf(item.amount))}
    val totalContractValue = contracts.fold(BigInteger.ZERO) { sum, item -> sum.add(BigInteger.valueOf(item.total)) }
    val remainingContractValue = totalContractValue.subtract(totalPaid)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(tr("حسابداری پروژه"),style=MaterialTheme.typography.titleLarge)
        Text(tr("پروژه: $project"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Card(shape = RoundedCornerShape(20.dp), elevation = CardDefaults.cardElevation(defaultElevation = 5.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) { Text("مجموع قراردادها", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("${financeMoney(totalContractValue)} ریال", style = MaterialTheme.typography.titleSmall) }
                Column(Modifier.weight(1f)) { Text("پرداخت قطعی", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("${financeMoney(totalPaid)} ریال", style = MaterialTheme.typography.titleSmall) }
                Column(Modifier.weight(1f)) { Text("مانده محاسباتی", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("${financeMoney(remainingContractValue)} ریال", style = MaterialTheme.typography.titleSmall, color = if (remainingContractValue.signum() < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { context.startActivity(Intent(context, DocumentsActivity::class.java).putExtra("project_name", project)) }, modifier = Modifier.weight(1f)) { Text("اسکن فیش و فاکتور") }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { context.startActivity(Intent(context, ProjectPurchasesActivity::class.java).putExtra("project_name", project)) },modifier=Modifier.weight(1f)) { Text("دفتر خرید و فاکتورها") }
            TextButton(onClick = { context.startActivity(Intent(context, ContractorDirectoryActivity::class.java).putExtra("project_name", project)) },modifier=Modifier.weight(1f)) { Text("استادکاران و فیش‌ها") }
        }
        TextButton(onClick={showFinanceSafetyDetails=!showFinanceSafetyDetails},modifier=Modifier.fillMaxWidth()) {
            Text(if(showFinanceSafetyDetails) "بستن توضیحات وضعیت دسترسی" else "وضعیت ثبت و تأیید مالی")
        }
        if(showFinanceSafetyDetails) Card(shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) { Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(tr("حالت امن: احراز هویت سازمانی به سرور متصل نیست."), style=MaterialTheme.typography.titleSmall)
            Text(tr("این نسخه فقط ثبت پیش‌نویس و مشاهده اطلاعات محلی را انجام می‌دهد. پرداخت، تأیید مالی، امضای قرارداد و حذف سوابق تا اتصال هویت معتبر، تأیید سروری و ثبت ممیزی غیرفعال است."), style=MaterialTheme.typography.bodySmall)
        } }
        ScrollableTabRow(selectedTabIndex=tab){listOf("استادکاران و پرداخت","ثبت هزینه","تأیید هزینه‌ها").forEachIndexed{i,s->Tab(selected=tab==i,onClick={tab=i},text={Text(tr(s))})}}
        if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
        Card(shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ثبت با گفتار", style = MaterialTheme.typography.titleSmall)
                Text("مثلاً: خرید سیمان از آقای عسگری به مبلغ ۵۰ میلیون ریال", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { stopOrSpeak("command") }, modifier = Modifier.weight(1f)) {
                        Text(if (isListening && voiceTarget == "command") "پایان گفتار" else "🎙 صحبت و آماده‌سازی پیش‌نویس")
                    }
                    if (voiceCommandInput.isNotBlank()) TextButton(onClick = { voiceCommandInput = "" }) { Text("پاک‌کردن") }
                }
                if (voiceCommandInput.isNotBlank()) Text(voiceCommandInput, style = MaterialTheme.typography.bodyMedium)
                Text("گفتار فقط فرم پیشنهادی را پر می‌کند؛ ذخیره نهایی با لمس دکمه و بازبینی شماست.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (voicePreview.isNotBlank()) {
            Card(shape = RoundedCornerShape(16.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("پیش‌نمایش زنده گفتار", style = MaterialTheme.typography.labelMedium)
                    Text(voicePreview, style = MaterialTheme.typography.bodyLarge)
                    Text("این متن موقت است؛ نتیجه نهایی پس از پایان گفتار در فیلد قرار می‌گیرد.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        when(tab){
            0->{
                TextButton(onClick = { showContractForm = !showContractForm }) {
                    Text(if (showContractForm) "بستن فرم تعریف استادکار" else "＋ تعریف استادکار / پیمانکار")
                }
                if (showContractForm) {
                    Text(tr("تعریف استادکار / پیمانکار"),style=MaterialTheme.typography.titleMedium)
                    OutlinedTextField(contractorName,{contractorName=it},label={Text(tr("نام استادکار"))},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={ stopOrSpeak("contractor") }){Text(if (isListening && voiceTarget == "contractor") "■" else tr("🎙"))}})
                OutlinedTextField(trade,{trade=it},label={Text(tr("تخصص / شرح کار"))},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(contractTotal,{contractTotal=financeFormatInput(it)},label={Text(tr("مبلغ کل قرارداد (ریال)"))},modifier=Modifier.fillMaxWidth(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number))
                Button(onClick={
                    val amount=financeDigits(contractTotal)
                    val name=contractorName.trim()
                    if(name.isBlank()||amount==null||amount<=0) notice="نام و مبلغ معتبر و مثبت را وارد کنید؛ مبلغ نامعتبر یا خالی به صفر تبدیل نمی‌شود."
                    else {
                        val id=System.currentTimeMillis()
                        val contractorId="screen-contractor-$id"
                        val contractId="screen-contract-$id"
                        financeScope.launch {
                            runCatching {
                                database.withTransaction {
                                    val now=System.currentTimeMillis()
                                    database.finance().insertContractorIfAbsent(FinanceContractorEntity(
                                        id=contractorId, organizationId=organizationId, projectId=roomProjectId,
                                        name=name, normalizedName=name.lowercase(Locale.ROOT), trade=trade.trim(),
                                        phone=null, createdAt=now, updatedAt=now
                                    ))
                                    database.finance().insertContract(FinanceContractEntity(
                                        id=contractId, organizationId=organizationId, projectId=roomProjectId,
                                        contractorId=contractorId, title=listOf(trade.trim().ifBlank { "قرارداد استادکار" }, "پروژه: $project").joinToString(" | "),
                                        totalAmount=amount, currency="IRR", status="DRAFT_LOCAL",
                                        startDate=null, endDate=null, createdAt=now, updatedAt=now
                                    ))
                                }
                            }.onSuccess {
                                contracts.add(FinContract(id,name,trade.trim(),amount))
                                contractorName="";trade="";contractTotal=""
                                notice="پیش‌نویس در پایگاه داده محلی ثبت شد؛ قرارداد معتبر یا امضاشده نیست."
                            }.onFailure { notice="ذخیره پیش‌نویس ناموفق بود: ${it.message ?: "خطای پایگاه داده"}" }
                        }
                    }
                },modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره پیش‌نویس استادکار"))}
                }
                                Divider()
                Text(tr("ثبت هر مرحله پرداخت"),style=MaterialTheme.typography.titleMedium)
                filteredContracts.forEach{c->Card(shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) { Column(Modifier.fillMaxWidth().padding(12.dp)){Text(c.name+" — "+c.trade,style=MaterialTheme.typography.titleSmall);val contractPaid = payments.filter { it.contractorId == c.id && it.settled }.fold(BigInteger.ZERO) { sum, item -> sum.add(BigInteger.valueOf(item.amount)) }; val contractBalance = BigInteger.valueOf(c.total).subtract(contractPaid); Text(tr("قرارداد: ")+financeMoney(c.total)+" ریال | پرداخت‌شده: "+financeMoney(contractPaid)+" | "+(if(contractBalance.signum()>=0) tr("مانده: ") + financeMoney(contractBalance) + " ریال" else tr("اضافه‌پرداخت: ") + financeMoney(contractBalance.negate()) + " ریال"))
                    Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick={selectedContract=c.id;showPaymentForm=true}){Text(if(selectedContract==c.id && showPaymentForm)tr("فرم پرداخت باز است") else tr("＋ ثبت پرداخت"))};TextButton(onClick={notice="حذف پرونده مالی تا فعال‌شدن گردش تأیید و سابقه ممیزی غیرفعال است."}, enabled=false){Text(tr("حذف قفل است"))}}
                }}
                }
                if(selectedContract!=null && showPaymentForm){
                    TextButton(onClick={showPaymentForm=false}) { Text("بستن فرم پرداخت") }
                    OutlinedTextField(paymentRecorder,{paymentRecorder=it.trimStart()},label={Text(tr("نام ثبت‌کننده پرداخت (اجباری)"))},modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(payAmount,{payAmount=financeFormatInput(it)},label={Text(tr("مبلغ این مرحله (ریال)"))},modifier=Modifier.fillMaxWidth(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number),trailingIcon={TextButton(onClick={stopOrSpeak("pay")}){Text(if (isListening && voiceTarget == "pay") "■" else tr("🎙"))}})
                    OutlinedTextField(payNote,{payNote=it},label={Text(tr("شرح / شماره رسید"))},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={stopOrSpeak("paynote")}){Text(tr("🎙"))}})
                    Text(tr("ثبت زیر فقط پیش‌نویس محلی است و هیچ انتقال وجه یا تأیید بانکی انجام نمی‌دهد."),style=MaterialTheme.typography.bodySmall)
                    Button(onClick={
                        val amount=financeDigits(payAmount)
                        val selectedId=selectedContract
                        if(amount==null||amount<=0||selectedId==null||paymentRecorder.isBlank()) notice="نام ثبت‌کننده، مبلغ معتبر و مثبت و قرارداد انتخاب‌شده الزامی است؛ مبلغ نامعتبر به صفر تبدیل نمی‌شود."
                        else financeScope.launch {
                            runCatching {
                                val dao=database.finance()
                                val contract=dao.contracts(organizationId,roomProjectId).firstOrNull {
                                    it.id.endsWith("-$selectedId") || it.createdAt==selectedId
                                } ?: error("قرارداد در پایگاه داده پیدا نشد.")
                                val contractor=dao.contractorById(organizationId,roomProjectId,contract.contractorId)
                                    ?: error("پرونده پیمانکار پیدا نشد.")
                                val now=System.currentTimeMillis()
                                dao.insertPayment(FinancePaymentEntity(
                                    id="screen-payment-$now", organizationId=organizationId, projectId=roomProjectId,
                                    contractId=contract.id, contractorId=contractor.id, amount=amount,
                                    currency="IRR", note=listOf(payNote.trim(), "ثبت‌کننده: ${paymentRecorder.trim()}", "پروژه: $project").filter { it.isNotBlank() }.joinToString(" | "), receiptUri=null,
                                    approvalState="DRAFT_LOCAL_UNVERIFIED", paymentMethod="UNSPECIFIED",
                                    createdBy="local-device-unverified:${paymentRecorder.trim()}", createdAt=now, updatedAt=now
                                ))
                                Triple(now,contract,contractor)
                            }.onSuccess { (now,contract,contractor) ->
                                payments.add(FinPayment(now,selectedId,contractor.name,amount,listOf(payNote.trim(), "ثبت‌کننده: ${paymentRecorder.trim()}", "پروژه: $project").filter { it.isNotBlank() }.joinToString(" | "),financeDate()))
                                payAmount="";payNote="";paymentRecorder=""
                                notice="پیش‌نویس پرداخت با نام ثبت‌کننده و شناسه پروژه در Room ذخیره شد؛ پرداخت واقعی، تأیید یا تسویه انجام نشده است."
                            }.onFailure { notice="ثبت پیش‌نویس پرداخت ناموفق بود: ${it.message ?: "خطای پایگاه داده"}" }
                        }
                    },modifier=Modifier.fillMaxWidth()){Text(tr("ذخیره پیش‌نویس پرداخت"))}
                }
                OutlinedTextField(search,{search=it},label={Text(tr("جست‌وجوی استادکار، قرارداد یا پرداخت"))},modifier=Modifier.fillMaxWidth(),singleLine=true,trailingIcon={if(search.isNotBlank()) TextButton(onClick={search=""}){Text("پاک")}})
Text(tr("ریز پرداخت‌ها"),style=MaterialTheme.typography.titleMedium)
                filteredPayments.forEach{p->Card{Column(Modifier.fillMaxWidth().padding(10.dp)){Text(p.name+" | "+financeMoney(p.amount)+" ریال");Text(if(p.settled) "تسویه‌شده" else "پیش‌نویس / تأییدنشده");Text(financeDisplayDate(p.date)+" — "+p.note);TextButton(onClick={notice="حذف سابقه پرداخت فقط از مسیر سند اصلاحی و با تأیید مجاز انجام می‌شود."},enabled=false){Text(tr("حذف قفل است"))}}}}
                Text(tr("جمع پرداخت‌های این پروژه: ")+financeMoney(totalPaid)+" ریال")
            }
            1->{
                TextButton(onClick = { showExpenseForm = !showExpenseForm }) {
                    Text(if (showExpenseForm) "بستن فرم ثبت هزینه" else "＋ ثبت هزینه جدید")
                }
                if (showExpenseForm) {
                Text(tr("ثبت هزینه توسط کارمند"),style=MaterialTheme.typography.titleMedium)
                Text(tr("پروژه فعال: $project"))
                OutlinedTextField(employeeName,{employeeName=it},label={Text(tr("نام ثبت‌کننده"))},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={stopOrSpeak("employee")}){Text(tr("🎙"))}})
                OutlinedTextField(expenseTitle,{expenseTitle=it},label={Text(tr("شرح هزینه"))},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={stopOrSpeak("title")}){Text(tr("🎙"))}})
                    OutlinedTextField(expenseVendorName,{expenseVendorName=it},label={Text("فروشنده / طرف حساب (اختیاری)")},modifier=Modifier.fillMaxWidth())
                OutlinedTextField(expenseAmount,{expenseAmount=financeFormatInput(it)},label={Text(tr("مبلغ به ریال"))},modifier=Modifier.fillMaxWidth(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number),trailingIcon={TextButton(onClick={stopOrSpeak("amount")}){Text(tr("🎙"))}})
                OutlinedTextField(expenseNote,{expenseNote=it},label={Text(tr("فروشنده، فاکتور یا توضیح"))},modifier=Modifier.fillMaxWidth(),trailingIcon={TextButton(onClick={stopOrSpeak("note")}){Text(tr("🎙"))}})
                Text(tr("روش پرداخت هزینه"))
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("UNSPECIFIED" to "نامشخص","CASH" to "نقدی","CARD_TO_CARD" to "کارت‌به‌کارت","BANK_TRANSFER" to "واریز بانکی","CHEQUE" to "چکی","CREDIT" to "نسیه","INSTALLMENT" to "اقساطی")
                        .chunked(3).forEach { rowOptions ->
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.fillMaxWidth()) {
                                rowOptions.forEach { (key,label) ->
                                    FilterChip(modifier=Modifier.weight(1f),selected=expensePaymentMethod==key,onClick={expensePaymentMethod=key},label={Text(label)})
                                }
                            }
                        }
                }
                Text("برای پرداخت نقدی، کارت‌به‌کارت یا واریز بانکی، مبلغ کل به‌صورت پیش‌فرض پرداخت‌شده ثبت می‌شود. برای پرداخت ناقص یا سررسید، جزئیات را باز کنید.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick={showExpenseDetails=!showExpenseDetails}) {
                    Text(if(showExpenseDetails) "بستن جزئیات پرداخت" else "جزئیات پرداخت و سررسید · اختیاری")
                }
                if(showExpenseDetails || expensePaymentMethod!="CASH") {
                    OutlinedTextField(expensePaidAmount,{expensePaidAmount=financeFormatInput(it)},label={Text(tr("مبلغ پرداخت‌شده تا این لحظه (ریال)"))},modifier=Modifier.fillMaxWidth(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number))
                    OutlinedTextField(expensePaymentTerms,{expensePaymentTerms=it},label={Text(tr("شرایط پرداخت / توافق با فروشنده"))},modifier=Modifier.fillMaxWidth())
                    if(expensePaymentMethod in setOf("CREDIT","INSTALLMENT")) OutlinedTextField(expenseDueDate,{expenseDueDate=it},label={Text(tr("سررسید / تاریخ تسویه (شمسی)"))},modifier=Modifier.fillMaxWidth())
                    if(expensePaymentMethod=="CHEQUE") {
                        OutlinedTextField(expenseChequeNumber,{expenseChequeNumber=it},label={Text(tr("شماره چک پرداختی"))},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(expenseChequeDueDate,{expenseChequeDueDate=it},label={Text(tr("تاریخ سررسید چک (شمسی)"))},modifier=Modifier.fillMaxWidth())
                    }
                }
                Text(tr("روش پرداخت، مبلغ پرداخت‌شده و تعهد باقی‌مانده همراه هزینه در پرونده مالی پروژه ثبت می‌شوند؛ ثبت محلی به معنی تأیید نهایی نیست."),style=MaterialTheme.typography.bodySmall)
                Button(onClick={
                    val amount=financeDigits(expenseAmount)
                    val paid=if(expensePaidAmount.isBlank()) { if(expensePaymentMethod in setOf("CASH","CARD_TO_CARD","BANK_TRANSFER")) amount else 0L } else financeDigits(expensePaidAmount)
                    val due=if(expenseDueDate.isNotBlank()) SazehbanFormat.parseDateInputToEpochMillis(expenseDueDate) else null
                    val chequeDue=if(expenseChequeDueDate.isNotBlank()) SazehbanFormat.parseDateInputToEpochMillis(expenseChequeDueDate) else null
                    val employee=employeeName.trim()
                    val title=expenseTitle.trim()
                    if(employee.isBlank()||title.isBlank()||amount==null||amount<=0) notice="نام، شرح و مبلغ معتبر و مثبت لازم است."
                    else if(paid==null) notice="مبلغ پرداخت‌شده نامعتبر است؛ ورودی خالی فقط به‌معنای صفر است و مقدار نامعتبر پذیرفته نمی‌شود."
                    else if(paid<0L||paid>amount) notice="مبلغ پرداخت‌شده باید بین صفر و مبلغ کل هزینه باشد."
                    else if(expensePaymentMethod in setOf("CREDIT","INSTALLMENT") && due==null) notice="برای خرید نسیه یا اقساطی، تاریخ سررسید شمسی معتبر الزامی است."
                    else if(expensePaymentMethod=="CHEQUE" && (expenseChequeNumber.isBlank()||chequeDue==null)) notice="برای پرداخت چکی، شماره چک و تاریخ سررسید معتبر الزامی است."
                    else if (isSavingExpense) {
                        notice="ثبت همین هزینه در حال انجام است؛ از ثبت دوباره خودداری کنید."
                    } else {
                        isSavingExpense = true
                        val id=System.currentTimeMillis()
                        financeScope.launch {
                            try {
                                runCatching {
                                val now=System.currentTimeMillis()
                                database.finance().insertExpense(FinanceExpenseEntity(
                                    id="screen-expense-$id", organizationId=organizationId, projectId=roomProjectId,
                                    title=title, amount=amount, currency="IRR", employeeName=employee,
                                    vendorName=expenseVendorName.trim().ifBlank { null }, note=listOf(expenseNote.trim(), "پروژه: $project").filter { it.isNotBlank() }.joinToString(" | "), receiptUri=null,
                                    approvalState="SUBMITTED", paymentMethod=expensePaymentMethod,
                                    paymentTerms=expensePaymentTerms.trim(), dueDate=due,
                                    chequeNumber=expenseChequeNumber.trim().ifBlank { null }, chequeDueDate=chequeDue,
                                    paidAmount=paid, paymentStatus=if(paid==amount) "PAID" else if(paid>0L) "PARTIALLY_PAID" else "UNPAID",
                                    createdBy="local-device-unverified:$employee",
                                    createdAt=now, updatedAt=now
                                ))
                            }.onSuccess {
                                expenses.add(FinExpense(id,title,amount,employee,listOf(expenseVendorName.trim(), expenseNote.trim()).filter { it.isNotBlank() }.joinToString(" | "),"در انتظار حسابدار","","",financeDate(),expensePaymentMethod,expensePaymentTerms.trim(),paid,if(paid==amount) "PAID" else if(paid>0L) "PARTIALLY_PAID" else "UNPAID",due,expenseChequeNumber.trim().ifBlank { null },chequeDue))
                                expenseTitle="";expenseVendorName="";expenseAmount="";expenseNote="";expensePaymentTerms="";expenseDueDate="";expenseChequeNumber="";expenseChequeDueDate="";expensePaidAmount="";expensePaymentMethod="CASH";showExpenseDetails=false
                                notice="هزینه و شرایط پرداخت در پرونده مالی همین پروژه ثبت شد؛ هنوز به حسابدار سرور ارسال یا تأیید نشده است."
                                }.onFailure { notice="ثبت هزینه ناموفق بود: ${it.message ?: "خطای پایگاه داده"}" }
                            } finally {
                                isSavingExpense = false
                            }
                        }
                    }
                }, enabled=!isSavingExpense, modifier=Modifier.fillMaxWidth()){Text(if(isSavingExpense) "در حال ثبت…" else tr("ارسال برای تأیید"))}
                }
            }
            else->{
                Text(tr("گردش تأیید هزینه‌ها"),style=MaterialTheme.typography.titleMedium)
                Text(tr("حسابدار ابتدا بررسی می‌کند؛ سپس مدیر تأیید نهایی می‌دهد."))
                OutlinedTextField(expenseSearch,{expenseSearch=it},label={Text(tr("جست‌وجوی هزینه با شرح، نام، مبلغ یا تاریخ"))},modifier=Modifier.fillMaxWidth(),singleLine=true,trailingIcon={if(expenseSearch.isNotBlank()) TextButton(onClick={expenseSearch=""}){Text("پاک")}})
filteredExpenses.forEach{e->Card{Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(e.title+" — "+financeMoney(e.amount)+" ریال",style=MaterialTheme.typography.titleSmall)
                    Text(tr("ثبت‌کننده: ")+e.employee+" | "+financeDisplayDate(e.date));Text(tr("شرح: ")+e.note)
                    val methodLabel = when(e.paymentMethod) { "CASH" -> "نقدی"; "CARD_TO_CARD" -> "کارت‌به‌کارت"; "BANK_TRANSFER" -> "واریز بانکی"; "CHEQUE" -> "چکی"; "CREDIT" -> "نسیه"; "INSTALLMENT" -> "اقساطی"; else -> "تعیین‌نشده" }
                    Text("روش پرداخت: $methodLabel | پرداخت‌شده: ${financeMoney(e.paidAmount)} ریال | مانده: ${financeMoney((e.amount-e.paidAmount).coerceAtLeast(0L))} ریال")
                    if(e.paymentTerms.isNotBlank()) Text("شرایط: ${e.paymentTerms}")
                    if(e.dueDate!=null) Text("سررسید: ${SazehbanFormat.formatEpochMillisJalali(e.dueDate)}")
                    if(!e.chequeNumber.isNullOrBlank()) Text("چک: ${e.chequeNumber} | سررسید: ${e.chequeDueDate?.let { SazehbanFormat.formatEpochMillisJalali(it) } ?: "ثبت نشده"}")
                    Text(tr("وضعیت: ")+e.status)
                    Text(tr("تأیید یا رد نهایی این درخواست فقط پس از احراز هویت حسابدار و مدیر در سرور امکان‌پذیر است."),style=MaterialTheme.typography.bodySmall)
                    TextButton(onClick={notice="حذف درخواست هزینه از رابط محلی غیرفعال است؛ سوابق باید با مجوز و ردپای ممیزی اصلاح شوند."},enabled=false){Text(tr("حذف قفل است"))}
                }}}
                Text(tr("جمع هزینه‌های تأیید نهایی: ")+financeMoney(expenses.filter{it.status=="تأیید نهایی"}.sumOf{it.amount})+" ریال")
            }
        }
    }
}
