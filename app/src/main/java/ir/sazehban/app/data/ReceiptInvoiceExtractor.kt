package ir.sazehban.app.data

import java.security.MessageDigest
import java.util.Locale

/** Offline-first conservative extraction. Results are suggestions, never accounting entries. */
data class ExtractedField<T>(val value: T?, val confidence: Float, val sourceText: String?)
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
) { val requiresHumanReview: Boolean = true }

object ReceiptInvoiceExtractor {
    private val amountRegex = Regex("""(?<![\p{L}\d])([0-9][0-9,٬٫.]{0,18})""")
    private val dateRegex = Regex("""(?<!\d)(1[34]\d{2}|20\d{2})[/-](0?[1-9]|1[0-2])[/-](0?[1-9]|[12]\d|3[01])(?!\d)""")
    private val bidiControls = setOf('\u200e', '\u200f', '\u202a', '\u202b', '\u202c', '\u202d', '\u202e', '\u2066', '\u2067', '\u2068', '\u2069')

    fun normalizeOcrText(input: String): String = buildString(input.length) {
        input.forEach { c ->
            if (c !in bidiControls) append(when (c) {
                in '۰'..'۹' -> ('0'.code + c.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + c.code - '٠'.code).toChar()
                'ي', 'ى' -> 'ی'
                'ك' -> 'ک'
                '٬', '،' -> ','
                '٫' -> '.'
                '\u00A0', '\u2007', '\u202f' -> ' '
                else -> c
            })
        }
    }.replace(Regex("[ \t]+"), " ").trim()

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

    private val nonItemLineSignals = listOf(
        "تاریخ", "شماره", "فاکتور", "شناسه", "کد پیگیری", "رهگیری", "مرجع",
        "تلفن", "موبایل", "تماس", "آدرس", "نشانی", "کد پستی", "شبا", "حساب",
        "کارت", "ترمینال", "پوز", "مالیات", "تخفیف", "جمع", "مبلغ", "قابل پرداخت",
        "پرداخت", "فروشنده", "خریدار", "صادرکننده", "ساعت", "سریال", "subtotal",
        "total", "tax", "invoice", "receipt", "terminal", "tracking"
    )

    /** Accept only plausible product rows; identifiers and summary fields are not line items. */
    private fun isLikelyInvoiceItemLine(line: String): Boolean {
        val lower = line.lowercase(Locale.ROOT)
        if (dateRegex.containsMatchIn(line) || nonItemLineSignals.any(lower::contains)) return false
        val numbers = amountRegex.findAll(line).toList()
        if (numbers.size !in 2..5 || line.length < 8) return false
        val descriptionEnd = if (numbers.size >= 3) numbers[numbers.size - 3].range.first else numbers.first().range.first
        val description = line.substring(0, descriptionEnd).trim()
        return description.count { it.isLetter() } >= 3
    }

