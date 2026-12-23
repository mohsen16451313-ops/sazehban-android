package ir.sazehban.app.data

import java.security.MessageDigest
import java.util.Locale

/**
 * Deterministic, offline first pass over OCR text from receipts and invoices.
 * This class only creates a review draft. It never writes accounting records.
 */
data class ExtractedField<T>(
    val value: T?,
    val confidence: Float,
    val sourceText: String?
)

data class ExtractedInvoiceLine(
    val description: ExtractedField<String>,
    val quantity: ExtractedField<String>,
    val unitPriceMinor: ExtractedField<Long>,
    val lineTotalMinor: ExtractedField<Long>
)

data class InvoiceExtractionDraft(
    val vendorName: ExtractedField<String>,
    val invoiceNumber: ExtractedField<String>,
    val issueDateText: ExtractedField<String>,
    val subtotalMinor: ExtractedField<Long>,
    val discountMinor: ExtractedField<Long>,
    val taxMinor: ExtractedField<Long>,
    val totalMinor: ExtractedField<Long>,
    val currency: ExtractedField<String>,
    val lines: List<ExtractedInvoiceLine>,
    val normalizedOcrText: String,
    val warnings: List<String>
) {
    val requiresHumanReview: Boolean = true
}

object ReceiptInvoiceExtractor {
    private val amountRegex = Regex("""(?<![\p{L}\d])([0-9][0-9,٬٫. ]{0,18})""")
    private val dateRegex = Regex("""(?<!\d)(1[34]\d{2}|20\d{2})[/-](0?[1-9]|1[0-2])[/-](0?[1-9]|[12]\d|3[01])(?!\d)""")

    fun normalizeOcrText(input: String): String = buildString(input.length) {
        input.forEach { c ->
            append(when (c) {
                in '۰'..'۹' -> ('0'.code + (c.code - '۰'.code)).toChar()
                in '٠'..'٩' -> ('0'.code + (c.code - '٠'.code)).toChar()
                'ي' -> 'ی'
                'ك' -> 'ک'
                '٬' -> ','
                '٫' -> '.'
                '\u00A0' -> ' '
                else -> c
            })
        }
    }.replace(Regex("[ \\t]+"), " ").trim()

    /** Conservative document classification; UNKNOWN is intentionally not forced into accounting. */
    fun classifyDocument(ocrText: String): String? {
        val text = normalizeOcrText(ocrText).lowercase(Locale.ROOT)
        val bankSignals = listOf("شماره پیگیری", "شماره مرجع", "کد رهگیری", "واریز", "برداشت", "انتقال وجه", "کارت به کارت", "pos", "terminal", "transaction", "iban", "شبا")
        val utilitySignals = listOf("شناسه قبض", "شناسه پرداخت", "قبض برق", "قبض آب", "قبض گاز", "دوره مصرف", "مخابرات")
        val invoiceSignals = listOf("شماره فاکتور", "فروشنده", "جمع کل", "ارزش افزوده", "invoice", "subtotal", "tax", "total")
        val receiptSignals = listOf("رسید", "مبلغ پرداخت", "پرداخت موفق", "receipt", "پوز")
        return when {
            utilitySignals.any { text.contains(it) } -> "قبض"
            bankSignals.count { text.contains(it) } >= 2 -> "فیش بانکی"
            invoiceSignals.count { text.contains(it) } >= 2 -> "فاکتور خرید"
            receiptSignals.any { text.contains(it) } -> "رسید هزینه"
            else -> null
        }
    }

