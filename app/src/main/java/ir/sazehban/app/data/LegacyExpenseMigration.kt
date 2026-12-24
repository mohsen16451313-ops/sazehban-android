package ir.sazehban.app.data

import android.content.SharedPreferences
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import android.util.Base64

internal data class LegacyExpenseRecord(
    val title: String,
    val amountRial: Long,
    val projectName: String,
    val recordedBy: String
)

internal object LegacyExpenseMigration {
    private const val KEY_PREFIX = "legacy_expenses_room_v1_"
    private const val GLOBAL_KEY = "expenses"
    private const val GLOBAL_MARKER = "legacy_global_expenses_room_v1"

    fun projectId(projectName: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(projectName.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }

    fun parse(raw: String?, fallbackProjectName: String): List<LegacyExpenseRecord> {
        require(fallbackProjectName.isNotBlank()) { "پروژه فعال مشخص نیست." }
        if (raw.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (e: JSONException) {
            throw IllegalArgumentException("فهرست هزینه‌های قدیمی ساختار JSON معتبر ندارد.", e)
        }
        val result = ArrayList<LegacyExpenseRecord>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw IllegalArgumentException("ردیف هزینه شماره ${index + 1} معتبر نیست.")
            val title = item.optString("title").trim()
            val amount = item.optLong("amount", -1L)
            val project = item.optString("project").trim().ifBlank { fallbackProjectName.trim() }
            val recordedBy = item.optString("recordedBy").trim()
            require(title.isNotBlank()) { "شرح هزینه شماره ${index + 1} خالی است." }
            require(amount > 0L) { "مبلغ هزینه شماره ${index + 1} معتبر نیست." }
            result += LegacyExpenseRecord(title, amount, project, recordedBy)
        }
        return result
    }

    fun toEntity(
        record: LegacyExpenseRecord,
        organizationId: String,
        stableId: String,
        now: Long = 0L
    ): FinanceExpenseEntity {
        val recorder = record.recordedBy.ifBlank { "legacy-unknown" }
        return FinanceExpenseEntity(
            id = stableId,
            organizationId = organizationId,
            projectId = projectId(record.projectName),
            title = record.title,
            amount = record.amountRial,
            currency = "IRR",
            employeeName = recorder,
            vendorName = null,
            note = "انتقال از فهرست قدیمی؛ تاریخ، وضعیت تأیید و وضعیت پرداخت در داده مبدأ ثبت نشده است.",
            receiptUri = null,
            approvalState = "LEGACY_IMPORTED",
            paymentMethod = "UNSPECIFIED",
            paymentTerms = "",
            dueDate = null,
            chequeNumber = null,
            chequeDueDate = null,
            paidAmount = 0L,
            paymentStatus = "UNVERIFIED",
            createdBy = recorder,
            createdAt = now,
            updatedAt = now
        )
    }

    private fun stableExpenseId(projectName: String, index: Int, record: LegacyExpenseRecord): String {
        val source = listOf(
            projectId(projectName), index.toString(), record.title,
            record.amountRial.toString(), record.projectName, record.recordedBy
        ).joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    suspend fun migrateProjectOnce(
        preferences: SharedPreferences,
        database: SazehbanDatabase,
        organizationId: String,
        projectName: String
    ): Int {
        require(projectName.isNotBlank()) { "پروژه فعال مشخص نیست." }
        val marker = KEY_PREFIX + projectId(projectName)
        if (preferences.getBoolean(marker, false)) return 0

        val encodedProject = Base64.encodeToString(
            projectName.trim().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val scopedKey = "expenses_project_$encodedProject"
        val scopedRaw = preferences.getString(scopedKey, null)
        val usedGlobalFallback = scopedRaw == null && !preferences.getBoolean(GLOBAL_MARKER, false)
        val raw = scopedRaw ?: if (usedGlobalFallback) preferences.getString(GLOBAL_KEY, null) else null
        val records = parse(raw, projectName)
        var insertedCount = 0

        database.withTransaction {
            records.forEachIndexed { index, record ->
                val entity = toEntity(
                    record = record,
                    organizationId = organizationId,
                    stableId = stableExpenseId(projectName, index, record)
                )
                if (database.finance().insertExpenseIfAbsent(entity) != -1L) {
                    insertedCount++
                }
            }
        }
        val markerEdit = preferences.edit().putBoolean(marker, true)
        if (usedGlobalFallback && raw != null) markerEdit.putBoolean(GLOBAL_MARKER, true)
        check(markerEdit.commit()) {
            "ثبت نشانگر انتقال هزینه‌ها انجام نشد؛ اجرای دوباره امن است."
        }
        return insertedCount
    }

    suspend fun saveNewExpense(
        database: SazehbanDatabase,
        organizationId: String,
        projectName: String,
        title: String,
        amountRial: Long,
        recordedBy: String
    ): FinanceExpenseEntity {
        require(projectName.isNotBlank() && title.isNotBlank() && recordedBy.isNotBlank())
        require(amountRial > 0L)
        val now = System.currentTimeMillis()
        val entity = FinanceExpenseEntity(
            id = UUID.randomUUID().toString(),
            organizationId = organizationId,
            projectId = projectId(projectName),
            title = title.trim(),
            amount = amountRial,
            currency = "IRR",
            employeeName = recordedBy.trim(),
            vendorName = null,
            note = "",
            receiptUri = null,
            approvalState = "SUBMITTED",
            paymentMethod = "UNSPECIFIED",
            paymentTerms = "",
            dueDate = null,
            chequeNumber = null,
            chequeDueDate = null,
            paidAmount = 0L,
            paymentStatus = "UNPAID",
            createdBy = recordedBy.trim(),
            createdAt = now,
            updatedAt = now
        )
        database.finance().insertExpense(entity)
        return entity
    }
}
