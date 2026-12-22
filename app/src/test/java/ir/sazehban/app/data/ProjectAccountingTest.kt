package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectAccountingTest {
    @Test fun defaultCurrencyIsRial() {
        assertEquals("IRR", PurchaseInvoiceEntity(
            id = "i", organizationId = "o", projectId = "p", sectionId = null, vendorId = null,
            vendorNameSnapshot = "فروشگاه", invoiceNumber = "1", issueDate = 1L, dueDate = null,
            subtotalMinor = 1000L, discountMinor = 0L, taxMinor = 0L, totalMinor = 1000L,
            paymentTerms = "", notes = "", sourceType = "MANUAL", attachmentPath = null,
            createdBy = "u", createdAt = 1L, updatedAt = 1L
        ).currency)
    }

    @Test fun onlySupportedCurrenciesAreAccepted() {
        AccountingCurrency.validate("IRR")
        AccountingCurrency.validate("USD")
        assertThrows(IllegalArgumentException::class.java) { AccountingCurrency.validate("TOMAN") }
    }

    @Test fun invoiceVoidRequiresUnpaidDraftOrApprovedInvoiceAndReason() {
        assertEquals(true, canVoidPurchaseInvoice("DRAFT", false, "duplicate entry"))
        assertEquals(true, canVoidPurchaseInvoice("APPROVED", false, "wrong supplier"))
        assertEquals(false, canVoidPurchaseInvoice("DRAFT", true, "duplicate entry"))
        assertEquals(false, canVoidPurchaseInvoice("PARTIALLY_PAID", false, "wrong entry"))
        assertEquals(false, canVoidPurchaseInvoice("PAID", false, "wrong entry"))
        assertEquals(false, canVoidPurchaseInvoice("VOID", false, "duplicate entry"))
        assertEquals(false, canVoidPurchaseInvoice("DRAFT", false, "   "))
    }

    @Test fun constructionQuantitiesAcceptPersianAndArabicDigitsAndSeparators() {
        assertEquals(1_234_567L, AccountingNumber.parseQuantityMilli("۱٬۲۳۴٫۵۶۷"))
        assertEquals(2_500L, AccountingNumber.parseQuantityMilli("٢٫٥"))
        assertEquals(1_000L, AccountingNumber.parseQuantityMilli("1"))
    }

    @Test fun constructionQuantitiesRejectInvalidPrecisionAndNonPositiveValues() {
        assertEquals(null, AccountingNumber.parseQuantityMilli("1.2345"))
        assertEquals(null, AccountingNumber.parseQuantityMilli("0"))
        assertEquals(null, AccountingNumber.parseQuantityMilli("-2"))
        assertEquals(null, AccountingNumber.parseQuantityMilli("abc"))
    }

    @Test fun rialMoneyAcceptsPersianDigitsAndThousandsSeparatorsWithoutChangingValue() {
        assertEquals(123000L, AccountingNumber.parseMoneyMinor("۱۲۳٬۰۰۰", AccountingCurrency.IRR))
        assertEquals(1000L, AccountingNumber.parseMoneyMinor("1,000", AccountingCurrency.IRR))
        assertEquals(1_234_000L, AccountingNumber.parseMoneyMinor("١،٢٣٤،٠٠٠", AccountingCurrency.IRR))
        assertEquals(0L, AccountingNumber.parseMoneyMinor("۰", AccountingCurrency.IRR))
    }

    @Test fun moneyParserRejectsMalformedThousandsGroupsInsteadOfConcatenatingDigits() {
        assertEquals(null, AccountingNumber.parseMoneyMinor("۱۲,۳۴", AccountingCurrency.IRR))
        assertEquals(null, AccountingNumber.parseMoneyMinor("1,,234", AccountingCurrency.IRR))
        assertEquals(null, AccountingNumber.parseQuantityMilli("12,34"))
    }

    @Test fun moneyParserRejectsLettersAndRialFractionsInsteadOfDroppingCharacters() {
        assertEquals(null, AccountingNumber.parseMoneyMinor("۱۲۳abc۰۰۰", AccountingCurrency.IRR))
        assertEquals(null, AccountingNumber.parseMoneyMinor("100.5", AccountingCurrency.IRR))
        assertEquals(null, AccountingNumber.parseMoneyMinor("1.234", AccountingCurrency.USD))
    }

    @Test fun usdMoneyAcceptsAtMostTwoFractionalDigits() {
        assertEquals(12345L, AccountingNumber.parseMoneyMinor("۱۲۳٫۴۵", AccountingCurrency.USD))
        assertEquals(null, AccountingNumber.parseMoneyMinor("۱۲۳٫۴۵۶", AccountingCurrency.USD))
    }

    @Test fun negativeAmountsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { AccountingCurrency.validateAmount(-1L, "IRR") }
    }
}
