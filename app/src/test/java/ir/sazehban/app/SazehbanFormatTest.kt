package ir.sazehban.app

import java.time.DateTimeException
import org.junit.Assert.assertEquals
import org.junit.Test

class SazehbanFormatTest {
    @Test fun convertsPersianDigitsToAscii() {
        assertEquals("1403/01/01", SazehbanFormat.normalizeDigits("۱۴۰۳/۰۱/۰۱"))
        assertEquals("1234567", SazehbanFormat.normalizeDigits("١٢٣٤٥٦٧"))
    }

    @Test fun groupsThousandsWithoutChangingValue() {
        assertEquals("1,234,567", SazehbanFormat.groupDigits("۱۲۳۴۵۶۷"))
    }

    @Test fun parsesRialWithPersianArabicDigitsAndGroupingSeparators() {
        assertEquals(1234567L, SazehbanFormat.parseRial("۱,۲۳۴,۵۶۷"))
        assertEquals(1234567L, SazehbanFormat.parseRial("١٬٢٣٤٬٥٦٧"))
        assertEquals(1234567L, SazehbanFormat.parseRial("1،234،567"))
    }

    @Test fun rejectsInvalidOrOverflowingRialInput() {
        assertEquals(null, SazehbanFormat.parseRial(""))
        assertEquals(null, SazehbanFormat.parseRial("۱۲۳ ریال"))
        assertEquals(null, SazehbanFormat.parseRial("۱۲,۳۴"))
        assertEquals(null, SazehbanFormat.parseRial("۱,,۲۳۴"))
        assertEquals(null, SazehbanFormat.parseRial("۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹۹"))
    }


    @Test fun distinguishesAValidZeroFromInvalidOrMissingRialInput() {
        assertEquals(0L, SazehbanFormat.parseRial("۰"))
        assertEquals(null, SazehbanFormat.parseRial(""))
        assertEquals(null, SazehbanFormat.parseRial("۱۲۳abc"))
        assertEquals(null, SazehbanFormat.parseRial("1.5"))
    }

    @Test fun parsesPersianArabicAndGroupedDecimalMeasurementsStrictly() {
        assertEquals(java.math.BigDecimal("12.5"), SazehbanFormat.parseDecimal("۱۲٫۵", 3))
        assertEquals(java.math.BigDecimal("1234.5"), SazehbanFormat.parseDecimal("١٬٢٣٤.٥", 3))
        assertEquals(null, SazehbanFormat.parseDecimal("۱۲,۳۴", 3))
        assertEquals(null, SazehbanFormat.parseDecimal("12.1234", 3))
    }

    @Test fun convertsLegacyTomanToRialWithoutPrecisionLoss() {
        assertEquals(123450L, SazehbanFormat.tomanToRialExact(12345L))
        assertEquals(0L, SazehbanFormat.tomanToRialExact(0L))
    }

    @Test fun rejectsLegacyTomanConversionOnLongOverflow() {
        org.junit.Assert.assertThrows(ArithmeticException::class.java) {
            SazehbanFormat.tomanToRialExact(Long.MAX_VALUE)
        }
    }

    @Test fun formatsJalaliDateTimeWithZeroPaddedTime() {
        assertEquals("1403/01/01 08:05", SazehbanFormat.jalaliDateTime(2024, 3, 20, 8, 5))
    }

    @Test fun rejectsInvalidGregorianDates() {
        org.junit.Assert.assertThrows(DateTimeException::class.java) {
            SazehbanFormat.jalaliDate(2023, 2, 29)
        }
        org.junit.Assert.assertThrows(DateTimeException::class.java) {
            SazehbanFormat.jalaliDate(2024, 13, 1)
        }
    }

    @Test fun rejectsInvalidClockValues() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            SazehbanFormat.jalaliDateTime(2024, 3, 20, 24, 0)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            SazehbanFormat.jalaliDateTime(2024, 3, 20, 8, 60)
        }
    }

    @Test fun convertsGregorianNowruzBoundariesToJalali() {
        assertEquals("1403/01/01", SazehbanFormat.jalaliDate(2024, 3, 20))
        assertEquals("1404/01/01", SazehbanFormat.jalaliDate(2025, 3, 21))
    }

    @Test fun parsesPersianJalaliInputAndFormatsBackExactly() {
        val epoch = SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۳/۰۱/۰۱")!!
        assertEquals("1403/01/01", SazehbanFormat.formatEpochMillisJalali(epoch))
        assertEquals("2024-03-20", java.time.Instant.ofEpochMilli(epoch).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString())
    }

    @Test fun acceptsGregorianIsoForLegacyRecords() {
        val epoch = SazehbanFormat.parseDateInputToEpochMillis("2024-03-20")!!
        assertEquals("1403/01/01", SazehbanFormat.formatEpochMillisJalali(epoch))
    }

    @Test fun rejectsInvalidJalaliDatesAndMalformedInput() {
        assertEquals(null, SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۳/۱۳/۰۱"))
        assertEquals(null, SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۳/۰۷/۳۲"))
        assertEquals(null, SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۲/۱۲/۳۰"))
        assertEquals(null, SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۳/۰۱"))
    }


    @Test fun acceptsLeapDayOnlyInAValidJalaliYear() {
        val leapDay = SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۳/۱۲/۳۰")!!
        assertEquals("1403/12/30", SazehbanFormat.formatEpochMillisJalali(leapDay))
        assertEquals(null, SazehbanFormat.parseDateInputToEpochMillis("۱۴۰۲/۱۲/۳۰"))
    }
}
