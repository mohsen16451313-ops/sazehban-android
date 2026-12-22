package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/** Sale contract for one project unit. Amounts use minor units: IRR=rial, USD=cents. */
@Entity(tableName = "unit_sales", indices = [
    Index(value = ["organizationId", "projectId", "unitId"]),
    Index(value = ["organizationId", "projectId", "contractNumber"]),
    Index(value = ["organizationId", "projectId", "buyerNormalized"])
])
data class UnitSaleEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val unitId: String,
    val buyerName: String,
    val buyerNormalized: String,
    val buyerPhone: String?,
    val contractNumber: String,
    val contractDate: Long,
    val saleType: String,
    val currency: String,
    val totalAmountMinor: Long,
    val downPaymentMinor: Long,
    val status: String = "DRAFT",
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long
)

/** Installments are immutable in identity; paidMinor and status advance transactionally. */
@Entity(tableName = "unit_sale_installments", indices = [
    Index(value = ["organizationId", "projectId", "saleId", "dueDate"]),
    Index(value = ["organizationId", "projectId", "status", "dueDate"])
])
data class UnitSaleInstallmentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val saleId: String,
    val amountMinor: Long,
    val paidMinor: Long = 0L,
    val currency: String,
    val dueDate: Long?,
    val status: String = "PLANNED",
    val createdAt: Long,
    val updatedAt: Long
)

/** A posted buyer receipt; not a bank settlement guarantee. */
@Entity(tableName = "unit_sale_payments", indices = [
    Index(value = ["organizationId", "projectId", "saleId", "paidAt"]),
    Index(value = ["organizationId", "projectId", "referenceNumber"])
])
data class UnitSalePaymentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val saleId: String,
    val amountMinor: Long,
    val currency: String,
    val paidAt: Long,
    val paymentMethod: String,
    val referenceNumber: String?,
    val note: String,
    val createdBy: String,
    val createdAt: Long
)

/** Received and issued cheques share one ledger but remain explicitly direction-scoped. */
@Entity(tableName = "project_cheques", indices = [
    Index(value = ["organizationId", "projectId", "direction", "chequeNumber"]),
    Index(value = ["organizationId", "projectId", "status", "dueDate"]),
    Index(value = ["organizationId", "projectId", "relatedEntityType", "relatedEntityId"])
])
data class ProjectChequeEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val direction: String,
    val chequeNumber: String,
    val bankName: String,
    val branchName: String?,
    val drawerOrPayee: String,
    val amountMinor: Long,
    val currency: String,
    val issueDate: Long?,
    val dueDate: Long,
    val status: String = "PENDING",
    val relatedEntityType: String?,
    val relatedEntityId: String?,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long
)

internal data class SalePaymentAllocation(val installmentId: String, val amountMinor: Long)

