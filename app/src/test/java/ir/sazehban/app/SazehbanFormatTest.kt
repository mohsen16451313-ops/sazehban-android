package ir.sazehban.app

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

    @Test fun formatsJalaliDateTimeWithZeroPaddedTime() {
        assertEquals("1403/01/01 08:05", SazehbanFormat.jalaliDateTime(2024, 3, 20, 8, 5))
    }

    @Test fun convertsGregorianNowruzBoundariesToJalali() {
        assertEquals("1403/01/01", SazehbanFormat.jalaliDate(2024, 3, 20))
        assertEquals("1404/01/01", SazehbanFormat.jalaliDate(2025, 3, 21))
    }
}
