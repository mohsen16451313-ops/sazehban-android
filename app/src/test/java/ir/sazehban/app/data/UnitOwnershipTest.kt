package ir.sazehban.app.data

import org.junit.Assert.assertThrows
import org.junit.Test

class UnitOwnershipTest {
    @Test fun unassignedUnitMayHaveNoOwners() {
        validateUnitOwnershipShares(emptyList())
    }

    @Test fun oneOwnerMustHaveFullShare() {
        validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", 10_000)))
    }

    @Test fun jointOwnersMustSumToExactlyOneHundredPercent() {
        validateUnitOwnershipShares(
            listOf(UnitOwnerShare("owner-1", 6_000), UnitOwnerShare("owner-2", 4_000))
        )
    }

    @Test fun rejectsSharesBelowOneHundredPercent() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", 6_000), UnitOwnerShare("owner-2", 3_999)))
        }
    }

    @Test fun rejectsSharesAboveOneHundredPercent() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", 7_000), UnitOwnerShare("owner-2", 4_000)))
        }
    }

    @Test fun rejectsDuplicateOwner() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", 5_000), UnitOwnerShare("owner-1", 5_000)))
        }
    }

    @Test fun rejectsZeroOrNegativeShares() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", 0), UnitOwnerShare("owner-2", 10_000)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", -1), UnitOwnerShare("owner-2", 10_001)))
        }
    }

    @Test fun rejectsBlankOwnerId() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare(" ", 10_000)))
        }
    }

    @Test fun parsesPersianAndArabicPercentageDigits() {
        org.junit.Assert.assertEquals(6_025, percentTextToBasisPoints("۶۰٫۲۵"))
        org.junit.Assert.assertEquals(3_975, percentTextToBasisPoints("٣٩.٧٥"))
    }

    @Test fun percentageParserRejectsExcessPrecisionAndOutOfRangeValues() {
        assertThrows(IllegalArgumentException::class.java) { percentTextToBasisPoints("12.345") }
        assertThrows(IllegalArgumentException::class.java) { percentTextToBasisPoints("100.01") }
        assertThrows(IllegalArgumentException::class.java) { percentTextToBasisPoints("-1") }
    }

    @Test fun percentageParserRejectsArabicThousandsSeparatorAsAmbiguous() {
        assertThrows(IllegalArgumentException::class.java) {
            percentTextToBasisPoints("١٬٢٣")
        }
    }

    @Test fun percentageParserSupportsZeroForDraftEntryButOwnershipValidationRejectsIt() {
        org.junit.Assert.assertEquals(0, percentTextToBasisPoints("۰"))
        assertThrows(IllegalArgumentException::class.java) {
            validateUnitOwnershipShares(listOf(UnitOwnerShare("owner-1", percentTextToBasisPoints("۰")), UnitOwnerShare("owner-2", 10_000)))
        }
    }
}
