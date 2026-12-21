package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One saleable/trackable unit inside a construction project.
 * All money values are whole Iranian rials; dates are epoch milliseconds and are rendered
 * through the shared Jalali date layer in the UI.
 */
@Entity(
    tableName = "project_units",
    indices = [
        Index(value = ["organizationId", "projectId", "unitCode"], unique = true),
        Index(value = ["organizationId", "projectId", "status"]),
        Index(value = ["organizationId", "projectId", "useType"]),
        Index(value = ["organizationId", "projectId", "buyerId"]),
        Index(value = ["organizationId", "projectId", "expectedHandoverDate"])
    ]
)
data class ProjectUnitEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val unitCode: String,
    val building: String?,
    val floor: String?,
    /** Area is stored in thousandths of a square metre to avoid floating-point drift. */
    val areaMilliSqm: Long?,
    /** RESIDENTIAL, COMMERCIAL, or MIXED_USE. */
    val useType: String,
    /** AVAILABLE, RESERVED, SOLD, or DELIVERED. */
    val status: String,
    /** Human-readable primary material specification, e.g. structure/finish package reference. */
    val materialType: String,
    val structuralMaterial: String?,
    val finishingMaterial: String?,
    val buyerId: String?,
    /** Snapshot preserves the sold-to name even if the buyer's profile is later edited. */
    val buyerNameSnapshot: String?,
    val buyerPhoneSnapshot: String?,
    val salePriceRial: Long?,
    /** CASH, INSTALLMENT, MORTGAGE, BARTER, PARTNERSHIP, or OTHER. */
    val transactionMethod: String?,
    val contractDate: Long?,
    val saleDate: Long?,
    val expectedHandoverDate: Long?,
    val actualHandoverDate: Long?,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

/** Individual scheduled or received instalments for a unit sale. */
@Entity(
    tableName = "project_unit_sale_payments",
    indices = [
        Index(value = ["organizationId", "projectId", "unitId", "dueDate"]),
        Index(value = ["organizationId", "projectId", "unitId", "paidAt"]),
        Index(value = ["organizationId", "projectId", "paymentMethod"]),
        Index(value = ["organizationId", "projectId", "referenceNumber"])
    ]
)
data class ProjectUnitSalePaymentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val unitId: String,
    val installmentNumber: Int,
    val title: String,
    val amountRial: Long,
    val dueDate: Long?,
    val paidAt: Long?,
    /** CASH, CARD_TO_CARD, BANK_TRANSFER, CHEQUE, MORTGAGE, BARTER, or OTHER. */
    val paymentMethod: String,
    val referenceNumber: String?,
    val receiptPath: String?,
    /** PLANNED, RECEIVED, OVERDUE, CANCELLED, or REVERSED. */
    val status: String,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long
)

/** Explicit many-to-many grouping for legally/physically merged units. */
@Entity(
    tableName = "project_unit_merge_members",
    indices = [
        Index(value = ["organizationId", "projectId", "mergeGroupId"]),
        Index(value = ["organizationId", "projectId", "unitId"], unique = true)
    ]
)
data class ProjectUnitMergeMemberEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val mergeGroupId: String,
    val unitId: String,
    val createdAt: Long
)

data class ProjectUnitSalesSummary(
    val totalUnits: Int,
    val availableUnits: Int,
    val reservedUnits: Int,
    val soldUnits: Int,
    val deliveredUnits: Int,
    val totalSalePriceRial: Long,
    val receivedRial: Long,
    val outstandingRial: Long
)

@Dao
interface ProjectUnitsDao {
    @Query("""
        SELECT * FROM project_units
        WHERE organizationId = :org AND projectId = :project AND archived = 0
        ORDER BY building, floor, unitCode
    """)
    suspend fun units(org: String, project: String): List<ProjectUnitEntity>

    @Query("""
        SELECT * FROM project_units
        WHERE organizationId = :org AND projectId = :project AND archived = 0
          AND (unitCode LIKE '%' || :query || '%'
            OR COALESCE(buyerNameSnapshot, '') LIKE '%' || :query || '%'
            OR COALESCE(building, '') LIKE '%' || :query || '%')
        ORDER BY unitCode LIMIT :limit
    """)
    suspend fun searchUnits(org: String, project: String, query: String, limit: Int = 200): List<ProjectUnitEntity>

    @Query("""
        SELECT * FROM project_units
        WHERE id = :unitId AND organizationId = :org AND projectId = :project
        LIMIT 1
    """)
    suspend fun unitById(org: String, project: String, unitId: String): ProjectUnitEntity?

    @Query("""
        SELECT * FROM project_units
        WHERE organizationId = :org AND projectId = :project
          AND buyerId = :buyerId AND archived = 0
        ORDER BY saleDate DESC
    """)
    suspend fun unitsForBuyer(org: String, project: String, buyerId: String): List<ProjectUnitEntity>

    @Query("""
        SELECT * FROM project_unit_sale_payments
        WHERE organizationId = :org AND projectId = :project AND unitId = :unitId
        ORDER BY COALESCE(dueDate, paidAt), installmentNumber
    """)
    suspend fun salePayments(org: String, project: String, unitId: String): List<ProjectUnitSalePaymentEntity>

