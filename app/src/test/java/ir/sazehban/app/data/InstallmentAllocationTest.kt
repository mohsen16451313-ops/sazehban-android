package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InstallmentAllocationTest {
    private fun schedule(id: String, amount: Long, paid: Long = 0L, due: Long? = 1L, status: String = "PLANNED") =
        PurchasePaymentScheduleEntity(
            id = id, organizationId = "org", projectId = "project", invoiceId = "invoice",
            amountMinor = amount, paidMinor = paid, currency = "IRR",
            paymentMethod = "TRANSFER", paymentCondition = "", dueDate = due,
            paidAt = null, referenceNumber = null, receiptPath = null, status = status,
            createdAt = 1L, updatedAt = 1L
        )

    @Test fun onePaymentCanCoverMultipleInstallmentsInDueDateOrder() {
        val result = allocatePaymentAcrossInstallments(
            listOf(schedule("later", 500, due = 20), schedule("first", 300, due = 10)),
            650
        )
        assertEquals(listOf(InstallmentAllocation("first", 300), InstallmentAllocation("later", 350)), result)
    }

    @Test fun partiallyPaidAndCancelledInstallmentsAreHandledCorrectly() {
        val result = allocatePaymentAcrossInstallments(
            listOf(schedule("a", 500, paid = 200), schedule("b", 400, status = "CANCELLED")),
            250
        )
        assertEquals(listOf(InstallmentAllocation("a", 250)), result)
    }

    @Test fun paymentAboveOutstandingBalanceIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            allocatePaymentAcrossInstallments(listOf(schedule("a", 100, paid = 40)), 61)
        }
    }

    @Test fun zeroAndNegativePaymentsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            allocatePaymentAcrossInstallments(listOf(schedule("a", 100)), 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            allocatePaymentAcrossInstallments(listOf(schedule("a", 100)), -1)
        }
    }

    @Test fun outstandingBalanceExcludesPaidAndCancelledSchedules() {
        assertEquals(
            500L,
            outstandingInstallmentBalance(
                listOf(
                    schedule("planned", 200),
                    schedule("partial", 300, paid = 100, status = "PARTIALLY_PAID"),
                    schedule("overdue", 150, paid = 50, status = "OVERDUE"),
                    schedule("paid", 500, paid = 500, status = "PAID"),
                    schedule("cancelled", 900, status = "CANCELLED")
                )
            )
        )
    }

    @Test fun outstandingBalanceRejectsInvalidInstallmentAmounts() {
        assertThrows(IllegalArgumentException::class.java) {
            outstandingInstallmentBalance(listOf(schedule("invalid", 100, paid = 101)))
        }
    }

    @Test fun paidAndCancelledSchedulesAreNotAllocated() {
        assertEquals(
            listOf(InstallmentAllocation("open", 50)),
            allocatePaymentAcrossInstallments(
                listOf(schedule("paid", 100, paid = 100, status = "PAID"), schedule("cancelled", 100, status = "CANCELLED"), schedule("open", 50)),
                50
            )
        )
    }
}
