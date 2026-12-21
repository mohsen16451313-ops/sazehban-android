package ir.sazehban.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptTextAnalyzerTest {
    @Test fun convertsPersianAndArabicDigitsWithoutDroppingZeros() {
        assertEquals("001234567890", ReceiptTextAnalyzer.normalizeDigits("۰۰۱۲۳۴۵۶۷۸۹۰"))
        assertEquals("001234567890", ReceiptTextAnalyzer.normalizeDigits("٠٠١٢٣٤٥٦٧٨٩٠"))
    }

    @Test fun extractsInvoiceNumberDateAndTotalAsReviewCandidates() {
        val result = ReceiptTextAnalyzer.analyze(
            "شماره فاکتور: ۰۰۱۲۳\nتاریخ: ۱۴۰۵/۰۹/۲۱\nمبلغ کل: ۱۲,۵۰۰,۰۰۰ ریال"
        )
        assertEquals(listOf("00123"), result.invoiceNumbers)
        assertEquals(listOf("1405/09/21"), result.dateCandidates)
        assertEquals(listOf("12500000"), result.totalAmountCandidates)
    }

    @Test fun warnsWhenMoreThanOnePossibleTotalExists() {
        val result = ReceiptTextAnalyzer.analyze(
            "جمع کل: ۱۲۰۰۰۰۰ ریال\nقابل پرداخت: ۱۱۰۰۰۰۰ ریال"
        )
        assertEquals(2, result.totalAmountCandidates.size)
        assertTrue(result.warnings.any { it.contains("چند مبلغ") })
    }

    @Test fun doesNotInventAmountWhenTextHasNoTotalLabel() {
        val result = ReceiptTextAnalyzer.analyze("فروشگاه مصالح\nسیمان ۲۰ کیسه")
        assertTrue(result.totalAmountCandidates.isEmpty())
        assertTrue(result.warnings.any { it.contains("مبلغ کل قابل تشخیص نیست") })
    }

    @Test fun preservesLeadingZerosInDocumentNumber() {
        val result = ReceiptTextAnalyzer.analyze("شماره رسید: ۰۰۰۰۷۸۹")
        assertEquals(listOf("0000789"), result.invoiceNumbers)
    }
}
