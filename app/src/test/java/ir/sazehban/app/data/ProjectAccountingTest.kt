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

    @Test fun negativeAmountsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { AccountingCurrency.validateAmount(-1L, "IRR") }
    }
}