    fun extract(ocrText: String): InvoiceExtractionDraft {
        val normalized = normalizeOcrText(ocrText)
        val lines = normalized.lines().map(String::trim).filter(String::isNotBlank)

        // OCR frequently puts a field label on one line and its value on the next.
        fun labelled(vararg labels: String): Pair<String, String>? {
            for (index in lines.indices) {
                val line = lines[index]
                val label = labels.firstOrNull { line.contains(it, ignoreCase = true) } ?: continue
                val inline = line.substringAfter(label).trim().trim(':', '：', '-', ' ')
                if (inline.isNotBlank()) return inline to line
                val next = lines.getOrNull(index + 1)?.trim().orEmpty()
                if (next.isNotBlank() && labels.none { next.startsWith(it, ignoreCase = true) }) {
                    return next to "$line\n$next"
                }
            }
            return null
        }
        fun amount(vararg labels: String): ExtractedField<Long> {
            val found = labelled(*labels) ?: return ExtractedField(null, 0f, null)
            val token = amountRegex.find(found.first)?.groupValues?.get(1)
                ?: return ExtractedField(null, 0f, found.second)
            val parsed = parseMinor(token)
            return ExtractedField(parsed, if (parsed != null) 0.94f else 0f, found.second)
        }

        val vendor = labelled("فروشنده", "نام فروشگاه", "نام شرکت", "صادرکننده", "فروشگاه")
        val invoiceNo = labelled("شماره فاکتور", "فاکتور شماره", "شماره سند")
        val dateFound = labelled("تاریخ صدور", "تاریخ فاکتور", "تاریخ")
        val dateSource = dateFound?.let { it.first to it.second }
            ?: lines.firstOrNull { dateRegex.containsMatchIn(it) }?.let { it to it }
        val date = dateSource?.let { dateRegex.find(it.first)?.value ?: dateRegex.find(it.second)?.value }
        val currencyLine = lines.firstOrNull { listOf("ریال", "تومان", "USD", "دلار", "AED", "درهم").any { token -> it.contains(token, true) } }
        val currency = when {
            normalized.contains("ریال") -> "IRR"
            normalized.contains("تومان") -> "IRT"
            normalized.contains("USD", true) || normalized.contains("دلار") -> "USD"
            normalized.contains("AED", true) || normalized.contains("درهم") -> "AED"
            else -> null
        }

        val itemLines = lines.filter(::isLikelyInvoiceItemLine).take(50).map { line ->
            val nums = amountRegex.findAll(line).toList()
            val totalMatch = nums.last()
            val unitPriceMatch = nums[nums.lastIndex - 1]
            val quantityMatch = nums.getOrNull(nums.lastIndex - 2)
            val descriptionEnd = quantityMatch?.range?.first ?: nums.first().range.first
            val description = line.substring(0, descriptionEnd).trim().takeIf(String::isNotBlank)
            val quantity = if (quantityMatch != null) {
                line.substring(quantityMatch.range.first, unitPriceMatch.range.first).trim().takeIf(String::isNotBlank)
            } else {
                line.substring(nums.first().range.last + 1, unitPriceMatch.range.first).trim().takeIf(String::isNotBlank)
            }
            ExtractedInvoiceLine(
                ExtractedField(description, if (description != null) 0.78f else 0f, line),
                ExtractedField(quantity, if (quantity != null) 0.68f else 0f, line),
                ExtractedField(parseMinor(unitPriceMatch.value), 0.62f, line),
                ExtractedField(parseMinor(totalMatch.value), 0.72f, line)
            )
        }

        val subtotal = amount("جمع جزء", "مبلغ قبل از مالیات", "subtotal")
        val discount = amount("تخفیف", "discount")
        val tax = amount("مالیات", "ارزش افزوده", "tax")
        val total = amount("مبلغ کل", "جمع کل", "قابل پرداخت", "total")
        val warnings = mutableListOf<String>()
        if (vendor == null) warnings += "نام فروشنده با اطمینان کافی استخراج نشد."
        if (invoiceNo == null) warnings += "شماره فاکتور شناسایی نشد."
        if (date == null) warnings += "تاریخ قابل تشخیص پیدا نشد؛ قالب تاریخ نیازمند بازبینی است."
        if (currency == null) warnings += "واحد پول مشخص نیست؛ مبلغ‌ها نباید بدون تعیین واحد ثبت شوند."
        if (itemLines.isEmpty()) warnings += "ردیف کالای قابل اتکا شناسایی نشد."
        if (subtotal.value != null && discount.value != null && tax.value != null && total.value != null) {
            val expected = subtotal.value - discount.value + tax.value
            if (expected != total.value) warnings += "جمع جزء منهای تخفیف به‌علاوه مالیات با مبلغ کل برابر نیست؛ ارقام و واحد پول بازبینی شوند."
        }
        return InvoiceExtractionDraft(
            ExtractedField(vendor?.first, if (vendor != null) 0.82f else 0f, vendor?.second),
            ExtractedField(invoiceNo?.first, if (invoiceNo != null) 0.88f else 0f, invoiceNo?.second),
            ExtractedField(date, if (date != null) 0.86f else 0f, dateSource?.second),
            subtotal, discount, tax, total,
            ExtractedField(currency, if (currency != null) 0.9f else 0f, currencyLine),
            itemLines, normalized, warnings
        )
    }

    fun fileSha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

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
