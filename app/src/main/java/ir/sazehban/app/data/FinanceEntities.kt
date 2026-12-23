package ir.sazehban.app.data

import androidx.room.ColumnInfo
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
    val archived: Boolean = false,
    /** WORKER, CRAFTSMAN, COMPANY, SUPPLIER, OTHER */
    val personnelType: String = "CRAFTSMAN"
)

/** Bank identifiers are stored as keyed digests plus masked suffixes, never as full account numbers. */
@Entity(tableName = "finance_contractor_bank_accounts", indices = [
    Index(value = ["organizationId", "projectId", "contractorId"]),
    Index(value = ["organizationId", "projectId", "identifierType", "identifierDigest"])
])
data class FinanceContractorBankAccountEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val contractorId: String,
    /** IBAN, CARD, or ACCOUNT */
    val identifierType: String,
    val identifierDigest: String,
    val last4: String,
    val bankName: String?,
    val accountHolder: String?,
    val verifiedByUser: Boolean = false,
    val createdAt: Long
)

/** Receipt documents are project/contractor scoped; review does not itself execute a bank transfer. */
@Entity(tableName = "finance_contractor_receipts", indices = [
    Index(value = ["organizationId", "projectId", "contractorId", "createdAt"]),
    Index(value = ["organizationId", "projectId", "contractId"]),
    Index(value = ["organizationId", "projectId", "reviewState"])
])
data class FinanceContractorReceiptEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val contractorId: String,
    val contractId: String?,
    val paymentId: String?,
    val category: String,
    val amountRial: Long,
    val receiptDate: Long,
    val description: String,
    /** App-private relative path only. */
    val attachmentPath: String,
    val attachmentName: String,
    /** DRAFT_REVIEW, REVIEWED, REJECTED, LINKED */
    val reviewState: String = "DRAFT_REVIEW",
    val createdAt: Long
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

