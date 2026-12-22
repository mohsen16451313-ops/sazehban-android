package ir.sazehban.app.data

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