    @Query("""
        SELECT * FROM project_unit_sale_payments
        WHERE organizationId = :org AND projectId = :project
          AND status IN ('PLANNED', 'OVERDUE')
          AND dueDate IS NOT NULL AND dueDate < :asOf
        ORDER BY dueDate
    """)
    suspend fun overdueSalePayments(org: String, project: String, asOf: Long): List<ProjectUnitSalePaymentEntity>

    @Query("""
        SELECT
          COUNT(*) AS totalUnits,
          SUM(CASE WHEN status = 'AVAILABLE' THEN 1 ELSE 0 END) AS availableUnits,
          SUM(CASE WHEN status = 'RESERVED' THEN 1 ELSE 0 END) AS reservedUnits,
          SUM(CASE WHEN status = 'SOLD' THEN 1 ELSE 0 END) AS soldUnits,
          SUM(CASE WHEN status = 'DELIVERED' THEN 1 ELSE 0 END) AS deliveredUnits,
          COALESCE(SUM(CASE WHEN status IN ('SOLD', 'DELIVERED') THEN salePriceRial ELSE 0 END), 0) AS totalSalePriceRial,
          COALESCE((SELECT SUM(amountRial) FROM project_unit_sale_payments p
            WHERE p.organizationId = :org AND p.projectId = :project AND p.status = 'RECEIVED'), 0) AS receivedRial,
          MAX(0, COALESCE(SUM(CASE WHEN status IN ('SOLD', 'DELIVERED') THEN salePriceRial ELSE 0 END), 0) -
            COALESCE((SELECT SUM(amountRial) FROM project_unit_sale_payments p
              WHERE p.organizationId = :org AND p.projectId = :project AND p.status = 'RECEIVED'), 0)) AS outstandingRial
        FROM project_units
        WHERE organizationId = :org AND projectId = :project AND archived = 0
    """)
    suspend fun salesSummary(org: String, project: String): ProjectUnitSalesSummary

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUnit(item: ProjectUnitEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSalePayment(item: ProjectUnitSalePaymentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMergeMember(item: ProjectUnitMergeMemberEntity)
}

/** Pure rules shared by UI, repository and tests. */
object ProjectUnitRules {
    val allowedUseTypes = setOf("RESIDENTIAL", "COMMERCIAL", "MIXED_USE")
    val allowedStatuses = setOf("AVAILABLE", "RESERVED", "SOLD", "DELIVERED")
    val allowedTransactionMethods = setOf("CASH", "INSTALLMENT", "MORTGAGE", "BARTER", "PARTNERSHIP", "OTHER")

    fun validate(unit: ProjectUnitEntity) {
        require(unit.id.isNotBlank() && unit.organizationId.isNotBlank() && unit.projectId.isNotBlank()) {
            "شناسه واحد، سازمان و پروژه الزامی است."
        }
        require(unit.unitCode.isNotBlank()) { "کد واحد الزامی است." }
        require(unit.useType in allowedUseTypes) { "نوع کاربری واحد نامعتبر است." }
        require(unit.status in allowedStatuses) { "وضعیت واحد نامعتبر است." }
        require(unit.materialType.isNotBlank()) { "نوع متریال باید مشخص شود." }
        require(unit.areaMilliSqm == null || unit.areaMilliSqm > 0) { "متراژ باید بزرگ‌تر از صفر باشد." }
        require(unit.salePriceRial == null || unit.salePriceRial >= 0) { "مبلغ فروش نمی‌تواند منفی باشد." }
        if (unit.status == "SOLD" || unit.status == "DELIVERED") {
            require(!unit.buyerNameSnapshot.isNullOrBlank()) { "نام خریدار برای واحد فروخته‌شده الزامی است." }
            require(unit.salePriceRial != null && unit.salePriceRial >= 0) { "مبلغ معامله باید ثبت شود." }
            require(unit.saleDate != null) { "تاریخ فروش الزامی است." }
            require(unit.transactionMethod != null && unit.transactionMethod in allowedTransactionMethods) { "روش معامله باید مشخص شود." }
        }
        if (unit.status == "DELIVERED") {
            require(unit.actualHandoverDate != null) { "تاریخ واقعی تحویل الزامی است." }
        }
        if (unit.actualHandoverDate != null && unit.expectedHandoverDate != null) {
            require(unit.actualHandoverDate >= 0L && unit.expectedHandoverDate >= 0L)
        }
    }

    fun delayDays(expectedDate: Long?, actualDate: Long?, asOf: Long): Long {
        if (expectedDate == null) return 0L
        val effectiveDate = actualDate ?: asOf
        return ((effectiveDate - expectedDate).coerceAtLeast(0L)) / 86_400_000L
    }

    fun validatePayment(payment: ProjectUnitSalePaymentEntity) {
        require(payment.id.isNotBlank() && payment.organizationId.isNotBlank() &&
            payment.projectId.isNotBlank() && payment.unitId.isNotBlank()) { "شناسه‌های پرداخت ناقص است." }
        require(payment.installmentNumber > 0) { "شماره قسط باید مثبت باشد." }
        require(payment.amountRial > 0L) { "مبلغ دریافتی/قسط باید بیشتر از صفر باشد." }
        require(payment.paymentMethod in setOf(
            "CASH", "CARD_TO_CARD", "BANK_TRANSFER", "CHEQUE", "MORTGAGE", "BARTER", "OTHER"
        )) { "روش پرداخت نامعتبر است." }
        if (payment.status == "RECEIVED") require(payment.paidAt != null) {
            "برای دریافتی ثبت‌شده، تاریخ دریافت الزامی است."
        }
    }
}
