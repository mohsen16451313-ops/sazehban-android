package ir.sazehban.app.data

import java.util.Locale
import java.util.UUID

data class ScannedReceiptRegistration(
    val receiptId: String,
    val contractorId: String,
    val linkedContractId: String?
)

/**
 * Saves a human-reviewed scanned bank slip as a contractor receipt draft.
 * This intentionally does NOT create FinancePaymentEntity or change any balance.
 */
object ScannedReceiptDraftRegistrar {
    suspend fun registerReviewedReceipt(
        database: SazehbanDatabase,
        scanned: ScannedDocumentDraftEntity,
        contractorName: String,
        amountText: String,
        receiptDateText: String,
        description: String,
        reviewedBy: String,
        contractId: String? = null
    ): ScannedReceiptRegistration {
        require(scanned.documentType.contains("فیش") || scanned.documentType.contains("رسید")) {
            "این سند به‌عنوان فیش یا رسید شناسایی نشده است."
        }
        require(contractorName.isNotBlank()) { "نام فروشنده یا دریافت‌کننده وجه الزامی است." }
        require(reviewedBy.isNotBlank()) { "شناسه بازبین مشخص نیست." }
        val amount = SazehbanFormat.parseRial(amountText)
            ?: throw IllegalArgumentException("مبلغ فیش معتبر نیست.")
        require(amount > 0L) { "مبلغ فیش باید بیشتر از صفر باشد." }
        val receiptDate = ScannedInvoiceDraftRegistrar.parseDocumentDate(receiptDateText)
            ?: throw IllegalArgumentException("تاریخ فیش معتبر نیست.")
        val normalized = contractorName.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        val dao = database.finance()
        val matches = dao.contractorsByNormalizedName(scanned.organizationId, scanned.projectId, normalized)
        require(matches.size == 1) {
            if (matches.isEmpty()) "فروشنده با این نام در پرونده مالی پروژه ثبت نشده است؛ ابتدا طرف حساب را تعریف کنید."
            else "چند طرف حساب با این نام وجود دارد؛ انتخاب دقیق فروشنده لازم است."
        }
        val contractor = matches.single()
        if (contractId != null) {
            val ownedContracts = dao.contractsForContractor(scanned.organizationId, scanned.projectId, contractor.id)
            require(ownedContracts.any { it.id == contractId }) { "قرارداد انتخاب‌شده متعلق به این فروشنده یا پروژه نیست." }
        }
        val now = System.currentTimeMillis()
        val receiptId = UUID.randomUUID().toString()
        dao.insertReceipt(
            FinanceContractorReceiptEntity(
                id = receiptId,
                organizationId = scanned.organizationId,
                projectId = scanned.projectId,
                contractorId = contractor.id,
                contractId = contractId,
                paymentId = null,
                category = "SCANNED_BANK_RECEIPT",
                amountRial = amount,
                receiptDate = receiptDate,
                description = description.trim().ifBlank { "فیش اسکن‌شده: ${scanned.documentName}" },
                attachmentPath = scanned.attachmentPath,
                attachmentName = scanned.documentName,
                reviewState = "DRAFT_REVIEW",
                createdAt = now
            )
        )
        return ScannedReceiptRegistration(receiptId, contractor.id, contractId)
    }
}
