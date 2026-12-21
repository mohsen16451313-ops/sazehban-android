package ir.sazehban.app.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Deterministic quantity takeoff and cost estimate primitives.
 * All money values are whole rials (IRR); quantities use decimal arithmetic.
 * No online price is considered current unless its source and timestamp are stored.
 */
enum class MeasurementKind { MANUAL, LENGTH, AREA, VOLUME, COUNT }

data class MeasurementInput(
    val kind: MeasurementKind,
    val manualQuantity: BigDecimal = BigDecimal.ZERO,
    val length: BigDecimal = BigDecimal.ZERO,
    val width: BigDecimal = BigDecimal.ZERO,
    val height: BigDecimal = BigDecimal.ZERO,
    val count: BigDecimal = BigDecimal.ONE,
    val deduction: BigDecimal = BigDecimal.ZERO
)

data class UnitRates(
    val materialRial: Long = 0L,
    val laborRial: Long = 0L,
    val equipmentRial: Long = 0L,
    val transportRial: Long = 0L,
    val subcontractRial: Long = 0L
)

data class EstimateLineInput(
    val id: String,
    val workBreakdownCode: String,
    val title: String,
    val unit: String,
    val measurement: MeasurementInput,
    val wastePercent: BigDecimal = BigDecimal.ZERO,
    val rates: UnitRates,
    val overheadPercent: BigDecimal = BigDecimal.ZERO,
    val contingencyPercent: BigDecimal = BigDecimal.ZERO
)

data class EstimateLineResult(
    val id: String,
    val workBreakdownCode: String,
    val title: String,
    val unit: String,
    val measuredQuantity: BigDecimal,
    val billableQuantity: BigDecimal,
    val materialRial: Long,
    val laborRial: Long,
    val equipmentRial: Long,
    val transportRial: Long,
    val subcontractRial: Long,
    val overheadRial: Long,
    val contingencyRial: Long,
    val totalRial: Long
)

data class EstimateSummary(
    val lines: List<EstimateLineResult>,
    val materialRial: Long,
    val laborRial: Long,
    val equipmentRial: Long,
    val transportRial: Long,
    val subcontractRial: Long,
    val overheadRial: Long,
    val contingencyRial: Long,
    val grandTotalRial: Long,
    val byWorkBreakdown: Map<String, Long>
)

object ConstructionCostEstimator {
    private val ZERO = BigDecimal.ZERO
    private val HUNDRED = BigDecimal("100")

    fun quantity(input: MeasurementInput): BigDecimal {
        require(input.deduction >= ZERO) { "کسورات نمی‌تواند منفی باشد." }
        val gross = when (input.kind) {
            MeasurementKind.MANUAL -> input.manualQuantity
            MeasurementKind.LENGTH -> input.length
            MeasurementKind.AREA -> input.length.multiply(input.width)
            MeasurementKind.VOLUME -> input.length.multiply(input.width).multiply(input.height)
            MeasurementKind.COUNT -> input.count
        }
        require(gross >= ZERO && input.deduction <= gross) { "مقدار یا کسورات اندازه‌گیری نامعتبر است." }
        return gross.subtract(input.deduction).setScale(3, RoundingMode.HALF_UP)
    }

    fun calculate(lines: List<EstimateLineInput>): EstimateSummary {
        require(lines.isNotEmpty()) { "برآورد باید حداقل یک ردیف داشته باشد." }
        require(lines.map { it.id }.distinct().size == lines.size) { "شناسه ردیف برآورد تکراری است." }
        val results = lines.map { line ->
            require(line.id.isNotBlank() && line.title.isNotBlank() && line.unit.isNotBlank() && line.workBreakdownCode.isNotBlank()) {
                "مشخصات ردیف برآورد ناقص است."
            }
            validatePercent(line.wastePercent, "پرت")
            validatePercent(line.overheadPercent, "بالاسری")
            validatePercent(line.contingencyPercent, "ذخیره")
            val rates = line.rates
            require(listOf(rates.materialRial, rates.laborRial, rates.equipmentRial, rates.transportRial, rates.subcontractRial).all { it >= 0L }) {
                "نرخ‌ها نمی‌توانند منفی باشند."
            }
            val measured = quantity(line.measurement)
            val billable = measured.multiply(BigDecimal.ONE.add(line.wastePercent.divide(HUNDRED)))
                .setScale(3, RoundingMode.HALF_UP)
            fun component(rate: Long): Long = billable.multiply(BigDecimal.valueOf(rate))
                .setScale(0, RoundingMode.HALF_UP).longValueExact()
            val material = component(rates.materialRial)
            val labor = component(rates.laborRial)
            val equipment = component(rates.equipmentRial)
            val transport = component(rates.transportRial)
            val subcontract = component(rates.subcontractRial)
            val direct = addExact(material, labor, equipment, transport, subcontract)
            val overhead = percentOf(direct, line.overheadPercent)
            val contingencyBase = addExact(direct, overhead)
            val contingency = percentOf(contingencyBase, line.contingencyPercent)
            EstimateLineResult(
                line.id, line.workBreakdownCode, line.title, line.unit, measured, billable,
                material, labor, equipment, transport, subcontract, overhead, contingency,
                addExact(contingencyBase, contingency)
            )
        }
        fun sum(selector: (EstimateLineResult) -> Long): Long =
            results.fold(0L) { total, item -> Math.addExact(total, selector(item)) }
        val grouped = results.groupBy { it.workBreakdownCode }.mapValues { (_, group) ->
            group.fold(0L) { total, item -> Math.addExact(total, item.totalRial) }
        }
        return EstimateSummary(
            results, sum { it.materialRial }, sum { it.laborRial }, sum { it.equipmentRial },
            sum { it.transportRial }, sum { it.subcontractRial }, sum { it.overheadRial },
            sum { it.contingencyRial }, sum { it.totalRial }, grouped
        )
    }

    private fun validatePercent(value: BigDecimal, label: String) {
        require(value >= ZERO && value <= BigDecimal("1000")) { "درصد $label خارج از محدوده مجاز است." }
    }

    private fun percentOf(amount: Long, percent: BigDecimal): Long =
        BigDecimal.valueOf(amount).multiply(percent).divide(HUNDRED, 0, RoundingMode.HALF_UP).longValueExact()

    private fun addExact(vararg values: Long): Long =
        values.fold(0L) { total, value -> Math.addExact(total, value) }
}