internal fun allocateSalePayment(
    installments: List<UnitSaleInstallmentEntity>,
    paymentMinor: Long
): List<SalePaymentAllocation> {
    require(paymentMinor > 0L) { "مبلغ دریافت باید مثبت باشد." }
    var remaining = paymentMinor
    val allocations = mutableListOf<SalePaymentAllocation>()
    installments.filter { it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE") }
        .sortedWith(compareBy<UnitSaleInstallmentEntity> { it.dueDate ?: Long.MAX_VALUE }.thenBy { it.createdAt })
        .forEach { item ->
            require(item.amountMinor > 0L && item.paidMinor in 0..item.amountMinor) {
                "اطلاعات قسط فروش نامعتبر است."
            }
            if (remaining > 0L) {
                val part = minOf(remaining, item.amountMinor - item.paidMinor)
                if (part > 0L) {
                    allocations += SalePaymentAllocation(item.id, part)
                    remaining -= part
                }
            }
        }
    require(remaining == 0L) { "مبلغ دریافت از مانده قرارداد بیشتر است." }
    return allocations
}

internal fun isValidChequeTransition(current: String, next: String, direction: String): Boolean {
    if (direction !in setOf("RECEIVED", "ISSUED")) return false
    val transitions = if (direction == "RECEIVED") mapOf(
        "PENDING" to setOf("DEPOSITED", "RETURNED", "CANCELLED"),
        "DEPOSITED" to setOf("CLEARED", "RETURNED"),
        "RETURNED" to setOf("REPLACED", "CANCELLED")
    ) else mapOf(
        "PENDING" to setOf("DELIVERED", "CANCELLED"),
        "DELIVERED" to setOf("CLEARED", "RETURNED"),
        "RETURNED" to setOf("REPLACED", "CANCELLED")
    )
    return next in (transitions[current] ?: emptySet())
}

@Dao
interface ProjectSalesDao {
    @Query("SELECT * FROM unit_sales WHERE organizationId = :org AND projectId = :project ORDER BY contractDate DESC, createdAt DESC")
    suspend fun sales(org: String, project: String): List<UnitSaleEntity>

    @Query("SELECT * FROM unit_sales WHERE id = :sale AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun sale(org: String, project: String, sale: String): UnitSaleEntity?

    @Query("SELECT COUNT(*) FROM unit_sales WHERE organizationId = :org AND projectId = :project AND TRIM(contractNumber) = TRIM(:number)")
    suspend fun duplicateContractCount(org: String, project: String, number: String): Int

    @Query("SELECT COUNT(*) FROM unit_sales WHERE organizationId = :org AND projectId = :project AND unitId = :unit AND status NOT IN ('CANCELLED', 'VOID')")
    suspend fun activeSaleForUnitCount(org: String, project: String, unit: String): Int

    @Query("SELECT * FROM unit_sale_installments WHERE organizationId = :org AND projectId = :project AND saleId = :sale ORDER BY CASE WHEN dueDate IS NULL THEN 1 ELSE 0 END, dueDate, createdAt")
    suspend fun installments(org: String, project: String, sale: String): List<UnitSaleInstallmentEntity>

    @Query("SELECT * FROM unit_sale_payments WHERE organizationId = :org AND projectId = :project AND saleId = :sale ORDER BY paidAt DESC, createdAt DESC")
    suspend fun payments(org: String, project: String, sale: String): List<UnitSalePaymentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSale(item: UnitSaleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInstallments(items: List<UnitSaleInstallmentEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPayment(item: UnitSalePaymentEntity)

    @Query("UPDATE unit_sale_installments SET paidMinor = :paid, status = :status, updatedAt = :now WHERE id = :id AND organizationId = :org AND projectId = :project")
    suspend fun updateInstallmentPaid(id: String, org: String, project: String, paid: Long, status: String, now: Long): Int

    @Query("UPDATE unit_sales SET status = :status, updatedAt = :now WHERE id = :sale AND organizationId = :org AND projectId = :project")
    suspend fun updateSaleStatus(sale: String, org: String, project: String, status: String, now: Long): Int

    @Transaction
    suspend fun recordSalePayment(
        org: String,
        project: String,
        saleId: String,
        payment: UnitSalePaymentEntity,
        now: Long
    ) {
        val sale = sale(org, project, saleId) ?: error("قرارداد فروش پیدا نشد.")
        require(payment.organizationId == org && payment.projectId == project && payment.saleId == saleId) {
            "پرداخت به قرارداد یا پروژه دیگری تعلق دارد."
        }
        require(payment.currency == sale.currency && payment.amountMinor > 0L) {
            "مبلغ یا واحد پول دریافت نامعتبر است."
        }
        val current = installments(org, project, saleId)
        val allocations = allocateSalePayment(current, payment.amountMinor)
        allocations.forEach { allocation ->
            val old = current.first { it.id == allocation.installmentId }
            val paid = old.paidMinor + allocation.amountMinor
            val state = if (paid == old.amountMinor) "PAID" else "PARTIALLY_PAID"
            check(updateInstallmentPaid(old.id, org, project, paid, state, now) == 1) {
                "به‌روزرسانی قسط انجام نشد."
            }
        }
        insertPayment(payment)
        val remaining = current.asSequence()
            .filter { it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE") }
            .sumOf { it.amountMinor - it.paidMinor } - payment.amountMinor
        if (remaining == 0L) check(updateSaleStatus(saleId, org, project, "PAID", now) == 1)
        else if (payment.amountMinor > 0L) check(updateSaleStatus(saleId, org, project, "PARTIALLY_PAID", now) == 1)
    }
}

@Dao
interface ProjectChequeDao {
    @Query("SELECT * FROM project_cheques WHERE organizationId = :org AND projectId = :project AND (:direction = '' OR direction = :direction) ORDER BY dueDate, createdAt DESC")
    suspend fun cheques(org: String, project: String, direction: String = ""): List<ProjectChequeEntity>

    @Query("SELECT * FROM project_cheques WHERE id = :id AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun cheque(org: String, project: String, id: String): ProjectChequeEntity?

    @Query("SELECT COUNT(*) FROM project_cheques WHERE organizationId = :org AND projectId = :project AND direction = :direction AND TRIM(chequeNumber) = TRIM(:number)")
    suspend fun duplicateChequeCount(org: String, project: String, direction: String, number: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(item: ProjectChequeEntity)

    @Query("UPDATE project_cheques SET status = :next, updatedAt = :now WHERE id = :id AND organizationId = :org AND projectId = :project AND status = :current")
    suspend fun updateStatus(id: String, org: String, project: String, current: String, next: String, now: Long): Int

    @Transaction
    suspend fun transition(org: String, project: String, id: String, next: String, now: Long) {
        val item = cheque(org, project, id) ?: error("چک پیدا نشد.")
        require(isValidChequeTransition(item.status, next, item.direction)) { "تغییر وضعیت چک مجاز نیست." }
        check(updateStatus(id, org, project, item.status, next, now) == 1) {
            "وضعیت چک هم‌زمان تغییر کرده است؛ فهرست را تازه‌سازی کنید."
        }
    }
}
