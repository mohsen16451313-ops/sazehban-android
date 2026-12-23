package ir.sazehban.app.ai.core

import android.content.Context
import ir.sazehban.app.data.SazehbanDatabase
import java.security.MessageDigest
import java.util.Locale

/**
 * Read-only, project-scoped local data tools for the assistant.
 * This adapter exposes bounded summaries only and never mutates Room.
 */
object AiLocalDataTools {
    private const val ORGANIZATION_ID = "local-default-organization"
    private const val MAX_ITEMS = 30
    private const val MAX_OUTPUT_CHARS = 14_000

    private fun projectId(name: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(name.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    suspend fun readOnlyProjectContext(context: Context, projectName: String): String {
        require(projectName.isNotBlank()) { "برای خواندن داده‌های هوشمند، پروژه فعال باید مشخص باشد." }
        val database = SazehbanDatabase.get(context)
        val project = projectId(projectName)
        val finance = database.finance()
        val purchasing = database.projectAccounting()
        val profile = database.projectProfiles().profile(ORGANIZATION_ID, project)
        val owners = database.projectProfiles().owners(ORGANIZATION_ID, project)
        val units = database.projectProfiles().units(ORGANIZATION_ID, project)
        val contractors = finance.contractors(ORGANIZATION_ID, project)
        val contracts = finance.contracts(ORGANIZATION_ID, project)
        val payments = finance.paymentsForProject(ORGANIZATION_ID, project)
        val expenses = finance.expenses(ORGANIZATION_ID, project)
        val vendors = purchasing.vendors(ORGANIZATION_ID, project)
        val invoices = purchasing.invoices(ORGANIZATION_ID, project)
        val sales = database.projectSales().sales(ORGANIZATION_ID, project)
        val cheques = database.projectCheques().cheques(ORGANIZATION_ID, project)
        val pendingDocuments = database.scannedDocumentDrafts().pendingReview(ORGANIZATION_ID, project)
        val contractorNames = contractors.associateBy { it.id }

        val result = buildString {
            appendLine("### داده‌های خوانده‌شده مستقیم از پایگاه داده محلی سازه‌بان")
            appendLine("پروژه: " + projectName)
            appendLine("محدوده: فقط سازمان " + ORGANIZATION_ID + " و شناسه پروژه فعال؛ دسترسی فقط‌خواندنی.")
            appendLine("توجه: رکوردهای پیش‌نویس، قدیمی یا تأییدنشده نباید به‌عنوان پرداخت قطعی یا تعهد تأییدشده گزارش شوند.")
            if (profile != null) {
                appendLine("مشخصات پروژه: نشانی=" + profile.address.ifBlank { "ثبت نشده" } +
                    "؛ نوع=" + profile.projectType + "؛ زمین=" + profile.landAreaSqm +
                    " مترمربع؛ زیربنای ناخالص=" + profile.grossFloorAreaSqm +
                    " مترمربع؛ زیربنای مفید=" + profile.netAreaSqm +
                    " مترمربع؛ ساختمان=" + profile.buildingCount +
                    "؛ طبقات مثبت=" + profile.floorsAbove + "؛ زیرزمین=" + profile.floorsBelow + ".")
            }
            appendLine("مالکان ثبت‌شده: " + owners.size + "؛ واحدهای فعال: " + units.size + ".")
            if (owners.isNotEmpty()) appendLine("مالکان: " + owners.take(MAX_ITEMS).joinToString("؛ ") {
                it.name + " (سهم " + (it.shareBasisPoints / 100.0) + "٪)"
            })
            if (units.isNotEmpty()) appendLine("نمونه واحدها: " + units.take(MAX_ITEMS).joinToString("؛ ") {
                "ساختمان " + it.buildingNumber + "، واحد " + it.unitNumber +
                    "، طبقه " + it.floorNumber + "، " + it.areaSqm +
                    " مترمربع، کاربری " + it.useType
            })
            appendLine()
            appendLine("### قراردادها و طرف‌حساب‌ها")
            appendLine("تعداد طرف‌حساب فعال: " + contractors.size + "؛ تعداد قرارداد: " + contracts.size + ".")
            contracts.take(MAX_ITEMS).forEach { contract ->
                val counterparty = contractorNames[contract.contractorId]?.name ?: "طرف‌حساب نامشخص"
                appendLine("- " + counterparty + " | " + contract.title + " | " +
                    contract.totalAmount + " " + contract.currency + " | وضعیت: " + contract.status)
            }
            appendLine()
            appendLine("### پرداخت‌های ثبت‌شده (وضعیت هر رکورد حفظ شود)")
            appendLine("تعداد رکورد پرداخت: " + payments.size + ".")
            payments.take(MAX_ITEMS).forEach { payment ->
                val counterparty = contractorNames[payment.contractorId]?.name ?: "طرف‌حساب نامشخص"
                appendLine("- " + counterparty + " | " + payment.amount + " " + payment.currency +
                    " | وضعیت تأیید: " + payment.approvalState + " | شرح: " + payment.note.take(180))
            }
            appendLine()
            appendLine("### هزینه‌ها")
            appendLine("تعداد رکورد هزینه: " + expenses.size + ".")
            expenses.take(MAX_ITEMS).forEach { expense ->
                appendLine("- " + expense.title + " | " + expense.amount + " " + expense.currency +
                    " | فروشنده: " + (expense.vendorName ?: "نامشخص") +
                    " | وضعیت: " + expense.approvalState +
                    " | پرداخت: " + expense.paymentStatus +
                    " | پرداخت‌شده: " + expense.paidAmount + " " + expense.currency)
            }
            appendLine()
            appendLine("### خرید و فاکتورهای خرید")
            appendLine("فروشندگان فعال: " + vendors.size + "؛ فاکتورهای غیرابطال‌شده: " + invoices.size + ".")
            invoices.take(MAX_ITEMS).forEach { invoice ->
                appendLine("- " + invoice.vendorNameSnapshot + " | فاکتور " + invoice.invoiceNumber +
                    " | مبلغ کل: " + invoice.totalMinor + " " + invoice.currency +
                    " | وضعیت: " + invoice.status)
            }
            appendLine()
            appendLine("### فروش واحدها و دریافت اقساط")
            appendLine("تعداد قراردادهای فروش: " + sales.size + ".")
            sales.take(MAX_ITEMS).forEach { sale ->
                val installments = database.projectSales().installments(ORGANIZATION_ID, project, sale.id)
                val receipts = database.projectSales().payments(ORGANIZATION_ID, project, sale.id)
                val installmentTotal = installments.sumOf { it.amountMinor }
                val installmentPaid = installments.sumOf { it.paidMinor }
                appendLine("- قرارداد " + sale.contractNumber + " | خریدار: " + sale.buyerName +
                    " | مبلغ قرارداد: " + sale.totalAmountMinor + " " + sale.currency +
                    " | پیش‌پرداخت: " + sale.downPaymentMinor + " | وضعیت: " + sale.status +
                    " | اقساط: " + installments.size + " | جمع اقساط: " + installmentTotal +
                    " | پرداخت‌شده اقساط: " + installmentPaid +
                    " | دریافت‌های ثبت‌شده: " + receipts.sumOf { it.amountMinor } + " " + sale.currency)
            }
            appendLine("توجه: دریافت خریدار، اقساط برنامه‌ریزی‌شده و وصول بانکی سه مفهوم جدا هستند و نباید با هم دوباره‌شماری شوند.")
            appendLine()
            appendLine("### چک‌های دریافتی و پرداختی")
            appendLine("تعداد چک‌ها: " + cheques.size + ".")
            cheques.take(MAX_ITEMS).forEach { cheque ->
                appendLine("- " + cheque.direction + " | شماره: " + cheque.chequeNumber +
                    " | طرف: " + cheque.drawerOrPayee + " | مبلغ: " + cheque.amountMinor +
                    " " + cheque.currency + " | سررسید: " + cheque.dueDate +
                    " | وضعیت: " + cheque.status)
            }
            appendLine("چک ثبت‌شده به‌تنهایی به معنی وصول یا تسویه قطعی نیست.")
            appendLine()
            appendLine("### اسناد منتظر بازبینی")
            appendLine("تعداد اسناد OCR نیازمند بازبینی: " + pendingDocuments.size + ".")
            pendingDocuments.take(MAX_ITEMS).forEach { document ->
                appendLine("- " + document.documentName + " | نوع: " + document.documentType +
                    " | وضعیت: " + document.status + "؛ این سند هنوز تأیید نهایی نشده است.")
            }
        }
        return result.take(MAX_OUTPUT_CHARS)
    }
}
