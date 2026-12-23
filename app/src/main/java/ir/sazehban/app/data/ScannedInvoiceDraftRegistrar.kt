package ir.sazehban.app.data

import androidx.room.withTransaction
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

data class ScannedInvoiceRegistration(
    val invoiceId: String,
    val insertedLines: Int,
    val warnings: List<String>
)

/**
 * Converts a human-reviewed OCR draft into a purchase invoice DRAFT.
 * It never creates a payment, schedule, approval, or settlement.
 */
object ScannedInvoiceDraftRegistrar {
    suspend fun registerReviewedInvoice(
        database: SazehbanDatabase,
        scanned: ScannedDocumentDraftEntity,
        vendorName: String,
        invoiceNumber: String,
        issueDateText: String,
        subtotalText: String,
        discountText: String,
        taxText: String,
        totalText: String,
        currency: String,
        reviewedBy: String
    ): ScannedInvoiceRegistration {
        require(scanned.documentType == "فاکتور خرید") { "فقط فاکتور خرید را می‌توان به پیش‌نویس خرید تبدیل کرد." }
        require(vendorName.isNotBlank()) { "نام فروشنده الزامی است." }
        require(invoiceNumber.isNotBlank()) { "شماره فاکتور برای کنترل تکراری بودن الزامی است." }
        require(reviewedBy.isNotBlank()) { "شناسه بازبین مشخص نیست." }
        AccountingCurrency.validate(currency)
        val issueDate = parseDocumentDate(issueDateText)
            ?: throw IllegalArgumentException("تاریخ باید معتبر و به شکل YYYY/MM/DD یا YYYY-MM-DD باشد.")
        val subtotal = AccountingNumber.parseMoneyMinor(subtotalText, currency)
            ?: throw IllegalArgumentException("جمع جزء معتبر نیست.")
        val discount = AccountingNumber.parseMoneyMinor(discountText, currency)
            ?: throw IllegalArgumentException("تخفیف معتبر نیست.")
        val tax = AccountingNumber.parseMoneyMinor(taxText, currency)
            ?: throw IllegalArgumentException("مالیات معتبر نیست.")
        val total = AccountingNumber.parseMoneyMinor(totalText, currency)
            ?: throw IllegalArgumentException("جمع کل معتبر نیست.")
        require(discount <= subtotal) { "تخفیف از جمع جزء بیشتر است." }
        require(subtotal - discount + tax == total) { "جمع جزء منهای تخفیف به‌علاوه مالیات با جمع کل برابر نیست؛ ارقام را بازبینی کنید." }

        val org = scanned.organizationId
        val project = scanned.projectId
        val dao = database.projectAccounting()
        require(dao.duplicateInvoiceCount(org, project, vendorName, invoiceNumber) == 0) {
            "فاکتور مشابهی با همین فروشنده و شماره قبلاً در پروژه ثبت شده است."
        }

        val extraction = JSONObject(scanned.extractionJson)
        val rawLines = extraction.optJSONArray("lines")
        val warnings = mutableListOf<String>()
        val invoiceId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val lines = mutableListOf<PurchaseInvoiceLineEntity>()
        if (rawLines != null) {
            for (index in 0 until rawLines.length()) {
                val row = rawLines.optJSONObject(index) ?: continue
                val description = row.optJSONObject("description")?.optString("value")?.takeIf { it.isNotBlank() && it != "null" }
                val quantityText = row.optJSONObject("quantity")?.optString("value")?.takeIf { it.isNotBlank() && it != "null" }
                val unitPrice = row.optJSONObject("unitPriceMinor")?.opt("value")?.toString()?.toLongOrNull()
                val lineTotal = row.optJSONObject("lineTotalMinor")?.opt("value")?.toString()?.toLongOrNull()
                val quantity = quantityText?.let(AccountingNumber::parseQuantityMilli)
                if (description != null && quantity != null && unitPrice != null && lineTotal != null) {
                    lines += PurchaseInvoiceLineEntity(
                        id = UUID.randomUUID().toString(),
                        organizationId = org,
                        projectId = project,
                        invoiceId = invoiceId,
                        description = description,
                        itemCode = null,
                        quantityMilli = quantity,
                        unit = "",
                        unitPriceMinor = unitPrice,
                        lineTotalMinor = lineTotal,
                        createdAt = now
                    )
                } else {
                    warnings += "ردیف ${index + 1} اطلاعات کافی نداشت و به پیش‌نویس منتقل نشد."
                }
            }
        }

        val sourceType = if (scanned.mimeType == "application/pdf") "SCAN_PDF" else "SCAN_IMAGE"
        val invoice = PurchaseInvoiceEntity(
            id = invoiceId,
            organizationId = org,
            projectId = project,
            sectionId = null,
            vendorId = null,
            vendorNameSnapshot = vendorName.trim(),
            invoiceNumber = invoiceNumber.trim(),
            issueDate = issueDate,
            dueDate = null,
            subtotalMinor = subtotal,
            discountMinor = discount,
            taxMinor = tax,
            totalMinor = total,
            currency = currency,
            paymentTerms = "",
            notes = "ایجادشده از سند اسکن‌شده پس از بازبینی انسانی. شناسه سند: ${scanned.documentId}",
            sourceType = sourceType,
            attachmentPath = scanned.attachmentPath,
            status = "DRAFT",
            createdBy = reviewedBy,
            createdAt = now,
            updatedAt = now
        )

        database.withTransaction {
            dao.insertInvoice(invoice)
            if (lines.isNotEmpty()) dao.insertInvoiceLines(lines)
            val updated = database.scannedDocumentDrafts().updateStatus(
                scanned.id, org, project, "CONVERTED_TO_INVOICE_DRAFT", now
            )
            check(updated == 1) { "وضعیت سند اسکن‌شده تغییر نکرد؛ تراکنش لغو شد." }
        }
        return ScannedInvoiceRegistration(invoiceId, lines.size, warnings)
    }

    /** Accepts Gregorian years or Jalali years (1300–1499); never guesses missing components. */
    internal fun parseDocumentDate(input: String): Long? = runCatching {
        val normalized = AccountingNumber.normalize(input).replace('-', '/')
        val match = Regex("^(\\d{4})/(\\d{1,2})/(\\d{1,2})$").matchEntire(normalized)
            ?: return null
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        val date = if (year in 1300..1499) jalaliToGregorian(year, month, day)
            else LocalDate.of(year, month, day)
        date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    }.getOrNull()

    private fun jalaliToGregorian(jy: Int, jm: Int, jd: Int): LocalDate {
        require(jm in 1..12 && jd in 1..31)
        val breaks = intArrayOf(-61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178)
        require(jy in breaks.first()..breaks.last())
        var gy = jy + 621
        var leapJ = -14
        var jp = breaks[0]
        var jump = 0
        for (i in 1 until breaks.size) {
            val jmBreak = breaks[i]
            jump = jmBreak - jp
            if (jy < jmBreak) break
            leapJ += (jump / 33) * 8 + (jump % 33) / 4
            jp = jmBreak
        }
        var n = jy - jp
        leapJ += (n / 33) * 8 + ((n % 33) + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ++
        val leapG = gy / 4 - ((gy / 100 + 1) * 3) / 4 - 150
        val march = 20 + leapJ - leapG
        val gregorian = LocalDate.of(gy, 3, march)
        val dayOfYear = if (jm <= 6) (jm - 1) * 31 + jd - 1 else 186 + (jm - 7) * 30 + jd - 1
        return gregorian.plusDays(dayOfYear.toLong())
    }
}
