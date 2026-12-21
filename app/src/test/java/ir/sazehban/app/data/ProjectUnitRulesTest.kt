package ir.sazehban.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectUnitRulesTest {
    private fun unit(
        status: String = "AVAILABLE",
        buyer: String? = null,
        salePrice: Long? = null,
        saleDate: Long? = null,
        transactionMethod: String? = null,
        actualHandover: Long? = null
    ) = ProjectUnitEntity(
        id = "unit-1",
        organizationId = "org-1",
        projectId = "project-1",
        unitCode = "A-101",
        building = "A",
        floor = "1",
        areaMilliSqm = 85_500,
        useType = "RESIDENTIAL",
        status = status,
        materialType = "STANDARD",
        structuralMaterial = "REINFORCED_CONCRETE",
        finishingMaterial = "CERAMIC_AND_MDF",
        buyerId = if (buyer == null) null else "buyer-1",
        buyerNameSnapshot = buyer,
        buyerPhoneSnapshot = null,
        salePriceRial = salePrice,
        transactionMethod = transactionMethod,
        contractDate = null,
        saleDate = saleDate,
        expectedHandoverDate = 1_000L,
        actualHandoverDate = actualHandover,
        notes = "",
        createdAt = 1L,
        updatedAt = 1L
    )

    @Test fun availableUnitDoesNotRequireBuyerOrSaleFields() {
        ProjectUnitRules.validate(unit())
    }

    @Test fun soldUnitRequiresBuyerPriceSaleDateAndTransactionMethod() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectUnitRules.validate(unit(status = "SOLD"))
        }
        ProjectUnitRules.validate(
            unit(status = "SOLD", buyer = "خریدار نمونه", salePrice = 12_500_000L,
                saleDate = 2_000L, transactionMethod = "INSTALLMENT")
        )
    }

    @Test fun deliveredUnitRequiresActualHandoverDate() {
        assertThrows(IllegalArgumentException::class.java) {
            ProjectUnitRules.validate(
                unit(status = "DELIVERED", buyer = "خریدار نمونه", salePrice = 12_500_000L,
                    saleDate = 2_000L, transactionMethod = "CASH")
            )
        }
        ProjectUnitRules.validate(
            unit(status = "DELIVERED", buyer = "خریدار نمونه", salePrice = 12_500_000L,
                saleDate = 2_000L, transactionMethod = "CASH", actualHandover = 3_000L)
        )
    }

    @Test fun delayIsZeroBeforeDueAndCountsWholeDaysAfterDue() {
        val day = 86_400_000L
        assertEquals(0L, ProjectUnitRules.delayDays(10 * day, null, 9 * day))
        assertEquals(3L, ProjectUnitRules.delayDays(10 * day, null, 13 * day))
        assertEquals(2L, ProjectUnitRules.delayDays(10 * day, 12 * day, 20 * day))
        assertEquals(0L, ProjectUnitRules.delayDays(null, null, 20 * day))
    }

    @Test fun receivedPaymentRequiresActualReceiptDate() {
        val payment = ProjectUnitSalePaymentEntity(
            id = "payment-1",
            organizationId = "org-1",
            projectId = "project-1",
            unitId = "unit-1",
            installmentNumber = 1,
            title = "پیش‌پرداخت",
            amountRial = 1_000_000L,
            dueDate = 10L,
            paidAt = null,
            paymentMethod = "BANK_TRANSFER",
            referenceNumber = null,
            receiptPath = null,
            status = "RECEIVED",
            notes = "",
            createdAt = 1L,
            updatedAt = 1L
        )
        assertThrows(IllegalArgumentException::class.java) {
            ProjectUnitRules.validatePayment(payment)
        }
        ProjectUnitRules.validatePayment(payment.copy(paidAt = 20L))
    }
}
