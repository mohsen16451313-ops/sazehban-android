package ir.sazehban.app.ai.core

import java.math.BigDecimal

/**
 * Deterministic extraction for employee expense voice entry.
 * Only explicit speech is extracted; payment method and employee are never guessed.
 */
object PersianExpenseVoiceParser {
    data class Draft(
        val description: String,
        val amountRial: Long?,
        val vendor: String?,
        val note: String,
        val warnings: List<String>
    )

    private val numberWords = mapOf(
        "صفر" to 0, "یک" to 1, "یه" to 1, "دو" to 2, "سه" to 3, "چهار" to 4,
        "پنج" to 5, "شش" to 6, "شیش" to 6, "هفت" to 7, "هشت" to 8, "نه" to 9,
        "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14,
        "پانزده" to 15, "شانزده" to 16, "هفده" to 17, "هجده" to 18, "نوزده" to 19,
        "بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50, "شصت" to 60,
        "هفتاد" to 70, "هشتاد" to 80, "نود" to 90, "صد" to 100, "یکصد" to 100,
        "دویست" to 200, "سیصد" to 300, "چهارصد" to 400, "پانصد" to 500,
        "ششصد" to 600, "هفتصد" to 700, "هشتصد" to 800, "نهصد" to 900
    )
    private val numberToken = numberWords.keys.sortedByDescending { it.length }.joinToString("|")
    private val numberExpression = "(?:[0-9]+|$numberToken)(?:\\s+و\\s+(?:[0-9]+|$numberToken))*"

    fun parse(input: String): Draft {
        val normalized = normalize(input)
        val numeric = replaceNumberWords(normalized)
        val quantityRegex = Regex("""($numberExpression)\s*(تن|کیلو(?:گرم)?|گرم|متر(?:مربع|مکعب)?|عدد|شاخه|کیسه|پاکت|بشکه|لیتر)""")
        val quantityMatch = quantityRegex.find(numeric)
        val amountRegex = Regex("""($numberExpression)\s*(میلیارد|میلیون|هزار)?\s*(تومان|تومن|ریال)?""")
        val amountMatches = amountRegex.findAll(numeric).toList()
        val amountMatch = amountMatches.lastOrNull { it.groupValues[2].isNotBlank() || it.groupValues[3].isNotBlank() }
            ?: amountMatches.lastOrNull { candidate ->
                quantityMatch == null || candidate.range.last < quantityMatch.range.first || candidate.range.first > quantityMatch.range.last
            }
        val amount = amountMatch?.let { match ->
            val base = parseNumber(match.groupValues[1])
            val multiplier = when (match.groupValues[2]) {
                "هزار" -> 1_000L
                "میلیون" -> 1_000_000L
                "میلیارد" -> 1_000_000_000L
                else -> 1L
            }
            val raw = runCatching { BigDecimal.valueOf(base).multiply(BigDecimal.valueOf(multiplier)).longValueExact() }.getOrNull()
            when (match.groupValues[3]) {
                "تومان", "تومن" -> raw?.let { runCatching { Math.multiplyExact(it, 10L) }.getOrNull() }
                else -> raw
            }
        }

        val quantityText = quantityMatch?.value
        var itemText = numeric
        amountMatch?.let { itemText = itemText.removeRange(it.range) }
        quantityMatch?.let { itemText = itemText.removeRange(it.range) }

        val vendorMatch = Regex("""(?:^|\s)از\s+(?:(?:آقای|اقای|خانم)\s*)?([^،,؛;]+?)(?=\s+(?:به مبلغ|مبلغ|به ارزش|برای|در پروژه)|$)""").find(itemText)
        val vendor = vendorMatch?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
        vendorMatch?.let { itemText = itemText.removeRange(it.range) }
        itemText = itemText
            .replace(Regex("""(?:ثبت کن|ثبت شود|ثبتش کن|شده|بابت|خرید|هزینه|مبلغ|به مبلغ)"""), " ")
            .replace(Regex("""[،,؛;]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val description = if (itemText.isNotBlank()) "خرید $itemText" else "خرید"
        val noteParts = mutableListOf<String>()
        if (quantityText != null) noteParts += "مقدار: $quantityText"
        if (vendor != null) noteParts += "فروشنده: $vendor"
        noteParts += "فرمان صوتی: $normalized"

        val warnings = mutableListOf<String>()
        if (amountMatch != null && amountMatch.groupValues[3].isBlank()) {
            warnings += "واحد پول در گفتار مشخص نشده؛ مبلغ در فیلد ریال قرار گرفت و باید بازبینی شود."
        }
        if (quantityMatch != null) {
            warnings += "مقدار و واحد در شرح تکمیلی نگهداری شد؛ فرم هزینه فعلی فیلد مستقل مقدار ندارد."
        }
        if (amountMatch == null) warnings += "مبلغ قابل تشخیص نبود؛ آن را دستی وارد کنید."
        return Draft(description, amount, vendor, noteParts.joinToString(" | "), warnings)
    }

    private fun parseNumber(value: String): Long {
        var current = 0L
        value.split(Regex("""\s+و\s+""")).forEach { part ->
            val numeric = part.toLongOrNull()
            if (numeric != null) current += numeric
            else {
                val n = numberWords[part] ?: 0
                current = if (n >= 100 && current > 0) current * n else current + n
            }
        }
        return current
    }

    private fun replaceNumberWords(value: String): String {
        var result = value
        numberWords.keys.sortedByDescending { it.length }.forEach { word ->
            result = result.replace(Regex("""(?<![آ-ی])$word(?![آ-ی])"""), numberWords.getValue(word).toString())
        }
        return result
    }

    private fun normalize(value: String): String = value.map { c ->
        when (c) {
            in '۰'..'۹' -> ('0'.code + c.code - '۰'.code).toChar()
            in '٠'..'٩' -> ('0'.code + c.code - '٠'.code).toChar()
            'ي' -> 'ی'; 'ك' -> 'ک'; '٬' -> ','; '٫' -> '.'
            else -> c
        }
    }.joinToString("").replace(Regex("""\s+"""), " ").trim()
}
