package ir.sazehban.app.ai.core

import java.util.Locale

/**
 * Deterministic first-pass parser for Persian voice commands.
 * It extracts only explicit values; it never creates or posts a financial record.
 */
object PersianVoiceCommandParser {
    enum class Intent { CREATE_EXPENSE_DRAFT, CREATE_PAYMENT_DRAFT, REGISTER_BANK_RECEIPT_DRAFT, REGISTER_PURCHASE_INVOICE_DRAFT, FIND_RECORDS, CREATE_REPORT, UNKNOWN }
    enum class Currency { IRR, TOMAN, USD, AED }

    data class ParsedCommand(
        val intent: Intent,
        val normalizedText: String,
        val amount: Long?,
        val currency: Currency?,
        val projectHint: String?,
        val counterpartyHint: String?,
        val descriptionHint: String?,
        val missingRequired: List<String>,
        val warnings: List<String>
    )

    fun parse(input: String): ParsedCommand {
        val normalized = normalize(input)
        val lower = normalized.lowercase(Locale.ROOT)
        val intent = when {
            listOf("فیش بانکی", "رسید بانکی", "فیش واریز").any(lower::contains) -> Intent.REGISTER_BANK_RECEIPT_DRAFT
            listOf("فاکتور خرید", "ثبت فاکتور", "فاکتور").any(lower::contains) -> Intent.REGISTER_PURCHASE_INVOICE_DRAFT
            listOf("گزارش", "تحلیل", "بررسی وضعیت", "مقایسه", "خروجی pdf", "خروجی اکسل", "پی دی اف").any(lower::contains) -> Intent.CREATE_REPORT
            listOf("پیدا کن", "جستجو", "جست‌وجو", "بگرد", "در بیار", "درآور").any(lower::contains) -> Intent.FIND_RECORDS
            listOf("ثبت هزینه", "هزینه ثبت کن", "ثبت خرید", "خرید ثبت کن").any(lower::contains) -> Intent.CREATE_EXPENSE_DRAFT
            lower.contains("خرید") && listOf("ثبت کن", "ثبت شود", "ثبتش کن").any(lower::contains) -> Intent.CREATE_EXPENSE_DRAFT
            listOf("ثبت پرداخت", "پرداخت به", "پرداخت کن", "واریز به", "واریز کن").any(lower::contains) -> Intent.CREATE_PAYMENT_DRAFT
            else -> Intent.UNKNOWN
        }

        val amountMatch = Regex("""(?<![\p{L}])([0-9][0-9,٬٫]*(?:\.[0-9]+)?)\s*(میلیارد|میلیون|هزار)?\s*(تومان|تومن|ریال|دلار|درهم)?""")
            .findAll(normalized).lastOrNull { it.groupValues[1].isNotBlank() }
        val currencyToken = amountMatch?.groupValues?.get(3).orEmpty()
        val currency = when (currencyToken) {
            "تومان", "تومن" -> Currency.TOMAN
            "ریال" -> Currency.IRR
            "دلار" -> Currency.USD
            "درهم" -> Currency.AED
            else -> null
        }
        val amount = amountMatch?.let { match ->
            val base = match.groupValues[1].replace(",", "").replace("٬", "").replace("٫", ".").toBigDecimalOrNull()
            val multiplier = when (match.groupValues[2]) {
                "هزار" -> 1_000L
                "میلیون" -> 1_000_000L
                "میلیارد" -> 1_000_000_000L
                else -> 1L
            }
            runCatching { base?.multiply(multiplier.toBigDecimal())?.longValueExact() }.getOrNull()
        }

        val project = capture(normalized, listOf(
            Regex("""(?:پروژه|حساب|پرونده)\s+([آ-یA-Za-z0-9 _-]{2,40}?)(?=[،,؛;]|\s+(?:برای|از|به|با|مبلغ|به مبلغ|خرید|هزینه|پرداخت|ثبت)|$)""")
        ))
        val counterparty = capture(normalized, listOf(
            Regex("""(?:از|به|فروشنده|طرف حساب)\s+(?:آقای|اقای|خانم|مهندس|دکتر)?\s*([آ-ی][آ-ی ]{1,35}?)(?=\s+(?:به مبلغ|مبلغ|به ارزش|برای|در پروژه| بابت|بابت)|$)""")
        ))
        val description = when {
            lower.contains("سیمان") -> "خرید سیمان"
            lower.contains("میلگرد") -> "خرید میلگرد"
            lower.contains("بتن") -> "خرید بتن"
            else -> null
        }
        val missing = mutableListOf<String>()
        if (intent in setOf(Intent.CREATE_EXPENSE_DRAFT, Intent.CREATE_PAYMENT_DRAFT) && amount == null) missing += "مبلغ دقیق"
        if (intent in setOf(Intent.CREATE_EXPENSE_DRAFT, Intent.CREATE_PAYMENT_DRAFT) && currency == null) missing += "واحد پول (ریال/تومان/ارز)"
        if (intent == Intent.CREATE_PAYMENT_DRAFT && counterparty == null) missing += "طرف حساب یا پیمانکار"
        if (intent == Intent.REGISTER_BANK_RECEIPT_DRAFT && amount == null) missing += "مبلغ فیش"
        if (intent == Intent.REGISTER_BANK_RECEIPT_DRAFT && counterparty == null) missing += "نام طرف حساب"
        val warnings = mutableListOf<String>()
        if (amountMatch != null && currency == null) warnings += "واحد پول در گفتار مشخص نشده؛ تبدیل ریال و تومان انجام نشد."
        if (amountMatch != null && amount == null) warnings += "عدد یا ضریب مبلغ قابل تبدیل دقیق نیست؛ بازبینی دستی لازم است."
        return ParsedCommand(intent, normalized, amount, currency, project, counterparty, description, missing, warnings)
    }

    private fun capture(text: String, patterns: List<Regex>): String? =
        patterns.firstNotNullOfOrNull { regex -> regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf(String::isNotBlank) }

    private fun normalize(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            val normalizedChar = when (ch) {
                '۰' -> '0'; '۱' -> '1'; '۲' -> '2'; '۳' -> '3'; '۴' -> '4'
                '۵' -> '5'; '۶' -> '6'; '۷' -> '7'; '۸' -> '8'; '۹' -> '9'
                '٠' -> '0'; '١' -> '1'; '٢' -> '2'; '٣' -> '3'; '٤' -> '4'
                '٥' -> '5'; '٦' -> '6'; '٧' -> '7'; '٨' -> '8'; '٩' -> '9'
                'ي', 'ى' -> 'ی'; 'ك' -> 'ک'; '،', '٬' -> ','; '٫' -> '.'; else -> ch
            }
            if (ch !in setOf('\u200e', '\u200f', '\u202a', '\u202b', '\u202c', '\u202d', '\u202e', '\u2066', '\u2067', '\u2068', '\u2069')) append(normalizedChar)
        }
    }.replace(Regex("""\s+"""), " ").trim()
}
