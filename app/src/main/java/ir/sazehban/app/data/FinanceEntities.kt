package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** Financial data is always scoped to both organization and project. Amounts are integer rial (IRR). */
@Entity(tableName = "finance_contractors", indices = [
    Index(value = ["organizationId", "projectId"]),
    Index(value = ["organizationId", "projectId", "normalizedName"])
])
data class FinanceContractorEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val name: String,
    val normalizedName: String,
    val trade: String,
    val phone: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val archived: Boolean = false
)

@Entity(tableName = "finance_contracts", indices = [
    Index(value = ["organizationId", "projectId"]),
    Index(value = ["organizationId", "contractorId"]),
    Index(value = ["organizationId", "projectId", "status"])
])
data class FinanceContractEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val contractorId: String,
    val title: String,
    val totalAmount: Long,
    val currency: String = "IRR",
    val status: String = "DRAFT",
    val startDate: Long?,
    val endDate: Long?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "finance_payments", indices = [
    Index(value = ["organizationId", "projectId"]),
    Index(value = ["organizationId", "contractId"]),
    Index(value = ["organizationId", "contractorId"]),
    Index(value = ["organizationId", "projectId", "createdAt"])
])
data class FinancePaymentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val contractId: String,
    val contractorId: String,
    val amount: Long,
    val currency: String = "IRR",
    val note: String,
    val receiptUri: String?,
    val approvalState: String = "DRAFT",
    val createdBy: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "finance_expenses", indices = [
    Index(value = ["organizationId", "projectId"]),
    Index(value = ["organizationId", "projectId", "approvalState"]),
    Index(value = ["organizationId", "createdBy", "createdAt"])
])
data class FinanceExpenseEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val title: String,
    val amount: Long,
    val currency: String = "IRR",
    val employeeName: String,
    val vendorName: String?,
    val note: String,
    val receiptUri: String?,
    val approvalState: String = "SUBMITTED",
    val createdBy: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "finance_approvals", indices = [
    Index(value = ["organizationId", "projectId", "recordType", "recordId"]),
    Index(value = ["organizationId", "actorId", "createdAt"])
])
data class FinanceApprovalEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val recordType: String,
    val recordId: String,
    val stage: String,
    val decision: String,
    val actorId: String,
    val actorRole: String,
    val comment: String,
    val createdAt: Long
)

@Entity(tableName = "audit_log", indices = [
    Index(value = ["organizationId", "projectId", "createdAt"]),
    Index(value = ["organizationId", "actorId", "createdAt"]),
    Index(value = ["organizationId", "entityType", "entityId"])
])
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String?,
    val actorId: String,
    val actorRole: String,
    val action: String,
    val entityType: String,
    val entityId: String,
    val beforeJson: String?,
    val afterJson: String?,
    val reason: String,
    val createdAt: Long
)

@Dao
interface FinanceDao {
    @Query("SELECT * FROM finance_contractors WHERE organizationId = :org AND projectId = :project AND archived = 0 ORDER BY normalizedName")
    suspend fun contractors(org: String, project: String): List<FinanceContractorEntity>

    @Query("SELECT * FROM finance_contractors WHERE organizationId = :org AND projectId = :project AND normalizedName LIKE '%' || :query || '%' AND archived = 0 ORDER BY normalizedName")
    suspend fun searchContractors(org: String, project: String, query: String): List<FinanceContractorEntity>

    @Query("SELECT * FROM finance_contracts WHERE organizationId = :org AND projectId = :project ORDER BY updatedAt DESC")
    suspend fun contracts(org: String, project: String): List<FinanceContractEntity>

    @Query("SELECT * FROM finance_payments WHERE organizationId = :org AND projectId = :project AND contractorId = :contractor ORDER BY createdAt DESC")
    suspend fun paymentsForContractor(org: String, project: String, contractor: String): List<FinancePaymentEntity>

    @Query("SELECT * FROM finance_expenses WHERE organizationId = :org AND projectId = :project ORDER BY createdAt DESC")
    suspend fun expenses(org: String, project: String): List<FinanceExpenseEntity>

    @Query("SELECT * FROM finance_expenses WHERE organizationId = :org AND projectId = :project AND approvalState = :state ORDER BY createdAt ASC")
    suspend fun expensesForApproval(org: String, project: String, state: String): List<FinanceExpenseEntity>

    @Query("SELECT * FROM finance_approvals WHERE organizationId = :org AND projectId = :project AND recordType = :type AND recordId = :record ORDER BY createdAt ASC")
    suspend fun approvalHistory(org: String, project: String, type: String, record: String): List<FinanceApprovalEntity>

    @Query("SELECT * FROM audit_log WHERE organizationId = :org AND projectId = :project ORDER BY createdAt DESC LIMIT :limit")
    suspend fun auditTrail(org: String, project: String, limit: Int): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertContractor(item: FinanceContractorEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertContract(item: FinanceContractEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPayment(item: FinancePaymentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExpense(item: FinanceExpenseEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendApproval(item: FinanceApprovalEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendAudit(item: AuditLogEntity)
}

/** Local workflow guard only; a trusted server must enforce roles and approval separation. */
internal fun canAdvanceExpenseApproval(
    currentState: String,
    requestedDecision: String,
    actorRole: String,
    priorApprovals: List<FinanceApprovalEntity>
): Boolean {
    if (requestedDecision !in setOf("APPROVE", "REJECT")) return false
    if (actorRole == "ACCOUNTANT" && currentState == "SUBMITTED") {
        return priorApprovals.none { it.stage == "ACCOUNTANT" }
    }
    if (actorRole == "MANAGER" && currentState == "ACCOUNTANT_APPROVED") {
        return priorApprovals.any { it.stage == "ACCOUNTANT" && it.decision == "APPROVE" } &&
            priorApprovals.none { it.stage == "MANAGER" }
    }
    return false
}
