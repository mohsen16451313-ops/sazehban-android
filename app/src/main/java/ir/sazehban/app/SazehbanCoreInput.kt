package ir.sazehban.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Shared, dependency-free date and amount primitives.
 * Dates are persisted as Gregorian epoch milliseconds; Jalali is the user-facing calendar.
 */
object SazehbanDate {
    data class JalaliDate(val year: Int, val month: Int, val day: Int) {
        override fun toString(): String = "%04d/%02d/%02d".format(Locale.ROOT, year, month, day)
    }

    fun today(zone: ZoneId = ZoneId.systemDefault()): String = fromGregorian(LocalDate.now(zone)).toString()

    fun fromEpochMillis(value: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        fromGregorian(Instant.ofEpochMilli(value).atZone(zone).toLocalDate()).toString()

    fun toEpochMillis(input: String, zone: ZoneId = ZoneId.systemDefault()): Long? =
        parse(input)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

    fun parse(input: String): LocalDate? {
        val normalized = SazehbanNumber.normalizeDigits(input.trim())
            .replace('-', '/').replace('.', '/')
        val parts = normalized.split('/')
        if (parts.size != 3 || parts.any { it.isBlank() || it.any { ch -> !ch.isDigit() } }) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        return runCatching {
            if (y >= 1600) LocalDate.of(y, m, d)
            else {
                require(m in 1..12)
                val max = when {
                    m <= 6 -> 31
                    m <= 11 -> 30
                    else -> if (isLeapJalali(y)) 30 else 29
                }
                require(d in 1..max)
                toGregorian(y, m, d)
            }
        }.getOrNull()
    }

    fun fromGregorian(date: LocalDate): JalaliDate {
        val gy = date.year
        val gm = date.monthValue
        val gd = date.dayOfMonth
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666L + 365L * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 +
            (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595L + 33L * (days / 12053L)
        days %= 12053L
        jy += 4L * (days / 1461L)
        days %= 1461L
        if (days > 365L) {
            jy += (days - 1L) / 365L
            days = (days - 1L) % 365L
        }
        val jm: Int
        val jd: Int
        if (days < 186L) {
            jm = 1 + (days / 31L).toInt()
            jd = 1 + (days % 31L).toInt()
        } else {
            jm = 7 + ((days - 186L) / 30L).toInt()
            jd = 1 + ((days - 186L) % 30L).toInt()
        }
        return JalaliDate(jy.toInt(), jm, jd)
    }

    fun toGregorian(year: Int, month: Int, day: Int): LocalDate {
        require(month in 1..12 && day >= 1)
        val jy = year.toLong() + 1595L
        var days = -355668L + 365L * jy + (jy / 33L) * 8L + ((jy % 33L + 3L) / 4L) + day
        days += if (month < 7) (month - 1L) * 31L else 186L + (month - 7L) * 30L
        var gy = 400L * (days / 146097L)
        days %= 146097L
        if (days > 36524L) {
            gy += 100L * ((--days) / 36524L)
            days %= 36524L
            if (days >= 365L) days++
        }
        gy += 4L * (days / 1461L)
        days %= 1461L
        if (days > 365L) {
            gy += (days - 1L) / 365L
            days = (days - 1L) % 365L
        }
        val gd = (days + 1L).toInt()
        val leap = gy % 4L == 0L && (gy % 100L != 0L || gy % 400L == 0L)
        val monthDays = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var gm = 1
        var remaining = gd
        while (gm <= 12 && remaining > monthDays[gm - 1]) {
            remaining -= monthDays[gm - 1]
            gm++
        }
        return LocalDate.of(gy.toInt(), gm, remaining)
    }

    fun isLeapJalali(year: Int): Boolean =
        toGregorian(year + 1, 1, 1).toEpochDay() - toGregorian(year, 1, 1).toEpochDay() == 366L
}

object SazehbanNumber {
    fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(when (ch) {
                in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                else -> ch
            })
        }
    }

    /** Integer rial parser. Grouping separators are ignored; decimals and signs are rejected. */
    fun parseRial(value: String): Long? {
        val normalized = normalizeDigits(value).replace(",", "").replace("٬", "").replace(" ", "")
        if (normalized.isEmpty() || normalized.any { !it.isDigit() }) return null
        return normalized.toLongOrNull()?.takeIf { it >= 0L }
    }

    /** Keeps the raw digit sequence unchanged while typing, including trailing zeroes. */
    fun normalizeForEntry(value: String, maxDigits: Int = 18): String =
        normalizeDigits(value).filter(Char::isDigit).take(maxDigits)

    fun formatGrouped(value: Long): String = String.format(Locale.US, "%,d", value)
}
