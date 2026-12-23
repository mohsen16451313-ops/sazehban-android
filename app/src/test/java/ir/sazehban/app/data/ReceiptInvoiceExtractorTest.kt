package ir.sazehban.app.data

import org.junit.Assert.*
import org.junit.Test

class ReceiptInvoiceExtractorTest {
    @Test fun normalizesPersianAndArabicDigitsAndLetters() {
        assertEquals("فاکتور 1234 کد 56", ReceiptInvoiceExtractor.normalizeOcrText("فاکتور ۱۲۳۴ كد ٥٦"))
    }

    @Test fun extractsInvoiceHeaderAndAmountsAsReviewDraft() {
        val draft = ReceiptInvoiceExtractor.extract(
            """
            فروشنده: شرکت نمونه
            شماره فاکتور: ۱۲۳۴۵
            تاریخ: ۱۴۰۳/۰۲/۱۵
            جمع جزء: ۱۰۰۰۰۰
            تخفیف: ۵۰۰۰
            مالیات: ۹۰۰۰
            مبلغ کل: ۱۰۴۰۰۰
            واحد پول: ریال
            """.trimIndent()
        )
        assertEquals("شرکت نمونه", draft.vendorName.value)
        assertEquals("12345", draft.invoiceNumber.value)
        assertEquals("1403/02/15", draft.issueDateText.value)
        assertEquals(100000L, draft.subtotalMinor.value)
        assertEquals(104000L, draft.totalMinor.value)
        assertEquals("IRR", draft.currency.value)
        assertTrue(draft.requiresHumanReview)
    }

    @Test fun extractsLabelsWhenOcrPlacesValuesOnFollowingLines() {
        val draft = ReceiptInvoiceExtractor.extract(
            """
            فروشنده:
            شرکت ساختمانی نمونه
            شماره فاکتور:
            ۸۸۱۲
            تاریخ:
            ۱۴۰۴/۰۵/۱۲
            جمع جزء:
            ۱۰۰۰۰۰
            تخفیف:
            ۱۰۰۰۰
            مالیات:
            ۹۰۰۰
            مبلغ کل:
            ۹۹۰۰۰
            واحد پول: ریال
            """.trimIndent()
        )
        assertEquals("شرکت ساختمانی نمونه", draft.vendorName.value)
        assertEquals("8812", draft.invoiceNumber.value)
        assertEquals("1404/05/12", draft.issueDateText.value)
        assertEquals(99000L, draft.totalMinor.value)
        assertFalse(draft.warnings.any { it.contains("برابر نیست") })
    }

    @Test fun warnsWhenInvoiceTotalsDoNotReconcile() {
        val draft = ReceiptInvoiceExtractor.extract(
            """
            جمع جزء: 100000
            تخفیف: 5000
            مالیات: 9000
            مبلغ کل: 120000
            واحد پول: ریال
            """.trimIndent()
        )
        assertTrue(draft.warnings.any { it.contains("برابر نیست") })
    }

    @Test fun removesBidiControlsWithoutChangingPersianDigits() {
        assertEquals("مبلغ 1200 ریال", ReceiptInvoiceExtractor.normalizeOcrText("مبلغ \u200f۱۲۰۰ ریال"))
    }

    @Test fun neverInventsCurrencyOrMissingFields() {
        val draft = ReceiptInvoiceExtractor.extract("مبلغ کل: ۲۵۰۰۰")
        assertNull(draft.vendorName.value)
        assertNull(draft.currency.value)
        assertTrue(draft.warnings.any { it.contains("واحد پول") })
    }

    @Test fun fileHashIsStableAndChangesWithBytes() {
        assertEquals(ReceiptInvoiceExtractor.fileSha256(byteArrayOf(1, 2)),
            ReceiptInvoiceExtractor.fileSha256(byteArrayOf(1, 2)))
        assertNotEquals(ReceiptInvoiceExtractor.fileSha256(byteArrayOf(1, 2)),
            ReceiptInvoiceExtractor.fileSha256(byteArrayOf(1, 3)))
    }

    @Test fun businessDuplicateKeyIsProjectScoped() {
        val first = ReceiptInvoiceExtractor.duplicateBusinessKey("p1", "فروشگاه الف", "100")
        assertEquals(first, ReceiptInvoiceExtractor.duplicateBusinessKey("p1", "فروشگاه الف", "100"))
        assertNotEquals(first, ReceiptInvoiceExtractor.duplicateBusinessKey("p2", "فروشگاه الف", "100"))
    }

    @Test fun classifiesBankReceiptsOnlyWithMultipleBankSignals() {
        assertEquals("فیش بانکی", ReceiptInvoiceExtractor.classifyDocument("واریز وجه\nشماره پیگیری: 12345"))
        assertNull(ReceiptInvoiceExtractor.classifyDocument("واریز"))
    }

    @Test fun classifiesUtilityBillsBeforeGenericReceipts() {
        assertEquals("قبض", ReceiptInvoiceExtractor.classifyDocument("قبض برق\nشناسه پرداخت: 123"))
    }

    @Test fun classifiesInvoicesAndExpenseReceipts() {
        assertEquals("فاکتور خرید", ReceiptInvoiceExtractor.classifyDocument("فروشنده: نمونه\nجمع کل: 1200\nمالیات: 100"))
        assertEquals("رسید هزینه", ReceiptInvoiceExtractor.classifyDocument("رسید پرداخت موفق"))
    }

    @Test fun leavesUnknownDocumentsUnclassified() {
        assertNull(ReceiptInvoiceExtractor.classifyDocument("گزارش روزانه کارگاه"))
    }


    @Test fun excludesMetadataNoiseAndUsesLastThreeNumbersForInvoiceItem() {
        val draft = ReceiptInvoiceExtractor.extract(
            """
            شماره پیگیری: ۱۲۳۴۵ شماره کارت: ۶۰۳۷۹۹۱۲۳۴۵۶۷۸۹۰
            تلفن فروشنده: ۰۹۱۲۱۲۳۴۵۶۷
            تاریخ: ۱۴۰۳/۰۲/۱۵ شماره فاکتور: ۱۲۳
            سیمان تیپ ۲ ۱۰ کیسه ۵۰۰۰۰۰ ۵۰۰۰۰۰۰
            جمع کل: ۵۰۰۰۰۰۰
            واحد پول: ریال
            """.trimIndent()
        )
        assertEquals(1, draft.lines.size)
        assertEquals("سیمان تیپ 2", draft.lines.single().description.value)
        assertEquals("10 کیسه", draft.lines.single().quantity.value)
        assertEquals(500000L, draft.lines.single().unitPriceMinor.value)
        assertEquals(5000000L, draft.lines.single().lineTotalMinor.value)
    }
}
