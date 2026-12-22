package ir.sazehban.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SazehbanSearchTest {
    @Test fun matchesPersianAndArabicYehAndKafVariants() {
        assertTrue(SazehbanSearch.matches("يک كالا", "یک کالا"))
        assertTrue(SazehbanSearch.matches("شرکت پارسی", "شرکت پارسي"))
    }

    @Test fun matchesPersianArabicAndLatinDigits() {
        assertTrue(SazehbanSearch.matches("فاکتور ۱۲۳۴۵", "12345"))
        assertTrue(SazehbanSearch.matches("حساب ١٢٣٤", "۱۲۳۴"))
    }

    @Test fun ignoresDiacriticsAndZeroWidthSpacing() {
        assertTrue(SazehbanSearch.matches("پیش‌فاکتور", "پیش فاکتور"))
        assertTrue(SazehbanSearch.matches("عَلِی", "علی"))
    }

    @Test fun blankQueryMatchesAndDifferentTextDoesNot() {
        assertTrue(SazehbanSearch.matches("هر متن", "  "))
        assertFalse(SazehbanSearch.matches("فاکتور خرید", "قرارداد"))
    }
}
