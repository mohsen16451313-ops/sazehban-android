package ir.sazehban.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import ir.sazehban.app.data.*
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private const val PURCHASE_ORG = "local-default-organization"
private data class PurchaseLineDraft(val description: String = "", val quantity: String = "1", val unit: String = "عدد", val unitPrice: String = "")
private data class PurchaseInstallmentDraft(val amount: String = "", val dueDate: String = "")
private data class ReceiptOcrDraft(val supplier: String = "", val invoiceNumber: String = "", val date: String = "", val amount: String = "", val rawText: String = "")
private fun parseReceiptOcr(text: String): ReceiptOcrDraft {
    val lines = text.lines().map { it.trim() }.filter { it.length >= 2 }
    val invoice = Regex("""(?i)(?:invoice|receipt|bill|no\.?|#)\s*[:：#-]?\s*([A-Z0-9/-]{3,})""").find(text)?.groupValues?.getOrNull(1).orEmpty()
    val date = Regex("""\b(?:20\d{2}[-/.]\d{1,2}[-/.]\d{1,2}|\d{1,2}[-/.]\d{1,2}[-/.]20\d{2})\b""").find(text)?.value.orEmpty()
    val amounts = Regex("""(?<![A-Za-z])(?:[\x24€£]\s*)?\d[\d,]*(?:\.\d{1,2})?(?![A-Za-z])""").findAll(text)
        .map { it.value.trim().removePrefix(36.toChar().toString()).removePrefix("€").removePrefix("£").trim() }.toList()
    return ReceiptOcrDraft(
        supplier = lines.firstOrNull { it.any(Char::isLetter) && !it.contains("invoice", true) && !it.contains("receipt", true) }.orEmpty(),
        invoiceNumber = invoice, date = date, amount = amounts.lastOrNull().orEmpty(), rawText = text.take(6000)
    )
}
private fun purchaseProjectId(name: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(name.trim().lowercase(Locale.ROOT).toByteArray())
    return bytes.take(16).joinToString("") { "%02x".format(it) }
}
private fun purchaseDate(s: String): Long? = SazehbanFormat.parseDateInputToEpochMillis(s)
private fun purchaseNumericInput(input: String): String {
    // Normalize Persian/Arabic digits and grouping separators without inserting
    // separators while typing. Keep invalid decimals visible so parsers reject them.
    return AccountingNumber.normalize(input).replace("٫", ".")
}
private fun purchaseMoneyInput(input: String, currency: String): String = purchaseNumericInput(input)
private fun purchaseMinor(s: String, currency: String): Long? =
    AccountingNumber.parseMoneyMinor(s, currency)
private fun purchaseMoney(n: Long, currency: String) =
    if (currency == AccountingCurrency.USD) "$" + String.format(Locale.US, "%,.2f", n / 100.0)
    else String.format(Locale.US, "%,d ریال", n)

private data class PurchaseVoiceDraft(
    val vendor: String = "",
    val invoiceNumber: String = "",
    val itemDescription: String = "",
    val amount: String = "",
    val paymentMethod: String? = null
)

/** Conservative voice extraction: only explicit phrases are mapped into financial fields. */
private fun parsePurchaseVoiceTranscript(spoken: String): PurchaseVoiceDraft {
    val invoiceNumber = Regex("""(?:شماره\s*فاکتور|فاکتور\s*(?:شماره\s*)?)\s*([0-9۰-۹٠-٩A-Za-z/-]+)""")
        .find(spoken)?.groupValues?.get(1).orEmpty()
    val vendor = Regex("""از\s+(?:فروشگاه\s+)?(.+?)(?=\s+(?:به\s+مبلغ|مبلغ|فاکتور|شماره)|$)""")
        .find(spoken)?.groupValues?.get(1)?.trim().orEmpty()
    val spokenItem = Regex("""(?:خریداری\s+کردم|خریدم|خرید)\s+(.+?)(?=\s+(?:از|به\s+مبلغ|مبلغ|فاکتور|شماره)|$)""")
        .find(spoken)?.groupValues?.get(1)?.trim().orEmpty()
    val item = spokenItem.ifBlank {
        val prefix = Regex("""^\s*(?:برای\s+پروژه\s+[^،,]+[،,]\s*)?(.+?)\s+از\s+(?:فروشگاه\s+)?""")
            .find(spoken)?.groupValues?.get(1)?.trim().orEmpty()
        prefix.removePrefix("خرید ").trim()
    }
    val amountMatch = Regex("""(?:به\s+)?(?:مبلغ|جمع)\s*[:：]?\s*([0-9۰-۹٠-٩][0-9۰-۹٠-٩,٬٫.]*)\s*(میلیارد|میلیون|هزار)?""")
        .find(spoken)
    val amount = amountMatch?.let { match ->
        val digits = AccountingNumber.normalize(match.groupValues[1]).filter(Char::isDigit)
        val multiplier = when (match.groupValues.getOrNull(2).orEmpty()) {
            "میلیارد" -> 1_000_000_000L
            "میلیون" -> 1_000_000L
            "هزار" -> 1_000L
            else -> 1L
        }
        runCatching { Math.multiplyExact(digits.toLong(), multiplier).toString() }.getOrNull()
    }.orEmpty()
    val method = when {
        spoken.contains("چک") -> "CHEQUE"
        spoken.contains("نقد") -> "CASH"
        spoken.contains("کارت به کارت") -> "CARD"
        spoken.contains("واریز") || spoken.contains("انتقال") -> "TRANSFER"
        else -> null
    }
    return PurchaseVoiceDraft(vendor, invoiceNumber, item, amount, method)
}

private fun purchaseSpeechIntent(context: Context, language: SazehbanLanguage): Intent {
    val locale = when (language) {
        SazehbanLanguage.PERSIAN -> "fa-IR"
        SazehbanLanguage.ARABIC -> "ar-SA"
        SazehbanLanguage.ENGLISH -> "en-US"
    }
    return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, locale)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PROMPT, "شرح خرید، فروشگاه و مبلغ را بیان کنید")
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }
}

class ProjectPurchasesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
        val projectName = intent.getStringExtra("project_name")?.takeIf { it.isNotBlank() }
            ?: prefs.getString("project_name", "پروژه نمونه") ?: "پروژه نمونه"
        val lang = SazehbanLanguage.load(this)
        setContent { SazehbanTheme {
                CompositionLocalProvider(
                    LocalSazehbanLanguage provides lang,
                    LocalLayoutDirection provides if (lang.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) { ProjectPurchasesScreen(this, projectName, purchaseProjectId(projectName), lang) { finish() } }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectPurchasesScreen(context: Context, projectName: String, projectId: String, lang: SazehbanLanguage, onBack: () -> Unit) {
    val db = remember { SazehbanDatabase.get(context) }
    val dao = remember { db.projectAccounting() }
    val scope = rememberCoroutineScope()
    val tr: (String, String, String) -> String = { fa, ar, en -> lang.text(fa, ar, en) }

    var showPurchaseAdvanced by remember { mutableStateOf(false) }
    var showPurchaseSummaryDetails by remember { mutableStateOf(false) }
    var receiptOcrDraft by remember { mutableStateOf<ReceiptOcrDraft?>(null) }
    var receiptOcrBusy by remember { mutableStateOf(false) }
    var receiptOcrSupplier by remember { mutableStateOf("") }
    var receiptOcrInvoice by remember { mutableStateOf("") }
    var receiptOcrDate by remember { mutableStateOf("") }
    var receiptOcrAmount by remember { mutableStateOf("") }
    var employeeName by remember { mutableStateOf("") }
    var vendor by remember { mutableStateOf("") }
    var section by remember { mutableStateOf("") }
    var invoiceNo by remember { mutableStateOf("") }
    var invoiceDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var dueDate by remember { mutableStateOf("") }
    var lineDrafts by remember { mutableStateOf(listOf(PurchaseLineDraft())) }
    var discount by remember { mutableStateOf("0") }
    var tax by remember { mutableStateOf("0") }
    var currency by remember { mutableStateOf(AccountingCurrency.IRR) }
    var terms by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("TRANSFER") }
    var initialPaid by remember { mutableStateOf("0") }
    var paidDate by remember { mutableStateOf(SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis())) }
    var attachment by remember { mutableStateOf<String?>(null) }
    var attachmentName by remember { mutableStateOf("") }
    var receiptAttachment by remember { mutableStateOf<String?>(null) }
    var receiptAttachmentName by remember { mutableStateOf("") }
    var voiceTarget by remember { mutableStateOf("purchase") }
    var voiceTranscript by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var invoices by remember { mutableStateOf<List<PurchaseInvoiceEntity>>(emptyList()) }
    var sectionTotals by remember { mutableStateOf<List<Pair<String, Long>>>(emptyList()) }
    var irrTotal by remember { mutableStateOf(0L) }
    var irrPaid by remember { mutableStateOf(0L) }
    var irrDue by remember { mutableStateOf(0L) }
    var usdTotal by remember { mutableStateOf(0L) }
    var usdPaid by remember { mutableStateOf(0L) }
    var usdDue by remember { mutableStateOf(0L) }
    var query by remember { mutableStateOf("") }
    var appliedQuery by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<PurchaseInvoiceEntity?>(null) }
    var pendingVoid by remember { mutableStateOf<PurchaseInvoiceEntity?>(null) }
    var voidReason by remember { mutableStateOf("") }
    var schedules by remember { mutableStateOf<List<PurchasePaymentScheduleEntity>>(emptyList()) }
    var paymentHistory by remember { mutableStateOf<List<PurchasePaymentEntity>>(emptyList()) }
    var nextPayment by remember { mutableStateOf("") }
    var paymentSubmitting by remember { mutableStateOf(false) }
    var nextPaymentMethod by remember { mutableStateOf("TRANSFER") }
    var reference by remember { mutableStateOf("") }
    var installmentDrafts by remember { mutableStateOf(listOf(PurchaseInstallmentDraft(dueDate = SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)))) }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty().trim()
        if (spoken.isBlank()) {
            message = tr("گفتاری دریافت نشد؛ دوباره تلاش کنید.", "لم يتم التقاط كلام؛ حاول مرة أخرى.", "No speech was recognized; try again.")
        } else {
            voiceTranscript = spoken
            if (voiceTarget == "employee") {
                employeeName = spoken
                message = tr("نام ثبت‌کننده از گفتار دریافت شد؛ بازبینی کنید.", "تم التقاط اسم المسجل صوتياً؛ راجعه.", "Submitter name captured; please review.")
            } else {
                val parsed = parsePurchaseVoiceTranscript(spoken)
                if (parsed.vendor.isNotBlank()) vendor = parsed.vendor
                if (parsed.invoiceNumber.isNotBlank()) invoiceNo = parsed.invoiceNumber
                if (parsed.itemDescription.isNotBlank() || parsed.amount.isNotBlank()) {
                    val first = lineDrafts.firstOrNull() ?: PurchaseLineDraft()
                    lineDrafts = listOf(first.copy(
                        description = parsed.itemDescription.ifBlank { first.description.ifBlank { "خرید ثبت‌شده با صدا" } },
                        quantity = "1",
                        unit = "مجموع",
                        unitPrice = parsed.amount.ifBlank { first.unitPrice }
                    )) + lineDrafts.drop(1)
                }
                parsed.paymentMethod?.let { method = it }
                notes = listOf(notes.trim(), "گفتار ثبت خرید: $spoken").filter { it.isNotBlank() }.joinToString("\n")
                message = if (parsed.amount.isBlank()) {
                    tr("متن دریافت شد؛ فروشگاه و شرح احتمالی وارد شد. مبلغ را با رقم وارد و همه فیلدها را بازبینی کنید.",
                        "تم التقاط النص؛ راجع المتجر والوصف وأدخل المبلغ بالأرقام.",
                        "Speech captured; review supplier and description, then enter the amount in digits.")
                } else {
                    tr("اطلاعات قابل تشخیص وارد شد؛ قبل از ذخیره مبلغ و شرح را حتماً بازبینی کنید.",
                        "تم إدخال المعلومات القابلة للتعرف؛ راجع المبلغ والوصف قبل الحفظ.",
                        "Recognized fields were filled; verify amount and description before saving.")
                }
            }
        }
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { voiceLauncher.launch(purchaseSpeechIntent(context, lang)) }
                .onFailure { message = tr("اجرای سرویس گفتار ممکن نیست؛ سرویس گفتار گوشی را بررسی کنید.", "تعذر تشغيل خدمة الصوت؛ تحقق من خدمة الهاتف.", "Speech service could not be started; check the phone's speech service.") }
        } else {
            message = tr("برای ثبت صوتی اجازه میکروفون لازم است.", "يلزم إذن الميكروفون للإدخال الصوتي.", "Microphone permission is required for voice entry.")
        }
    }
    fun startVoice(target: String) {
        voiceTarget = target
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching { voiceLauncher.launch(purchaseSpeechIntent(context, lang)) }
                .onFailure { message = tr("سرویس تشخیص گفتار در دسترس نیست.", "خدمة التعرف على الكلام غير متاحة.", "Speech recognition is unavailable.") }
        } else {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val path = runCatching {
                val dir = File(context.filesDir, "project-documents/" + projectId + "/invoices").apply { mkdirs() }
                val mime = context.contentResolver.getType(uri).orEmpty()
                val ext = if (mime.contains("pdf")) ".pdf" else if (mime.contains("png")) ".png" else ".jpg"
                val target = File(dir, "invoice-" + UUID.randomUUID() + ext)
                context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                target.relativeTo(context.filesDir).invariantSeparatorsPath
            }.getOrNull()
            if (path != null) {
                attachment = path
                attachmentName = path.substringAfterLast('/')
                message = tr("فایل فاکتور در فضای خصوصی برنامه ذخیره شد.", "تم حفظ ملف الفاتورة في مساحة التطبيق الخاصة.", "Invoice file copied to app-private storage.")
            } else message = tr("ذخیره فایل ناموفق بود.", "فشل حفظ الملف.", "Could not store invoice file.")
        }
    }

    val receiptFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val path = runCatching {
                val dir = File(context.filesDir, "project-documents/" + projectId + "/receipts").apply { mkdirs() }
                val mime = context.contentResolver.getType(uri).orEmpty()
                val ext = if (mime.contains("pdf")) ".pdf" else if (mime.contains("png")) ".png" else ".jpg"
                val target = File(dir, "receipt-" + UUID.randomUUID() + ext)
                context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                target.relativeTo(context.filesDir).invariantSeparatorsPath
            }.getOrNull()
            if (path != null) {
                receiptAttachment = path
                receiptAttachmentName = path.substringAfterLast('/')
                if (path.endsWith(".pdf", ignoreCase = true)) {
                    message = tr("فایل PDF ذخیره شد؛ خواندن خودکار PDF هنوز فعال نیست. اطلاعات را بازبینی و وارد کنید.", "تم حفظ PDF؛ القراءة التلقائية غير متاحة بعد.", "PDF saved; automatic PDF reading is not available yet.")
                } else {
                    receiptOcrBusy = true
                    message = tr("در حال خواندن متن تصویر روی دستگاه…", "جارٍ قراءة نص الصورة على الجهاز…", "Reading image text on this device…")
                    runCatching {
                        val image = InputImage.fromFilePath(context, Uri.fromFile(File(context.filesDir, path)))
                        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        recognizer.process(image)
                            .addOnSuccessListener { result ->
                                recognizer.close()
                                val draft = parseReceiptOcr(result.text)
                                receiptOcrDraft = draft
                                receiptOcrSupplier = draft.supplier
                                receiptOcrInvoice = draft.invoiceNumber
                                receiptOcrDate = draft.date
                                receiptOcrAmount = draft.amount
                                receiptOcrBusy = false
                                message = tr("متن تصویر خوانده شد؛ اطلاعات پیشنهادی را بررسی و تأیید کنید.", "تمت قراءة الصورة؛ راجع البيانات المقترحة.", "Image text read; review the suggested fields.")
                            }
                            .addOnFailureListener {
                                recognizer.close()
                                receiptOcrBusy = false
                                message = tr("خواندن تصویر ناموفق بود؛ فایل ذخیره شده است.", "تعذرت قراءة الصورة؛ الملف محفوظ.", "Image reading failed; the file is saved.")
                            }
                    }.onFailure {
                        receiptOcrBusy = false
                        message = tr("پردازش تصویر شروع نشد؛ فایل ذخیره شده است.", "تعذر بدء معالجة الصورة؛ الملف محفوظ.", "Image processing could not start; the file is saved.")
                    }
                }
            } else message = tr("ذخیره رسید ناموفق بود.", "فشل حفظ الإيصال.", "Could not store purchase receipt.")
        }
    }

    fun refresh() {
        scope.launch {
            invoices = runCatching { dao.invoices(PURCHASE_ORG, projectId) }.getOrDefault(emptyList())
            irrTotal = runCatching { dao.projectPurchases(PURCHASE_ORG, projectId, AccountingCurrency.IRR) }.getOrDefault(0L)
            irrPaid = runCatching { dao.projectPaid(PURCHASE_ORG, projectId, AccountingCurrency.IRR) }.getOrDefault(0L)
            irrDue = runCatching { dao.projectPayable(PURCHASE_ORG, projectId, AccountingCurrency.IRR) }.getOrDefault(0L)
            usdTotal = runCatching { dao.projectPurchases(PURCHASE_ORG, projectId, AccountingCurrency.USD) }.getOrDefault(0L)
            usdPaid = runCatching { dao.projectPaid(PURCHASE_ORG, projectId, AccountingCurrency.USD) }.getOrDefault(0L)
            usdDue = runCatching { dao.projectPayable(PURCHASE_ORG, projectId, AccountingCurrency.USD) }.getOrDefault(0L)
            sectionTotals = runCatching { dao.sections(PURCHASE_ORG, projectId).map { it.name to dao.sectionPurchases(PURCHASE_ORG, projectId, it.id, currency) } }.getOrDefault(emptyList())
            selected?.let {
                schedules = runCatching { dao.paymentSchedule(PURCHASE_ORG, projectId, it.id) }.getOrDefault(emptyList())
                paymentHistory = runCatching { dao.paymentHistory(PURCHASE_ORG, projectId, it.id) }.getOrDefault(emptyList())
            }
        }
    }
    LaunchedEffect(projectId) { refresh() }
    LaunchedEffect(currency) { refresh() }

    receiptOcrDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { receiptOcrDraft = null },
            title = { Text(tr("بررسی اطلاعات خوانده‌شده", "مراجعة البيانات المقروءة", "Review scanned details")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("این اطلاعات پیشنهادی‌اند؛ پس از تأیید شما وارد فرم می‌شوند و هنوز ثبت مالی انجام نمی‌شود.", "هذه بيانات مقترحة فقط ولن يتم تسجيل قيد مالي الآن.", "These are suggestions only; no financial entry is posted now."), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(receiptOcrSupplier, { receiptOcrSupplier = it }, label = { Text(tr("فروشگاه / تأمین‌کننده", "المتجر / المورد", "Supplier")) })
                    OutlinedTextField(receiptOcrInvoice, { receiptOcrInvoice = it }, label = { Text(tr("شماره فاکتور", "رقم الفاتورة", "Invoice number")) })
                    OutlinedTextField(receiptOcrDate, { receiptOcrDate = it }, label = { Text(tr("تاریخ خوانده‌شده", "التاريخ المقروء", "Detected date")) })
                    OutlinedTextField(receiptOcrAmount, { receiptOcrAmount = it }, label = { Text(tr("مبلغ پیشنهادی؛ واحد پول را کنترل کنید", "المبلغ المقترح؛ تحقق من العملة", "Suggested amount; verify currency")) })
                    Text(tr("متن خام تشخیص‌داده‌شده", "النص المستخرج", "Recognized text"), style = MaterialTheme.typography.labelMedium)
                    Text(draft.rawText.take(1000), style = MaterialTheme.typography.bodySmall)
                    Text(tr("محدودیت فعلی: موتور روی دستگاه متن لاتین را می‌خواند؛ فیش فارسی/عربی ممکن است ناقص تشخیص داده شود.", "المحرك الحالي يدعم الأحرف اللاتينية؛ قد تكون قراءة العربية والفارسية ناقصة.", "Current on-device OCR reads Latin script; Persian/Arabic receipts may be incomplete."), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (receiptOcrSupplier.isNotBlank()) vendor = receiptOcrSupplier
                    if (receiptOcrInvoice.isNotBlank()) invoiceNo = receiptOcrInvoice
                    val normalizedDate = receiptOcrDate.replace('.', '/').replace('-', '/')
                    // Apply only visibly Jalali dates; never reinterpret Gregorian dates as Jalali.
                    if (normalizedDate.matches(Regex("""14\d{2}/\d{1,2}/\d{1,2}""")) && purchaseDate(normalizedDate) != null) invoiceDate = normalizedDate
                    if (receiptOcrAmount.isNotBlank()) {
                        val candidate = purchaseNumericInput(receiptOcrAmount)
                        if (purchaseMinor(candidate, currency) != null) {
                            val first = lineDrafts.firstOrNull() ?: PurchaseLineDraft()
                            lineDrafts = listOf(first.copy(quantity = "1", unit = "مجموع", unitPrice = candidate))
                        }
                    }
                    receiptOcrDraft = null
                    message = tr("اطلاعات وارد فرم شد؛ پیش از ثبت، همه موارد و مبلغ را کنترل کنید.", "نُقلت البيانات إلى النموذج؛ تحقق منها قبل الحفظ.", "Details copied to the form; verify all fields before saving.")
                }) { Text(tr("تأیید و انتقال به فرم", "تأكيد ونقل إلى النموذج", "Confirm and fill form")) }
            },
            dismissButton = { TextButton(onClick = { receiptOcrDraft = null }) { Text(tr("رد کردن", "تجاهل", "Discard")) } }
        )
    }

    val parsedLines = lineDrafts.map { line ->
        val qty = AccountingNumber.parseQuantityMilli(line.quantity) ?: 0L
        val price = purchaseMinor(line.unitPrice, currency) ?: 0L
        Triple(line, qty, price)
    }
    val subtotal = parsedLines.sumOf { (_, qty, price) ->
        runCatching { java.math.BigDecimal.valueOf(qty).multiply(java.math.BigDecimal.valueOf(price)).divide(java.math.BigDecimal.valueOf(1000), 0, java.math.RoundingMode.HALF_UP).longValueExact() }.getOrDefault(0L)
    }
    val parsedDiscountMinor = purchaseMinor(discount, currency)
    val parsedTaxMinor = purchaseMinor(tax, currency)
    val discountMinor = parsedDiscountMinor ?: 0L
    val taxMinor = parsedTaxMinor ?: 0L
    val total = (subtotal - discountMinor + taxMinor).coerceAtLeast(0L)
    val vendorGroups = remember(invoices) { invoices.filter { it.status != "SUBMITTED" }.groupBy { it.vendorNameSnapshot to it.currency } }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(tr("حساب خرید پروژه", "حساب مشتريات المشروع", "Project purchase ledger")) },
            navigationIcon = { TextButton(onClick = onBack) { Text(tr("بازگشت", "رجوع", "Back")) } }
        )
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(projectName, style = MaterialTheme.typography.titleLarge)
                        Text(tr("واحد پول مستقل از زبان برنامه انتخاب می‌شود.", "تُحدد العملة بشكل مستقل عن لغة التطبيق.", "Currency is selected independently from app language."))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(currency == AccountingCurrency.IRR, { currency = AccountingCurrency.IRR }, label = { Text("ریال IRR") })
                            FilterChip(currency == AccountingCurrency.USD, { currency = AccountingCurrency.USD }, label = { Text("دلار USD") })
                        }
                        HorizontalDivider()
                        Text(tr("خلاصه خرید", "ملخص المشتريات", "Purchase summary"), style = MaterialTheme.typography.titleMedium)
                        val selectedTotal = if (currency == AccountingCurrency.IRR) irrTotal else usdTotal
                        val selectedPaid = if (currency == AccountingCurrency.IRR) irrPaid else usdPaid
                        val selectedDue = if (currency == AccountingCurrency.IRR) irrDue else usdDue
                        Text(tr("مجموع خرید: ", "إجمالي المشتريات: ", "Total purchases: ") + purchaseMoney(selectedTotal, currency), style = MaterialTheme.typography.titleMedium)
                        Text(tr("پرداخت‌شده: ", "المدفوع: ", "Paid: ") + purchaseMoney(selectedPaid, currency))
                        Text(tr("مانده: ", "المتبقي: ", "Remaining: ") + purchaseMoney(selectedDue, currency))
                        TextButton(onClick = { showPurchaseSummaryDetails = !showPurchaseSummaryDetails }) {
                            Text(if (showPurchaseSummaryDetails) tr("بستن جزئیات حساب", "إخفاء تفاصيل الحساب", "Hide account details") else tr("جزئیات حساب", "تفاصيل الحساب", "Account details"))
                        }
                        if (showPurchaseSummaryDetails) {
                            Text(tr("در انتظار بررسی: ", "بانتظار المراجعة: ", "Awaiting review: ") + invoices.count { it.status == "SUBMITTED" })
                            Text(tr("خرید ریالی: ", "المشتريات بالريال: ", "IRR purchases: ") + purchaseMoney(irrTotal, AccountingCurrency.IRR) + "  |  " + tr("پرداخت", "مدفوع", "Paid") + ": " + purchaseMoney(irrPaid, AccountingCurrency.IRR))
                            Text(tr("خرید دلاری: ", "المشتريات بالدولار: ", "USD purchases: ") + purchaseMoney(usdTotal, AccountingCurrency.USD) + "  |  " + tr("پرداخت", "مدفوع", "Paid") + ": " + purchaseMoney(usdPaid, AccountingCurrency.USD))
                            Text(tr("این خلاصه فقط فاکتورهای ثبت‌شده در دفتر خرید را نشان می‌دهد.", "يعرض هذا الملخص فواتير دفتر المشتريات فقط.", "This summary covers purchase-ledger invoices only."), style = MaterialTheme.typography.bodySmall)
                        }
                        if (sectionTotals.isNotEmpty()) {
                            HorizontalDivider()
                            Text(tr("جمع خرید به تفکیک بخش", "المشتريات حسب القسم", "Purchases by section"), style = MaterialTheme.typography.titleSmall)
                            sectionTotals.forEach { Text(it.first + ": " + purchaseMoney(it.second, currency)) }
                        }
                    }
                }
            }
            item {
                Text(tr("ثبت فاکتور فروشگاه", "تسجيل فاتورة متجر", "Register store invoice"), style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = { startVoice("purchase") }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("🎙 ثبت سریع خرید با گفتار", "🎙 تسجيل الشراء صوتياً", "🎙 Quick voice purchase entry"))
                }
                Text(tr("مثال: «۲۰ کیسه سیمان از فروشگاه الف به مبلغ ۱۸ میلیون ریال خریدم». عدد مبلغ را واضح بگویید و نتیجه را بازبینی کنید.",
                    "مثال: «اشتريت ٢٠ كيس إسمنت من متجر ألف بمبلغ ١٨ مليون ريال». راجع النتيجة قبل الحفظ.",
                    "Example: “Bought 20 bags of cement from Store A for 18 million rials.” Review the result before saving."),
                    style = MaterialTheme.typography.bodySmall)
                if (voiceTranscript.isNotBlank()) {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text(tr("متن تشخیص‌داده‌شده", "النص المتعرف عليه", "Recognized speech"), style = MaterialTheme.typography.labelMedium)
                            Text(voiceTranscript)
                        }
                    }
                }
                OutlinedTextField(employeeName, { employeeName = it }, label = { Text(tr("نام کارمند ثبت‌کننده", "اسم الموظف المسجل", "Employee / submitter name")) },
                    modifier = Modifier.fillMaxWidth(), trailingIcon = { TextButton(onClick = { startVoice("employee") }) { Text("🎙") } })
                OutlinedTextField(vendor, { vendor = it }, label = { Text(tr("نام فروشگاه / تأمین‌کننده", "اسم المتجر / المورد", "Store / supplier")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(invoiceNo, { invoiceNo = it }, label = { Text(tr("شماره فاکتور", "رقم الفاتورة", "Invoice number")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(invoiceDate, { invoiceDate = it }, label = { Text(tr("تاریخ فاکتور شمسی YYYY/MM/DD", "تاريخ الفاتورة YYYY/MM/DD", "Invoice date YYYY/MM/DD")) }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { showPurchaseAdvanced = !showPurchaseAdvanced }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showPurchaseAdvanced) tr("بستن جزئیات بیشتر", "إخفاء التفاصيل الإضافية", "Hide extra details") else tr("جزئیات بیشتر (اختیاری)", "تفاصيل إضافية (اختياري)", "More details (optional)"))
                }
                if (showPurchaseAdvanced) {
                    OutlinedTextField(section, { section = it }, label = { Text(tr("بخش پروژه", "قسم المشروع", "Project section")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(dueDate, { dueDate = it }, label = { Text(tr("تاریخ سررسید شمسی YYYY/MM/DD", "تاريخ الاستحقاق", "Due date YYYY/MM/DD")) }, modifier = Modifier.fillMaxWidth())
                }
                Text(tr("ریز اقلام فاکتور", "تفاصيل بنود الفاتورة", "Invoice line items"), style = MaterialTheme.typography.titleSmall)
                lineDrafts.forEachIndexed { index, line ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("ردیف ", "البند ", "Line ") + (index + 1))
                            OutlinedTextField(line.description, { v -> lineDrafts = lineDrafts.toMutableList().also { it[index] = line.copy(description = v) } }, label = { Text(tr("شرح کالا / خدمات", "وصف السلعة / الخدمة", "Item / service")) }, modifier = Modifier.fillMaxWidth())
                            if (showPurchaseAdvanced) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(line.quantity, { v -> lineDrafts = lineDrafts.toMutableList().also { it[index] = line.copy(quantity = purchaseNumericInput(v)) } }, label = { Text(tr("تعداد", "الكمية", "Quantity")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                                OutlinedTextField(line.unit, { v -> lineDrafts = lineDrafts.toMutableList().also { it[index] = line.copy(unit = v) } }, label = { Text(tr("واحد", "الوحدة", "Unit")) }, modifier = Modifier.weight(1f))
                            }
                            }
                            OutlinedTextField(line.unitPrice, { v -> lineDrafts = lineDrafts.toMutableList().also { it[index] = line.copy(unitPrice = purchaseMoneyInput(v, currency)) } }, label = { Text(tr("قیمت واحد", "سعر الوحدة", "Unit price")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                            if (lineDrafts.size > 1) TextButton(onClick = { lineDrafts = lineDrafts.filterIndexed { i, _ -> i != index } }) { Text(tr("حذف ردیف", "حذف البند", "Remove line")) }
                        }
                    }
                }
                OutlinedButton(onClick = { lineDrafts = lineDrafts + PurchaseLineDraft() }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("＋ افزودن ردیف کالا", "＋ إضافة بند", "＋ Add line item"))
                }
                if (showPurchaseAdvanced) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(discount, { discount = purchaseMoneyInput(it, currency) }, label = { Text(tr("تخفیف", "الخصم", "Discount")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(tax, { tax = purchaseMoneyInput(it, currency) }, label = { Text(tr("مالیات", "الضريبة", "Tax")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                Text(tr("جمع فاکتور: ", "إجمالي الفاتورة: ", "Invoice total: ") + purchaseMoney(total, currency), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(terms, { terms = it }, label = { Text(tr("شرایط پرداخت", "شروط الدفع", "Payment terms")) }, modifier = Modifier.fillMaxWidth())
                Text(tr("برنامه اقساط و سررسیدها", "جدول الأقساط ومواعيد الاستحقاق", "Installment schedule"), style = MaterialTheme.typography.titleSmall)
                installmentDrafts.forEachIndexed { index, installment ->
                    Card {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("قسط ", "القسط ", "Installment ") + (index + 1))
                            OutlinedTextField(installment.amount, { value -> installmentDrafts = installmentDrafts.toMutableList().also { it[index] = installment.copy(amount = purchaseMoneyInput(value, currency)) } }, label = { Text(tr("مبلغ قسط", "مبلغ القسط", "Installment amount")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(installment.dueDate, { value -> installmentDrafts = installmentDrafts.toMutableList().also { it[index] = installment.copy(dueDate = value) } }, label = { Text(tr("سررسید YYYY-MM-DD", "تاريخ الاستحقاق YYYY-MM-DD", "Due date YYYY-MM-DD")) }, modifier = Modifier.fillMaxWidth())
                            if (installmentDrafts.size > 1) TextButton(onClick = { installmentDrafts = installmentDrafts.filterIndexed { i, _ -> i != index } }) { Text(tr("حذف قسط", "حذف القسط", "Remove installment")) }
                        }
                    }
                }
                OutlinedButton(onClick = { installmentDrafts = installmentDrafts + PurchaseInstallmentDraft(dueDate = SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis() + 60L * (installmentDrafts.size + 1) * 24 * 60 * 60 * 1000)) }, modifier = Modifier.fillMaxWidth()) { Text(tr("＋ افزودن قسط", "＋ إضافة قسط", "＋ Add installment")) }
                OutlinedTextField(notes, { notes = it }, label = { Text(tr("توضیحات", "ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(initialPaid, { initialPaid = purchaseMoneyInput(it, currency) }, label = { Text(tr("پرداخت انجام‌شده تا این لحظه", "المدفوع حتى الآن", "Paid so far")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(paidDate, { paidDate = it }, label = { Text(tr("تاریخ پرداخت", "تاريخ الدفع", "Payment date")) }, modifier = Modifier.fillMaxWidth())
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(method, {}, readOnly = true, label = { Text(tr("روش پرداخت", "طريقة الدفع", "Payment method")) }, modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth())
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        listOf("CASH", "CARD", "TRANSFER", "CHEQUE", "CREDIT", "OTHER").forEach {
                            DropdownMenuItem(text = { Text(it) }, onClick = { method = it; expanded = false })
                        }
                    }
                }
                OutlinedButton(onClick = { filePicker.launch(arrayOf("image/*", "application/pdf")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (attachmentName.isBlank()) tr("افزودن اسکن یا PDF فاکتور", "إرفاق صورة ممسوحة أو PDF", "Attach scanned invoice / PDF") else attachmentName)
                }
                OutlinedButton(onClick = { receiptFilePicker.launch(arrayOf("image/*", "application/pdf")) }, enabled = !receiptOcrBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (receiptOcrBusy) tr("در حال خواندن تصویر…", "جارٍ قراءة الصورة…", "Reading image…") else if (receiptAttachmentName.isBlank()) tr("افزودن عکس یا PDF رسید خرید", "إرفاق صورة أو PDF لإيصال الشراء", "Attach purchase receipt image / PDF") else receiptAttachmentName)
                }
                }
                Button(onClick = {
                    val issue = purchaseDate(invoiceDate)
                    val due = if (dueDate.isBlank()) null else purchaseDate(dueDate)
                    val paid = purchaseMinor(initialPaid, currency)
                    val paidAt = if ((paid ?: 0L) > 0L) purchaseDate(paidDate) else null
                    val effectiveInstallments = if (showPurchaseAdvanced) installmentDrafts else listOf(PurchaseInstallmentDraft(total.toString(), invoiceDate))
                    val installmentAmounts = effectiveInstallments.map { purchaseMinor(it.amount, currency) }
                    val installmentDates = effectiveInstallments.map { purchaseDate(it.dueDate) }
                    val installmentTotal = installmentAmounts.filterNotNull().sum()
                    if (employeeName.isBlank() || vendor.isBlank() || invoiceNo.isBlank() || lineDrafts.isEmpty() || parsedLines.any { it.first.description.isBlank() || it.second <= 0L || it.third <= 0L } || issue == null ||
                        (dueDate.isNotBlank() && due == null) || effectiveInstallments.isEmpty() || installmentAmounts.any { it == null || it <= 0L } || installmentDates.any { it == null } || installmentTotal != total ||
                        parsedDiscountMinor == null || parsedTaxMinor == null || discountMinor > subtotal + taxMinor || paid == null || paid > total || (paid > 0L && paidAt == null)
                    ) {
                        message = tr("فیلدهای ضروری، مبلغ یا تاریخ را بررسی کن.", "تحقق من الحقول المطلوبة والمبلغ والتاريخ.", "Check required fields, amount and dates.")
                    } else {
                        val now = System.currentTimeMillis()
                        val vendorId = UUID.randomUUID().toString()
                        val invoiceId = UUID.randomUUID().toString()
                        val scheduleIds = effectiveInstallments.map { UUID.randomUUID().toString() }
                        val sectionId = if (section.isBlank()) null else purchaseProjectId(projectId + ":section:" + section.trim().lowercase())
                        scope.launch {
                            val saved = runCatching {
                                db.withTransaction {
                                    if (dao.duplicateInvoiceCount(PURCHASE_ORG, projectId, vendor.trim(), invoiceNo.trim()) > 0) {
                                        throw IllegalStateException("این شماره فاکتور قبلاً برای همین فروشگاه در این پروژه ثبت شده است.")
                                    }
                                    dao.insertVendor(PurchaseVendorEntity(vendorId, PURCHASE_ORG, projectId, vendor.trim(), vendor.trim().lowercase(), null, null, null, "", false, now, now))
                                    if (sectionId != null && dao.sections(PURCHASE_ORG, projectId).none { it.id == sectionId }) {
                                        dao.insertSection(ProjectSectionEntity(sectionId, PURCHASE_ORG, projectId, section.trim(), section.trim().lowercase().replace(" ", "-"), 0, false, now, now))
                                    }
                                    dao.insertInvoice(PurchaseInvoiceEntity(
                                        invoiceId, PURCHASE_ORG, projectId, sectionId, vendorId, vendor.trim(), invoiceNo.trim(),
                                        issue, due, subtotal, discountMinor, taxMinor, total, currency, terms.trim(),
                                        listOf(notes.trim(), "پروژه: $projectName",
                                            "اقلام: " + parsedLines.joinToString("، ") { it.first.description.trim() })
                                            .filter { it.isNotBlank() }.joinToString(" | "),
                                        if (attachment == null) "MANUAL" else if (attachment!!.endsWith(".pdf")) "SCAN_PDF" else "SCAN_IMAGE",
                                        attachment, "SUBMITTED",
                                        employeeName.trim(), now, now
                                    ))
                                    dao.insertInvoiceLines(parsedLines.map { (line, qty, price) ->
                                        val lineTotal = java.math.BigDecimal.valueOf(qty).multiply(java.math.BigDecimal.valueOf(price)).divide(java.math.BigDecimal.valueOf(1000), 0, java.math.RoundingMode.HALF_UP).longValueExact()
                                        PurchaseInvoiceLineEntity(UUID.randomUUID().toString(), PURCHASE_ORG, projectId, invoiceId, line.description.trim(), null, qty, line.unit.trim(), price, lineTotal, now)
                                    })
                                    var remainingInitialPaid = paid
                                    val scheduleRows = effectiveInstallments.mapIndexed { index, draft ->
                                        val amount = installmentAmounts[index]!!
                                        val allocated = minOf(remainingInitialPaid, amount)
                                        remainingInitialPaid -= allocated
                                        PurchasePaymentScheduleEntity(
                                            scheduleIds[index], PURCHASE_ORG, projectId, invoiceId, amount, allocated, currency,
                                            method, listOf(terms.trim(), "ثبت‌کننده: ${employeeName.trim()}", "پروژه: $projectName").filter { it.isNotBlank() }.joinToString(" | "), installmentDates[index], if (allocated > 0L) paidAt else null, null, null,
                                            "PENDING_APPROVAL",
                                            now, now
                                        ).copy(receiptPath = if (index == 0) receiptAttachment else null)
                                    }
                                    dao.insertPaymentSchedule(scheduleRows)
                                    // Initial paid amounts are real ledger entries too; keep them
                                    // visible in payment history with the same project and submitter.
                                    scheduleRows.filter { it.paidMinor > 0L }.forEach { schedule ->
                                        dao.insertPayment(PurchasePaymentEntity(
                                            UUID.randomUUID().toString(), PURCHASE_ORG, projectId, invoiceId, schedule.id,
                                            schedule.paidMinor, currency, method, schedule.paidAt ?: now, null,
                                            schedule.receiptPath,
                                            "پرداخت اولیه فاکتور | ثبت‌کننده: ${employeeName.trim()} | پروژه: $projectName",
                                            now
                                        ))
                                    }
                                }
                            }
                            if (saved.isSuccess) {
                                message = tr("خرید ثبت اولیه شد و برای بررسی حسابدار/مدیر در همین دستگاه نگهداری می‌شود؛ هنوز هزینه قطعی یا پرداخت تأییدشده نیست.",
                                    "تم تسجيل الشراء مبدئياً وحفظه على هذا الجهاز لمراجعة المحاسب/المدير؛ لم يصبح مصروفاً نهائياً أو دفعة معتمدة.",
                                    "Purchase submitted locally for accountant/manager review; it is not yet a final expense or approved payment.")
                                vendor = ""; invoiceNo = ""; lineDrafts = listOf(PurchaseLineDraft()); discount = "0"; tax = "0"; terms = ""; notes = ""; initialPaid = "0"; attachment = null; attachmentName = ""; receiptAttachment = null; receiptAttachmentName = ""; voiceTranscript = ""; installmentDrafts = listOf(PurchaseInstallmentDraft(dueDate = SazehbanFormat.formatEpochMillisJalali(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000)))
                                refresh()
                            } else message = tr("ثبت ناموفق: ", "فشل التسجيل: ", "Save failed: ") + (saved.exceptionOrNull()?.message ?: "")
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(tr("ذخیره فاکتور", "حفظ الفاتورة", "Save invoice")) }
            }
            item {
                HorizontalDivider()
                Text(tr("فاکتورهای پروژه", "فواتير المشروع", "Project invoices"), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(query, { query = it }, label = { Text(tr("جستجوی فروشگاه یا شماره فاکتور", "ابحث عن متجر أو رقم فاتورة", "Search supplier or invoice number")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { appliedQuery = query.trim() }, modifier = Modifier.weight(1f)) { Text(tr("تأیید و اجرای جست‌وجو", "تأكيد البحث", "Apply search")) }
                    OutlinedButton(onClick = { query = ""; appliedQuery = "" }) { Text(tr("پاک‌کردن", "مسح", "Clear")) }
                }
                if (vendorGroups.isNotEmpty()) {
                    Text(tr("حساب تجمیعی فروشگاه‌ها", "الحساب المجمع للمتاجر", "Supplier account summaries"), style = MaterialTheme.typography.titleSmall)
                    vendorGroups.forEach { (key, records) ->
                        Card {
                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                Text(key.first, style = MaterialTheme.typography.titleMedium)
                                Text(tr("تعداد فاکتور: ", "عدد الفواتير: ", "Invoices: ") + records.size)
                                Text(tr("جمع خرید: ", "إجمالي الشراء: ", "Purchases: ") + purchaseMoney(records.sumOf { it.totalMinor }, key.second))
                            }
                        }
                    }
                }
            }
            items(invoices.filter { SazehbanSearch.matchesAny(appliedQuery, it.vendorNameSnapshot, it.invoiceNumber, it.createdBy, it.notes, it.paymentTerms, it.totalMinor.toString(), it.issueDate.toString(), it.dueDate?.toString().orEmpty()) }) { inv ->
                Card {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(inv.vendorNameSnapshot, style = MaterialTheme.typography.titleMedium)
                        Text(tr("شماره: ", "الرقم: ", "No.: ") + inv.invoiceNumber)
                        Text(purchaseMoney(inv.totalMinor, inv.currency) + " • " + inv.status)
                        Text(tr("ثبت‌کننده: ", "المسجل: ", "Submitted by: ") + inv.createdBy, style = MaterialTheme.typography.bodySmall)
                        if (inv.status == "SUBMITTED") Text(tr("در انتظار بررسی؛ در جمع قطعی و پرداخت مجاز محاسبه نمی‌شود.", "بانتظار المراجعة؛ لا يدخل في الإجماليات النهائية ولا يسمح بالدفع.", "Awaiting review; excluded from finalized totals and payment actions."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        Row {
                            TextButton(onClick = {
                                selected = inv
                                scope.launch {
                                    schedules = dao.paymentSchedule(PURCHASE_ORG, projectId, inv.id)
                                    paymentHistory = dao.paymentHistory(PURCHASE_ORG, projectId, inv.id)
                                }
                            }) { Text(tr("جزئیات / پرداخت", "التفاصيل / الدفع", "Details / payment")) }
                            TextButton(onClick = {
                                scope.launch {
                                    val lines = dao.invoiceLines(PURCHASE_ORG, projectId, inv.id)
                                    val lineText = lines.joinToString("\\n") { it.description + " | " + it.quantityMilli / 1000.0 + " " + it.unit + " × " + purchaseMoney(it.unitPriceMinor, inv.currency) + " = " + purchaseMoney(it.lineTotalMinor, inv.currency) }
                                    val text = "Project: " + projectName + "\\nSupplier: " + inv.vendorNameSnapshot + "\\nInvoice: " + inv.invoiceNumber + "\\nItems:\\n" + lineText + "\\nDiscount: " + purchaseMoney(inv.discountMinor, inv.currency) + "\\nTax: " + purchaseMoney(inv.taxMinor, inv.currency) + "\\nTotal: " + purchaseMoney(inv.totalMinor, inv.currency) + "\\nTerms: " + inv.paymentTerms
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Invoice", text))
                                    message = tr("جزئیات فاکتور کپی شد.", "تم نسخ تفاصيل الفاتورة.", "Invoice details copied.")
                                }
                            }) { Text(tr("کپی جزئیات فاکتور", "نسخ تفاصيل الفاتورة", "Copy invoice details")) }
                            TextButton(onClick = { pendingVoid = inv; voidReason = "" }) {
                                Text(tr("لغو فاکتور", "إلغاء الفاتورة", "Void invoice"), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (inv.attachmentPath != null) Text(tr("فاکتور پیوست: ", "الفاتورة المرفقة: ", "Invoice attachment: ") + inv.attachmentPath.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            selected?.let { inv ->
                item {
                    HorizontalDivider()
                    Text(tr("ثبت پرداخت برای ", "تسجيل دفعة لـ ", "Record payment for ") + inv.invoiceNumber, style = MaterialTheme.typography.titleMedium)
                    schedules.forEach { s ->
                        Text(s.paymentMethod + " • " + s.status + " • " + purchaseMoney(s.paidMinor, s.currency) + " / " + purchaseMoney(s.amountMinor, s.currency))
                        if (s.receiptPath != null) Text(tr("رسید پیوست: ", "الإيصال المرفق: ", "Receipt attachment: ") + s.receiptPath.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall)
                    }
                    if (inv.status == "SUBMITTED") {
                        Text(tr("این درخواست هنوز تأیید نشده است؛ ثبت پرداخت جدید تا بررسی مجاز نیست.",
                            "لم تتم الموافقة على هذا الطلب بعد؛ لا يمكن تسجيل دفعة جديدة قبل المراجعة.",
                            "This submission is not approved yet; new payments are locked until review."),
                            color = MaterialTheme.colorScheme.tertiary)
                    }
                    Text(tr("تاریخچه پرداخت‌ها", "سجل الدفعات", "Payment history"), style = MaterialTheme.typography.titleSmall)
                    paymentHistory.forEach { p ->
                        Text(purchaseMoney(p.amountMinor, p.currency) + " • " + SazehbanFormat.formatEpochMillisJalali(p.paidAt) + " • " + p.paymentMethod + (p.referenceNumber?.let { " • " + it } ?: ""))
                    }
                    OutlinedTextField(nextPayment, { nextPayment = purchaseMoneyInput(it, inv.currency) }, label = { Text(tr("مبلغ پرداخت جدید", "مبلغ الدفعة الجديدة", "New payment amount")) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(paidDate, { paidDate = it }, label = { Text(tr("تاریخ واقعی پرداخت شمسی YYYY/MM/DD", "تاريخ الدفع الفعلي", "Actual payment date")) }, modifier = Modifier.fillMaxWidth())
                    var paymentMethodExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = paymentMethodExpanded, onExpandedChange = { paymentMethodExpanded = it }) {
                        OutlinedTextField(nextPaymentMethod, {}, readOnly = true, label = { Text(tr("روش این پرداخت", "طريقة هذه الدفعة", "Method for this payment")) }, modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth())
                        ExposedDropdownMenu(expanded = paymentMethodExpanded, onDismissRequest = { paymentMethodExpanded = false }) {
                            listOf("CASH", "CARD", "TRANSFER", "CHEQUE", "CREDIT", "OTHER").forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = { nextPaymentMethod = option; paymentMethodExpanded = false })
                            }
                        }
                    }
                    OutlinedTextField(reference, { reference = it }, label = { Text(tr("شماره پیگیری / چک", "رقم التحويل / الشيك", "Transfer / cheque reference")) }, modifier = Modifier.fillMaxWidth())
                    Button(enabled = inv.status != "SUBMITTED" && !paymentSubmitting, onClick = {
                        if (paymentSubmitting) return@Button
                        val amount = purchaseMinor(nextPayment, inv.currency)
                        val date = purchaseDate(paidDate)
                        if (employeeName.isBlank() || amount == null || amount <= 0L || date == null) {
                            message = tr("نام ثبت‌کننده، مبلغ مثبت و تاریخ معتبر لازم است.", "اسم المسجل والمبلغ الموجب والتاريخ الصحيح مطلوبة.", "Submitter, positive amount and valid date are required.")
                        } else {
                            paymentSubmitting = true
                            scope.launch {
                                try {
                                    val changed = db.withTransaction {
                                        val currentInvoice = dao.invoices(PURCHASE_ORG, projectId).firstOrNull { it.id == inv.id }
                                            ?: error("فاکتور در پرونده پروژه پیدا نشد.")
                                        require(currentInvoice.status in setOf("APPROVED", "PARTIALLY_PAID")) {
                                            "وضعیت فعلی فاکتور اجازه ثبت پرداخت نمی‌دهد."
                                        }
                                        val currentSchedules = dao.paymentSchedule(PURCHASE_ORG, projectId, inv.id)
                                        val payableSchedules = currentSchedules.filter {
                                            it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE")
                                        }
                                        val outstanding = outstandingInstallmentBalance(payableSchedules)
                                        require(payableSchedules.isNotEmpty() && amount <= outstanding) {
                                            "مبلغ از مانده اقساط فعال بیشتر است یا قسط فعالی برای پرداخت وجود ندارد."
                                        }
                                        val allocations = allocatePaymentAcrossInstallments(payableSchedules, amount)
                                        var updatedCount = 0
                                        allocations.forEach { allocation ->
                                            val schedule = currentSchedules.first { it.id == allocation.scheduleId }
                                            val accumulated = Math.addExact(schedule.paidMinor, allocation.amountMinor)
                                            val state = if (accumulated == schedule.amountMinor) "PAID" else "PARTIALLY_PAID"
                                            val now = System.currentTimeMillis()
                                            val updated = dao.recordPayment(schedule.id, PURCHASE_ORG, projectId, accumulated, date, nextPaymentMethod, reference.ifBlank { null }, schedule.receiptPath, state, now)
                                            if (updated != 1) throw IllegalStateException("به‌روزرسانی قسط ناموفق بود.")
                                            dao.insertPayment(PurchasePaymentEntity(
                                                UUID.randomUUID().toString(), PURCHASE_ORG, projectId, inv.id, schedule.id,
                                                allocation.amountMinor, inv.currency, nextPaymentMethod, date, reference.ifBlank { null },
                                                null, "ثبت پرداخت جدید | ثبت‌کننده: ${employeeName.trim()} | پروژه: ${projectName}", now
                                            ))
                                            updatedCount++
                                        }
                                        val remaining = outstanding - amount
                                        val invoiceUpdated = dao.updateInvoiceStatus(
                                            inv.id, PURCHASE_ORG, projectId,
                                            if (remaining == 0L) "PAID" else "PARTIALLY_PAID",
                                            System.currentTimeMillis()
                                        )
                                        if (invoiceUpdated != 1) {
                                            throw IllegalStateException("وضعیت فاکتور پس از ثبت اقساط به‌روزرسانی نشد.")
                                        }
                                        updatedCount
                                    }
                                    if (changed > 0) {
                                        nextPayment = ""
                                        reference = ""
                                        nextPaymentMethod = "TRANSFER"
                                        message = tr("پرداخت بین اقساط دارای مانده تخصیص و ثبت شد.", "تم توزيع الدفعة على الأقساط المستحقة وتسجيلها.", "Payment allocated across outstanding installments.")
                                        refresh()
                                    }
                                } catch (error: Exception) {
                                    message = tr("ثبت پرداخت انجام نشد: ", "تعذر تسجيل الدفعة: ", "Payment was not recorded: ") + (error.message ?: "خطای نامشخص")
                                } finally {
                                    paymentSubmitting = false
                                }
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (paymentSubmitting) tr("در حال ثبت…", "جارٍ التسجيل…", "Recording…") else tr("ثبت پرداخت", "تسجيل الدفعة", "Record payment")) }
                }
            }
            pendingVoid?.let { invoiceToVoid ->
                item {
                    AlertDialog(
                        onDismissRequest = { pendingVoid = null; voidReason = "" },
                        title = { Text(tr("لغو فاکتور", "إلغاء الفاتورة", "Void invoice")) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(tr(
                                    "فاکتور حذف فیزیکی نمی‌شود؛ با وضعیت «لغو‌شده» از جمع هزینه‌ها خارج می‌شود. اگر پرداختی ثبت شده باشد، ابتدا باید اصلاح مالی جداگانه انجام شود.",
                                    "لن تُحذف الفاتورة نهائياً؛ ستُعلّم كملغاة وتُستبعد من الإجماليات. إذا سُجل دفع، يلزم إجراء تصحيح مالي منفصل أولاً.",
                                    "The invoice is retained and marked VOID, excluded from totals. Invoices with recorded payments require a separate financial correction first."
                                ))
                                OutlinedTextField(
                                    value = voidReason,
                                    onValueChange = { voidReason = it },
                                    label = { Text(tr("دلیل لغو (الزامی)", "سبب الإلغاء (مطلوب)", "Reason (required)")) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                if (voidReason.isBlank()) {
                                    message = tr("ثبت دلیل لغو الزامی است.", "سبب الإلغاء مطلوب.", "A reason is required.")
                                } else scope.launch {
                                    val result = runCatching {
                                        db.withTransaction {
                                            val history = dao.paymentHistory(PURCHASE_ORG, projectId, invoiceToVoid.id)
                                            val declaredPayments = dao.paymentSchedule(PURCHASE_ORG, projectId, invoiceToVoid.id).any { it.paidMinor > 0L }
                                            if (!canVoidPurchaseInvoice(invoiceToVoid.status, history.isNotEmpty() || declaredPayments, voidReason)) {
                                                throw IllegalStateException("فقط فاکتور پیش‌نویس یا تأییدنشده بدون پرداخت ثبت‌شده و با دلیل معتبر قابل لغو است.")
                                            }
                                            val now = System.currentTimeMillis()
                                            val changed = dao.voidInvoice(invoiceToVoid.id, PURCHASE_ORG, projectId, voidReason.trim(), now)
                                            if (changed != 1) throw IllegalStateException("فاکتور تغییر نکرد؛ دوباره تلاش کنید.")
                                            dao.cancelSchedulesForInvoice(invoiceToVoid.id, PURCHASE_ORG, projectId, now)
                                            // Local audit only: no authenticated user identity or server-side tamper protection exists yet.
                                            db.finance().appendAudit(AuditLogEntity(
                                                id = UUID.randomUUID().toString(),
                                                organizationId = PURCHASE_ORG,
                                                projectId = projectId,
                                                actorId = "local-device-unverified",
                                                actorRole = "LOCAL_ONLY",
                                                action = "VOID",
                                                entityType = "PURCHASE_INVOICE",
                                                entityId = invoiceToVoid.id,
                                                beforeJson = org.json.JSONObject()
                                                    .put("status", invoiceToVoid.status)
                                                    .put("totalMinor", invoiceToVoid.totalMinor)
                                                    .put("currency", invoiceToVoid.currency)
                                                    .toString(),
                                                afterJson = org.json.JSONObject()
                                                    .put("status", "VOID")
                                                    .put("reason", voidReason.trim())
                                                    .toString(),
                                                reason = voidReason.trim(),
                                                createdAt = now
                                            ))
                                        }
                                    }
                                    message = if (result.isSuccess) tr(
                                        "فاکتور لغو شد؛ سابقه آن حفظ شده و از جمع هزینه‌ها خارج شد.",
                                        "أُلغيت الفاتورة مع الاحتفاظ بسجلها واستبعادها من الإجماليات.",
                                        "Invoice voided; its record was retained and excluded from totals."
                                    ) else (result.exceptionOrNull()?.message ?: tr("لغو فاکتور ناموفق بود.", "تعذر إلغاء الفاتورة.", "Could not void invoice."))
                                    pendingVoid = null
                                    voidReason = ""
                                    refresh()
                                }
                            }) { Text(tr("تأیید لغو", "تأكيد الإلغاء", "Confirm void")) }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingVoid = null; voidReason = "" }) {
                                Text(tr("انصراف", "إلغاء", "Cancel"))
                            }
                        }
                    )
                }
            }
            if (message.isNotBlank()) item { Text(message, color = MaterialTheme.colorScheme.primary) }
        }
    }
}
