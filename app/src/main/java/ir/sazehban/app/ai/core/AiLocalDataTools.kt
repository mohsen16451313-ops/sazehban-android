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

        // Legacy operational records are project-scoped SharedPreferences JSON.
        // Read only aggregate fields here; never expose employee phone numbers or payroll identities.
        val prefs = context.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
        val projectToken = android.util.Base64.encodeToString(
            projectName.trim().toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        fun readLegacyArray(key: String): org.json.JSONArray =
            runCatching { org.json.JSONArray(prefs.getString(key, "[]") ?: "[]") }
                .getOrElse { org.json.JSONArray() }
        val employees = readLegacyArray("ops_employees_project_$projectToken")
        val attendance = readLegacyArray("ops_attendance_project_$projectToken")
        val operationalChecks = readLegacyArray("ops_checks_project_$projectToken")
        val teamMembers = readLegacyArray("team_members_project_$projectToken")
        val projectDocuments = readLegacyArray("project_documents_$projectToken")
        val activeEmployees = (0 until employees.length()).count { employees.optJSONObject(it)?.optBoolean("active", true) == true }
        val activeTeam = (0 until teamMembers.length()).count { teamMembers.optJSONObject(it)?.optBoolean("active", true) == true }
        val attendanceRows = (0 until attendance.length()).mapNotNull { attendance.optJSONObject(it) }
        val completedShifts = attendanceRows.count { it.optLong("inAt") > 0L && it.optLong("outAt") > it.optLong("inAt") }
        val recordedShiftHours = attendanceRows.sumOf {
            val start = it.optLong("inAt")
            val end = it.optLong("outAt")
            if (start > 0L && end > start) (end - start) / 3_600_000.0 else 0.0
        }
        val unsettledChecks = (0 until operationalChecks.length()).mapNotNull { operationalChecks.optJSONObject(it) }
            .filter { !it.optBoolean("settled", false) }
        val unsettledCheckAmount = unsettledChecks.sumOf { it.optLong("amount", 0L).coerceAtLeast(0L) }
        val documentCategories = (0 until projectDocuments.length()).mapNotNull { projectDocuments.optJSONObject(it)?.optString("category") }
            .filter { it.isNotBlank() }.groupingBy { it }.eachCount()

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
            appendLine("### منابع انسانی و عملیات کارگاهی")
            appendLine("کارکنان ثبت‌شده: " + employees.length() + "؛ کارکنان فعال: " + activeEmployees +
                "؛ اعضای دفتر دسترسی/تیم: " + teamMembers.length() + "؛ اعضای فعال تیم: " + activeTeam + ".")
            appendLine("سوابق حضور ثبت‌شده: " + attendance.length() + "؛ شیفت‌های دارای ورود و خروج معتبر: " +
                completedShifts + "؛ مجموع ساعت‌های محاسبه‌پذیر ثبت‌شده: " + String.format(Locale.US, "%.1f", recordedShiftHours) + ".")
            appendLine("محدودیت: این ارقام خلاصه سوابق محلی‌اند؛ به‌تنهایی تأیید حضور، استحقاق حقوق یا تسویه دستمزد محسوب نمی‌شوند.")
            appendLine()
            appendLine("### چک‌های عملیاتی و تعهدات سررسید")
            appendLine("چک‌های ثبت‌شده در مرکز عملیات: " + operationalChecks.length() +
                "؛ چک‌های علامت‌نخورده به‌عنوان تسویه‌شده: " + unsettledChecks.size +
                "؛ جمع مبلغ اسمی این چک‌ها: " + unsettledCheckAmount + " ریال.")
            appendLine("وضعیت تسویه بر اساس نشانگر ثبت‌شده محلی است و به معنی استعلام یا تأیید بانکی نیست.")
            appendLine()
            appendLine("### اسناد و مدارک پروژه")
            appendLine("تعداد اسناد ذخیره‌شده در فهرست اسناد پروژه: " + projectDocuments.length() + ".")
            if (documentCategories.isNotEmpty()) appendLine("دسته‌بندی اسناد: " +
                documentCategories.entries.joinToString("؛ ") { it.key + ": " + it.value })
            appendLine("محتوای کامل سند یا اطلاعات تماس کارکنان در این خلاصه تحلیلی نمایش داده نمی‌شود؛ برای بررسی موردی باید سند یا رکورد مشخص انتخاب شود.")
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
