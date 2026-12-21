package ir.sazehban.app

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SazehbanCoreInputTest {
    @Test fun jalaliNewYearRoundTrips() {
        assertEquals(LocalDate.of(2024, 3, 20), SazehbanDate.parse("1403/01/01"))
        assertEquals("1403/01/01", SazehbanDate.fromGregorian(LocalDate.of(2024, 3, 20)).toString())
    }

    @Test fun supportsPersianAndArabicDigitsAndLegacyGregorianInput() {
        assertEquals(LocalDate.of(2024, 3, 20), SazehbanDate.parse("۱۴۰۳/۰۱/۰۱"))
        assertEquals(LocalDate.of(2024, 3, 20), SazehbanDate.parse("٢٠٢٤-٠٣-٢٠"))
        assertEquals(LocalDate.of(2024, 3, 20), SazehbanDate.parse("2024-03-20"))
    }

    @Test fun rejectsInvalidDatesAndLeapDay() {
        assertNull(SazehbanDate.parse("1403/13/01"))
        assertNull(SazehbanDate.parse("1402/12/30"))
        assertEquals(LocalDate.of(2024, 3, 19), SazehbanDate.parse("1402/12/29"))
    }

    @Test fun amountInputPreservesTrailingZeroes() {
        assertEquals("1200000", SazehbanNumber.normalizeForEntry("۱,۲۰۰,۰۰۰"))
        assertEquals("1000", SazehbanNumber.normalizeForEntry("١٠٠٠"))
        assertEquals(1_200_000L, SazehbanNumber.parseRial("۱,۲۰۰,۰۰۰"))
        assertNull(SazehbanNumber.parseRial("12.5"))
        assertEquals("1,200,000", SazehbanNumber.formatGrouped(1_200_000L))
    }
}
