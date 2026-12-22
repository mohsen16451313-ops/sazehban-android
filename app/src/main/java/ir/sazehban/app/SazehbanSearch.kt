package ir.sazehban.app

import java.text.Normalizer
import java.util.Locale

/**
 * Shared search normalization for Persian/Arabic text and mixed-script numeric identifiers.
 * Normalizes Arabic/Persian digits, Yeh/Kaf variants, diacritics, tatweel and spacing.
 */
object SazehbanSearch {
    fun normalize(value: String): String {
        val compatibility = Normalizer.normalize(value, Normalizer.Form.NFKC)
        val out = StringBuilder(compatibility.length)
        for (raw in compatibility) {
            val ch = when (raw) {
                in '۰'..'۹' -> ('0'.code + raw.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + raw.code - '٠'.code).toChar()
                'ي', 'ى' -> 'ی'
                'ك' -> 'ک'
                'ۀ' -> 'ه'
                'ؤ' -> 'و'
                'إ', 'أ', 'ٱ' -> 'ا'
                '\u0640', '\u200c', '\u200d', '\ufeff' -> continue
                else -> raw
            }
            val type = Character.getType(ch)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()) continue
            if (ch.isWhitespace()) continue
            out.append(ch.lowercaseChar())
        }
        return out.toString().lowercase(Locale.ROOT)
    }

    fun matches(value: String, query: String): Boolean {
        val needle = normalize(query)
        return needle.isEmpty() || normalize(value).contains(needle)
    }

    fun matchesAny(query: String, vararg values: String): Boolean =
        query.isBlank() || values.any { matches(it, query) }
}