    fun extract(ocrText: String): InvoiceExtractionDraft {
        val normalized = normalizeOcrText(ocrText)
        val lines = normalized.lines().map { it.trim() }.filter { it.isNotBlank() }
        fun labelled(vararg labels: String): Pair<String, String>? {
            for (line in lines) {
                val label = labels.firstOrNull { line.contains(it, ignoreCase = true) } ?: continue
                val value = line.substringAfter(label).trim().trim(':', '：', '-', ' ')
                if (value.isNotBlank()) return value to line
            }
            return null
        }
        fun amount(vararg labels: String): ExtractedField<Long> {
            val found = labelled(*labels) ?: return ExtractedField(null, 0f, null)
            val token = amountRegex.find(found.first)?.groupValues?.get(1) ?: return ExtractedField(null, 0f, found.second)
            val parsed = parseMinor(token)
            return ExtractedField(parsed, if (parsed != null) 0.94f else 0f, found.second)
        }

        val vendor = labelled("فروشنده", "نام فروشگاه", "نام شرکت", "صادرکننده", "فروشگاه")
        val invoiceNo = labelled("شماره فاکتور", "شماره فاکتور:", "فاکتور شماره", "شماره سند")
        val dateLine = lines.firstOrNull { dateRegex.containsMatchIn(it) }
        val date = dateLine?.let { dateRegex.find(it)?.value }
        val currency = when {
            normalized.contains("ریال") -> "IRR"
            normalized.contains("تومان") -> "IRT"
            normalized.contains("USD", true) || normalized.contains("دلار") -> "USD"
            normalized.contains("AED", true) || normalized.contains("درهم") -> "AED"
            else -> null
        }
        val itemLines = lines.filter { line ->
            val nums = amountRegex.findAll(line).toList()
            nums.size >= 2 && line.length > nums.first().range.last + 1
        }.take(100).map { line ->
            val nums = amountRegex.findAll(line).toList()
            val first = nums.first()
            val last = nums.last()
            val description = line.substring(0, first.range.first).trim().takeIf { it.isNotBlank() }
            val quantity = line.substring(first.range.last + 1, last.range.first).trim().takeIf { it.isNotBlank() }
            ExtractedInvoiceLine(
                ExtractedField(description, if (description != null) 0.65f else 0f, line),
                ExtractedField(quantity, if (quantity != null) 0.55f else 0f, line),
                ExtractedField(parseMinor(first.value), 0.55f, line),
                ExtractedField(parseMinor(last.value), 0.65f, line)
            )
        }
        val warnings = mutableListOf<String>()
        if (vendor == null) warnings += "نام فروشنده با اطمینان کافی استخراج نشد."
        if (invoiceNo == null) warnings += "شماره فاکتور شناسایی نشد."
        if (date == null) warnings += "تاریخ قابل تشخیص پیدا نشد؛ قالب تاریخ نیازمند بازبینی است."
        if (currency == null) warnings += "واحد پول مشخص نیست؛ مبلغ‌ها نباید بدون تعیین واحد ثبت شوند."
        if (itemLines.isEmpty()) warnings += "ردیف کالای قابل اتکا شناسایی نشد."
        return InvoiceExtractionDraft(
            ExtractedField(vendor?.first, if (vendor != null) 0.82f else 0f, vendor?.second),
            ExtractedField(invoiceNo?.first, if (invoiceNo != null) 0.88f else 0f, invoiceNo?.second),
            ExtractedField(date, if (date != null) 0.86f else 0f, dateLine),
            amount("جمع جزء", "مبلغ قبل از مالیات", "subtotal"),
            amount("تخفیف", "discount"),
            amount("مالیات", "ارزش افزوده", "tax"),
            amount("مبلغ کل", "جمع کل", "قابل پرداخت", "total"),
            ExtractedField(currency, if (currency != null) 0.9f else 0f, currency?.let { normalized }),
            itemLines,
            normalized,
            warnings
        )
    }

    /** Hash the original bytes; do not hash OCR text as the sole duplicate signal. */
    fun fileSha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

    /** Stable project-scoped business key; callers must still show possible matches to a person. */
    fun duplicateBusinessKey(projectId: String, vendor: String, invoiceNumber: String): String {
        val canonical = listOf(projectId, vendor, invoiceNumber)
            .joinToString("|") { normalizeOcrText(it).lowercase(Locale.ROOT) }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun parseMinor(raw: String): Long? {
        val cleaned = raw.replace(",", "").replace(" ", "").replace(".", "")
        return cleaned.toLongOrNull()?.takeIf { it >= 0L }
    }
}
