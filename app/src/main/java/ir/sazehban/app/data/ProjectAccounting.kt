package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Project purchasing ledger.
 * IRR values are stored as whole rials. USD values are stored as cents.
 * UI language never changes the currency of a financial record.
 */
object AccountingCurrency {
    const val IRR = "IRR"
    const val USD = "USD"

    fun validate(code: String) {
        require(code == IRR || code == USD) { "واحد پول پشتیبانی نمی‌شود." }
    }

    fun validateAmount(amountMinor: Long, currency: String) {
        validate(currency)
        require(amountMinor >= 0L) { "مبلغ نمی‌تواند منفی باشد." }
    }
}

/**
 * Locale-independent parsing for construction quantities.
 * Quantities are persisted as thousandths; more than three decimal places are rejected
 * instead of silently rounded. Persian and Arabic digits/separators are supported.
 */
object AccountingNumber {
    fun normalize(input: String): String = input.trim().map { c ->
        when (c) {
            in '۰'..'۹' -> ('0'.code + (c.code - '۰'.code)).toChar()
            in '٠'..'٩' -> ('0'.code + (c.code - '٠'.code)).toChar()
            '٫' -> '.'
            else -> c
        }
    }.filterNot { it.isWhitespace() }.joinToString("")

    private fun canonical(value: String): String =
        value.filterNot { it == ',' || it == '،' || it == '٬' }

    fun parseMoneyMinor(input: String, currency: String): Long? = runCatching {
        AccountingCurrency.validate(currency)
        val normalized = normalize(input)
        val integer = "(?:[0-9]+|[0-9]{1,3}(?:[,،٬][0-9]{3})+)"
        val pattern = if (currency == AccountingCurrency.USD)
            Regex("$integer(?:\\.[0-9]{1,2})?")
        else Regex(integer)
        require(pattern.matches(normalized)) { "مبلغ نامعتبر است." }
        val value = java.math.BigDecimal(canonical(normalized))
        require(value.signum() >= 0)
        if (currency == AccountingCurrency.USD) value.movePointRight(2).longValueExact()
        else value.longValueExact()
    }.getOrNull()

    fun parseQuantityMilli(input: String): Long? = runCatching {
        val normalized = normalize(input)
        val integer = "(?:[0-9]+|[0-9]{1,3}(?:[,،٬][0-9]{3})+)"
        require(normalized.matches(Regex("$integer(?:\\.[0-9]{1,3})?")))
        val value = java.math.BigDecimal(canonical(normalized))
        require(value.signum() > 0)
        value.movePointRight(3).longValueExact()
    }.getOrNull()
}

/**
 * A purchase invoice can only be voided locally when it has no recorded payment
 * and a non-empty reason. This is a client-side integrity guard, not server authorization.
 */
internal fun canVoidPurchaseInvoice(currentStatus: String, hasRecordedPayments: Boolean, reason: String): Boolean =
    currentStatus in setOf("DRAFT", "SUBMITTED", "APPROVED") && !hasRecordedPayments && reason.isNotBlank()

