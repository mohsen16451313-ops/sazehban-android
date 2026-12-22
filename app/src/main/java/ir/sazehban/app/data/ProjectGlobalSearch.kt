package ir.sazehban.app.data

import androidx.room.Dao
import androidx.room.Query

/** One normalized result shape for project-wide search across operational ledgers. */
data class ProjectSearchResult(
    val kind: String,
    val id: String,
    val title: String,
    val subtitle: String,
    val amountMinor: Long,
    val updatedAt: Long
)

@Dao
interface ProjectGlobalSearchDao {
    @Query("""
        SELECT * FROM (
            SELECT 'UNIT' AS kind, id, ('ساختمان ' || buildingNumber || ' ـ واحد ' || unitNumber) AS title,
                   (useType || ' | طبقه ' || floorNumber || ' | متراژ ' || areaSqm) AS subtitle,
                   salePriceRial AS amountMinor, updatedAt
            FROM project_units
            WHERE organizationId = :org AND projectId = :project AND archived = 0
              AND (unitNumber LIKE '%' || :q || '%' OR CAST(buildingNumber AS TEXT) LIKE '%' || :q || '%'
                   OR useType LIKE '%' || :q || '%' OR parkingNumber LIKE '%' || :q || '%'
                   OR storageNumber LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'OWNER', id, name, normalizedName, contributionAmountRial, updatedAt
            FROM project_owners
            WHERE organizationId = :org AND projectId = :project
              AND (name LIKE '%' || :q || '%' OR normalizedName LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'SALE', id, contractNumber, (buyerName || ' | ' || status), totalAmountMinor, updatedAt
            FROM unit_sales
            WHERE organizationId = :org AND projectId = :project
              AND (contractNumber LIKE '%' || :q || '%' OR buyerName LIKE '%' || :q || '%'
                   OR buyerNormalized LIKE '%' || :q || '%' OR buyerPhone LIKE '%' || :q || '%'
                   OR CAST(totalAmountMinor AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'CHEQUE', id, chequeNumber, (direction || ' | ' || drawerOrPayee || ' | ' || status), amountMinor, updatedAt
            FROM project_cheques
            WHERE organizationId = :org AND projectId = :project
              AND (chequeNumber LIKE '%' || :q || '%' OR drawerOrPayee LIKE '%' || :q || '%'
                   OR bankName LIKE '%' || :q || '%' OR CAST(amountMinor AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'PURCHASE', id, invoiceNumber, (vendorNameSnapshot || ' | ' || status), totalMinor, updatedAt
            FROM purchase_invoices
            WHERE organizationId = :org AND projectId = :project
              AND (invoiceNumber LIKE '%' || :q || '%' OR vendorNameSnapshot LIKE '%' || :q || '%'
                   OR notes LIKE '%' || :q || '%' OR CAST(totalMinor AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'SALE_RECEIPT', id, COALESCE(referenceNumber, 'دریافت خریدار'), note, amountMinor, createdAt
            FROM unit_sale_payments
            WHERE organizationId = :org AND projectId = :project
              AND (referenceNumber LIKE '%' || :q || '%' OR note LIKE '%' || :q || '%'
                   OR CAST(amountMinor AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'PURCHASE_PAYMENT', id, COALESCE(referenceNumber, 'پرداخت خرید'), notes,
                   amountMinor, paidAt
            FROM purchase_payments
            WHERE organizationId = :org AND projectId = :project
              AND (referenceNumber LIKE '%' || :q || '%' OR notes LIKE '%' || :q || '%'
                   OR CAST(amountMinor AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'FINANCE_PAYMENT', id, COALESCE(referenceNumber, chequeNumber, 'پرداخت'), note, amount, createdAt
            FROM finance_payments
            WHERE organizationId = :org AND projectId = :project
              AND (referenceNumber LIKE '%' || :q || '%' OR chequeNumber LIKE '%' || :q || '%'
                   OR note LIKE '%' || :q || '%' OR CAST(amount AS TEXT) LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'VENDOR', id, name, COALESCE(phone, '') || ' | ' || COALESCE(taxId, ''), 0, updatedAt
            FROM purchase_vendors
            WHERE organizationId = :org AND projectId = :project AND archived = 0
              AND (name LIKE '%' || :q || '%' OR normalizedName LIKE '%' || :q || '%'
                   OR phone LIKE '%' || :q || '%' OR taxId LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'CONTRACTOR', id, name, (trade || ' | ' || COALESCE(phone, '')), 0, updatedAt
            FROM finance_contractors
            WHERE organizationId = :org AND projectId = :project AND archived = 0
              AND (name LIKE '%' || :q || '%' OR normalizedName LIKE '%' || :q || '%'
                   OR trade LIKE '%' || :q || '%' OR phone LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'CONTRACT', id, title, status, totalAmount, updatedAt
            FROM finance_contracts
            WHERE organizationId = :org AND projectId = :project
              AND (title LIKE '%' || :q || '%' OR status LIKE '%' || :q || '%')
            UNION ALL
            SELECT 'EXPENSE', id, title, (COALESCE(vendorName, '') || ' | ' || employeeName || ' | ' || approvalState),
                   amount, updatedAt
            FROM finance_expenses
            WHERE organizationId = :org AND projectId = :project
              AND (title LIKE '%' || :q || '%' OR vendorName LIKE '%' || :q || '%'
                   OR employeeName LIKE '%' || :q || '%' OR CAST(amount AS TEXT) LIKE '%' || :q || '%')
        )
        ORDER BY updatedAt DESC
        LIMIT :limit
    """)
    suspend fun searchProject(org: String, project: String, q: String, limit: Int = 200): List<ProjectSearchResult>
}
