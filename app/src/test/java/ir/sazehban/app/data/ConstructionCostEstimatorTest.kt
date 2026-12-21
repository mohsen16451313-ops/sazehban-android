package ir.sazehban.app.data

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConstructionCostEstimatorTest {
    @Test fun areaMeasurementSubtractsOpeningsAndRoundsToThreeDecimals() {
        val quantity = ConstructionCostEstimator.quantity(
            MeasurementInput(
                kind = MeasurementKind.AREA,
                length = BigDecimal("5.25"),
                width = BigDecimal("4"),
                deduction = BigDecimal("2.5")
            )
        )
        assertEquals(BigDecimal("18.500"), quantity)
    }

    @Test fun volumeMeasurementAndWasteAreIncludedInBillableQuantity() {
        val result = ConstructionCostEstimator.calculate(listOf(
            EstimateLineInput(
                id = "concrete-1", workBreakdownCode = "03.01", title = "بتن مگر", unit = "m3",
                measurement = MeasurementInput(
                    MeasurementKind.VOLUME,
                    length = BigDecimal("5"), width = BigDecimal("4"), height = BigDecimal("0.1")
                ),
                wastePercent = BigDecimal("5"),
                rates = UnitRates(materialRial = 1_000_000, laborRial = 200_000)
            )
        ))
        assertEquals(BigDecimal("2.000"), result.lines.single().measuredQuantity)
        assertEquals(BigDecimal("2.100"), result.lines.single().billableQuantity)
        assertEquals(2_100_000L, result.grandTotalRial)
    }

    @Test fun overheadAndContingencyAreCalculatedSeparately() {
        val result = ConstructionCostEstimator.calculate(listOf(
            EstimateLineInput(
                id = "wall", workBreakdownCode = "09.02", title = "دیوارچینی", unit = "m2",
                measurement = MeasurementInput(MeasurementKind.MANUAL, manualQuantity = BigDecimal("10")),
                rates = UnitRates(materialRial = 100, laborRial = 50),
                overheadPercent = BigDecimal("10"),
                contingencyPercent = BigDecimal("5")
            )
        ))
        assertEquals(1_500L, result.lines.single().materialRial + result.lines.single().laborRial)
        assertEquals(150L, result.lines.single().overheadRial)
        assertEquals(83L, result.lines.single().contingencyRial)
        assertEquals(1_733L, result.grandTotalRial)
        assertEquals(1_733L, result.byWorkBreakdown["09.02"])
    }

    @Test fun negativeRatesAndInvalidDeductionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ConstructionCostEstimator.quantity(
                MeasurementInput(MeasurementKind.AREA, length = BigDecimal("2"), width = BigDecimal("2"), deduction = BigDecimal("5"))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConstructionCostEstimator.calculate(listOf(
                EstimateLineInput(
                    "x", "01", "test", "m2",
                    MeasurementInput(MeasurementKind.MANUAL, manualQuantity = BigDecimal.ONE),
                    rates = UnitRates(materialRial = -1)
                )
            ))
        }
    }

    @Test fun duplicateLineIdsAreRejected() {
        val line = EstimateLineInput(
            "same", "01", "test", "m2",
            MeasurementInput(MeasurementKind.MANUAL, manualQuantity = BigDecimal.ONE),
            rates = UnitRates(materialRial = 1)
        )
        assertThrows(IllegalArgumentException::class.java) {
            ConstructionCostEstimator.calculate(listOf(line, line))
        }
    }
}
