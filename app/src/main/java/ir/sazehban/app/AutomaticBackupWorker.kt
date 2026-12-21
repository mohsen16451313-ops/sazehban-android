package ir.sazehban.app

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AutomaticBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        return try {
            val prefs = applicationContext.getSharedPreferences("sazehban_data", Context.MODE_PRIVATE)
            val expenses = JSONArray(prefs.getString("expenses", "[]") ?: "[]")
            val payload = JSONObject()
                .put("format", "sazehban-automatic-backup-v1")
                .put("createdAt", System.currentTimeMillis())
                .put("project", prefs.getString("project_name", "پروژه نمونه"))
                .put("expenses", expenses)
            listOf("contractor_contracts", "ops_projects", "ops_employees", "ops_attendance", "ops_checks").forEach { key ->
                payload.put(key, prefs.getString(key, "[]") ?: "[]")
            }

            // Preserve project-scoped records as well. FinanceActivity stores these under
            // keys such as fin_payments_project_<base64-project-name>; the legacy backup
            // above did not include them, which could silently omit the newest financial data.
            val projectScoped = JSONObject()
            prefs.all.toSortedMap().forEach { (key, value) ->
                val isProjectScopedBusinessData =
                    key.contains("_project_") &&
                    (key.startsWith("fin_") || key.startsWith("expenses") ||
                        key.startsWith("contractor_contracts") || key.startsWith("ops_"))
                if (isProjectScopedBusinessData && value is String) {
                    projectScoped.put(key, value)
                }
            }
            payload.put("projectScopedData", projectScoped)
            payload.put("backupSchemaVersion", 2)

            val dir = File(applicationContext.filesDir, "automatic-backups")
            if (!dir.exists() && !dir.mkdirs()) return Result.retry()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            File(dir, "sazehban-$stamp.json").writeText(payload.toString(2), Charsets.UTF_8)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(7)?.forEach { it.delete() }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}