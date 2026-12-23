package ir.sazehban.app.data

import androidx.room.withTransaction
import ir.sazehban.app.SazehbanFormat
import java.util.Locale

data class ScannedReceiptRegistration(val receiptId: String, val contractorId: String, val linkedContractId: String?)

/** Saves a human-reviewed bank slip as a draft receipt; it never creates a payment or settles a balance. */
object ScannedReceiptDraftRegistrar {
    suspend fun registerReviewedReceipt(database: SazehbanDatabase, scanned: ScannedDocumentDraftEntity, contractorName: String, amountText: String, receiptDateText: String, description: String, reviewedBy: String, contractId: String? = null): ScannedReceiptRegistration {
        require(scanned.documentType == "فیش بانکی") { "این سند به‌عنوان فیش بانکی شناسایی نشده است." }
        require(contractorName.isNotBlank()) { "نام فروشنده یا دریافت‌کننده وجه الزامی است." }
        require(reviewedBy.isNotBlank()) { "شناسه بازبین مشخص نیست." }
        val amount = SazehbanFormat.parseRial(amountText) ?: throw IllegalArgumentException("مبلغ فیش معتبر نیست.")
        require(amount > 0L) { "مبلغ فیش باید بیشتر از صفر باشد." }
        val receiptDate = ScannedInvoiceDraftRegistrar.parseDocumentDate(receiptDateText) ?: throw IllegalArgumentException("تاریخ فیش معتبر نیست.")
        val rawNormalized = contractorName.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        val withoutTitle = rawNormalized.replace(Regex("^(آقای|اقای|خانم|مهندس|دکتر)\\s+"), "").trim()
        val dao = database.finance()
        val matches = (listOf(rawNormalized, withoutTitle).distinct().flatMap { name ->
            dao.contractorsByNormalizedName(scanned.organizationId, scanned.projectId, name)
        }).distinctBy { it.id }
        require(matches.size == 1) { if (matches.isEmpty()) "فروشنده با این نام در پرونده مالی پروژه ثبت نشده است؛ ابتدا طرف حساب را تعریف کنید." else "چند طرف حساب با این نام وجود دارد؛ انتخاب دقیق فروشنده لازم است." }
        val contractor = matches.single()
        val ownedContracts = dao.contractsForContractor(scanned.organizationId, scanned.projectId, contractor.id)
        if (contractId != null) require(ownedContracts.any { it.id == contractId }) { "قرارداد انتخاب‌شده متعلق به این فروشنده یا پروژه نیست." }
        val linkedContractId = contractId ?: ownedContracts.singleOrNull()?.id
        val now = System.currentTimeMillis()
        val receiptId = "scanned-receipt-" + scanned.id
        val receipt = FinanceContractorReceiptEntity(id = receiptId, organizationId = scanned.organizationId, projectId = scanned.projectId, contractorId = contractor.id, contractId = linkedContractId, paymentId = null, category = "SCANNED_BANK_RECEIPT", amountRial = amount, receiptDate = receiptDate, description = description.trim().ifBlank { "فیش اسکن‌شده: " + scanned.documentName }, attachmentPath = scanned.attachmentPath, attachmentName = scanned.documentName, reviewState = "DRAFT_REVIEW", createdAt = now)
        return database.withTransaction {
            dao.insertReceiptIfAbsent(receipt)
            val stored = dao.receiptByIdempotencyKey(scanned.organizationId, scanned.projectId, receiptId) ?: throw IllegalStateException("رسید پیش‌نویس ذخیره نشد.")
            database.scannedDocumentDrafts().updateStatus(scanned.id, scanned.organizationId, scanned.projectId, "RECEIPT_DRAFT_CREATED", System.currentTimeMillis())
            ScannedReceiptRegistration(stored.id, stored.contractorId, stored.contractId)
        }
    }
}