@Entity(
    tableName = "project_sections",
    indices = [Index(value = ["organizationId", "projectId"]), Index(value = ["organizationId", "projectId", "code"], unique = true)]
)
data class ProjectSectionEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val name: String,
    val code: String,
    val sortOrder: Int = 0,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "purchase_vendors",
    indices = [Index(value = ["organizationId", "projectId"]), Index(value = ["organizationId", "projectId", "normalizedName"])]
)
data class PurchaseVendorEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val name: String,
    val normalizedName: String,
    val phone: String?,
    val taxId: String?,
    val address: String?,
    val notes: String,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "purchase_invoices",
    indices = [
        Index(value = ["organizationId", "projectId", "issueDate"]),
        Index(value = ["organizationId", "projectId", "sectionId"]),
        Index(value = ["organizationId", "projectId", "vendorId"]),
        Index(value = ["organizationId", "projectId", "invoiceNumber"])
    ]
)
data class PurchaseInvoiceEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val sectionId: String?,
    val vendorId: String?,
    val vendorNameSnapshot: String,
    val invoiceNumber: String,
    val issueDate: Long,
    val dueDate: Long?,
    val subtotalMinor: Long,
    val discountMinor: Long,
    val taxMinor: Long,
    val totalMinor: Long,
    val currency: String = AccountingCurrency.IRR,
    val paymentTerms: String,
    val notes: String,
    /** MANUAL, SCAN_IMAGE, or SCAN_PDF */
    val sourceType: String,
    /** App-private relative path; never an arbitrary external path. */
    val attachmentPath: String?,
    /** DRAFT, APPROVED, PARTIALLY_PAID, PAID, VOID */
    val status: String = "DRAFT",
    val createdBy: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "purchase_invoice_lines",
    indices = [Index(value = ["organizationId", "projectId", "invoiceId"])]
)
data class PurchaseInvoiceLineEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val invoiceId: String,
    val description: String,
    val itemCode: String?,
    /** Quantity multiplied by 1,000 to avoid floating-point arithmetic. */
    val quantityMilli: Long,
    val unit: String,
    val unitPriceMinor: Long,
    val lineTotalMinor: Long,
    val createdAt: Long
)

@Entity(
    tableName = "purchase_payment_schedules",
    indices = [
        Index(value = ["organizationId", "projectId", "invoiceId"]),
        Index(value = ["organizationId", "projectId", "dueDate"]),
        Index(value = ["organizationId", "projectId", "paidAt"])
    ]
)
data class PurchasePaymentScheduleEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val invoiceId: String,
    val amountMinor: Long,
    val paidMinor: Long = 0L,
    val currency: String = AccountingCurrency.IRR,
    /** Cash, CARD, TRANSFER, CHEQUE, CREDIT, OTHER */
    val paymentMethod: String,
    /** Free text such as 30% advance / 2 cheques / net 30 days. */
    val paymentCondition: String,
    val dueDate: Long?,
    val paidAt: Long?,
    val referenceNumber: String?,
    val receiptPath: String?,
    /** PLANNED, PARTIALLY_PAID, PAID, OVERDUE, CANCELLED */
    val status: String = "PLANNED",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "purchase_payments",
    indices = [
        Index(value = ["organizationId", "projectId", "invoiceId"]),
        Index(value = ["organizationId", "projectId", "scheduleId"]),
        Index(value = ["organizationId", "projectId", "paidAt"])
    ]
)
data class PurchasePaymentEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val invoiceId: String,
    val scheduleId: String,
    val amountMinor: Long,
    val currency: String,
    val paymentMethod: String,
    val paidAt: Long,
    val referenceNumber: String?,
    val receiptPath: String?,
    val notes: String,
    val createdAt: Long
)

@Dao
interface ProjectAccountingDao {
    @Query("SELECT * FROM project_sections WHERE organizationId = :org AND projectId = :project AND archived = 0 ORDER BY sortOrder, name")
    suspend fun sections(org: String, project: String): List<ProjectSectionEntity>

    @Query("SELECT * FROM purchase_vendors WHERE organizationId = :org AND projectId = :project AND archived = 0 ORDER BY normalizedName")
    suspend fun vendors(org: String, project: String): List<PurchaseVendorEntity>

    @Query("SELECT * FROM purchase_vendors WHERE organizationId = :org AND projectId = :project AND normalizedName LIKE '%' || :query || '%' AND archived = 0 ORDER BY normalizedName")
    suspend fun searchVendors(org: String, project: String, query: String): List<PurchaseVendorEntity>

    @Query("SELECT * FROM purchase_invoices WHERE organizationId = :org AND projectId = :project AND status != 'VOID' ORDER BY issueDate DESC, createdAt DESC")
    suspend fun invoices(org: String, project: String): List<PurchaseInvoiceEntity>

    @Query("SELECT COUNT(*) FROM purchase_invoices WHERE organizationId = :org AND projectId = :project AND LOWER(TRIM(vendorNameSnapshot)) = LOWER(TRIM(:vendor)) AND LOWER(TRIM(invoiceNumber)) = LOWER(TRIM(:invoiceNumber)) AND status != 'VOID'")
    suspend fun duplicateInvoiceCount(org: String, project: String, vendor: String, invoiceNumber: String): Int

