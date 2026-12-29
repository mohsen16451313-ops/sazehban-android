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

    private fun parseIntegerRial(value: Any): Long {
        // Normalize Persian/Arabic-Indic decimal digits before strict integer parsing.
        // Punctuation is deliberately preserved so fractional/grouping ambiguity is rejected.
        val normalized = buildString {
            value.toString().trim().forEach { char ->
                val digit = Character.digit(char, 10)
                append(if (digit in 0..9) ('0'.code + digit).toChar() else char)
            }
        }
        require(normalized.matches(Regex("[0-9]+"))) {
            "Legacy amount must contain decimal digits only."
        }
        return java.math.BigDecimal(normalized).longValueExact()
    }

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
            // Financial amounts are integer rial. Do not let JSONObject.optLong silently
            // truncate fractional values or overflow while importing legacy records.
            val amount = try {
                parseIntegerRial(item.get("amount"))
            } catch (e: Exception) {
                throw IllegalArgumentException("مبلغ هزینه شماره ${index + 1} عدد صحیح و قابل ذخیره نیست.", e)
            }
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

    private suspend fun ensureProject(database: SazehbanDatabase, organizationId: String, projectName: String, now: Long) {
        val existing = database.projects().findByNameForOrganization(organizationId, projectName)
        if (existing == null) {
            database.projects().insertIfAbsent(
                LocalProjectEntity(
                    id = projectId(projectName),
                    organizationId = organizationId,
                    name = projectName,
                    createdAt = now,
                    updatedAt = now
                )
            )
        } else if (existing.archived) {
            check(database.projects().restoreByNameForOrganization(organizationId, projectName, now) == 1) {
                "بازیابی پروژه مقصد انجام نشد: $projectName"
            }
        }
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
            (records.map { it.projectName } + projectName).distinct().forEach { targetProject ->
                ensureProject(database, organizationId, targetProject, System.currentTimeMillis())
            }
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

    internal fun validateRestoredRecords(records: List<LegacyExpenseRecord>) {
        records.forEachIndexed { index, record ->
            require(record.title.isNotBlank()) {
                "شرح هزینه بازیابی‌شده شماره ${index + 1} خالی است."
            }
            require(record.amountRial > 0L) {
                "مبلغ هزینه بازیابی‌شده شماره ${index + 1} معتبر نیست."
            }
            require(record.projectName.isNotBlank()) {
                "پروژه هزینه بازیابی‌شده شماره ${index + 1} مشخص نیست."
            }
        }
    }

    suspend fun importRestoredExpenses(
        database: SazehbanDatabase,
        organizationId: String,
        projectName: String,
        records: List<LegacyExpenseRecord>,
        backupFingerprint: String
    ): Int {
        require(projectName.isNotBlank() && backupFingerprint.isNotBlank())
        validateRestoredRecords(records)
        var insertedCount = 0
        val now = System.currentTimeMillis()
        database.withTransaction {
            (records.map { it.projectName } + projectName).distinct().forEach { targetProject ->
                ensureProject(database, organizationId, targetProject, now)
            }
            records.forEachIndexed { index, record ->
                val source = listOf(
                    "restore", backupFingerprint, index.toString(), record.title,
                    record.amountRial.toString(), record.projectName, record.recordedBy
                ).joinToString("\u001f")
                val stableId = MessageDigest.getInstance("SHA-256")
                    .digest(source.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                val entity = toEntity(record, organizationId, stableId, now = 0L).copy(
                    approvalState = "RESTORED_UNVERIFIED",
                    note = "بازیابی از فایل پشتیبان؛ تاریخ، وضعیت تأیید و وضعیت پرداخت در داده مبدأ قابل احراز نیست."
                )
                if (database.finance().insertExpenseIfAbsent(entity) != -1L) insertedCount++
            }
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
