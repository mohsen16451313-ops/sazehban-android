package ir.sazehban.app

/**
 * Conservative extraction hints for OCR review.
 *
 * This class never creates accounting entries and never decides a currency conversion.
 * Every returned value is a candidate that must be checked against the source document.
 */
internal object ReceiptTextAnalyzer {
    data class Candidates(
        val normalizedText: String,
        val invoiceNumbers: List<String>,
        val dateCandidates: List<String>,
        val totalAmountCandidates: List<String>,
        val warnings: List<String>
    )

    private val invoicePattern = Regex(
        "(?:شماره\\s*(?:فاکتور|فیش|رسید|سند)|invoice\\s*(?:no|number)|receipt\\s*(?:no|number))\\s*[:：#-]?\\s*([\\p{L}\\p{N}\\-/]+)",
        RegexOption.IGNORE_CASE
    )
    private val datePattern = Regex("(?<![0-9])([0-9]{4}[/-][0-9]{1,2}[/-][0-9]{1,2})(?![0-9])")
    private val totalPattern = Regex(
        "(?:مبلغ\\s*(?:کل|نهایی)|جمع\\s*کل|قابل\\s*پرداخت|total\\s*(?:amount)?|amount\\s*due)\\s*[:：]?\\s*([0-9][0-9,٬،٫.]*)",
        RegexOption.IGNORE_CASE
    )

    fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(
                when (ch) {
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    '٬', '،' -> ','
                    '٫' -> '.'
                    else -> ch
                }
            )
        }
    }

    fun analyze(rawText: String): Candidates {
        val normalized = normalizeDigits(rawText)
        val invoiceNumbers = invoicePattern.findAll(normalized)
            .map { it.groupValues[1].trim().trimEnd('.', ',', ';') }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        val dates = datePattern.findAll(normalized)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
        val totals = totalPattern.findAll(normalized)
            .map { it.groupValues[1].replace(",", "").trimEnd('.') }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        val warnings = buildList {
            if (invoiceNumbers.size > 1) add("چند شماره سند شناسایی شد؛ شماره صحیح را دستی انتخاب کنید.")
            if (dates.size > 1) add("چند تاریخ در متن وجود دارد؛ تاریخ فاکتور را با اصل سند تطبیق دهید.")
            if (totals.size > 1) add("چند مبلغ کل شناسایی شد؛ مبلغ قابل پرداخت را با اصل سند تطبیق دهید.")
            if (totals.isEmpty()) add("مبلغ کل قابل تشخیص نیست؛ مبلغ را دستی وارد کنید.")
            if (normalized.isBlank()) add("متن OCR خالی است.")
        }
        return Candidates(normalized, invoiceNumbers, dates, totals, warnings)
    }
}