    @Query("SELECT * FROM purchase_invoices WHERE organizationId = :org AND projectId = :project AND vendorId = :vendor ORDER BY issueDate DESC")
    suspend fun invoicesForVendor(org: String, project: String, vendor: String): List<PurchaseInvoiceEntity>

    @Query("SELECT * FROM purchase_invoice_lines WHERE organizationId = :org AND projectId = :project AND invoiceId = :invoice ORDER BY createdAt")
    suspend fun invoiceLines(org: String, project: String, invoice: String): List<PurchaseInvoiceLineEntity>

    @Query("SELECT * FROM purchase_payment_schedules WHERE organizationId = :org AND projectId = :project AND invoiceId = :invoice ORDER BY CASE WHEN dueDate IS NULL THEN 1 ELSE 0 END, dueDate")
    suspend fun paymentSchedule(org: String, project: String, invoice: String): List<PurchasePaymentScheduleEntity>

    @Query("SELECT * FROM purchase_payments WHERE organizationId = :org AND projectId = :project AND invoiceId = :invoice ORDER BY paidAt DESC, createdAt DESC")
    suspend fun paymentHistory(org: String, project: String, invoice: String): List<PurchasePaymentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPayment(item: PurchasePaymentEntity)

    @Query("SELECT COALESCE(SUM(totalMinor), 0) FROM purchase_invoices WHERE organizationId = :org AND projectId = :project AND currency = :currency AND status IN ('APPROVED', 'PARTIALLY_PAID', 'PAID')")
    suspend fun projectPurchases(org: String, project: String, currency: String): Long

    @Query("SELECT COALESCE(SUM(totalMinor), 0) FROM purchase_invoices WHERE organizationId = :org AND projectId = :project AND sectionId = :section AND currency = :currency AND status IN ('APPROVED', 'PARTIALLY_PAID', 'PAID')")
    suspend fun sectionPurchases(org: String, project: String, section: String, currency: String): Long

    @Query("SELECT COALESCE(SUM(paidMinor), 0) FROM purchase_payment_schedules WHERE organizationId = :org AND projectId = :project AND currency = :currency AND status IN ('PAID', 'PARTIALLY_PAID')")
    suspend fun projectPaid(org: String, project: String, currency: String): Long

