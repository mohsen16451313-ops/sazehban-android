package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ScannedInvoiceDraftRegistrarTest {
    @Test
    fun parsesGregorianDateWithoutGuessing() {
        val millis = ScannedInvoiceDraftRegistrar.parseDocumentDate("2026/12/23")
        assertEquals(LocalDate.of(2026, 12, 23).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), millis)
    }

    @Test
    fun convertsJalaliDateToGregorian() {
        val millis = ScannedInvoiceDraftRegistrar.parseDocumentDate("۱۴۰۴/۰۱/۰۱")
        assertEquals(Instant.parse("2025-03-21T00:00:00Z").toEpochMilli(), millis)
    }

    @Test
    fun rejectsInvalidOrIncompleteDates() {
        assertNull(ScannedInvoiceDraftRegistrar.parseDocumentDate("1404/13/01"))
        assertNull(ScannedInvoiceDraftRegistrar.parseDocumentDate("1404/01"))
        assertNull(ScannedInvoiceDraftRegistrar.parseDocumentDate("تاریخ نامشخص"))
    }

    @Test
    fun accountingCurrencyDoesNotSilentlyConvertTomanOrDirham() {
        try {
            AccountingCurrency.validate("IRT")
            throw AssertionError("Toman must not be silently accepted as rial.")
        } catch (_: IllegalArgumentException) { }
        try {
            AccountingCurrency.validate("AED")
            throw AssertionError("AED must not be silently accepted as USD or IRR.")
        } catch (_: IllegalArgumentException) { }
    }

    @Test
    fun parsesPersianRialAmountsWithoutChangingUnits() {
        assertEquals(1250000L, AccountingNumber.parseMoneyMinor("۱٬۲۵۰٬۰۰۰", AccountingCurrency.IRR))
    }
}
