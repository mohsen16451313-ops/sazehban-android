package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectSalesTest {
    private fun installment(id: String, amount: Long, paid: Long = 0L, status: String = "PLANNED", due: Long = 1L) =
        UnitSaleInstallmentEntity(
            id = id, organizationId = "org", projectId = "project", saleId = "sale",
            amountMinor = amount, paidMinor = paid, currency = "IRR", dueDate = due,
            status = status, createdAt = due, updatedAt = due
        )

    @Test fun allocatesBuyerReceiptAcrossInstallmentsInDueDateOrder() {
        val allocations = allocateSalePayment(
            listOf(installment("later", 700, due = 20), installment("first", 500, due = 10)),
            800
        )
        assertEquals(listOf(SalePaymentAllocation("first", 500), SalePaymentAllocation("later", 300)), allocations)
    }

    @Test fun rejectsReceiptLargerThanOutstandingBalance() {
        assertThrows(IllegalArgumentException::class.java) {
            allocateSalePayment(listOf(installment("one", 500, paid = 200)), 301)
        }
    }

    @Test fun rejectsInvalidInstallmentBalances() {
        assertThrows(IllegalArgumentException::class.java) {
            allocateSalePayment(listOf(installment("one", 500, paid = 501)), 1)
        }
    }

    @Test fun ignoresPaidAndCancelledInstallments() {
        val result = allocateSalePayment(
            listOf(
                installment("open", 200),
                installment("paid", 500, 500, "PAID"),
                installment("cancelled", 400, 0, "CANCELLED")
            ), 200
        )
        assertEquals(listOf(SalePaymentAllocation("open", 200)), result)
    }

    @Test fun receivedChequeRequiresDepositBeforeClearance() {
        assertTrue(isValidChequeTransition("PENDING", "DEPOSITED", "RECEIVED"))
        assertTrue(isValidChequeTransition("DEPOSITED", "CLEARED", "RECEIVED"))
        assertFalse(isValidChequeTransition("PENDING", "CLEARED", "RECEIVED"))
    }

    @Test fun issuedChequeRequiresDeliveryBeforeClearance() {
        assertTrue(isValidChequeTransition("PENDING", "DELIVERED", "ISSUED"))
        assertTrue(isValidChequeTransition("DELIVERED", "CLEARED", "ISSUED"))
        assertFalse(isValidChequeTransition("PENDING", "CLEARED", "ISSUED"))
    }

    @Test fun rejectsUnknownChequeDirectionAndTerminalTransitions() {
        assertFalse(isValidChequeTransition("PENDING", "CLEARED", "UNKNOWN"))
        assertFalse(isValidChequeTransition("CLEARED", "RETURNED", "RECEIVED"))
    }
}