    @Query("SELECT COALESCE(SUM(amountMinor - paidMinor), 0) FROM purchase_payment_schedules WHERE organizationId = :org AND projectId = :project AND currency = :currency AND status IN ('PLANNED', 'PARTIALLY_PAID', 'OVERDUE')")
    suspend fun projectPayable(org: String, project: String, currency: String): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSection(item: ProjectSectionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertVendor(item: PurchaseVendorEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoice(item: PurchaseInvoiceEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoiceLines(items: List<PurchaseInvoiceLineEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPaymentSchedule(items: List<PurchasePaymentScheduleEntity>)

    @Query("UPDATE purchase_payment_schedules SET paidMinor = :paidMinor, paidAt = :paidAt, paymentMethod = :method, referenceNumber = :reference, receiptPath = :receipt, status = :status, updatedAt = :updatedAt WHERE id = :id AND organizationId = :org AND projectId = :project")
    suspend fun recordPayment(id: String, org: String, project: String, paidMinor: Long, paidAt: Long, method: String, reference: String?, receipt: String?, status: String, updatedAt: Long): Int

    @Query("UPDATE purchase_invoices SET status = :status, updatedAt = :updatedAt WHERE id = :invoice AND organizationId = :org AND projectId = :project")
    suspend fun updateInvoiceStatus(invoice: String, org: String, project: String, status: String, updatedAt: Long): Int

    @Query("UPDATE purchase_invoices SET status = 'VOID', notes = CASE WHEN TRIM(notes) = '' THEN 'VOID_REASON: ' || :reason ELSE notes || char(10) || 'VOID_REASON: ' || :reason END, updatedAt = :updatedAt WHERE id = :invoice AND organizationId = :org AND projectId = :project AND status != 'VOID'")
    suspend fun voidInvoice(invoice: String, org: String, project: String, reason: String, updatedAt: Long): Int

    @Query("UPDATE purchase_payment_schedules SET status = 'CANCELLED', updatedAt = :updatedAt WHERE invoiceId = :invoice AND organizationId = :org AND projectId = :project AND status != 'CANCELLED'")
    suspend fun cancelSchedulesForInvoice(invoice: String, org: String, project: String, updatedAt: Long): Int
}


/**
 * OCR-derived document awaiting human review. This is deliberately separate from
 * purchase invoices and payments: importing a receipt never changes balances.
 */
@Entity(
    tableName = "scanned_document_drafts",
    indices = [
        Index(value = ["organizationId", "projectId", "createdAt"]),
        Index(value = ["organizationId", "projectId", "fileSha256"], unique = true)
    ]
)
data class ScannedDocumentDraftEntity(
    @PrimaryKey val id: String,
    val organizationId: String,
    val projectId: String,
    val documentId: String,
    val documentName: String,
    val documentType: String,
    val fileSha256: String,
    val mimeType: String,
    val attachmentPath: String,
    val ocrText: String,
    val extractionJson: String,
    val status: String = "REVIEW_REQUIRED",
    val createdAt: Long,
    val updatedAt: Long
)

@Dao
interface ScannedDocumentDraftDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: ScannedDocumentDraftEntity): Long

    @Query("SELECT * FROM scanned_document_drafts WHERE organizationId = :org AND projectId = :project AND fileSha256 = :hash LIMIT 1")
    suspend fun findByHash(org: String, project: String, hash: String): ScannedDocumentDraftEntity?

    @Query("SELECT * FROM scanned_document_drafts WHERE organizationId = :org AND projectId = :project AND status = 'REVIEW_REQUIRED' ORDER BY createdAt DESC")
    suspend fun pendingReview(org: String, project: String): List<ScannedDocumentDraftEntity>

    @Query("UPDATE scanned_document_drafts SET status = :status, updatedAt = :updatedAt WHERE id = :id AND organizationId = :org AND projectId = :project")
    suspend fun updateStatus(id: String, org: String, project: String, status: String, updatedAt: Long): Int
}


/** Returns the remaining balance of active, payable installments only. */
internal fun outstandingInstallmentBalance(schedules: List<PurchasePaymentScheduleEntity>): Long =
    schedules.asSequence()
        .filter { it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE") }
        .sumOf { schedule ->
            require(schedule.amountMinor >= 0L && schedule.paidMinor >= 0L && schedule.paidMinor <= schedule.amountMinor) {
                "مانده قسط نامعتبر است."
            }
            schedule.amountMinor - schedule.paidMinor
        }

/** Deterministic FIFO allocation of one payment over outstanding invoice installments. */
internal data class InstallmentAllocation(val scheduleId: String, val amountMinor: Long)

internal fun allocatePaymentAcrossInstallments(
    schedules: List<PurchasePaymentScheduleEntity>,
    paymentMinor: Long
): List<InstallmentAllocation> {
    require(paymentMinor > 0L) { "مبلغ پرداخت باید مثبت باشد." }
    var remaining = paymentMinor
    val result = mutableListOf<InstallmentAllocation>()
    schedules
        .filter { it.status in setOf("PLANNED", "PARTIALLY_PAID", "OVERDUE") }
        .sortedWith(compareBy<PurchasePaymentScheduleEntity> { it.dueDate ?: Long.MAX_VALUE }.thenBy { it.createdAt })
        .forEach { schedule ->
            require(schedule.amountMinor >= 0L && schedule.paidMinor >= 0L && schedule.paidMinor <= schedule.amountMinor) {
                "مانده قسط نامعتبر است."
            }
            if (remaining > 0L) {
                val balance = schedule.amountMinor - schedule.paidMinor
                val allocation = minOf(remaining, balance)
                if (allocation > 0L) {
                    result += InstallmentAllocation(schedule.id, allocation)
                    remaining -= allocation
                }
            }
        }
    require(remaining == 0L) { "مبلغ پرداخت از مانده کل اقساط بیشتر است." }
    return result
}
