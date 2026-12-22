package ir.sazehban.app.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * One owner's share in a single unit. Shares are stored as basis points:
 * 10,000 = 100.00%, 1 = 0.01%.
 */
data class UnitOwnerShare(
    val ownerId: String,
    val shareBasisPoints: Int
)

/**
 * Empty ownership is permitted for an unassigned unit. Once any owner is assigned,
 * all shares must be positive, unique by owner, and add up to exactly 100%.
 */
internal fun validateUnitOwnershipShares(shares: List<UnitOwnerShare>) {
    if (shares.isEmpty()) return
    require(shares.all { it.ownerId.isNotBlank() }) { "شناسه مالک الزامی است." }
    require(shares.map { it.ownerId }.distinct().size == shares.size) { "یک مالک برای این واحد دوبار ثبت شده است." }
    require(shares.all { it.shareBasisPoints in 1..10_000 }) { "سهم هر مالک باید بیشتر از صفر و حداکثر ۱۰۰ درصد باشد." }
    require(shares.sumOf { it.shareBasisPoints.toLong() } == 10_000L) {
        "مجموع سهم مالکان هر واحد باید دقیقاً ۱۰۰ درصد باشد."
    }
}

/** Parses a user-entered percentage (up to two decimals) into 1/10000 units. */
internal fun percentTextToBasisPoints(raw: String): Int {
    val normalized = buildString {
        raw.trim().forEach { ch ->
            append(
                when (ch) {
                    in '\u06F0'..'\u06F9' -> ('0'.code + (ch.code - '\u06F0'.code)).toChar()
                    in '\u0660'..'\u0669' -> ('0'.code + (ch.code - '\u0660'.code)).toChar()
                    '\u066B', '\u066C' -> '.'
                    else -> ch
                }
            )
        }
    }.replace(" ", "")
    require(normalized.matches(Regex("^(?:100(?:\\.0{1,2})?|[0-9]{1,2}(?:\\.[0-9]{1,2})?)$"))) {
        "درصد سهم باید عددی بین صفر تا ۱۰۰ با حداکثر دو رقم اعشار باشد."
    }
    val basisPoints = BigDecimal(normalized).multiply(BigDecimal("100"))
        .setScale(0, RoundingMode.UNNECESSARY).intValueExact()
    require(basisPoints in 0..10_000) { "درصد سهم خارج از محدوده است." }
    return basisPoints
}