/** Versioned signed/draft contract files, stored in the app-private directory. */
@Entity(tableName = "finance_contract_documents", indices = [
    Index(value = ["organizationId", "projectId", "contractId", "version"], unique = true)
])
data class FinanceContractDocumentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val contractId: String,
    val version: Int,
    val documentPath: String,
    val documentName: String,
    val description: String,
    val createdAt: Long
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
    /** CASH, CARD_TO_CARD, BANK_TRANSFER, CHEQUE, or OTHER. */
    @ColumnInfo(defaultValue = "'UNSPECIFIED'") val paymentMethod: String = "UNSPECIFIED",
    /** Bank tracking/reference number; never used as proof of settlement by itself. */
    val referenceNumber: String? = null,
    /** Cheque identifiers and dates are separate from bank transfer references. */
    val chequeNumber: String? = null,
    val chequeIssueDate: Long? = null,
    val chequeDueDate: Long? = null,
    /** Actual settlement date is filled only after an authorized approval/posting. */
    val paymentDate: Long? = null,
    val bankName: String? = null,
    val accountHolder: String? = null,
    /** Full bank identifiers are never persisted; only keyed HMAC and last four digits. */
    val sourceIdentifierType: String? = null,
    val sourceIdentifierDigest: String? = null,
    val sourceIdentifierLast4: String? = null,
    val destinationIdentifierType: String? = null,
    val destinationIdentifierDigest: String? = null,
    val destinationIdentifierLast4: String? = null,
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
    /** CASH, CARD_TO_CARD, BANK_TRANSFER, CHEQUE, CREDIT, INSTALLMENT, OTHER. */
    @ColumnInfo(defaultValue = "'UNSPECIFIED'") val paymentMethod: String = "UNSPECIFIED",
    /** Human-readable agreed payment terms, preserved with the expense record. */
    @ColumnInfo(defaultValue = "''") val paymentTerms: String = "",
    val dueDate: Long? = null,
    val chequeNumber: String? = null,
    val chequeDueDate: Long? = null,
    @ColumnInfo(defaultValue = "0") val paidAmount: Long = 0L,
    @ColumnInfo(defaultValue = "'UNPAID'") val paymentStatus: String = "UNPAID",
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

    /** Organization-wide local directory search; no bank/network lookup is performed. */
    @Query("SELECT * FROM finance_contractors WHERE organizationId = :org AND archived = 0 ORDER BY normalizedName")
    suspend fun allContractorsInOrganization(org: String): List<FinanceContractorEntity>

    @Query("SELECT * FROM finance_contractor_bank_accounts WHERE organizationId = :org AND identifierType = :type AND identifierDigest = :digest")
    suspend fun findBankIdentifierInOrganization(org: String, type: String, digest: String): List<FinanceContractorBankAccountEntity>


    @Query("SELECT * FROM finance_contractors WHERE organizationId = :org AND projectId = :project AND normalizedName LIKE '%' || :query || '%' AND archived = 0 ORDER BY normalizedName")
    suspend fun searchContractors(org: String, project: String, query: String): List<FinanceContractorEntity>

    @Query("SELECT * FROM finance_contractors WHERE id = :id AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun contractorById(org: String, project: String, id: String): FinanceContractorEntity?

    @Query("SELECT * FROM finance_contractors WHERE organizationId = :org AND projectId = :project AND normalizedName = :normalizedName AND archived = 0 LIMIT 2")
    suspend fun contractorsByNormalizedName(org: String, project: String, normalizedName: String): List<FinanceContractorEntity>

    @Query("SELECT * FROM finance_contracts WHERE organizationId = :org AND projectId = :project ORDER BY updatedAt DESC")
    suspend fun contracts(org: String, project: String): List<FinanceContractEntity>

    @Query("SELECT * FROM finance_payments WHERE organizationId = :org AND projectId = :project ORDER BY createdAt DESC")
    suspend fun paymentsForProject(org: String, project: String): List<FinancePaymentEntity>

    @Query("SELECT * FROM finance_contracts WHERE organizationId = :org AND projectId = :project AND contractorId = :contractor ORDER BY updatedAt DESC")
    suspend fun contractsForContractor(org: String, project: String, contractor: String): List<FinanceContractEntity>

    @Query("SELECT * FROM finance_contract_documents WHERE organizationId = :org AND projectId = :project AND contractId = :contract ORDER BY version DESC")
    suspend fun contractDocuments(org: String, project: String, contract: String): List<FinanceContractDocumentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertContractDocument(item: FinanceContractDocumentEntity)

    @Query("SELECT * FROM finance_contractor_bank_accounts WHERE organizationId = :org AND projectId = :project AND identifierType = :type AND identifierDigest = :digest")
    suspend fun findBankIdentifier(org: String, project: String, type: String, digest: String): List<FinanceContractorBankAccountEntity>

    @Query("SELECT * FROM finance_contractor_bank_accounts WHERE organizationId = :org AND projectId = :project AND contractorId = :contractor ORDER BY createdAt DESC")
    suspend fun bankAccountsForContractor(org: String, project: String, contractor: String): List<FinanceContractorBankAccountEntity>

    @Query("SELECT * FROM finance_contractor_receipts WHERE organizationId = :org AND projectId = :project AND contractorId = :contractor ORDER BY receiptDate DESC, createdAt DESC")
    suspend fun receiptsForContractor(org: String, project: String, contractor: String): List<FinanceContractorReceiptEntity>

    @Query("SELECT * FROM finance_contractor_receipts WHERE id = :id AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun receiptById(org: String, project: String, id: String): FinanceContractorReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReceiptIfAbsent(item: FinanceContractorReceiptEntity): Long

    @Query("SELECT * FROM finance_contractor_receipts WHERE id = :id AND organizationId = :org AND projectId = :project LIMIT 1")
    suspend fun receiptByIdempotencyKey(org: String, project: String, id: String): FinanceContractorReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBankAccount(item: FinanceContractorBankAccountEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReceipt(item: FinanceContractorReceiptEntity)

    /** Link a receipt only to an approved/paid payment for the same contractor, project and exact amount. */
    @Query("""
        UPDATE finance_contractor_receipts
        SET paymentId = :paymentId, reviewState = 'LINKED'
        WHERE id = :receiptId AND organizationId = :org AND projectId = :project
          AND contractorId = :contractorId AND reviewState IN ('DRAFT_REVIEW', 'REVIEWED')
          AND EXISTS (SELECT 1 FROM finance_payments p
              WHERE p.id = :paymentId AND p.organizationId = :org AND p.projectId = :project
                AND p.contractorId = :contractorId AND p.currency = 'IRR'
                AND p.amount = finance_contractor_receipts.amountRial
                AND p.approvalState IN ('APPROVED', 'PAID'))
    """)
    suspend fun linkReceiptToApprovedPayment(org: String, project: String, contractorId: String, receiptId: String, paymentId: String): Int

    @Query("SELECT * FROM finance_payments WHERE organizationId = :org AND projectId = :project AND contractorId = :contractor ORDER BY createdAt DESC")
    suspend fun paymentsForContractor(org: String, project: String, contractor: String): List<FinancePaymentEntity>

    /** Search only the local organization ledger; full bank identifiers are compared by keyed digest or masked suffix. */
    @Query("""
        SELECT p.* FROM finance_payments p
        INNER JOIN finance_contractors c
          ON c.id = p.contractorId AND c.organizationId = p.organizationId AND c.projectId = p.projectId
        WHERE p.organizationId = :org
          AND (:project IS NULL OR p.projectId = :project)
          AND (
            (:query != '' AND (
                c.normalizedName LIKE '%' || :query || '%'
                OR p.referenceNumber LIKE '%' || :query || '%'
                OR p.chequeNumber LIKE '%' || :query || '%'
                OR p.bankName LIKE '%' || :query || '%'
                OR p.accountHolder LIKE '%' || :query || '%'
            ))
            OR (:digest != '' AND (
                p.sourceIdentifierDigest = :digest OR p.destinationIdentifierDigest = :digest
            ))
            OR (:last4 != '' AND (
                p.sourceIdentifierLast4 = :last4 OR p.destinationIdentifierLast4 = :last4
            ))
          )
        ORDER BY p.createdAt DESC
        LIMIT :limit
    """)
    suspend fun searchPayments(
        org: String, project: String?, query: String, digest: String, last4: String, limit: Int = 200
    ): List<FinancePaymentEntity>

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

    /** Idempotent import path for legacy contractor rows. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertContractorIfAbsent(item: FinanceContractorEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertContract(item: FinanceContractEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPayment(item: FinancePaymentEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertContractIfAbsent(item: FinanceContractEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPaymentIfAbsent(item: FinancePaymentEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExpense(item: FinanceExpenseEntity)

    /** Idempotent import path for legacy local expenses; never overwrite a reviewed row. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertExpenseIfAbsent(item: FinanceExpenseEntity): Long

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
